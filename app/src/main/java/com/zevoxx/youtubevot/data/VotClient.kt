package com.zevoxx.youtubevot.data

import com.zevoxx.youtubevot.util.Logx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Клиент перевода видео Яндекса по протоколу открытого проекта Voice Over Translation (VOT).
 *
 * Протокол бинарный — Protobuf:
 *   POST https://api.browser.yandex.ru/video-translation/translate
 *        Content-Type: application/x-protobuf
 *        Accept: application/x-protobuf
 *        Vtrans-Signature: HMAC-SHA256(тело запроса) в hex
 *   Тело — VideoTranslationRequest (поля см. [buildRequest]).
 *   Ответ — VideoTranslationResponse: 1 = status, 2 = remainingTime,
 *   6 = message/ошибка, 7 = URL готовой русской дорожки.
 *
 * Опрос готовности — тот же запрос с firstRequest = false (как в VOT);
 * отдельного GET /status в этом протоколе нет.
 */
class VotClient {

    data class Status(
        val state: String,
        val audioUrl: String? = null,
        val message: String? = null,
        val remainingTime: Long = 0L
    )

    private var lastBody: ByteArray = ByteArray(0)

    private fun post(body: ByteArray, videoId: String): Int {
        val connection = (URL(TRANSLATE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 60000
            instanceFollowRedirects = true
            doOutput = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/x-protobuf")
            setRequestProperty("Accept", "application/x-protobuf")
            setRequestProperty("Vtrans-Signature", hmacHex(SECRET_KEY, body))
            setRequestProperty("X-VOT-Video-Id", videoId)
        }
        return try {
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream: InputStream? = if (code in 200..299) connection.inputStream else connection.errorStream
            lastBody = if (stream != null) readAll(stream) else ByteArray(0)
            Logx.d("translate code=" + code + " bytes=" + lastBody.size)
            code
        } finally {
            connection.disconnect()
        }
    }

    /** 1. Ставим видео в очередь на перевод. Иногда сервер отдаёт ссылку на MP3 сразу. */
    suspend fun requestTranslation(
        videoId: String,
        targetLang: String = "ru",
        firstRequest: Boolean = true,
        durationSeconds: Long = 0L
    ): Status = withContext(Dispatchers.IO) {
        val body = buildRequest(videoId, targetLang, firstRequest, durationSeconds)
        parseResponse(post(body, videoId))
    }

    /** 2. Опрос готовности: тот же запрос, но firstRequest = false. */
    suspend fun checkStatus(
        videoId: String,
        targetLang: String = "ru",
        durationSeconds: Long = 0L
    ): Status = withContext(Dispatchers.IO) {
        val body = buildRequest(videoId, targetLang, false, durationSeconds)
        parseResponse(post(body, videoId))
    }

    /**
     * VideoTranslationRequest:
     *   1  url (string)              4  firstRequest (bool)      5  duration (int)
     *   6  unknown0 = 1 (bool)       7  language (string)        8  forceSourceLang (bool)
     *   9  unknown1 = 0 (int)       10  translationHelp (repeated) 11 wasStream (bool)
     *  12  responseLanguage (string) 13 unknown2 = 1 (int)      14 unknown3 = 2 (int)
     *  15  bypassCache (bool)       16 useNewModel (bool)
     */
    private fun buildRequest(
        videoId: String,
        targetLang: String,
        firstRequest: Boolean,
        durationSeconds: Long
    ): ByteArray {
        val writer = ProtoBuf.Writer()
        writer.string(1, "https://youtu.be/" + videoId)
        writer.bool(4, firstRequest)
        writer.varint(5, durationSeconds)
        writer.bool(6, true)
        writer.string(7, "en")
        writer.bool(8, false)
        writer.varint(9, 0)
        writer.emptyMessage(10)
        writer.bool(11, false)
        writer.string(12, targetLang)
        writer.varint(13, 1)
        writer.varint(14, 2)
        writer.bool(15, false)
        writer.bool(16, true)
        return writer.toByteArray()
    }

    /**
     * VideoTranslationResponse:
     *   1 status (string: success / translating / failed)
     *   2 remainingTime (int)
     *   6 message (string, ошибка)
     *   7 url (string — ссылка на готовую русскую дорожку)
     */
    private fun parseResponse(code: Int): Status {
        if (code !in 200..299) {
            return Status("failed", null, "Сервер перевода ответил " + code, 0L)
        }
        val fields = ProtoBuf.parse(lastBody)
        if (fields.isEmpty()) {
            // Ответ не Protobuf: бывает JSON или текст ошибки — пробуем JSON, иначе честно сообщаем.
            val text = String(lastBody, Charsets.UTF_8)
            return parseJson(text) ?: Status(
                "failed",
                null,
                if (text.isBlank()) "Пустой ответ сервера перевода" else text.take(120),
                0L
            )
        }
        val stateField = ProtoBuf.text(fields, 1)
        val remaining = ProtoBuf.number(fields, 2) ?: 0L
        val message = ProtoBuf.text(fields, 6)
        val audio = ProtoBuf.text(fields, 7)

        val state = when {
            !audio.isNullOrEmpty() -> "success"
            stateField.isNullOrEmpty() -> "pending"
            else -> stateField
        }
        return Status(
            state,
            audio?.takeIf { it.isNotEmpty() },
            message?.takeIf { it.isNotEmpty() },
            remaining
        )
    }

    private fun parseJson(text: String): Status? {
        if (text.isBlank() || !text.trimStart().startsWith("{")) return null
        return try {
            val root = JSONObject(text)
            val state = root.optString("status", root.optString("state", "pending"))
            val result = root.optJSONObject("result") ?: root.optJSONObject("data")
            val audio = (result?.optString("url") ?: root.optString("url")).takeIf { !it.isNullOrEmpty() }
            Status(state, audio, root.optString("message").takeIf { it.isNotEmpty() }, 0L)
        } catch (t: Throwable) {
            null
        }
    }

    private fun hmacHex(key: String, data: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data).joinToString("") { "%02x".format(it) }
    }

    private fun readAll(input: InputStream): ByteArray {
        val buffer = BufferedInputStream(input)
        val out = ByteArrayOutputStream(1024)
        val chunk = ByteArray(4096)
        while (true) {
            val read = buffer.read(chunk)
            if (read <= 0) break
            out.write(chunk, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        /** Публичный ключ подписи из VOT: не секрет, покупать ничего не нужно. */
        private const val SECRET_KEY = "bt8xH3VOlb4mqf0nqAibnDOoiPlXsisf"
        private const val TRANSLATE_URL = "https://api.browser.yandex.ru/video-translation/translate"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    }
}

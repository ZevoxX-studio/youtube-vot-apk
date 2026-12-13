package com.zevoxx.youtubevot.data

import com.zevoxx.youtubevot.util.Logx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Клиент перевода видео Яндекса по протоколу Voice Over Translation (VOT).
 *
 *   POST https://api.browser.yandex.ru/video-translation/translate
 *        Content-Type: application/x-protobuf
 *        Accept: application/x-protobuf
 *        Vtrans-Signature: HMAC-SHA256(тело запроса) в hex (lowercase)
 *        Sec-Vtrans-Token: UUID v4 без дефисов, верхний регистр
 *   Тело — VideoTranslationRequest, ответ — VideoTranslationResponse.
 *
 * В поле url всегда идёт каноническая ссылка https://youtu.be/ID (иначе сервер отвечает 400),
 * а duration должна быть больше нуля.
 */
class VotClient {

    data class Status(
        val state: String,
        val audioUrl: String? = null,
        val message: String? = null,
        val remainingTime: Long = 0L
    )

    private var lastBody: ByteArray = ByteArray(0)

    /** Единая точка запроса: кодируем Protobuf, подписываем, разбираем Protobuf-ответ. */
    private fun post(body: ByteArray, videoId: String): Pair<Int, String> {
        val connection = (URL(TRANSLATE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 60000
            instanceFollowRedirects = true
            doOutput = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/x-protobuf")
            setRequestProperty("Accept-Language", "ru")
            setRequestProperty("Content-Type", "application/x-protobuf")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Sec-Fetch-Mode", "cors")
            setRequestProperty("Vtrans-Signature", hmacHex(SECRET_KEY, body))
            setRequestProperty("Sec-Vtrans-Token", token())
        }
        return try {
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.let { readAll(it) } ?: ByteArray(0)
            lastBody = bytes
            val text = String(bytes, Charsets.UTF_8)
            Logx.d("translate video=" + videoId + " code=" + code + " bytes=" + bytes.size)
            if (code !in 200..299) Logx.d("translate error body=" + text.take(500))
            code to text
        } finally {
            connection.disconnect()
        }
    }

    /**
     * 1. Ставим видео в очередь на перевод.
     * Иногда сервер отдаёт ссылку на MP3 сразу, иначе — status=translating и remainingTime.
     */
    suspend fun requestTranslation(
        videoId: String,
        targetLang: String = "ru",
        firstRequest: Boolean = true,
        durationSeconds: Double = 0.0
    ): Status = withContext(Dispatchers.IO) {
        val body = buildRequest(videoId, targetLang, firstRequest, durationSeconds)
        val result = post(body, videoId)
        parseResponse(result.first, result.second)
    }

    /** 2. Опрос готовности: тот же запрос, но firstRequest = false (как в VOT). */
    suspend fun checkStatus(
        videoId: String,
        targetLang: String = "ru",
        durationSeconds: Double = 0.0
    ): Status = withContext(Dispatchers.IO) {
        val body = buildRequest(videoId, targetLang, false, durationSeconds)
        val result = post(body, videoId)
        parseResponse(result.first, result.second)
    }

    /**
     * VideoTranslationRequest:
     *   1  url (string, каноническая https://youtu.be/ID)
     *   4  firstRequest (bool)     5  duration (double, секунды > 0)
     *   6  unknown0 (bool true)    7  language (string)       8  forceSourceLang (bool)
     *   9  unknown1 (int 0)       10  translationHelp (repeated) 11 wasStream (bool)
     *  12  responseLanguage (string) 13 unknown2 (int 1)     14 unknown3 (int 2)
     *  15  bypassCache (bool)    16  useNewModel (bool)
     */
    private fun buildRequest(
        videoId: String,
        targetLang: String,
        firstRequest: Boolean,
        durationSeconds: Double
    ): ByteArray {
        val writer = ProtoBuf.Writer()
        writer.string(1, canonicalUrl(videoId))
        writer.bool(4, firstRequest)
        writer.double(5, if (durationSeconds > 0.0) durationSeconds else FALLBACK_DURATION)
        writer.bool(6, true)
        writer.string(7, SOURCE_LANG)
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
     *   1 status     2 remainingTime     6 message (ошибка)     7 url (ссылка на MP3)
     */
    private fun parseResponse(code: Int, text: String): Status {
        if (code !in 200..299) {
            val detail = text.trim().take(200)
            val message = "Сервер перевода ответил " + code + if (detail.isNotEmpty()) ": " + detail else ""
            return Status("failed", null, message, 0L)
        }
        val fields = ProtoBuf.parse(lastBody)
        if (fields.isEmpty()) {
            val jsonStatus = parseJson(text)
            return jsonStatus ?: Status("pending", null, "Пустой ответ " + text.take(80), 0L)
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
        return Status(state, audio?.takeIf { it.isNotEmpty() }, message?.takeIf { it.isNotEmpty() }, remaining)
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

    /** HMAC-SHA256 в hex, строчными буквами. */
    private fun hmacHex(key: String, data: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data).joinToString("") { "%02x".format(it) }
    }

    private fun readAll(input: java.io.InputStream): ByteArray {
        val buffer = BufferedInputStream(input)
        val out = java.io.ByteArrayOutputStream(1024)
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
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/130.0.0.0 YaBrowser/24.12.0.0 Safari/537.36"
        private const val SOURCE_LANG = "en"
        /** При duration = 0 сервер отвечает 400, поэтому подставляем минимум. */
        private const val FALLBACK_DURATION = 1.0

        /** Каноническая ссылка: только youtu.be, никаких m./www. поддоменов. */
        fun canonicalUrl(videoId: String): String = "https://youtu.be/" + videoId

        /** UUID v4 без дефисов, верхний регистр — как требует Sec-Vtrans-Token. */
        fun token(): String = UUID.randomUUID().toString().replace("-", "").uppercase()
    }
}

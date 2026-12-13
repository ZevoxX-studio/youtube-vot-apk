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
 *        Vtrans-Signature: HMAC-SHA256(тело) в hex (lowercase)
 *        Sec-Vtrans-Token: UUID v4 без дефисов, верхний регистр
 *        Cookie: сессия Яндекс ID, если человек вошёл через меню •••
 *
 * Гостевой режим: useNewModel = false (живые голоса требуют авторизации и дают 402),
 * unknown0 (field 6) = 1. url всегда https://youtu.be/ID, duration > 0.
 *
 * Ответ VideoTranslationResponse разбирается терпимо: status бывает и числом, и строкой,
 * ссылка на MP3 лежит в разных полях у разных версий сервера — ищем её по нескольким номерам
 * и среди всех строковых полей. Если ссылки нет, сырые поля ответа показываются в статусе,
 * чтобы приложение не висело молча в «Перевод включён».
 */
class VotClient {

    data class Status(
        val state: String,
        val audioUrl: String? = null,
        val message: String? = null,
        val remainingTime: Long = 0L,
        val raw: String = ""
    )

    private var lastBody: ByteArray = ByteArray(0)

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
            val session = YandexSession.cookie
            if (session.isNotEmpty()) setRequestProperty("Cookie", session)
        }
        return try {
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.let { readAll(it) } ?: ByteArray(0)
            lastBody = bytes
            val text = String(bytes, Charsets.UTF_8)
            Logx.d(
                "translate video=" + videoId + " code=" + code + " bytes=" + bytes.size +
                    " auth=" + YandexSession.isLoggedIn
            )
            if (code !in 200..299) Logx.d("translate error body=" + text.take(500))
            code to text
        } finally {
            connection.disconnect()
        }
    }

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

    /** Опрос готовности: тот же запрос, но firstRequest = false. */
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
     *   1 url   4 firstRequest   5 duration(double)   6 unknown0=1
     *   7 language   8 forceSourceLang   9 unknown1=0   10 translationHelp=[]
     *  11 wasStream   12 responseLanguage   13 unknown2=1   14 unknown3=2
     *  15 bypassCache   16 useNewModel=false (гостевой одноголосый перевод)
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
        writer.bool(16, USE_NEW_MODEL)
        return writer.toByteArray()
    }

    /**
     * VideoTranslationResponse: номера полей у разных версий сервера плавают.
     *   1 status (0 готово / 1 в процессе / 2 ошибка либо строка state)
     *   2 remainingTime
     *   3…8 — message и/или url дорожки
     */
    private fun parseResponse(code: Int, text: String): Status {
        if (code !in 200..299) {
            val detail = text.trim().take(200)
            val hint = when (code) {
                402 -> " Требуется Яндекс ID: меню ••• — «Войти в Яндекс ID»."
                401, 403 -> " Нужна авторизация: меню ••• — «Войти в Яндекс ID»."
                else -> ""
            }
            val message = "Сервер перевода ответил " + code +
                (if (detail.isNotEmpty()) ": " + detail else "") + hint
            return Status("failed", null, message, 0L, text.take(120))
        }

        val fields = ProtoBuf.parse(lastBody)
        if (fields.isEmpty()) {
            parseJson(text)?.let { return it }
            return Status("pending", null, "Пустой ответ: " + text.take(80), 0L, text.take(120))
        }

        val audio = findAudioUrl(fields)

        val numericStatus = ProtoBuf.number(fields, 1)
        val statusText = ProtoBuf.text(fields, 1)?.trim()?.lowercase()
        val remaining = ProtoBuf.number(fields, 2) ?: 0L
        val message = ProtoBuf.text(fields, 6) ?: ProtoBuf.text(fields, 4) ?: ProtoBuf.text(fields, 8)

        val state = when {
            audio != null -> "success"
            statusText != null && statusText.any { it.isLetter() } -> {
                if (statusText.contains("fail") || statusText.contains("error")) "failed" else "pending"
            }
            numericStatus == 2L -> "failed"
            else -> "pending"
        }

        val raw = "status=" + (numericStatus?.toString() ?: statusText ?: "?") +
            " remaining=" + remaining +
            " полей=" + fields.size +
            (if (message != null) " msg=" + message.take(60) else "")

        return Status(state, audio, message?.takeIf { it.isNotEmpty() }, remaining, raw)
    }

    /** Первое строковое поле, похожее на адрес дорожки. */
    private fun findAudioUrl(fields: List<ProtoBuf.Field>): String? {
        val preferred = listOf(7, 6, 5, 3, 4)
        for (n in preferred) {
            val v = ProtoBuf.text(fields, n)?.trim()
            if (v != null && looksLikeAudio(v)) return v
        }
        return fields.filter { it.wireType == 2 }
            .map { it.asText().trim() }
            .firstOrNull { looksLikeAudio(it) }
    }

    private fun looksLikeAudio(value: String): Boolean {
        if (!value.startsWith("http")) return false
        val lower = value.lowercase()
        return lower.contains(".mp3") || lower.contains("audio") || lower.contains("translation") ||
            lower.contains("vtrans") || lower.contains(".m4a") || lower.contains(".opus")
    }

    private fun parseJson(text: String): Status? {
        if (text.isBlank() || !text.trimStart().startsWith("{")) return null
        return try {
            val root = JSONObject(text)
            val state = root.optString("status", root.optString("state", "pending"))
            val result = root.optJSONObject("result") ?: root.optJSONObject("data")
            val audio = (result?.optString("url") ?: root.optString("url")).takeIf { !it.isNullOrEmpty() }
            Status(
                state,
                audio,
                root.optString("message").takeIf { it.isNotEmpty() },
                0L,
                text.take(120)
            )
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

        /** Живые голоса требуют авторизации — оставляем гостевой одноголосый режим. */
        private const val USE_NEW_MODEL = false

        /** При duration = 0 сервер отвечает 400. */
        private const val FALLBACK_DURATION = 1.0

        fun canonicalUrl(videoId: String): String = "https://youtu.be/" + videoId

        fun token(): String = UUID.randomUUID().toString().replace("-", "").uppercase()
    }
}

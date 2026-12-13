package com.zevoxx.youtubevot.data

import com.zevoxx.youtubevot.util.Logx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Клиент перевода видео Яндекса — тот же протокол, что использует открытый проект
 * Voice Over Translation (VOT): api.browser.yandex.ru/video-translation/*.
 *
 *   POST /translate                  — поставить видео в перевод (тело + HMAC-SHA256 в заголовках)
 *   GET  /translate/status?videoId=… — узнать готовность
 *
 * Ответ примерно такой: { "status": "translating" | "success" | "failed",
 *                          "result": { "url": "https://…mp3" } }
 */
class VotClient {

    data class Status(
        val state: String,
        val audioUrl: String? = null,
        val message: String? = null
    )

    private var sessionToken: String? = null

    private fun http(url: String, method: String, body: String?, headers: Map<String, String>): Pair<Int, String> {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        return try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.let { BufferedInputStream(it).reader(Charsets.UTF_8).readText() } ?: ""
            code to text
        } finally {
            connection.disconnect()
        }
    }

    /** 1. Ставим видео в очередь на перевод; иногда ссылка на MP3 приходит сразу. */
    suspend fun requestTranslation(videoId: String, targetLang: String = "ru"): Status = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("targetLang", targetLang)
            put("sourceLang", "auto")
            put("requestLang", targetLang)
            sessionToken?.let { put("sessionToken", it) }
        }.toString()

        val headers = mapOf(
            "EyeDropper-Project" to PROJECT,
            "X-VOT-Video-Id" to videoId,
            "Authorization" to ("VOT " + hmacHex(SECRET_KEY, 0L, videoId))
        )
        val (code, text) = http(TRANSLATE_URL, "POST", payload, headers)
        Logx.d("translate code=$code")
        if (code !in 200..299) return@withContext Status("failed", message = "Сервер перевода ответил $code")
        parseStatus(text)
    }

    /** 2. Опрос готовности. */
    suspend fun checkStatus(videoId: String): Status = withContext(Dispatchers.IO) {
        val stamp = System.currentTimeMillis()
        val headers = mapOf(
            "X-VOT-Video-Id" to videoId,
            "X-VOT-Timestamp" to stamp.toString(),
            "X-VOT-Signature" to hmacHex(SECRET_KEY, stamp, videoId)
        )
        val (code, text) = http("$STATUS_URL?videoId=$videoId", "GET", null, headers)
        if (code !in 200..299) return@withContext Status("pending", message = "HTTP $code")
        parseStatus(text)
    }

    private fun parseStatus(text: String): Status {
        if (text.isBlank()) return Status("pending")
        return runCatching {
            val root = JSONObject(text)
            val state = root.optString("status", root.optString("state", "pending"))
            val result = root.optJSONObject("result") ?: root.optJSONObject("data")
            val audio = result?.optString("url")?.takeIf { it.isNotBlank() }
                ?: root.optString("url").takeIf { it.isNotBlank() }
            val token = root.optString("sessionToken").takeIf { it.isNotBlank() }
            if (token != null) sessionToken = token
            Status(
                state = state,
                audioUrl = audio,
                message = root.optString("message").takeIf { it.isNotBlank() }
            )
        }.getOrElse {
            Logx.e("bad json: ${text.take(200)}")
            Status("pending")
        }
    }

    private fun hmacHex(key: String, timestamp: Long, videoId: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val data = "$timestamp:$videoId".toByteArray(Charsets.UTF_8)
        return mac.doFinal(data).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Публичный ключ подписи из VOT (не секрет, покупать ничего не нужно). */
        private const val SECRET_KEY = "bt8xH3VOlb4mqf0nqAibnDOoiPlXsisf"
        private const val PROJECT = "youtube-vot-apk"
        private const val TRANSLATE_URL = "https://api.browser.yandex.ru/video-translation/translate"
        private const val STATUS_URL = "https://api.browser.yandex.ru/video-translation/translate/status"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    }
}

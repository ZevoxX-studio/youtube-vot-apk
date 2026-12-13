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
 * Клиент перевода видео Яндекса — по протоколу открытого проекта Voice Over Translation (VOT).
 *
 *   POST https://api.browser.yandex.ru/video-translation/translate
 *   GET  https://api.browser.yandex.ru/video-translation/translate/status?videoId=…
 *
 * Ответ обычно такой: { "status": "translating" | "success" | "failed",
 *                       "result": { "url": "https://…mp3" } }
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
            headers.forEach { entry -> setRequestProperty(entry.key, entry.value) }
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
            val token = sessionToken
            if (token != null) put("sessionToken", token)
        }.toString()

        val headers = HashMap<String, String>()
        headers["EyeDropper-Project"] = PROJECT
        headers["X-VOT-Video-Id"] = videoId
        headers["Authorization"] = "VOT " + hmacHex(SECRET_KEY, 0L, videoId)

        val result = http(TRANSLATE_URL, "POST", payload, headers)
        Logx.d("translate code=" + result.first)
        if (result.first !in 200..299) {
            Status("failed", null, "Сервер перевода ответил " + result.first)
        } else {
            parseStatus(result.second)
        }
    }

    /** 2. Опрос готовности перевода. */
    suspend fun checkStatus(videoId: String): Status = withContext(Dispatchers.IO) {
        val stamp = System.currentTimeMillis()
        val headers = HashMap<String, String>()
        headers["X-VOT-Video-Id"] = videoId
        headers["X-VOT-Timestamp"] = stamp.toString()
        headers["X-VOT-Signature"] = hmacHex(SECRET_KEY, stamp, videoId)
        val url = STATUS_URL + "?videoId=" + videoId
        val result = http(url, "GET", null, headers)
        if (result.first !in 200..299) {
            Status("pending", null, "HTTP " + result.first)
        } else {
            parseStatus(result.second)
        }
    }

    private fun parseStatus(text: String): Status {
        if (text.isBlank()) return Status("pending")
        return try {
            val root = JSONObject(text)
            val state = root.optString("status", root.optString("state", "pending"))
            val result = root.optJSONObject("result") ?: root.optJSONObject("data")
            var audio: String? = null
            if (result != null) {
                val u = result.optString("url", "")
                if (u.isNotEmpty()) audio = u
            }
            if (audio == null) {
                val u = root.optString("url", "")
                if (u.isNotEmpty()) audio = u
            }
            val token = root.optString("sessionToken", "")
            if (token.isNotEmpty()) sessionToken = token
            val message = root.optString("message", "")
            Status(state, audio, if (message.isEmpty()) null else message)
        } catch (t: Throwable) {
            Logx.e("bad json: " + text.take(200))
            Status("pending")
        }
    }

    private fun hmacHex(key: String, timestamp: Long, videoId: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val data = (timestamp.toString() + ":" + videoId).toByteArray(Charsets.UTF_8)
        return mac.doFinal(data).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Публичный ключ подписи из VOT: не секрет, покупать ничего не нужно. */
        private const val SECRET_KEY = "bt8xH3VOlb4mqf0nqAibnDOoiPlXsisf"
        private const val PROJECT = "youtube-vot-apk"
        private const val TRANSLATE_URL = "https://api.browser.yandex.ru/video-translation/translate"
        private const val STATUS_URL = "https://api.browser.yandex.ru/video-translation/translate/status"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    }
}

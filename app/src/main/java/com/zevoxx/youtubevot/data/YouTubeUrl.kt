package com.zevoxx.youtubevot.data

import java.net.URLDecoder

/** Выделяет videoId из любых ссылок YouTube и из простого идентификатора. */
object YouTubeUrl {

    private val ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    fun extractVideoId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        if (ID_REGEX.matches(text)) return text
        val lower = text.lowercase()
        val candidates = ArrayList<String>()
        if (lower.contains("youtu.be/")) {
            candidates.add(text.substringAfter("youtu.be/").substringBefore('/').substringBefore('?').substringBefore('&'))
        }
        if (lower.contains("/shorts/")) {
            candidates.add(text.substringAfter("/shorts/").substringBefore('/').substringBefore('?'))
        }
        if (lower.contains("/embed/")) {
            candidates.add(text.substringAfter("/embed/").substringBefore('/').substringBefore('?'))
        }
        if (lower.contains("/live/")) {
            candidates.add(text.substringAfter("/live/").substringBefore('/').substringBefore('?'))
        }
        val direct = param(text, "v")
        if (direct != null) candidates.add(direct)
        for (candidate in candidates) {
            if (ID_REGEX.matches(candidate)) return candidate
        }
        return null
    }

    private fun param(url: String, name: String): String? {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        val pair = query.split('&').firstOrNull { it.startsWith("$name=") } ?: return null
        val value = pair.substringAfter('=')
        return try {
            URLDecoder.decode(value, "UTF-8")
        } catch (t: Throwable) {
            value
        }
    }

    fun watchUrl(videoId: String): String = "https://m.youtube.com/watch?v=$videoId"
}

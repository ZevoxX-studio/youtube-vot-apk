package com.zevoxx.youtubevot.data

import java.net.URLDecoder

/** Выделяет videoId из любых ссылок YouTube и из «голого» идентификатора. */
object YouTubeUrl {

    private val ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    fun extractVideoId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        if (ID_REGEX.matches(text)) return text
        val lower = text.lowercase()
        val candidates = mutableListOf<String?>()
        when {
            lower.contains("youtu.be/") ->
                candidates += text.substringAfter("youtu.be/").substringBefore('/').substringBefore('?').substringBefore('&')
            lower.contains("/shorts/") ->
                candidates += text.substringAfter("/shorts/").substringBefore('/').substringBefore('?')
            lower.contains("/embed/") ->
                candidates += text.substringAfter("/embed/").substringBefore('/').substringBefore('?')
            lower.contains("/live/") ->
                candidates += text.substringAfter("/live/").substringBefore('/').substringBefore('?')
        }
        candidates += param(text, "v")
        return candidates.firstOrNull { it != null && ID_REGEX.matches(it) }
    }

    private fun param(url: String, name: String): String? {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        return query.split('&').firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrElse { _ -> it } }
    }

    fun watchUrl(videoId: String): String = "https://m.youtube.com/watch?v=$videoId"
}

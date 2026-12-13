package com.zevoxx.youtubevot.data

import kotlinx.coroutines.delay

/** Готовит русскую дорожку: запрос перевода и опрос, пока не появится ссылка на MP3. */
class TranslationRepository(private val client: VotClient = VotClient()) {

    suspend fun prepare(videoId: String, onProgress: (String) -> Unit): Result<String> {
        val first: VotClient.Status = try {
            client.requestTranslation(videoId)
        } catch (t: Throwable) {
            return Result.failure(t)
        }

        val readyNow = first.audioUrl
        if (readyNow != null) return Result.success(readyNow)
        if (first.state == "failed") {
            return Result.failure(Exception(first.message ?: "Перевод не удался"))
        }

        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            onProgress("Перевод готовится… (" + attempt + ")")
            delay(POLL_MS)
            val status: VotClient.Status? = try {
                client.checkStatus(videoId)
            } catch (t: Throwable) {
                null
            }
            if (status != null) {
                val url = status.audioUrl
                if (url != null) return Result.success(url)
                if (status.state == "failed") {
                    return Result.failure(Exception(status.message ?: "Перевод не удался"))
                }
            }
            attempt++
        }
        return Result.failure(Exception("Перевод не успел за " + (MAX_ATTEMPTS * POLL_MS / 1000) + " секунд"))
    }

    companion object {
        private const val POLL_MS = 3000L
        private const val MAX_ATTEMPTS = 60
    }
}

package com.zevoxx.youtubevot.data

import kotlinx.coroutines.delay

/** Готовит русскую дорожку: запрос перевода и опрос, пока не появится ссылка на MP3. */
class TranslationRepository(private val client: VotClient = VotClient()) {

    suspend fun prepare(videoId: String, onProgress: (String) -> Unit): Result<String> {
        val first = runCatching { client.requestTranslation(videoId) }
            .getOrElse { error -> return Result.failure(error) }

        first.audioUrl?.let { return Result.success(it) }
        if (first.state == "failed") {
            return Result.failure(Exception(first.message ?: "Перевод не удался"))
        }

        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            onProgress("Перевод готовится… опрос $attempt")
            delay(POLL_MS)
            val status = runCatching { client.checkStatus(videoId) }.getOrNull() ?: run {
                attempt++
                continue
            }
            status.audioUrl?.let { return Result.success(it) }
            if (status.state == "failed") {
                return Result.failure(Exception(status.message ?: "Перевод не удался"))
            }
            attempt++
        }
        return Result.failure(Exception("Перевод не успел за ${MAX_ATTEMPTS * POLL_MS / 1000} секунд"))
    }

    companion object {
        private const val POLL_MS = 3000L
        private const val MAX_ATTEMPTS = 60
    }
}

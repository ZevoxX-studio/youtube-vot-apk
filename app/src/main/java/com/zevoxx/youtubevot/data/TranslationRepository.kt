package com.zevoxx.youtubevot.data

import kotlinx.coroutines.delay

/**
 * Готовит русскую дорожку: первый Protobuf-запрос перевода и опрос, пока не появится ссылка на MP3.
 * Опрос — тот же запрос с firstRequest = false (так работает VOT), отдельного GET /status нет.
 */
class TranslationRepository(private val client: VotClient = VotClient()) {

    suspend fun prepare(
        videoId: String,
        durationSeconds: Double = 0.0,
        onProgress: (String) -> Unit
    ): Result<String> {
        val first: VotClient.Status = try {
            client.requestTranslation(videoId, durationSeconds = durationSeconds)
        } catch (t: Throwable) {
            return Result.failure(t)
        }

        first.audioUrl?.let { return Result.success(it) }
        if (first.state == "failed") {
            return Result.failure(Exception(first.message ?: "Перевод не удался"))
        }
        if (first.state == "success" && first.audioUrl == null) {
            onProgress("Сервер принял запрос, но ссылка на дорожку не пришла")
        }

        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            if (attempt > 0 && attempt % 3 == 0) onProgress("Перевод готовится… (" + attempt + ")")
            delay(POLL_MS)
            val status: VotClient.Status? = try {
                client.checkStatus(videoId, durationSeconds = durationSeconds)
            } catch (t: Throwable) {
                null
            }
            if (status != null) {
                val url = status.audioUrl
                if (url != null) return Result.success(url)
                if (status.state == "failed") {
                    return Result.failure(Exception(status.message ?: "Перевод не удался"))
                }
                if (status.remainingTime in 1..600) {
                    onProgress("Перевод готовится… ~" + status.remainingTime + " с")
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

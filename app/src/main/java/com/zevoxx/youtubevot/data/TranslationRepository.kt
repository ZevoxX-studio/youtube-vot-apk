package com.zevoxx.youtubevot.data

import kotlinx.coroutines.delay

/**
 * Готовит русскую дорожку: первый Protobuf-запрос перевода и опрос, пока не появится ссылка на MP3.
 * Опрос — тот же запрос с firstRequest = false (так работает VOT), отдельного GET /status нет.
 *
 * Если сервер отвечает 200, а ссылки всё нет — в сообщении показываются сырые поля ответа,
 * чтобы было видно, чего ждёт сервер, а не висеть молча.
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
            return Result.failure(Exception("Сеть: " + (t.message ?: t.javaClass.simpleName)))
        }

        first.audioUrl?.let { return Result.success(it) }
        if (first.state == "failed") {
            return Result.failure(Exception(first.message ?: "Перевод не удался"))
        }

        var attempt = 0
        var lastRaw = first.raw
        while (attempt < MAX_ATTEMPTS) {
            if (attempt == 0) onProgress("Перевод готовится… " + lastRaw)
            delay(POLL_MS)
            val status: VotClient.Status? = try {
                client.checkStatus(videoId, durationSeconds = durationSeconds)
            } catch (t: Throwable) {
                null
            }
            if (status != null) {
                status.audioUrl?.let { return Result.success(it) }
                if (status.state == "failed") {
                    return Result.failure(Exception(status.message ?: "Перевод не удался"))
                }
                if (status.raw.isNotEmpty()) lastRaw = status.raw
                if (status.remainingTime in 1..600) {
                    onProgress("Перевод готовится… ~" + status.remainingTime + " с")
                } else if (attempt % 3 == 0) {
                    onProgress("Перевод готовится… " + lastRaw)
                }
            }
            attempt++
        }
        return Result.failure(
            Exception(
                "Ссылки на дорожку нет за " + (MAX_ATTEMPTS * POLL_MS / 1000) + " с. " + lastRaw
            )
        )
    }

    companion object {
        private const val POLL_MS = 3000L
        private const val MAX_ATTEMPTS = 30
    }
}

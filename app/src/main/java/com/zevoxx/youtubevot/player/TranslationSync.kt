package com.zevoxx.youtubevot.player

import kotlin.math.abs

/**
 * Держит русскую дорожку на той же секунде, что и видео: при расхождении больше допуска
 * подтягивает позицию, при паузе видео останавливает аудио.
 */
class TranslationSync(private val mixer: AudioMixer) {

    private var wasPaused = false

    fun onVideoTick(positionMs: Long, paused: Boolean, rate: Float) {
        if (paused) {
            if (!wasPaused) {
                mixer.pause()
                wasPaused = true
            }
            return
        }
        if (wasPaused) {
            mixer.play()
            wasPaused = false
        }
        val audioPos = mixer.positionMs()
        if (audioPos > 0 && abs(audioPos - positionMs) > TOLERANCE_MS) {
            mixer.seekTo(positionMs.toInt())
        }
    }

    fun onVideoEnded() {
        mixer.pause()
        wasPaused = true
    }

    companion object {
        /** 700 мс — комфортный порог, чтобы звук не дёргался на каждом тике. */
        private const val TOLERANCE_MS = 700L
    }
}

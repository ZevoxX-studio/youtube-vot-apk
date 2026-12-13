package com.zevoxx.youtubevot.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import com.zevoxx.youtubevot.util.Logx

/**
 * Играет русскую дорожку поверх видео.
 *
 * Оригинал YouTube глушится не системной громкостью (она погасила бы и русскую дорожку),
 * а в самой странице через мост (PlayerBridge.muteOriginal): так баланс ползунка работает по-настоящему.
 */
class AudioMixer(context: Context, private val onFinished: () -> Unit) {

    private val player = MediaPlayer()

    @Suppress("unused")
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var prepared = false
    private var balance = 0.85f
    private var lastPosition = 0
    private var ducking = true

    init {
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        player.setOnPreparedListener {
            prepared = true
            it.setVolume(balance, balance)
            it.start()
        }
        player.setOnCompletionListener { onFinished() }
        player.setOnErrorListener { _, what, extra ->
            Logx.e("audio error $what/$extra")
            true
        }
    }

    fun load(url: String): Boolean = runCatching {
        player.reset()
        prepared = false
        lastPosition = 0
        player.setDataSource(url)
        player.prepareAsync()
        true
    }.getOrElse {
        Logx.e("load failed", it)
        false
    }

    fun play() {
        if (prepared && !player.isPlaying) player.start()
    }

    fun pause() {
        if (prepared && player.isPlaying) {
            lastPosition = player.currentPosition
            player.pause()
        }
    }

    /** Полная остановка дорожки (выключение перевода, смена видео). */
    fun stop() {
        if (prepared) {
            runCatching { player.stop() }
            prepared = false
            lastPosition = 0
        }
    }

    fun seekTo(ms: Int) {
        if (prepared) {
            val target = ms.coerceAtLeast(0)
            lastPosition = target
            runCatching { player.seekTo(target) }
        }
    }

    fun setBalance(value: Float) {
        balance = value.coerceIn(0f, 1f)
        if (prepared) player.setVolume(balance, balance)
    }

    fun setDucking(enabled: Boolean) {
        ducking = enabled
    }

    fun isDucking(): Boolean = ducking

    fun isPlaying(): Boolean = prepared && runCatching { player.isPlaying }.getOrDefault(false)

    /** Позиция дорожки в миллисекундах (для синхронизации с видео). */
    fun positionMs(): Long = try {
        if (prepared) {
            if (player.isPlaying) player.currentPosition.toLong() else lastPosition.toLong()
        } else 0L
    } catch (t: Throwable) {
        0L
    }

    fun release() {
        runCatching { player.release() }
    }
}

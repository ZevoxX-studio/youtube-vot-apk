package com.zevoxx.youtubevot.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import com.zevoxx.youtubevot.util.Logx

/**
 * Играет русскую дорожку поверх видео и приглушает оригинал (audio ducking).
 * Громкость меняется через мультимедийный поток и возвращается при выключении перевода.
 */
class AudioMixer(context: Context, private val onFinished: () -> Unit) {

    private val player = MediaPlayer()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var originalLevel = -1
    private var prepared = false
    private var balance = 0.85f
    private var ducking = true
    private var lastPosition = 0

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
            duckOriginal()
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
    }.getOrElse { error ->
        Logx.e("load failed", error)
        false
    }

    fun play() {
        if (prepared && !player.isPlaying) player.start()
        duckOriginal()
    }

    fun pause() {
        if (prepared && player.isPlaying) {
            lastPosition = player.currentPosition
            player.pause()
        }
        restoreOriginal()
    }

    fun seekTo(ms: Int) {
        if (prepared) {
            val target = ms.coerceAtLeast(0)
            lastPosition = target
            player.seekTo(target)
        }
    }

    fun setBalance(value: Float) {
        balance = value.coerceIn(0f, 1f)
        if (prepared) player.setVolume(balance, balance)
    }

    fun setDucking(enabled: Boolean) {
        ducking = enabled
        if (prepared && player.isPlaying) duckOriginal() else restoreOriginal()
    }

    fun isPlaying(): Boolean = prepared && runCatching { player.isPlaying }.getOrDefault(false)

    /** Позиция дорожки в миллисекундах — по ней подтягиваемся к видео. */
    fun positionMs(): Long = try {
        if (prepared) {
            if (player.isPlaying) player.currentPosition.toLong() else lastPosition.toLong()
        } else 0L
    } catch (t: Throwable) {
        0L
    }

    private fun duckOriginal() {
        if (!ducking) return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (originalLevel < 0) originalLevel = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val quiet = (max * DUCK_FACTOR).toInt().coerceAtLeast(0)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, quiet, 0) }
    }

    private fun restoreOriginal() {
        if (originalLevel >= 0) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, originalLevel, 0) }
            originalLevel = -1
        }
    }

    fun release() {
        restoreOriginal()
        runCatching { player.release() }
    }

    companion object {
        /** Насколько тише становится оригинал, пока звучит русская речь. */
        private const val DUCK_FACTOR = 0.15f
    }
}

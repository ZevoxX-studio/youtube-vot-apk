package com.zevoxx.youtubevot.player

import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject

/**
 * JS-мост между страницей плеера и приложением.
 * assets/player.js шлёт через NativeBridge.onMessage JSON вида
 * {event:"time", t:секунды, paused:bool, rate:float} и {event:"ended"}.
 */
class PlayerBridge(
    private val webView: WebView,
    private val onTick: (positionMs: Long, paused: Boolean, rate: Float) -> Unit,
    private val onEnded: () -> Unit
) {

    @JavascriptInterface
    fun onMessage(json: String?) {
        if (json == null) return
        val parsed = parse(json) ?: return
        if (parsed.event == "ended") onEnded() else onTick(parsed.timeMs, parsed.paused, parsed.rate)
    }

    fun send(js: String) {
        webView.post { webView.evaluateJavascript(js, null) }
    }

    fun loadVideo(videoId: String) = send("window.VOT && window.VOT.load(${JSONObject.quote(videoId)})")
    fun pauseVideo() = send("window.VOT && window.VOT.pause && window.VOT.pause()")
    fun playVideo() = send("window.VOT && window.VOT.play && window.VOT.play()")
    fun seekVideo(ms: Long) = send("window.VOT && window.VOT.seek && window.VOT.seek($ms)")

    private fun parse(json: String): PlayerMessage? = runCatching {
        val obj = JSONObject(json)
        val rate = obj.optDouble("rate", 1.0).toFloat()
        PlayerMessage(
            event = obj.optString("event", "time"),
            timeMs = (obj.optDouble("t", 0.0) * 1000.0).toLong().coerceAtLeast(0),
            paused = obj.optBoolean("paused", false),
            rate = if (rate > 0f) rate else 1f
        )
    }.getOrNull()
}

data class PlayerMessage(val event: String, val timeMs: Long, val paused: Boolean, val rate: Float)

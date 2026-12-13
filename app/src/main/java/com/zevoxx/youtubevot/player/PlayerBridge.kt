package com.zevoxx.youtubevot.player

import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject

/**
 * JS-мост между мобильным YouTube в WebView и приложением.
 * Страница шлёт через NativeBridge.onMessage JSON:
 * {event:"time", t:секунды, paused:bool, rate:float}, {event:"state", …}, {event:"ended"}.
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
        when (parsed.event) {
            "ended" -> onEnded()
            else -> onTick(parsed.timeMs, parsed.paused, parsed.rate)
        }
    }

    fun send(js: String) {
        webView.post { webView.evaluateJavascript(js, null) }
    }

    /** Мост переустанавливается при каждой навигации мобильного YouTube. */
    fun inject() = send(JS_INJECT)

    fun muteOriginal(muted: Boolean) = send(
        "javascript:(function(){try{if(window.VOT&&window.VOT.mute){window.VOT.mute($muted);}else{" +
            "var v=document.querySelector('video');if(v){v.muted=$muted;}}}catch(e){}})()"
    )

    fun setOriginalVolume(volume: Float) = send(
        "javascript:(function(){try{var v=document.querySelector('video');if(v){v.volume=" +
            volume.coerceIn(0f, 1f) + ";v.muted=false;}}catch(e){}})()"
    )

    fun playVideo() = send("javascript:(function(){try{var v=document.querySelector('video');if(v){v.play();}}catch(e){}})()")
    fun pauseVideo() = send("javascript:(function(){try{var v=document.querySelector('video');if(v){v.pause();}}catch(e){}})()")
    fun seekVideo(ms: Long) = send(
        "javascript:(function(){try{var v=document.querySelector('video');if(v){v.currentTime=" +
            (ms / 1000.0) + ";}}catch(e){}})()"
    )

    private fun parse(json: String): PlayerMessage? = runCatching {
        val obj = JSONObject(json)
        PlayerMessage(
            event = obj.optString("event", "time"),
            timeMs = (obj.optDouble("t", 0.0) * 1000.0).toLong().coerceAtLeast(0),
            paused = obj.optBoolean("paused", false),
            rate = obj.optDouble("rate", 1.0).toFloat().let { if (it > 0f) it else 1f }
        )
    }.getOrNull()

    companion object {
        /** Скрипт моста, который вставляется после загрузки страницы YouTube. */
        val JS_INJECT: String = """
            (function(){
              if (window.__votBridge) return;
              window.__votBridge = true;
              var last = {t:0, paused:true, rate:1};
              function send(event, extra){
                var payload = Object.assign({event:event, t:last.t, paused:last.paused, rate:last.rate}, extra||{});
                try { if (window.NativeBridge && window.NativeBridge.onMessage) {
                  window.NativeBridge.onMessage(JSON.stringify(payload)); } } catch(e){}
              }
              function video(){ return document.querySelector('video.html5-main-video') || document.querySelector('video'); }
              window.VOT = {
                mute: function(m){ var v=video(); if(v){v.muted=!!m; return true;} return false; },
                setVolume: function(x){ var v=video(); if(v){v.volume=Math.max(0,Math.min(1,Number(x))); v.muted=false; return true;} return false; },
                play: function(){ var v=video(); if(v){v.play(); return true;} return false; },
                pause: function(){ var v=video(); if(v){v.pause(); return true;} return false; },
                seek: function(s){ var v=video(); if(v){v.currentTime=Number(s)||0; return true;} return false; },
                currentTime: function(){ return last.t; }
              };
              setInterval(function(){
                var v = video();
                if (v) {
                  last.t = v.currentTime || 0;
                  last.rate = v.playbackRate > 0 ? v.playbackRate : 1;
                  last.paused = !!v.paused;
                  send('time');
                }
              }, 500);
            })();
        """.trimIndent()
    }
}

data class PlayerMessage(val event: String, val timeMs: Long, val paused: Boolean, val rate: Float)

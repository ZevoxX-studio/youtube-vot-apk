package com.zevoxx.youtubevot.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/**
 * WebView с мобильным YouTube (m.youtube.com).
 *
 * Почему не iframe-embed: официальный встраиваемый плеер без нормального origin/Referer
 * отдаёт «Ошибка настройки видеопроигрывателя. Ошибка 153». Мобильный сайт — полноценная
 * страница YouTube со своим origin, проверку браузера и встраивания она проходит.
 * Мост (PlayerBridge.JS_INJECT) ставится после каждой загрузки страницы.
 */
class PlayerWebView(context: Context) : FrameLayout(context) {

    val web: WebView = WebView(context)

    /** Вызывается, когда страница YouTube загрузилась. */
    var onPageReady: (() -> Unit)? = null

    init {
        setBackgroundColor(BLACK)
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        configure()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        val settings: WebSettings = web.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadsImagesAutomatically = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.setSupportMultipleWindows(false)
        // UA не подменяем: в WebView уже стоит мобильный Chrome, подмена вызывает 153 и капчи.
        web.setBackgroundColor(BLACK)
        web.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {}

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null && isYouTube(url)) {
                    view?.evaluateJavascript(PlayerBridge.JS_INJECT, null)
                    onPageReady?.invoke()
                }
            }
        }
    }

    private fun isYouTube(url: String): Boolean =
        url.contains("youtube.com") || url.contains("youtu.be") || url.contains("youtube-nocookie.com")

    /** Ролик в мобильной версии YouTube. */
    fun loadMobileVideo(videoId: String) {
        web.loadUrl("$WATCH_PREFIX$videoId")
    }

    /** Начальный экран — мобильный YouTube. */
    fun loadYouTubeHome() {
        web.loadUrl(HOME)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (layoutParams as? ViewGroup.LayoutParams)?.height = ViewGroup.LayoutParams.MATCH_PARENT
    }

    companion object {
        private const val BLACK = 0xFF0F0F0F.toInt()
        const val WATCH_PREFIX = "https://m.youtube.com/watch?v="
        const val HOME = "https://m.youtube.com/"
    }
}

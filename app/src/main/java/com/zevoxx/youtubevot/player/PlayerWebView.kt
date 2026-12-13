package com.zevoxx.youtubevot.player

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/** WebView с местной страницей, в которую встраивается официальный плеер YouTube. */
class PlayerWebView(context: Context) : FrameLayout(context) {

    val web: WebView = WebView(context)

    init {
        setBackgroundColor(0xFF0F0F0F.toInt())
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        configure()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        val settings: WebSettings = web.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.loadsImagesAutomatically = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.userAgentString = settings.userAgentString.replace("; wv)", ")")
        web.setBackgroundColor(0xFF0F0F0F.toInt())
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false
        }
    }
}

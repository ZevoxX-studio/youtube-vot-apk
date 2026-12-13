package com.zevoxx.youtubevot.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import com.zevoxx.youtubevot.data.YandexSession

/** Вход в Яндекс ID: WebView на passport.yandex.ru, после входа забираем куки .yandex.ru. */
object YandexLoginDialog {

    private const val AUTH_URL = "https://passport.yandex.ru/auth"

    fun show(activity: Activity, onDone: (String) -> Unit) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)

        val web = WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/130.0.0.0 YaBrowser/24.12.0.0 Safari/537.36"
        }
        cookieManager.setAcceptThirdPartyCookies(web, true)

        val hint = TextView(activity).apply {
            text = "Войдите в Яндекс ID. Куки используются только для запросов перевода."
            setTextColor(Color.parseColor("#AAAAAA"))
            textSize = 12f
            setPadding(32, 28, 32, 8)
        }

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(hint)
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Вход в Яндекс ID")
            .setView(container)
            .setPositiveButton("Готово") { _, _ -> onDone(YandexSession.capture()) }
            .setNeutralButton("Выйти") { _, _ ->
                YandexSession.clear()
                cookieManager.removeAllCookies(null)
                cookieManager.flush()
                onDone("")
            }
            .setNegativeButton("Отмена", null)
            .create()

        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                cookieManager.flush()
            }
        }

        dialog.setOnDismissListener { web.destroy() }
        dialog.show()
        web.loadUrl(AUTH_URL)
    }
}

package com.zevoxx.youtubevot.data

import android.content.Context
import android.webkit.CookieManager

/**
 * Сессия Яндекс ID: куки .yandex.ru, полученные после входа в WebView.
 * Нужны, если сервер перевода требует авторизацию (402 у анонимных запросов).
 */
object YandexSession {

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs() = appContext!!.getSharedPreferences("yandex_session", Context.MODE_PRIVATE)

    /** Строка для заголовка Cookie. Пусто — гость. */
    var cookie: String
        get() = prefs().getString(KEY_COOKIE, "") ?: ""
        set(value) {
            prefs().edit().putString(KEY_COOKIE, value).apply()
        }

    val isLoggedIn: Boolean get() = cookie.contains("Session_id", ignoreCase = true)

    /** Куки .yandex.ru из CookieManager — после входа в диалоге Яндекс ID. */
    fun capture(): String {
        val manager = CookieManager.getInstance()
        val parts = LinkedHashSet<String>()
        for (url in CAPTURE_URLS) {
            manager.getCookie(url)?.split(";")?.forEach { raw ->
                val item = raw.trim()
                if (item.isNotEmpty()) parts.add(item)
            }
        }
        val joined = parts.joinToString("; ")
        cookie = joined
        return joined
    }

    fun clear() {
        cookie = ""
    }

    private const val KEY_COOKIE = "cookie"
    private val CAPTURE_URLS = listOf(
        "https://yandex.ru",
        "https://passport.yandex.ru",
        "https://api.browser.yandex.ru"
    )
}

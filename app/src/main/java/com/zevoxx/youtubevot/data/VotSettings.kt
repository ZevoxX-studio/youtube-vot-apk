package com.zevoxx.youtubevot.data

import android.content.Context

/** Мелкие настройки: баланс громкости и включён ли перевод. */
class VotSettings(context: Context) {
    private val prefs = context.getSharedPreferences("vot_settings", Context.MODE_PRIVATE)

    var translationEnabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    var balance: Float
        get() = prefs.getFloat("balance", 0.8f)
        set(value) = prefs.edit().putFloat("balance", value.coerceIn(0f, 1f)).apply()

    var duckOriginal: Boolean
        get() = prefs.getBoolean("duck", true)
        set(value) = prefs.edit().putBoolean("duck", value).apply()
}

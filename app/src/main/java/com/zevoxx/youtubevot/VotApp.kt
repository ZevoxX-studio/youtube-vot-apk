package com.zevoxx.youtubevot

import android.app.Application
import com.zevoxx.youtubevot.data.YandexSession

class VotApp : Application() {
    override fun onCreate() {
        super.onCreate()
        YandexSession.init(this)
    }
}

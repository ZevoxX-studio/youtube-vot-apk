package com.zevoxx.youtubevot.util

import android.util.Log

object Logx {
    private const val TAG = "YouTubeVOT"
    fun d(msg: String) = Log.d(TAG, msg)
    fun e(msg: String, t: Throwable? = null) = Log.e(TAG, msg, t)
}

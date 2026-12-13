package com.zevoxx.youtubevot.data

/** Состояние перевода для интерфейса. */
sealed class TranslationState {
    object Off : TranslationState()
    data class Preparing(val message: String) : TranslationState()
    data class Ready(val audioUrl: String) : TranslationState()
    data class Error(val message: String) : TranslationState()
}

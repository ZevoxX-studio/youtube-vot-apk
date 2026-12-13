package com.zevoxx.youtubevot

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.zevoxx.youtubevot.data.TranslationRepository
import com.zevoxx.youtubevot.data.TranslationState
import com.zevoxx.youtubevot.data.VotSettings
import com.zevoxx.youtubevot.data.YouTubeUrl
import com.zevoxx.youtubevot.player.AudioMixer
import com.zevoxx.youtubevot.player.PlayerBridge
import com.zevoxx.youtubevot.player.PlayerWebView
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var playerView: PlayerWebView
    private lateinit var bridge: PlayerBridge
    private lateinit var mixer: AudioMixer
    private lateinit var settings: VotSettings
    private lateinit var urlField: TextView
    private lateinit var statusText: TextView
    private lateinit var translateButton: TextView
    private lateinit var descriptionText: TextView
    private lateinit var bridgeName: String
    private val repository = TranslationRepository()
    private var translateJob: Job? = null
    private var currentVideoId: String? = null
    private var state: TranslationState = TranslationState.Off

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = VotSettings(this)
        bridgeName = "NativeBridge"
        buildUi()

        val shared = extractSharedUrl(intent)
        val start = shared ?: START_URL
        loadUrl(start)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val shared = extractSharedUrl(intent) ?: return
        loadUrl(shared)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F0F0F"))
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(24, 24, 24, 24)
            gravity = Gravity.CENTER_VERTICAL
        }
        urlField = TextView(this).apply {
            text = ""
            hint = "Ссылка на видео YouTube"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#888888"))
            setBackgroundColor(Color.parseColor("#1F1F1F"))
            setPadding(28, 22, 28, 22)
            textSize = 14f
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { showUrlInput() }
        }
        val openButton = TextView(this).apply {
            text = "Смотреть"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#C1121F"))
            setPadding(32, 22, 32, 22)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = 16 }
            setOnClickListener { showUrlInput() }
        }
        top.addView(urlField)
        top.addView(openButton)

        playerView = PlayerWebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 28)
            setBackgroundColor(Color.parseColor("#161616"))
        }

        translateButton = TextView(this).apply {
            text = "Перевод: вкл…"
            setTextColor(Color.WHITE)
            setPadding(28, 20, 28, 20)
            textSize = 15f
            setOnClickListener { toggleTranslation() }
        }
        statusText = TextView(this).apply {
            text = "Видео загружается…"
            setTextColor(Color.parseColor("#AAAAAA"))
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = 20 }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(translateButton)
        row.addView(statusText)

        descriptionText = TextView(this).apply {
            text = "RU 80% · ORIG 19%"
            setTextColor(Color.parseColor("#DDDDDD"))
            textSize = 12f
            setPadding(8, 16, 8, 0)
        }

        bottom.addView(row)
        bottom.addView(descriptionText)

        root.addView(top)
        root.addView(playerView)
        root.addView(bottom)
        setContentView(root)

        mixer = AudioMixer(this) {
            runOnUiThread { setState(TranslationState.Error("Русская дорожка закончилась")) }
        }
        bridge = PlayerBridge(
            playerView.webView,
            onTick = { positionMs, paused, rate -> handleTick(positionMs, paused, rate) },
            onEnded = { runOnUiThread { onTranslationFinished() } }
        )
        playerView.attachBridge(bridge, bridgeName)

        urlField.text = ""
        setState(if (settings.translationEnabled) TranslationState.Preparing("Перевод включён") else TranslationState.Off)
        applyAudioMix()
    }

    private fun showUrlInput() {
        val input = android.widget.EditText(this).apply {
            hint = "https://m.youtube.com/watch?v=…"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#888888"))
            setBackgroundColor(Color.parseColor("#1F1F1F"))
            setPadding(32, 24, 32, 24)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSingleLine()
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Ссылка на видео")
            .setView(input)
            .setPositiveButton("Смотреть") { _, _ ->
                val text = input.text?.toString().orEmpty()
                loadFromInput(text)
            }
            .setNegativeButton("Отмена", null)
            .create()
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                loadFromInput(input.text?.toString().orEmpty())
                dialog.dismiss()
                true
            } else {
                false
            }
        }
        dialog.show()
    }

    /** Ссылка из строки ввода или из «Поделиться»: распознаём ID и грузим мобильный YouTube. */
    private fun loadFromInput(text: String) {
        val id = YouTubeUrl.videoId(text)
        if (id == null) {
            toast("Не понял ссылку на видео")
            return
        }
        lastInputUrl = "https://m.youtube.com/watch?v=" + id
        currentVideoId = id
        translateJob?.cancel()
        mixer.stop()
        setState(TranslationState.Preparing("Перевод включён"))
        settings.translationEnabled = true
        urlField.text = id
        playerView.webView.loadUrl(lastInputUrl)
        playerView.webView.postDelayed({ bridge.inject() }, 1200)
        playerView.webView.postDelayed({ startTranslation() }, 2500)
    }

    private var lastInputUrl: String = START_URL

    private fun loadUrl(url: String) {
        currentVideoId = YouTubeUrl.videoId(url)
        lastInputUrl = url
        urlField.text = currentVideoId ?: url
        playerView.webView.loadUrl(url)
        playerView.webView.post { bridge.inject() }
        playerView.webView.postDelayed({ bridge.inject() }, 1200)
        if (currentVideoId != null) {
            playerView.webView.postDelayed({ startTranslation() }, 2500)
        }
    }

    private fun extractSharedUrl(intent: Intent?): String? {
        if (intent == null) return null
        val action = intent.action
        val type = intent.type
        if (action == Intent.ACTION_SEND && type != null && type.startsWith("text/")) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
            val id = YouTubeUrl.videoId(shared) ?: return null
            return "https://m.youtube.com/watch?v=" + id
        }
        if (action == Intent.ACTION_VIEW) {
            val data: Uri = intent.data ?: return null
            return "https://m.youtube.com/watch?v=" + (YouTubeUrl.videoId(data.toString()) ?: return null)
        }
        return null
    }

    private fun toggleTranslation() {
        val enabled = state is TranslationState.Off || state is TranslationState.Error
        settings.translationEnabled = enabled
        if (!enabled) {
            translateJob?.cancel()
            mixer.stop()
            setState(TranslationState.Off)
            applyAudioMix()
        } else {
            startTranslation()
        }
    }

    private fun startTranslation() {
        val id = currentVideoId
        if (id == null) {
            toast("Сначала включите видео")
            return
        }
        translateJob?.cancel()
        setState(TranslationState.Preparing("Перевод запускается…"))
        translateJob = lifecycleScope.launch {
            // Длительность берём из видео на странице (мс -> с): нужна для поля duration в Protobuf-запросе.
            val durationSec = (bridge.lastDurationMs / 1000L).coerceAtLeast(0L)
            val result = repository.prepare(id, durationSec) { msg ->
                runOnUiThread { setState(TranslationState.Preparing(msg)) }
            }
            runOnUiThread {
                result.fold(
                    onSuccess = { url ->
                        setState(TranslationState.Ready(url))
                        if (mixer.load(url)) {
                            mixer.setBalance(settings.balance)
                            mixer.play()
                            applyAudioMix()
                        } else {
                            setState(TranslationState.Error("Не удалось загрузить русскую дорожку"))
                        }
                    },
                    onFailure = { err ->
                        setState(TranslationState.Error(err.message ?: "Перевод недоступен"))
                    }
                )
            }
        }
    }

    private fun onTranslationFinished() {
        setState(TranslationState.Error("Русская дорожка закончилась"))
    }

    /** Отдаёт в YouTube приглушение/громкость оригинала под текущий баланс ползунка. */
    private fun applyAudioMix() {
        val playing = state is TranslationState.Ready
        if (playing && settings.duckOriginal) {
            bridge.muteOriginal(true)
        } else {
            bridge.setOriginalVolume(if (playing) (1f - settings.balance).coerceAtLeast(0.05f) else 1f)
        }
    }

    private fun handleTick(positionMs: Long, paused: Boolean, rate: Float) {
        // Синхронизация отключена намеренно: MediaPlayer сам держит свою позицию,
        // а расхождение с YouTube поправляется через AudioMixer.seek при готовности дорожки.
        if (paused && state is TranslationState.Ready) {
            mixer.pause()
        }
        val label = descriptionText.text.toString()
        if (label.isEmpty()) {
            val balance = (settings.balance * 100).toInt()
            descriptionText.text = "RU " + balance + "% · ORIG " + (100 - balance) + "%"
        }
    }

    private fun setState(next: TranslationState) {
        state = next
        when (next) {
            is TranslationState.Off -> {
                translateButton.text = "Перевод: выкл"
                translateButton.setBackgroundColor(Color.parseColor("#333333"))
                statusText.text = "Перевод выключен"
            }
            is TranslationState.Preparing -> {
                translateButton.text = "Перевод: вкл…"
                translateButton.setBackgroundColor(Color.parseColor("#C1121F"))
                statusText.text = next.message
            }
            is TranslationState.Ready -> {
                translateButton.text = "Перевод: вкл"
                translateButton.setBackgroundColor(Color.parseColor("#1A8C66"))
                statusText.text = "Русский перевод играет"
            }
            is TranslationState.Error -> {
                translateButton.text = "Перевод: ошибка"
                translateButton.setBackgroundColor(Color.parseColor("#8B0000"))
                statusText.text = next.message
            }
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        super.onPause()
        if (state is TranslationState.Ready) mixer.pause()
    }

    override fun onResume() {
        super.onResume()
        if (state is TranslationState.Ready && settings.translationEnabled) mixer.play()
    }

    override fun onDestroy() {
        translateJob?.cancel()
        mixer.release()
        super.onDestroy()
    }

    companion object {
        private const val START_URL = "https://m.youtube.com/"
    }
}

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
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.SeekBar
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
import com.zevoxx.youtubevot.player.TranslationSync
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var playerView: PlayerWebView
    private lateinit var bridge: PlayerBridge
    private lateinit var mixer: AudioMixer
    private lateinit var sync: TranslationSync
    private lateinit var settings: VotSettings
    private val repository = TranslationRepository()

    private lateinit var urlInput: EditText
    private lateinit var statusText: TextView
    private lateinit var translateButton: Button
    private lateinit var balanceSeek: SeekBar
    private lateinit var balanceLabel: TextView
    private lateinit var progress: ProgressBar

    private var currentVideoId: String? = null
    private var translateJob: Job? = null
    private var state: TranslationState = TranslationState.Off

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = VotSettings(this)
        mixer = AudioMixer(this) { runOnUiThread { onTranslationFinished() } }
        sync = TranslationSync(mixer)
        buildUi()
        mixer.setBalance(settings.balance)
        mixer.setDucking(settings.duckOriginal)
        if (settings.translationEnabled) setTranslateButton(true, pending = true)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Ловит ссылку из меню «Поделиться» официального YouTube. */
    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                urlInput.setText(shared.trim())
                loadFromInput(shared)
                return
            }
        }
        if (intent.action == Intent.ACTION_VIEW) {
            val data: Uri? = intent.data
            if (data != null) {
                urlInput.setText(data.toString())
                loadFromInput(data.toString())
            }
        }
    }

    // ---------- Интерфейс ----------

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 16, 8, 8)
            gravity = Gravity.CENTER_VERTICAL
        }
        urlInput = EditText(this).apply {
            hint = "Ссылка на YouTube"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setTextColor(TEXT)
            setHintTextColor(DIM)
            textSize = 14f
            background = rounded(0xFF242424.toInt(), 20)
            setPadding(28, 18, 28, 18)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    loadFromInput(text.toString())
                    true
                } else false
            }
        }
        val goButton = Button(this).apply {
            text = "Смотреть"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = rounded(ACCENT, 20)
            setPadding(28, 18, 28, 18)
            setOnClickListener { loadFromInput(urlInput.text.toString()) }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also { it.marginStart = 8 }
        }
        top.addView(urlInput)
        top.addView(goButton)

        playerView = PlayerWebView(this)
        bridge = PlayerBridge(
            webView = playerView.web,
            onTick = { positionMs, paused, rate -> runOnUiThread { onPlayerTick(positionMs, paused, rate) } },
            onEnded = { runOnUiThread { sync.onVideoEnded() } }
        )
        playerView.web.addJavascriptInterface(bridge, "NativeBridge")
        playerView.onPageReady = {
            playerView.web.postDelayed({
                bridge.inject()
                applyAudioMix()
            }, 800)
        }

        val playerHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.BLACK)
        }
        playerHolder.addView(
            playerView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        progress = ProgressBar(this).apply {
            visibility = View.GONE
            indeterminateTintList = ColorStateList.valueOf(ACCENT)
        }
        playerHolder.addView(progress, FrameLayout.LayoutParams(64, 64, Gravity.CENTER))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PANEL)
            setPadding(16, 14, 16, 20)
        }

        val stateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        translateButton = Button(this).apply {
            text = "Перевод: выкл"
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.WHITE)
            background = rounded(0xFF303030.toInt(), 22)
            setPadding(30, 18, 30, 18)
            setOnClickListener { toggleTranslation() }
        }
        statusText = TextView(this).apply {
            text = "Вставьте ссылку или поделитесь видео из YouTube"
            setTextColor(DIM)
            textSize = 12f
            setPadding(16, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 2
        }
        stateRow.addView(translateButton)
        stateRow.addView(statusText)

        val balanceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 14, 0, 0)
        }
        balanceLabel = TextView(this).apply {
            text = balanceText(settings.balance)
            setTextColor(TEXT)
            textSize = 12f
            width = 200
        }
        balanceSeek = SeekBar(this).apply {
            max = 100
            progress = (settings.balance * 100).toInt()
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    val v = value / 100f
                    mixer.setBalance(v)
                    balanceLabel.text = balanceText(v)
                    if (fromUser) settings.balance = v
                    applyAudioMix()
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        balanceRow.addView(balanceLabel)
        balanceRow.addView(balanceSeek)

        val menuButton = Button(this).apply {
            text = "•••"
            setTextColor(TEXT)
            background = rounded(0xFF303030.toInt(), 18)
            setOnClickListener { showMenu(this) }
        }

        bottom.addView(stateRow)
        bottom.addView(balanceRow)
        bottom.addView(menuButton)

        root.addView(top)
        root.addView(playerHolder)
        root.addView(bottom)
        setContentView(root)
        playerView.loadYouTubeHome()
    }

    private fun showMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, if (settings.duckOriginal) "Приглушать оригинал: вкл" else "Приглушать оригинал: выкл")
        popup.menu.add(0, 2, 1, "Открыть на YouTube")
        popup.menu.add(0, 3, 2, "О приложении")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    settings.duckOriginal = !settings.duckOriginal
                    mixer.setDucking(settings.duckOriginal)
                    applyAudioMix()
                    toast(if (settings.duckOriginal) "Оригинал будет приглушаться" else "Громкость оригинала без изменений")
                }
                2 -> openOnYouTube()
                3 -> toast("YouTube VOT 1.1 — перевод видео Яндекса поверх YouTube")
            }
            true
        }
        popup.show()
    }

    private fun openOnYouTube() {
        val id = currentVideoId
        if (id == null) {
            toast("Сначала включите видео")
            return
        }
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(YouTubeUrl.watchUrl(id)))) }
    }

    private fun balanceText(value: Float): String {
        val original = ((1f - value) * 100).toInt()
        val russian = (value * 100).toInt()
        return "RU $russian% · ORIG $original%"
    }

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable {
        val radius = radiusDp * resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------- Загрузка видео ----------

    private fun loadFromInput(raw: String) {
        val id = YouTubeUrl.extractVideoId(raw)
        if (id == null) {
            toast("Не получилось распознать ссылку YouTube")
            return
        }
        currentVideoId = id
        translateJob?.cancel()
        mixer.pause()
        // Перевод по умолчанию включён: кнопка сразу «Перевод: вкл»
        settings.translationEnabled = true
        setState(TranslationState.Off)
        setTranslateButton(true, pending = true)
        progress.visibility = View.GONE
        playerView.loadMobileVideo(id)
        statusText.text = "Видео загружается…"
        playerView.web.postDelayed({ bridge.inject() }, 1200)
        startTranslation()
    }

    // ---------- Перевод ----------

    private fun toggleTranslation() {
        if (state is TranslationState.Off || state is TranslationState.Error) {
            settings.translationEnabled = true
            startTranslation()
        } else {
            settings.translationEnabled = false
            translateJob?.cancel()
            mixer.pause()
            setState(TranslationState.Off)
            applyAudioMix()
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
            val result = repository.prepare(id) { msg -> runOnUiThread { setState(TranslationState.Preparing(msg)) } }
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
            bridge.setOriginalVolume((1f - settings.balance).coerceIn(0.05f, 1f))
        }
    }

    private fun setState(newState: TranslationState) {
        state = newState
        when (newState) {
            is TranslationState.Off -> {
                statusText.text = "Перевод выключен"
                progress.visibility = View.GONE
                setTranslateButton(false, pending = false)
            }
            is TranslationState.Preparing -> {
                statusText.text = newState.message
                progress.visibility = View.VISIBLE
                setTranslateButton(true, pending = true)
            }
            is TranslationState.Ready -> {
                statusText.text = "Русский перевод играет"
                progress.visibility = View.GONE
                setTranslateButton(true, pending = false)
            }
            is TranslationState.Error -> {
                statusText.text = newState.message
                progress.visibility = View.GONE
                setTranslateButton(false, pending = false)
            }
        }
    }

    private fun setTranslateButton(on: Boolean, pending: Boolean) {
        translateButton.text = when {
            !on -> "Перевод: выкл"
            pending -> "Перевод: вкл…"
            else -> "Перевод: вкл"
        }
        translateButton.background = rounded(if (on) ACCENT else 0xFF303030.toInt(), 22)
    }

    // ---------- Синхронизация ----------

    private fun onPlayerTick(positionMs: Long, paused: Boolean, rate: Float) {
        if (state is TranslationState.Ready) {
            sync.onVideoTick(positionMs, paused, rate)
        }
    }

    override fun onPause() {
        super.onPause()
        mixer.pause()
    }

    override fun onResume() {
        super.onResume()
        if (state is TranslationState.Ready) mixer.play()
    }

    override fun onDestroy() {
        if (isFinishing) {
            translateJob?.cancel()
            mixer.release()
        }
        super.onDestroy()
    }

    companion object {
        private const val BG = 0xFF0F0F0F.toInt()
        private const val PANEL = 0xFF1B1B1B.toInt()
        private const val TEXT = 0xFFF1F1F1.toInt()
        private const val DIM = 0xFF9A9A9A.toInt()
        private const val ACCENT = 0xFFE5484D.toInt()
    }
}

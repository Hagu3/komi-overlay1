package com.komi.overlay

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

class OverlayService : Service() {
    private var windowManager: WindowManager? = null
    internal var rootView: View? = null
    private var thoughtView: View? = null
    internal var thoughtTextView: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private enum class VoiceMode { SLEEPING, AWAKE }
    private var voiceMode = VoiceMode.SLEEPING
    private var disconnectRetries = 0
    private var wakeRecognizer: SpeechRecognizer? = null
    private var voiceDestroyed = false
    private var overlayTts: TextToSpeech? = null
    private var overlayTtsReady = false
    private val voiceHandler = Handler(Looper.getMainLooper())
    private val sleepRunnable = Runnable {
        if (!voiceDestroyed && voiceMode == VoiceMode.AWAKE) {
            voiceMode = VoiceMode.SLEEPING
            OverlayServiceBridge.updateMood("sleepy", force = true)
            OverlayServiceBridge.updateThoughtText("*yawns and sleeps* Tap Komi to talk.")
            runCatching { wakeRecognizer?.destroy() }
            wakeRecognizer = null
        }
    }

    private fun resetSleepTimer() {
        voiceHandler.removeCallbacks(sleepRunnable)
        voiceHandler.postDelayed(sleepRunnable, 12000L)
    }

    internal fun wakeOnTap() {
        if (voiceDestroyed) return
        runCatching { stopSpeech() }
        OverlayServiceBridge.updateMood("surprised", force = true)
        OverlayServiceBridge.updateThoughtText("*perks up* Listening in chat...")
        startWakeRecognizer()
    }

    internal fun speakText(text: String) {
        if (!overlayTtsReady || text.isBlank()) return
        runCatching {
            overlayTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "komi_overlay_tts")
        }
    }

    internal fun stopSpeech() {
        runCatching { overlayTts?.stop() }
    }

    internal fun pauseVoiceForApp() {
        stopSpeech()
        voiceHandler.removeCallbacksAndMessages(null)
        runCatching { wakeRecognizer?.cancel() }
        runCatching { wakeRecognizer?.destroy() }
        wakeRecognizer = null
    }

    internal fun resumeVoiceAfterApp() {
        // Keep mic off when returning from app unless tapped
    }

    private fun scheduleWakeListen(delayMs: Long = 400L) {
        voiceHandler.removeCallbacks(sleepRunnable)
        voiceHandler.removeCallbacksAndMessages(null)
        if (voiceMode == VoiceMode.AWAKE) resetSleepTimer()
        voiceHandler.postDelayed({ startWakeRecognizer() }, delayMs)
    }

    private fun startWakeRecognizer() {
        if (voiceDestroyed) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            OverlayServiceBridge.updateThoughtText("*holds up notebook* Mic permission needed for 'Komi'.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        runCatching { wakeRecognizer?.destroy() }
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        wakeRecognizer = sr

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {
                if (voiceMode == VoiceMode.AWAKE) resetSleepTimer()
            }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            private fun handleTranscript(raw: String, isFinal: Boolean) {
                val text = raw.trim()
                if (text.isEmpty()) return
                val lower = text.lowercase()
                if (voiceMode == VoiceMode.SLEEPING) {
                    if (Regex("\\bkomi\\b").containsMatchIn(lower)) {
                        voiceMode = VoiceMode.AWAKE
                        OverlayServiceBridge.updateMood("surprised", force = true)
                        OverlayServiceBridge.updateThoughtText("*perks up* Yes? Listening...")
                        resetSleepTimer()
                    }
                } else {
                    resetSleepTimer()
                    OverlayServiceBridge.updateMood("thinking", force = false)
                    OverlayServiceBridge.updateThoughtText(if (isFinal) text else "Listening: $text")
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                handleTranscript(t, false)
            }

            override fun onResults(results: Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                handleTranscript(t, true)
                if (t.isNotBlank()) {
                    val clean = t.replace(Regex("^\\s*komi[,:\\s-]*", RegexOption.IGNORE_CASE), "").trim().ifEmpty { t.trim() }
                    voiceHandler.post { OverlayServiceBridge.onVoiceTranscript?.invoke(clean, true) }
                }
                voiceMode = VoiceMode.SLEEPING
                voiceHandler.removeCallbacks(sleepRunnable)
                runCatching { wakeRecognizer?.destroy() }
                wakeRecognizer = null
            }

            override fun onError(error: Int) {
                if (voiceDestroyed) return
                val transient = error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                if (error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED && voiceMode == VoiceMode.AWAKE) {
                    disconnectRetries++
                    if (disconnectRetries <= 4) {
                        val delay = (disconnectRetries * 800L).coerceAtMost(3200L)
                        runCatching { wakeRecognizer?.destroy() }
                        wakeRecognizer = null
                        OverlayServiceBridge.updateMood("thinking", force = false)
                        OverlayServiceBridge.updateThoughtText("*holds up notebook* Listening...")
                        scheduleWakeListen(delay)
                        return
                    }
                }
                if (transient && voiceMode == VoiceMode.AWAKE) {
                    val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1200L else 450L
                    runCatching { wakeRecognizer?.destroy() }
                    wakeRecognizer = null
                    OverlayServiceBridge.updateThoughtText("*tilts head* Still listening...")
                    scheduleWakeListen(delay)
                    return
                }
                voiceMode = VoiceMode.SLEEPING
                voiceHandler.removeCallbacks(sleepRunnable)
                OverlayServiceBridge.updateMood("sleepy", force = true)
                OverlayServiceBridge.updateThoughtText("*yawns and sleeps* Tap Komi to talk.")
                runCatching { wakeRecognizer?.destroy() }
                wakeRecognizer = null
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
        }
        runCatching { sr.startListening(intent) }.onFailure { scheduleWakeListen(1500L) }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val statusBarPx = statusBarHeightPx()
        val topSafe = statusBarPx + dp(20)
        val bottomSafe = dp(110)
        val metrics = resources.displayMetrics

        val lp = WindowManager.LayoutParams(
            dp(90),
            dp(120),
            flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = topSafe + dp(52)
        }

        val avatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(88))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val thought = TextView(this).apply {
            text = "*holds up notebook*"
            textSize = 11.5f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            maxWidth = dp(220)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#D910182B"))
                setStroke(dp(1), Color.parseColor("#233863"))
            }
        }

        val thoughtLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = lp.x + dp(92)
            y = lp.y + dp(6)
        }

        var dx = 0f
        var dy = 0f
        var sx = 0
        var sy = 0
        var moved = false
        val touchSlop = dp(10)
        avatar.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(e.rawX - dx) > touchSlop || kotlin.math.abs(e.rawY - dy) > touchSlop) {
                        moved = true
                    }
                    val maxX = (metrics.widthPixels - avatar.width).coerceAtLeast(0)
                    val maxY = (metrics.heightPixels - avatar.height - bottomSafe).coerceAtLeast(topSafe)
                    lp.x = (sx + (e.rawX - dx)).toInt().coerceIn(0, maxX)
                    lp.y = (sy + (e.rawY - dy)).toInt().coerceIn(topSafe, maxY)
                    thoughtLp.x = lp.x + dp(92)
                    thoughtLp.y = lp.y + dp(6)
                    runCatching { windowManager?.updateViewLayout(avatar, lp) }
                    runCatching { windowManager?.updateViewLayout(thought, thoughtLp) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        wakeOnTap()
                    }
                    true
                }
                else -> false
            }
        }

        removeExistingOverlays()
        rootView = avatar
        thoughtView = thought
        thoughtTextView = thought

        runCatching { windowManager?.addView(avatar, lp) }
        runCatching { windowManager?.addView(thought, thoughtLp) }

        OverlayServiceBridge.attach(this, avatar)
        overlayTts = TextToSpeech(this) { status ->
            overlayTtsReady = (status == TextToSpeech.SUCCESS)
            if (overlayTtsReady) {
                runCatching { overlayTts?.language = Locale.US }
            }
        }
        voiceDestroyed = false
        voiceMode = VoiceMode.SLEEPING
        // Mic stays OFF until user taps the floating avatar
        OverlayServiceBridge.updateMood(OverlayServiceBridge.lastMood, force = true)
        if (OverlayServiceBridge.lastThought.isNotEmpty()) {
            OverlayServiceBridge.updateThoughtText(OverlayServiceBridge.lastThought)
        }
    }

    private fun removeExistingOverlays() {
        val wm = runCatching { getSystemService(WINDOW_SERVICE) as? WindowManager }.getOrNull() ?: windowManager
        rootView?.let { v -> runCatching { wm?.removeViewImmediate(v) }.onFailure { runCatching { wm?.removeView(v) } } }
        thoughtView?.let { v -> runCatching { wm?.removeViewImmediate(v) }.onFailure { runCatching { wm?.removeView(v) } } }
        rootView = null
        thoughtView = null
        thoughtTextView = null
        OverlayServiceBridge.avatarView = null
    }

    override fun onDestroy() {
        voiceDestroyed = true
        voiceHandler.removeCallbacksAndMessages(null)
        runCatching { wakeRecognizer?.destroy() }
        wakeRecognizer = null
        runCatching { overlayTts?.stop(); overlayTts?.shutdown() }
        overlayTts = null
        OverlayServiceBridge.attach(null, null)
        rootView?.let { runCatching { windowManager?.removeView(it) } }
        thoughtView?.let { runCatching { windowManager?.removeView(it) } }
        rootView = null
        thoughtView = null
        thoughtTextView = null
        windowManager = null
        super.onDestroy()
    }

    private fun statusBarHeightPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(32)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

object OverlayServiceBridge {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bitmapCache = HashMap<String, Bitmap>()

    internal var lastMood: String = "idle"
    internal var lastThought: String = ""
    internal var avatarView: ImageView? = null
    internal var onVoiceTranscript: ((String, Boolean) -> Unit)? = null
    private var instance: OverlayService? = null

    fun attach(service: OverlayService?, avatar: ImageView?) {
        instance = service
        avatarView = avatar
    }

    private fun collectImageViews(v: View?, out: MutableList<ImageView>) {
        if (v == null) return
        if (v is ImageView) out.add(v)
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) collectImageViews(v.getChildAt(i), out)
        }
    }

    private fun normalizeMood(raw: String): String {
        val cleaned = raw.trim().lowercase()
            .removeSuffix(".png")
            .removePrefix("komi_")
            .removePrefix("avatar_")
        return when (cleaned) {
            "angry", "excited", "happy", "idle", "nervous", "pout",
            "sad", "shy", "sleepy", "surprised", "thinking" -> cleaned
            "worried", "anxious", "scared" -> "nervous"
            "blush", "embarrassed" -> "shy"
            "confused", "ponder" -> "thinking"
            else -> "idle"
        }
    }

    private fun loadAssetBitmap(svc: OverlayService, mood: String): Pair<String, Bitmap>? {
        val candidates = listOf("$mood.png", "komi_$mood.png", "avatar_$mood.png", "idle.png", "happy.png")
        for (name in candidates) {
            bitmapCache[name]?.let { return name to it }
            val bmp = runCatching {
                svc.assets.open(name).use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            if (bmp != null) {
                bitmapCache[name] = bmp
                return name to bmp
            }
        }
        return null
    }

    fun updateMood(mood: String, force: Boolean = false) {
        val key = normalizeMood(mood)
        val moodChanged = key != lastMood
        lastMood = key
        val svc = instance ?: return

        mainHandler.post {
            val targets = mutableListOf<ImageView>()
            avatarView?.let { targets.add(it) }
            collectImageViews(svc.rootView, targets)
            val uniqueTargets = targets.distinct()
            if (uniqueTargets.isEmpty()) {
                Log.w("KomiBridge", "updateMood($key): no ImageView targets")
                return@post
            }
            val loaded = loadAssetBitmap(svc, key)
            if (loaded == null) {
                Log.w("KomiBridge", "updateMood: no asset for mood=$key")
                return@post
            }
            val (assetName, bmp) = loaded
            val tagKey = "$key:$assetName"
            uniqueTargets.forEach { iv ->
                if (force || moodChanged || iv.tag != tagKey || iv.drawable == null) {
                    iv.tag = tagKey
                    iv.setImageBitmap(bmp)
                    iv.requestLayout()
                    iv.invalidate()
                }
            }
            Log.d("KomiBridge", "updateMood -> $key ($assetName) on ${uniqueTargets.size} view(s)")
        }
    }

    fun speakOverlay(text: String) { instance?.speakText(text) }
    fun stopOverlaySpeech() { instance?.stopSpeech() }
    fun pauseVoice() { instance?.pauseVoiceForApp() }
    fun resumeVoice() { instance?.resumeVoiceAfterApp() }

    fun updateThoughtText(text: String) {
        val cleaned = text.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) return
        lastThought = cleaned
        val svc = instance ?: return
        mainHandler.post {
            val tv = svc.thoughtTextView ?: return@post
            if (tv.text?.toString() != cleaned) {
                tv.text = cleaned
                tv.requestLayout()
                tv.invalidate()
            }
        }
    }
}

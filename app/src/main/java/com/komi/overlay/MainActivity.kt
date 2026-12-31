package com.komi.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private var webView: WebView? = null
    private var pendingFloat = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningVoice = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingAutoVoiceRunnable: Runnable? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)

        val container = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.parseColor("#0b0f17"))
        }

        val wv = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            overScrollMode = WebView.OVER_SCROLL_NEVER
            setOnScrollChangeListener { v, _, scrollY, _, _ ->
                if (scrollY != 0) v.scrollTo(0, 0)
            }
            setBackgroundColor(android.graphics.Color.parseColor("#0b0f17"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            addJavascriptInterface(KomiBridge(), "KomiOverlay")

            val loader = WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this@MainActivity))
                .build()

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? = loader.shouldInterceptRequest(request.url)

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    val moodJson = JSONObject.quote(OverlayServiceBridge.lastMood)
                    val thoughtJson = JSONObject.quote(OverlayServiceBridge.lastThought)
                    view.evaluateJavascript(
                        "if(typeof window.komiSyncFromNative==='function')window.komiSyncFromNative($moodJson,$thoughtJson);",
                        null
                    )
                }
            }
            loadUrl("https://appassets.androidplatform.net/assets/index.html")
        }

        container.addView(wv)
        setContentView(container)
        webView = wv

        tts = TextToSpeech(this) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                runCatching { tts?.language = Locale.US }
            }
        }

        OverlayServiceBridge.onVoiceTranscript = { text, isFinal ->
            runOnUiThread {
                val q = JSONObject.quote(text)
                val fin = if (isFinal) "true" else "false"
                webView?.evaluateJavascript(
                    "if(typeof window.komiOnVoiceResult==='function'){window.komiOnVoiceResult($q,$fin);}else if(typeof sendToKomi==='function'&&$fin){sendToKomi($q);}",
                    null
                )
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            wv.scrollTo(0, 0)
            wv.post { wv.scrollTo(0, 0) }
            insets
        }

        handleAutoVoiceIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoVoiceIntent(intent)
    }

    private fun handleAutoVoiceIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("komi_auto_voice", false) == true) {
            intent.removeExtra("komi_auto_voice")
            pendingAutoVoiceRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable {
                if (!isFinishing && !isDestroyed) {
                    KomiBridge().startVoiceInput()
                }
            }
            pendingAutoVoiceRunnable = r
            mainHandler.postDelayed(r, 500L)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_OVERLAY) {
            val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
            if (granted && pendingFloat) startOverlay() else syncJs(false)
            pendingFloat = false
        }
    }

    private fun setFloatEnabled(enabled: Boolean) {
        runOnUiThread {
            if (!enabled) {
                runCatching { stopService(Intent(this, OverlayService::class.java)) }
                syncJs(false)
                return@runOnUiThread
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                pendingFloat = true
                syncJs(false)
                runCatching {
                    @Suppress("DEPRECATION")
                    startActivityForResult(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                        REQ_OVERLAY
                    )
                }.onFailure {
                    pendingFloat = false
                    Toast.makeText(this, "Allow Display over other apps in Settings", Toast.LENGTH_LONG).show()
                }
                return@runOnUiThread
            }
            startOverlay()
        }
    }

    private fun startOverlay() {
        runCatching {
            startService(Intent(this, OverlayService::class.java))
            syncJs(true)
        }.onFailure {
            syncJs(false)
            Toast.makeText(this, "Float failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun syncJs(enabled: Boolean) {
        val state = if (enabled) "ON" else "OFF"
        webView?.evaluateJavascript(
            "localStorage.setItem('komi_float_on','$state');if(typeof renderFloat==='function')renderFloat();",
            null
        )
    }

    inner class KomiBridge {
        private val googleWebClientId = "105190124279-n6ptgbfadill1rn9j00pu1m90b92ga3e.apps.googleusercontent.com"

        @JavascriptInterface
        fun startGoogleSignIn() {
            runOnUiThread {
                val activity = this@MainActivity
                val credentialManager = CredentialManager.create(activity)
                val googleOption = GetSignInWithGoogleOption.Builder(googleWebClientId).build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleOption)
                    .build()

                lifecycleScope.launch {
                    try {
                        val result = credentialManager.getCredential(
                            request = request,
                            context = activity
                        )
                        val credential = result.credential
                        if (credential is CustomCredential &&
                            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                        ) {
                            val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                            val email = JSONObject.quote(googleCred.id)
                            val idToken = JSONObject.quote(googleCred.idToken)
                            webView?.evaluateJavascript(
                                "window.komiOnGoogleSignInResult(true, $email, $idToken, '');",
                                null
                            )
                        } else {
                            webView?.evaluateJavascript(
                                "window.komiOnGoogleSignInResult(false, '', '', 'Unexpected credential type');",
                                null
                            )
                        }
                    } catch (e: Exception) {
                        val msg = JSONObject.quote(e.localizedMessage ?: "Sign-in cancelled")
                        webView?.evaluateJavascript(
                            "window.komiOnGoogleSignInResult(false, '', '', $msg);",
                            null
                        )
                    }
                }
            }
        }

        @JavascriptInterface
        fun updateMood(mood: String) {
            OverlayServiceBridge.updateMood(mood)
        }

        @JavascriptInterface
        fun updateThought(text: String) {
            OverlayServiceBridge.updateThoughtText(text)
        }

        @JavascriptInterface
        fun setFloat(enabled: Boolean): String {
            setFloatEnabled(enabled)
            return if (enabled) "ON" else "OFF"
        }

        @JavascriptInterface
        fun setTorch(enabled: Boolean): String {
            var result = ""
            val latch = CountDownLatch(1)
            runOnUiThread {
                result = setTorchEnabled(enabled)
                Toast.makeText(this@MainActivity, result, Toast.LENGTH_SHORT).show()
                latch.countDown()
            }
            latch.await(2, TimeUnit.SECONDS)
            return result
        }

        @JavascriptInterface
        fun setBrightness(level: Float): String {
            val result = setScreenBrightness(level)
            runOnUiThread {
                Toast.makeText(this@MainActivity, result, Toast.LENGTH_SHORT).show()
            }
            return result
        }

        @JavascriptInterface
        fun startVoiceInput() {
            runOnUiThread {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                        this@MainActivity,
                        arrayOf(Manifest.permission.RECORD_AUDIO),
                        REQ_AUDIO
                    )
                    webView?.evaluateJavascript(
                        "if(typeof window.komiOnVoiceError==='function')window.komiOnVoiceError('Grant microphone permission and tap mic again.');",
                        null
                    )
                    return@runOnUiThread
                }
                beginSpeechRecognition()
            }
        }

        @JavascriptInterface
        fun stopVoiceInput() {
            runOnUiThread {
                isListeningVoice = false
                runCatching { speechRecognizer?.stopListening() }
            }
        }

        @JavascriptInterface
        fun speak(text: String, isOverlay: Boolean) {
            runOnUiThread {
                val cleaned = text
                    .replace(Regex("\\[[^\\]]*\\]"), " ")
                    .replace(Regex("\\*[^*]*\\*"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (cleaned.isEmpty()) return@runOnUiThread
                if (isOverlay) {
                    OverlayServiceBridge.speakOverlay(cleaned)
                } else {
                    if (!ttsReady) return@runOnUiThread
                    runCatching {
                        tts?.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, "komi_app_tts")
                    }
                }
            }
        }

        @JavascriptInterface
        fun stopSpeaking() {
            runOnUiThread {
                runCatching { tts?.stop() }
                OverlayServiceBridge.stopOverlaySpeech()
            }
        }

        @JavascriptInterface
        fun getBattery(): String {
            val result = readBatteryStatus()
            runOnUiThread {
                Toast.makeText(this@MainActivity, result, Toast.LENGTH_SHORT).show()
            }
            return result
        }
    }

    private fun setTorchEnabled(enabled: Boolean): String {
        return runCatching {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val camId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                hasFlash && facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull()
            if (camId == null) return "Flashlight unavailable"
            cm.setTorchMode(camId, enabled)
            if (enabled) "Flashlight ON" else "Flashlight OFF"
        }.getOrElse { "Flashlight error: ${it.message}" }
    }

    private fun setScreenBrightness(level: Float): String {
        val clamped = level.coerceIn(0.05f, 1.0f)
        runOnUiThread {
            val lp = window.attributes
            lp.screenBrightness = clamped
            window.attributes = lp
        }
        return "Brightness ${(clamped * 100).toInt()}%"
    }

    private fun readBatteryStatus(): String {
        return runCatching {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val charging = bm.isCharging
            if (pct >= 0) {
                "Battery ${pct}% (${if (charging) "charging" else "not charging"})"
            } else {
                "Battery status unavailable"
            }
        }.getOrElse { "Battery error: ${it.message}" }
    }

    private fun beginSpeechRecognition() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            webView?.evaluateJavascript(
                "if(typeof window.komiOnVoiceError==='function')window.komiOnVoiceError('Speech recognizer unavailable on this device.');",
                null
            )
            return
        }
        runCatching { speechRecognizer?.destroy() }
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer = sr
        isListeningVoice = true

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { isListeningVoice = false }
            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    val q = JSONObject.quote(text)
                    webView?.evaluateJavascript(
                        "if(typeof window.komiOnVoiceResult==='function')window.komiOnVoiceResult($q, false);",
                        null
                    )
                }
            }
            override fun onResults(results: Bundle?) {
                isListeningVoice = false
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                val q = JSONObject.quote(text)
                webView?.evaluateJavascript(
                    "if(typeof window.komiOnVoiceResult==='function')window.komiOnVoiceResult($q, true);",
                    null
                )
            }
            override fun onError(error: Int) {
                isListeningVoice = false
                val friendly = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that—try speaking closer to the mic."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard. Tap mic and try again."
                    SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "Speech service reconnecting—tap mic again."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic is busy—wait a second and retry."
                    else -> "Voice error code: $error"
                }
                val q = JSONObject.quote(friendly)
                webView?.evaluateJavascript(
                    "if(typeof window.komiOnVoiceError==='function')window.komiOnVoiceError($q);",
                    null
                )
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { sr.startListening(intent) }
    }

    override fun onResume() {
        super.onResume()
        OverlayServiceBridge.pauseVoice()
    }

    override fun onPause() {
        isListeningVoice = false
        pendingAutoVoiceRunnable?.let { mainHandler.removeCallbacks(it) }
        runCatching { speechRecognizer?.cancel() }
        super.onPause()
        OverlayServiceBridge.resumeVoice()
    }

    override fun onDestroy() {
        isListeningVoice = false
        pendingAutoVoiceRunnable?.let { mainHandler.removeCallbacks(it) }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        super.onDestroy()
    }

    companion object {
        private const val REQ_OVERLAY = 4091
        private const val REQ_AUDIO = 4092
    }
}

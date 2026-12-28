package com.komi.overlay

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader

class MainActivity : AppCompatActivity() {
    private var webView: WebView? = null
    private var pendingFloat = false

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
        }

        val wv = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isScrollContainer = false
            overScrollMode = WebView.OVER_SCROLL_NEVER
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
            }
            loadUrl("https://appassets.androidplatform.net/assets/index.html")
        }

        container.addView(wv)
        setContentView(container)
        webView = wv

        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val density = resources.displayMetrics.density
            val navDp = bars.bottom / density
            val imeLiftDp = (ime.bottom - bars.bottom).coerceAtLeast(0) / density

            // Keep top & side system-bar padding fixed so Komi never shifts up
            v.setPadding(bars.left, bars.top, bars.right, 0)

            wv.evaluateJavascript(
                "window.scrollTo(0, 0); document.documentElement.scrollTop = 0; document.body.scrollTop = 0; " +
                    "if (typeof window.__setKomiImeLift === 'function') window.__setKomiImeLift($imeLiftDp, $navDp);",
                null
            )
            insets
        }
    }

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
        @JavascriptInterface
        fun setFloat(enabled: Boolean): String {
            setFloatEnabled(enabled)
            return if (enabled) "ON" else "OFF"
        }
    }

    companion object {
        private const val REQ_OVERLAY = 4091
    }
}

package com.komi.overlay

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebViewAssetLoader

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private var pendingFloat = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            webView = WebView(this).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                addJavascriptInterface(KomiBridge(), "KomiOverlay")
                val loader = WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this@MainActivity))
                    .build()
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                        loader.shouldInterceptRequest(r.url)
                }
                loadUrl("https://appassets.androidplatform.net/assets/index.html")
            }
            setContentView(webView)
        } catch (e: Exception) {
            Toast.makeText(this, "Init error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 4091) {
            val ok = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
            if (ok && pendingFloat) startOverlay() else syncJs(false)
            pendingFloat = false
        }
    }

    private fun setFloatEnabled(enabled: Boolean) {
        runOnUiThread {
            if (!enabled) {
                runCatching { stopService(Intent(this, OverlayService::class.java)) }
                syncJs(false); return@runOnUiThread
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                pendingFloat = true; syncJs(false)
                runCatching {
                    startActivityForResult(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                        4091
                    )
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
            Toast.makeText(this, "Overlay failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun syncJs(enabled: Boolean) {
        val s = if (enabled) "ON" else "OFF"
        webView.evaluateJavascript("localStorage.setItem('komi_float_on','$s');if(typeof renderFloat==='function')renderFloat();", null)
    }

    inner class KomiBridge {
        @JavascriptInterface
        fun setFloat(enabled: Boolean): String {
            setFloatEnabled(enabled)
            return if (enabled) "ON" else "OFF"
        }
    }
}

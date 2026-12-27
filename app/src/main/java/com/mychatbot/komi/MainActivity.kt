package com.mychatbot.komi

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
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebViewAssetLoader

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private var pendingFloatEnable = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            addJavascriptInterface(KomiBridge(), "KomiOverlay")

            val assetLoader = WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this@MainActivity))
                .build()

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)
            }
            loadUrl("https://appassets.androidplatform.net/assets/index.html")
        }

        setContentView(webView)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_OVERLAY_PERMISSION) {
            val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
            if (granted && pendingFloatEnable) {
                startOverlayService()
            } else {
                syncFloatStateToJs(false)
            }
            pendingFloatEnable = false
        }
    }

    private fun setFloatingEnabled(enabled: Boolean) {
        runOnUiThread {
            if (!enabled) {
                stopService(Intent(this, OverlayService::class.java))
                syncFloatStateToJs(false)
                return@runOnUiThread
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                pendingFloatEnable = true
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivityForResult(intent, REQ_OVERLAY_PERMISSION)
                return@runOnUiThread
            }

            startOverlayService()
        }
    }

    private fun startOverlayService() {
        startService(Intent(this, OverlayService::class.java))
        syncFloatStateToJs(true)
    }

    private fun syncFloatStateToJs(enabled: Boolean) {
        val state = if (enabled) "ON" else "OFF"
        webView.evaluateJavascript(
            """
            localStorage.setItem("komi_float_on", "$state");
            if (typeof renderFloat === "function") renderFloat();
            """.trimIndent(),
            null
        )
    }

    inner class KomiBridge {
        @JavascriptInterface
        fun setFloat(enabled: Boolean) {
            setFloatingEnabled(enabled)
        }
    }

    companion object {
        private const val REQ_OVERLAY_PERMISSION = 4091
    }
}

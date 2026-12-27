package com.mychatbot.komi

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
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
                Toast.makeText(this, "Allow 'Display over other apps' for Float", Toast.LENGTH_SHORT).show()
                syncFloatStateToJs(false)
            }
            pendingFloatEnable = false
        }
    }

    private fun setFloatingEnabled(enabled: Boolean) {
        runOnUiThread {
            Log.d("KomiOverlay", "setFloatingEnabled($enabled)")
            if (!enabled) {
                try {
                    stopService(Intent(this, OverlayService::class.java))
                } catch (_: Exception) {
                }
                syncFloatStateToJs(false)
                return@runOnUiThread
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                pendingFloatEnable = true
                syncFloatStateToJs(false)
                Toast.makeText(this, "Opening overlay permission...", Toast.LENGTH_SHORT).show()
                try {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivityForResult(intent, REQ_OVERLAY_PERMISSION)
                } catch (e: Exception) {
                    pendingFloatEnable = false
                    Toast.makeText(this, "Overlay settings error: ${e.message}", Toast.LENGTH_LONG).show()
                }
                return@runOnUiThread
            }

            startOverlayService()
        }
    }

    private fun startOverlayService() {
        try {
            val cn = startService(Intent(this, OverlayService::class.java))
            if (cn == null) {
                syncFloatStateToJs(false)
                Toast.makeText(this, "OverlayService not declared in manifest", Toast.LENGTH_LONG).show()
                return
            }
            syncFloatStateToJs(true)
            Toast.makeText(this, "Floating Komi ON", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            syncFloatStateToJs(false)
            Toast.makeText(this, "Float failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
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
        fun setFloat(enabled: Boolean): String {
            setFloatingEnabled(enabled)
            return if (enabled) "ON" else "OFF"
        }
    }

    companion object {
        private const val REQ_OVERLAY_PERMISSION = 4091
    }
}

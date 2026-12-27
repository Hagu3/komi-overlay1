package com.komi.overlay

import android.app.Service
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var rootView: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 260
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 8, 8, 8)
        }

        val avatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(112))
            scaleType = ImageView.ScaleType.FIT_CENTER
            runCatching {
                assets.open("idle.png").use { setImageBitmap(BitmapFactory.decodeStream(it)) }
            }
        }

        val thought = TextView(this).apply {
            text = "*holds up notebook*"
            textSize = 12f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            maxWidth = dp(190)
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#CC10182B"))
                setStroke(dp(1), Color.parseColor("#233863"))
            }
            setOnTouchListener { _, _ -> false }
        }

        row.addView(avatar)
        row.addView(
            thought,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) }
        )

        var dx = 0f
        var dy = 0f
        var sx = 0
        var sy = 0
        avatar.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y; true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (sx + (e.rawX - dx)).toInt().coerceAtLeast(0)
                    lp.y = (sy + (e.rawY - dy)).toInt().coerceAtLeast(0)
                    windowManager?.updateViewLayout(row, lp); true
                }
                else -> false
            }
        }

        rootView = row
        runCatching { windowManager?.addView(row, lp) }
    }

    override fun onDestroy() {
        rootView?.let { runCatching { windowManager?.removeView(it) } }
        rootView = null
        windowManager = null
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

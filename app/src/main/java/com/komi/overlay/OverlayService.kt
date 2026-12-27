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

        val statusBarPx = statusBarHeightPx()
        val topSafe = statusBarPx + dp(20)
        val bottomSafe = dp(110)
        val metrics = resources.displayMetrics

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            flag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = topSafe + dp(52)
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }

        val avatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(88))
            scaleType = ImageView.ScaleType.FIT_CENTER
            runCatching {
                assets.open("idle.png").use { setImageBitmap(BitmapFactory.decodeStream(it)) }
            }
        }

        // Click-through thought box aligned near Komi's head with minimal gap
        val thought = TextView(this).apply {
            text = "*holds up notebook*"
            textSize = 11.5f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            maxWidth = dp(165)
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#D910182B"))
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
            ).apply {
                leftMargin = dp(2)
                topMargin = dp(6)
            }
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
                    val maxX = (metrics.widthPixels - row.width).coerceAtLeast(0)
                    val maxY = (metrics.heightPixels - row.height - bottomSafe).coerceAtLeast(topSafe)
                    lp.x = (sx + (e.rawX - dx)).toInt().coerceIn(0, maxX)
                    lp.y = (sy + (e.rawY - dy)).toInt().coerceIn(topSafe, maxY)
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

    private fun statusBarHeightPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(32)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

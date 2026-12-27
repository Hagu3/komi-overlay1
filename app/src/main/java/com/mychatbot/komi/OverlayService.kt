package com.mychatbot.komi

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
    private var params: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 260
        }
        params = lp

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 8, 8, 8)
        }

        val avatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(112))
            scaleType = ImageView.ScaleType.FIT_CENTER
            try {
                assets.open("happy.png").use { stream ->
                    setImageBitmap(BitmapFactory.decodeStream(stream))
                }
            } catch (_: Exception) {
                setBackgroundColor(Color.parseColor("#2563EB"))
            }
        }

        // Click-through thought box: touches pass straight through to apps underneath
        val thoughtBox = TextView(this).apply {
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
        row.addView(thoughtBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = dp(8)
        })

        // Drag the floating container from the avatar handle
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        avatar.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (startX + (event.rawX - downX)).toInt().coerceAtLeast(0)
                    lp.y = (startY + (event.rawY - downY)).toInt().coerceAtLeast(0)
                    windowManager?.updateViewLayout(row, lp)
                    true
                }
                else -> false
            }
        }

        rootView = row
        windowManager?.addView(row, lp)
    }

    override fun onDestroy() {
        rootView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        rootView = null
        windowManager = null
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

package com.kun.noteassist

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

/**
 * 贴边半透明「查」悬浮球控制器（从 NoteOverlay 拆分，职责单一）。
 */
class FloatingBallController(
    private val service: NotesAccessibilityService,
    private val wm: WindowManager,
    private val mainHandler: Handler,
    private val onTap: () -> Unit
) {

    private var ball: TextView? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private var hiddenForPanel: Boolean = false
    private val dimBallRunnable = Runnable { dimAndTuck() }

    private fun dp(v: Int): Int {
        if (v == 0) return 0
        return max(1, (v * service.resources.displayMetrics.density).toInt())
    }

    private fun screenWidth(): Int = service.resources.displayMetrics.widthPixels

    private fun screenHeight(): Int = service.resources.displayMetrics.heightPixels

    fun isShown(): Boolean = ball != null

    fun setHiddenForPanel(hidden: Boolean) {
        hiddenForPanel = hidden
        if (hidden) {
            mainHandler.removeCallbacks(dimBallRunnable)
            ball?.visibility = View.GONE
        } else if (ball != null) {
            ball?.visibility = View.VISIBLE
            wake()
            scheduleDim()
        }
    }

    fun show() {
        if (ball != null) {
            if (!hiddenForPanel && ball?.visibility != View.VISIBLE) {
                ball?.visibility = View.VISIBLE
                wake()
                scheduleDim()
            }
            return
        }
        val size = dp(46)
        val view = TextView(service).apply {
            text = "查"
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF1E88E5.toInt())
                setStroke(dp(2), 0x88FFFFFF.toInt())
            }
            contentDescription = "笔记助手"
        }

        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth() - size).coerceAtLeast(0)
            y = (screenHeight() / 3).coerceAtLeast(0)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    wake()
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) dragging = true
                    lp.x = (startX + dx).toInt().coerceIn(0, (screenWidth() - size).coerceAtLeast(0))
                    lp.y = (startY + dy).toInt().coerceIn(dp(24), (screenHeight() - size - dp(24)).coerceAtLeast(dp(24)))
                    try {
                        wm.updateViewLayout(v, lp)
                    } catch (_: Throwable) {
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) {
                        onTap()
                    } else {
                        val mid = screenWidth() / 2
                        lp.x = if (lp.x + size / 2 < mid) 0 else (screenWidth() - size).coerceAtLeast(0)
                        try {
                            wm.updateViewLayout(v, lp)
                        } catch (_: Throwable) {
                        }
                    }
                    scheduleDim()
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(view, lp)
        } catch (_: Throwable) {
            return
        }
        ball = view
        ballParams = lp
        if (hiddenForPanel) {
            view.visibility = View.GONE
        } else {
            scheduleDim()
        }
    }

    fun hide() {
        mainHandler.removeCallbacks(dimBallRunnable)
        val view = ball ?: return
        try {
            wm.removeView(view)
        } catch (_: Throwable) {
        }
        ball = null
        ballParams = null
    }

    private fun wake() {
        mainHandler.removeCallbacks(dimBallRunnable)
        val v = ball ?: return
        val lp = ballParams ?: return
        v.alpha = 1.0f
        val maxX = (screenWidth() - lp.width).coerceAtLeast(0)
        lp.x = lp.x.coerceIn(0, maxX)
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Throwable) {
        }
    }

    private fun scheduleDim() {
        mainHandler.removeCallbacks(dimBallRunnable)
        if (!hiddenForPanel) {
            mainHandler.postDelayed(dimBallRunnable, 2400L)
        }
    }

    private fun dimAndTuck() {
        if (hiddenForPanel) return
        val v = ball ?: return
        val lp = ballParams ?: return
        v.alpha = 0.42f
        val size = lp.width
        val tuck = size / 3
        val mid = screenWidth() / 2
        lp.x = if (lp.x + size / 2 < mid) -tuck else screenWidth() - size + tuck
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Throwable) {
        }
    }
}

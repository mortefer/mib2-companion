package org.mib2companion.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat

/** A thumbwheel in place of the car's knob: every rib that passes is a click, worth [FAST] when the finger is quick. */
class Wheel(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    /** Clicks since the last call, to the right positive. */
    var onTurn: (Int) -> Unit = {}

    private val d = resources.displayMetrics.density
    private val rib = CLICK_DP * d
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, R.color.panel) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2 * d; strokeCap = Paint.Cap.ROUND; color = ContextCompat.getColor(context, R.color.quiet) }
    private val edge = Paint()
    private var last = 0f
    private var lastAt = 0L
    private var turned = 0f
    private var pending = 0f

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val c = ContextCompat.getColor(context, R.color.panel)
        val clear = c and 0xffffff
        edge.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(c, clear, clear, c), floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        canvas.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, ground)
        line.alpha = if (isEnabled) 255 else 80
        var x = (turned % rib + rib) % rib
        while (x < w) {
            if (x > h / 3 && x < w - h / 3) canvas.drawLine(x, h * 0.28f, x, h * 0.72f, line)
            x += rib
        }
        canvas.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, edge)
    }

    // The buttons beside it do the same one step at a time, also for a screen reader.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); last = e.x; lastAt = e.eventTime; pending = 0f }
            MotionEvent.ACTION_MOVE -> {
                val by = e.x - last
                val ms = (e.eventTime - lastAt).coerceAtLeast(1)
                last = e.x; lastAt = e.eventTime
                turned += by; pending += by
                val clicks = (pending / rib).toInt()
                if (clicks != 0) {
                    pending -= clicks * rib
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onTurn(clicks * if (kotlin.math.abs(by) / d / ms > FAST_DP_MS) FAST else 1)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    companion object {
        internal const val CLICK_DP = 12f
        internal const val FAST = 3
        private const val FAST_DP_MS = 0.6f
    }
}

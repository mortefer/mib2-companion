package org.mib2companion.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import org.mib2companion.core.Box
import org.mib2companion.core.Cockpit
import org.mib2companion.core.Tile
import kotlin.math.asin
import kotlin.math.cos

/** The map's window on the cockpit, true to scale, with the tile being placed and the others that are on. */
class Preview(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    /** The tile's new top left corner, in the window's pixels. */
    var onMove: (Int, Int) -> Unit = { _, _ -> }

    private var tile: Tile? = null
    private var box = Box(800, 298, 135, 113, 113, 142, 1)
    private var others = mapOf<Tile, Box>()
    private val d = resources.displayMetrics.density
    private fun paint(id: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, id) }
    private val map = paint(R.color.map); private val dial = paint(R.color.ground)
    private val quiet = paint(R.color.line).apply { style = Paint.Style.STROKE; strokeWidth = d }
    private val taken = paint(R.color.taken)
    private val frame = paint(R.color.ring_red).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d }
    private val inside = paint(R.color.ring_red).apply { alpha = 40 }
    private val ink = paint(R.color.ink).apply { textAlign = Paint.Align.CENTER }
    private val clip = Path()
    /** Measured on photos of an A6 C7.5, as the two gauges below: turn card, traffic sign, street name. */
    private val used = listOf(RectF(262f, 10f, 585f, 85f), RectF(100f, 49f, 182f, 105f), RectF(261f, 254f, 552f, 298f))
    private var held: Pair<Float, Float>? = null

    fun show(tile: Tile, box: Box, others: Map<Tile, Box>) {
        val shape = box.winW != this.box.winW || box.winH != this.box.winH
        this.tile = tile; this.box = box
        this.others = others.filterValues { it.winW == box.winW && it.winH == box.winH }
        if (shape) requestLayout()
        invalidate()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        setMeasuredDimension(w, w * box.winH / box.winW)
    }

    private val scale get() = width.toFloat() / box.winW

    override fun onDraw(c: Canvas) {
        clip.reset(); clip.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 10 * d, 10 * d, Path.Direction.CW)
        c.save(); c.clipPath(clip); c.scale(scale, scale)
        quiet.strokeWidth = d / scale; frame.strokeWidth = 2 * d / scale
        c.drawPaint(map)
        if (Cockpit.hasDials(box)) {
            for (r in used) c.drawRoundRect(r, 8f, 8f, taken)
            c.drawCircle(-116f, 273f, 289f, dial); c.drawCircle(-116f, 273f, 289f, quiet)
            c.drawCircle(912f, 268f, 277f, dial); c.drawCircle(912f, 268f, 277f, quiet)
        }
        others.forEach { (t, b) -> if (t !== tile) { c.drawRoundRect(rect(b), 6f, 6f, quiet); name(c, t.name, b, 150) } }
        c.drawRoundRect(rect(box), 6f, 6f, inside)
        if (tile?.key == Tile.CAR_DATA && box.style == 1) arc(c) else name(c, tile?.name.orEmpty(), box, 255)
        c.drawRoundRect(rect(box), 6f, 6f, frame)
        c.restore()
    }

    private fun rect(b: Box) = RectF(b.x.toFloat(), b.y.toFloat(), (b.x + b.w).toFloat(), (b.y + b.h).toFloat())

    private fun name(c: Canvas, s: String, b: Box, alpha: Int) {
        ink.alpha = alpha
        ink.textSize = 13 * d / scale
        ink.textSize = minOf(ink.textSize, b.h * 0.75f)
        val wide = ink.measureText(s)
        if (wide > b.w - 8) ink.textSize = (ink.textSize * (b.w - 8) / wide)
        c.drawText(s, b.x + b.w / 2f, b.y + b.h / 2f + ink.textSize * 0.35f, ink)
    }

    /** The bar as player/car_data.h bends it: 302 px about a centre 160 below the top, at 142 high; mirrored right of the middle. */
    private fun arc(c: Canvas) {
        val k = box.h / 142f; val r = 302 * k; val cy = 160 * k
        val a0 = asin((box.h - 5 * k - cy) / r); val a1 = asin((5 * k - cy) / r)
        val cx = 8 * k - r * cos(a1)
        c.save()
        c.translate(box.x.toFloat(), box.y.toFloat())
        val mirror = box.x + box.w / 2 > box.winW / 2
        if (mirror) c.scale(-1f, 1f, box.w / 2f, 0f)
        val p = Paint(ink).apply { alpha = 255; style = Paint.Style.STROKE; strokeWidth = 7 * k; textAlign = Paint.Align.LEFT }
        c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), Math.toDegrees(a0.toDouble()).toFloat(), Math.toDegrees((a1 - a0).toDouble()).toFloat(), false, p)
        c.restore()
        ink.alpha = 255; ink.textSize = 19 * k
        for ((s, y) in listOf("7.4" to 21f, "92\u00B0" to 47f, "1.2" to 121f)) {
            val dy = (y - 7) * k - cy
            val left = cx + kotlin.math.sqrt(r * r - dy * dy) + 12.5f * k
            ink.textAlign = if (mirror) Paint.Align.RIGHT else Paint.Align.LEFT
            c.drawText(s, box.x + if (mirror) box.w - left else left, box.y + y * k, ink)
        }
        ink.textAlign = Paint.Align.CENTER
    }

    // The wheels and their buttons do the same, more exactly.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); held = e.x / scale - box.x to e.y / scale - box.y }
            MotionEvent.ACTION_MOVE -> held?.let { (x, y) -> onMove((e.x / scale - x).toInt(), (e.y / scale - y).toInt()) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { held = null; parent?.requestDisallowInterceptTouchEvent(false) }
        }
        return true
    }
}

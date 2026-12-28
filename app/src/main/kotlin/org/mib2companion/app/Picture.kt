package org.mib2companion.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/** [png] without the black below a map that is lower than the centre screen. */
fun cut(png: ByteArray): ByteArray {
    val b = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return png
    val p = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    val height = p.indexOfLast { it != Color.BLACK } / b.width + 1
    if (height !in 100 until b.height) return png
    return ByteArrayOutputStream().also { Bitmap.createBitmap(b, 0, 0, b.width, height).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

/**
 * The whole map of a cluster wider than the centre screen: [left] holds its
 * first columns, [moved] all of the cluster but moved to the left by some
 * columns. By how many is found where the two are alike. Null when they are
 * not, as when the map moved between the two.
 */
fun join(left: ByteArray, moved: ByteArray): ByteArray? {
    val a = BitmapFactory.decodeByteArray(left, 0, left.size) ?: return null
    val b = BitmapFactory.decodeByteArray(moved, 0, moved.size) ?: return null
    val h = minOf(a.height, b.height)
    if (b.width <= a.width || h < 100) return null
    val rows = (h / 10 until h * 9 / 10 step 9).toList()
    val pa = rows.map { y -> IntArray(a.width).also { a.getPixels(it, 0, a.width, 0, y, a.width, 1) } }
    val pb = rows.map { y -> IntArray(b.width).also { b.getPixels(it, 0, b.width, 0, y, b.width, 1) } }
    /** How different the common columns are, from 0 to 255. */
    fun apart(by: Int): Float {
        var sum = 0L; var n = 0
        for (r in rows.indices) for (x in by until a.width step 7) {
            val p = pa[r][x]; val q = pb[r][x - by]
            sum += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
            n += 3
        }
        return sum.toFloat() / n
    }
    val all = (0..a.width - a.width / 8).map(::apart)
    val by = all.indices.minBy { all[it] }
    // Alike, and only there: a dark map without detail fits everywhere.
    if (all[by] > 16 || all[by] * 3 >= all.sorted()[all.size / 2]) return null
    val out = Bitmap.createBitmap(b.width, h, Bitmap.Config.ARGB_8888)
    Canvas(out).apply { drawBitmap(b, by.toFloat(), 0f, null); drawBitmap(a, 0f, 0f, null) }
    return ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

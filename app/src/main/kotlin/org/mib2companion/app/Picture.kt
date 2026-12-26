package org.mib2companion.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayOutputStream

/** [png] without the black below a map that is lower than the centre screen. */
fun cut(png: ByteArray): ByteArray {
    val b = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return png
    val p = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    val height = p.indexOfLast { it != Color.BLACK } / b.width + 1
    if (height !in 100 until b.height) return png
    return ByteArrayOutputStream().also { Bitmap.createBitmap(b, 0, 0, b.width, height).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

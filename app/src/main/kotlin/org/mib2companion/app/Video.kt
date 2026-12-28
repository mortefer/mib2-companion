package org.mib2companion.app

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** How a video's Y, Cb and Cr become red, green and blue, as the video says. */
class Colours(bt709: Boolean, full: Boolean) {
    private val low = if (full) 0 else 16
    private val y = if (full) 1f else 255f / 219f
    private val c = if (full) 1f else 255f / 224f
    private val rv = c * if (bt709) 1.5748f else 1.402f
    private val gu = c * if (bt709) 0.18732f else 0.34414f
    private val gv = c * if (bt709) 0.46812f else 0.71414f
    private val bu = c * if (bt709) 1.8556f else 1.772f

    fun argb(luma: Int, cb: Int, cr: Int): Int {
        val l = (luma - low) * y
        val u = cb - 128; val v = cr - 128
        fun at(x: Float) = (x + 0.5f).toInt().coerceIn(0, 255)
        return 0xff shl 24 or (at(l + rv * v) shl 16) or (at(l - gu * u - gv * v) shl 8) or at(l + bu * u)
    }
}

/** One plane of a picture: [step] bytes from one value to the next, [row] from one line to the next. */
class Plane(private val data: ByteBuffer, private val row: Int, private val step: Int) {
    private val from = data.position()
    fun at(x: Int, y: Int) = data.get(from + y * row + x * step).toInt() and 255
}

/** The pixels of a part of a 4:2:0 picture. */
fun pixels(y: Plane, cb: Plane, cr: Plane, left: Int, top: Int, width: Int, height: Int, colours: Colours): IntArray {
    val out = IntArray(width * height)
    for (r in 0 until height) for (c in 0 until width) {
        val px = left + c; val py = top + r
        out[r * width + c] = colours.argb(y.at(px, py), cb.at(px / 2, py / 2), cr.at(px / 2, py / 2))
    }
    return out
}

/** The first picture of [h264], a whole one, as PNG: its part at [left], [top]. Null when this phone cannot decode it. */
fun still(h264: ByteArray, width: Int, height: Int, left: Int, top: Int, w: Int, h: Int): ByteArray? {
    if (w <= 0 || h <= 0 || left < 0 || top < 0 || left + w > width || top + h > height) return null
    val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    try {
        codec.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, h264.size)
        }, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        val end = System.nanoTime() + DECODE_NS
        var sent = 0
        while (System.nanoTime() < end) {
            if (sent < 2) {
                val i = codec.dequeueInputBuffer(WAIT_US)
                if (i >= 0) {
                    // The end of the stream right after it: the decoder then gives the picture without waiting for more.
                    if (sent == 0) codec.getInputBuffer(i)!!.put(h264)
                    codec.queueInputBuffer(i, 0, if (sent == 0) h264.size else 0, 0, if (sent == 0) 0 else MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    sent++
                }
            }
            val o = codec.dequeueOutputBuffer(info, WAIT_US)
            if (o < 0) continue
            val image = if (info.size > 0) codec.getOutputImage(o) else null
            if (image != null) return image.use { png(it, codec.getOutputFormat(o), height, left, top, w, h) }
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return null
        }
        return null
    } catch (_: IllegalStateException) { // MediaCodec's own exceptions are of this kind
        return null
    } finally {
        codec.release()
    }
}

private fun png(i: Image, format: MediaFormat, height: Int, left: Int, top: Int, w: Int, h: Int): ByteArray {
    fun of(key: String) = if (format.containsKey(key)) format.getInteger(key) else 0
    val colours = Colours(bt709(of(MediaFormat.KEY_COLOR_STANDARD), height), of(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL)
    val (y, u, v) = i.planes.map { Plane(it.buffer, it.rowStride, it.pixelStride) }
    val b = Bitmap.createBitmap(pixels(y, u, v, left, top, w, h, colours), w, h, Bitmap.Config.ARGB_8888)
    return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

/** A video that does not say, or only half (a Pixel then reports a number of its own, 71), is taken as ClusterMap's player takes it: by its size. */
fun bt709(standard: Int, height: Int) = when (standard) {
    MediaFormat.COLOR_STANDARD_BT709 -> true
    MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC -> false
    else -> height >= 720
}

private const val WAIT_US = 10_000L
private const val DECODE_NS = 10L * 1_000_000_000

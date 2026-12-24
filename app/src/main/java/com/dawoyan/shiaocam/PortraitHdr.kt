package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Uses the selected, upright portrait as reference; adds conservative background exposure detail. */
object PortraitHdr {
    data class Result(val bitmap: Bitmap?, val used: Int, val message: String)
    private const val MAX_PIXELS = 8_000_000L

    private fun decode(file: File): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val pixels = info.size.width.toLong() * info.size.height
        if (pixels > MAX_PIXELS) { val scale = sqrt(MAX_PIXELS.toDouble() / pixels); decoder.setTargetSize(max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt())) }
    }
    private fun exposure(file: File): Double? = try {
        val exif = ExifInterface(file.absolutePath)
        val t = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
        val iso = exif.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0)
        (t * iso).takeIf { t > 0 && iso > 0 }
    } catch (_: Exception) { null }
    internal data class Mask(val w: Int, val h: Int, val data: FloatArray) {
        fun at(x: Int, y: Int, width: Int, height: Int): Float {
            val fx = (x.toFloat() * (w - 1) / max(1, width - 1)).coerceIn(0f, (w - 1).toFloat())
            val fy = (y.toFloat() * (h - 1) / max(1, height - 1)).coerceIn(0f, (h - 1).toFloat())
            val ix = fx.toInt(); val iy = fy.toInt(); val jx = min(w - 1, ix + 1); val jy = min(h - 1, iy + 1)
            val u = fx - ix; val v = fy - iy
            return (data[iy*w+ix]*(1-u)+data[iy*w+jx]*u)*(1-v) + (data[jy*w+ix]*(1-u)+data[jy*w+jx]*u)*v
        }
    }
    private fun personMask(base: Bitmap): Mask? {
        val factor = min(1f, 1024f / max(base.width, base.height))
        val input = Bitmap.createScaledBitmap(base, max(1, (base.width * factor).roundToInt()), max(1, (base.height * factor).roundToInt()), true)
        val segmenter = Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).enableRawSizeMask().build())
        try {
            val mask = Tasks.await(segmenter.process(InputImage.fromBitmap(input, 0)))
            val buffer = mask.buffer.order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
            val values = FloatArray(mask.width * mask.height); buffer.get(values)
            return if (values.count { it > .7f } >= values.size / 100) Mask(mask.width, mask.height, values) else null
        } finally { segmenter.close(); if (input !== base) input.recycle() }
    }
    private fun luma(bitmap: Bitmap, w: Int, h: Int): PortraitStack.Luma {
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val px = IntArray(w*h); scaled.getPixels(px, 0, w, 0, 0, w, h); if (scaled !== bitmap) scaled.recycle()
        val raw = IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255)*299 + (c shr 8 and 255)*587 + (c and 255)*114)/1000 }
        val hist = IntArray(256); raw.forEach { hist[it]++ }; var sum = 0
        val map = IntArray(256) { i -> sum += hist[i]; sum * 255 / raw.size }
        return PortraitStack.Luma(ByteArray(raw.size) { map[raw[it]].toByte() }, w, h)
    }
    fun combine(reference: File, candidates: List<File>): Result = combine(reference, candidates, ::personMask)
    internal fun combine(reference: File, candidates: List<File>, getPersonMask: (Bitmap) -> Mask?): Result {
        val baseExposure = exposure(reference) ?: return Result(null, 0, "Exposure data unavailable; saved the portrait")
        var base: Bitmap? = null
        var output: Bitmap? = null
        try {
            base = decode(reference)
            val person = getPersonMask(base) ?: return Result(null, 0, "Person mask unavailable; saved the portrait")
            val result = base.copy(Bitmap.Config.ARGB_8888, true) ?: return Result(null, 0, "Not enough memory for HDR; saved the portrait")
            output = result
            val w = base.width; val h = base.height
            val scale = min(1f, 360f / max(w, h)); val sw = max(16, (w * scale).roundToInt()); val sh = max(16, (h * scale).roundToInt())
            val refLuma = luma(base, sw, sh); var used = 0
            for (file in candidates) {
                val ratio = ((exposure(file) ?: continue) / baseExposure).toFloat()
                if (ratio !in .2f..5f || ratio in .8f..1.25f) { android.util.Log.d("PortraitHdr", "Skipping exposure ratio $ratio"); continue }
                var other: Bitmap? = null
                try {
                    other = decode(file)
                    if (other.width != w || other.height != h) continue
                    val field = PortraitStack.align(refLuma, luma(other, sw, sh))
                    val dx = (field.dx.sortedArray()[field.dx.size/2] * w / sw).roundToInt()
                    val dy = (field.dy.sortedArray()[field.dy.size/2] * h / sh).roundToInt()
                    if (abs(dx) > w / 12 || abs(dy) > h / 12) { android.util.Log.d("PortraitHdr", "Skipping alignment $dx,$dy"); continue }
                    var err = 0.0; var count = 0
                    for (y in h / 12 until h * 11 / 12 step max(1, h / 80)) for (x in w / 12 until w * 11 / 12 step max(1, w / 80)) {
                        val ox = x + dx; val oy = y + dy
                        if (ox !in 0 until w || oy !in 0 until h || person.at(x, y, w, h) > .2f) continue
                        val a = base.getPixel(x, y); val b = other.getPixel(ox, oy)
                        fun light(c: Int) = ((c shr 16 and 255)*.299f+(c shr 8 and 255)*.587f+(c and 255)*.114f)/255f
                        val la = light(a); val lb = light(b)
                        if (la in .08f..0.9f && lb in .05f..0.95f) { err += abs((la.pow(2.2f) * ratio).coerceIn(0f,1f) - lb.pow(2.2f)); count++ }
                    }
                    if (count < 100 || err / count > .12) { android.util.Log.d("PortraitHdr", "Skipping motion check samples=$count error=${if (count > 0) err / count else 0}"); continue }
                    val baseRow = IntArray(w); val currentRow = IntArray(w); val donorRow = IntArray(w)
                    var changed = 0
                    for (y in 0 until h) {
                        val sy = y + dy; if (sy !in 0 until h) continue
                        base.getPixels(baseRow,0,w,0,y,w,1); result.getPixels(currentRow,0,w,0,y,w,1); other.getPixels(donorRow,0,w,0,sy,w,1)
                        for (x in 0 until w) { val sx = x + dx; if (sx in 0 until w) {
                            val confidence = person.at(x,y,w,h).coerceIn(0f,1f)
                            // Soft mask with a conservative bias to retaining the original person.
                            val preserve = ((confidence - .1f) / .35f).coerceIn(0f,1f)
                            val merged = HdrFusion.blend(baseRow[x], donorRow[sx], ratio, preserve)
                            if (merged != baseRow[x]) { currentRow[x] = merged; changed++ }
                        } }
                        result.setPixels(currentRow,0,w,0,y,w,1)
                    }
                    android.util.Log.d("PortraitHdr", "ratio=$ratio offset=$dx,$dy changed=$changed")
                    if (changed > 0) used++
                } catch (e: Exception) { android.util.Log.w("PortraitHdr", "Could not merge bracket", e) } catch (_: OutOfMemoryError) { } finally { other?.recycle() }
            }
            if (used == 0) return Result(null, 0, "HDR exposures unavailable or misaligned; saved the portrait")
            output = null
            return Result(result, used, "Portrait HDR: $used background exposures combined")
        } catch (_: Exception) { return Result(null, 0, "HDR processing failed; saved the portrait") }
        catch (_: OutOfMemoryError) { return Result(null, 0, "Not enough memory for HDR; saved the portrait") }
        finally { output?.recycle(); base?.recycle() }
    }
}

package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Ultra: merges a burst of shots of the same scene into one cleaner photo.
 * Each shot is lined up with the first (hand shake moves the frame a few pixels), then every pixel is averaged
 * over the shots that agree with the first one; where something moved, that shot is left out (no ghosts).
 * Averaging N shots cuts noise by about √N, so the result can be sharpened for more visible detail.
 */
object UltraMerge {
    class Result(val bitmap: Bitmap?, val used: Int, val message: String)

    private fun regionDecoder(f: java.io.File): BitmapRegionDecoder =
        @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(f.absolutePath) else BitmapRegionDecoder.newInstance(f.absolutePath, false)!!
    private fun lum(c: Int) = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000f

    private class Gray(val g: FloatArray, val w: Int, val h: Int)
    /** Small gradient image of the whole frame for coarse alignment. */
    private fun small(f: java.io.File, width: Int): Gray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.absolutePath, o); if (o.outWidth <= 0) return null
        var sample = 1; while (o.outWidth / (sample * 2) >= width) sample *= 2
        val b = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val h = max(1, (b.height * width.toFloat() / b.width).roundToInt())
        val s = Bitmap.createScaledBitmap(b, width, h, true); if (s !== b) b.recycle()
        val px = IntArray(width * h); s.getPixels(px, 0, width, 0, 0, width, h); s.recycle()
        return gradient(FloatArray(px.size) { lum(px[it]) }, width, h)
    }
    private fun gradient(g: FloatArray, w: Int, h: Int): Gray {
        val out = FloatArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; out[i] = abs(g[i + 1] - g[i - 1]) + abs(g[i + w] - g[i - w]) }
        return Gray(out, w, h)
    }
    private fun scale(src: Gray, w: Int): Gray {
        val h = max(1, src.h * w / src.w); val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[y * w + x] = src.g[(y * src.h / h) * src.w + x * src.w / w]
        return Gray(out, w, h)
    }
    /** Correlation of b shifted by (dx, dy) against a, sampled every [step] pixels inside a margin. */
    private fun ncc(a: Gray, b: Gray, dx: Int, dy: Int, margin: Int, step: Int): Float {
        var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0; var n = 0
        var y = margin
        while (y < a.h - margin) {
            val by = y + dy; if (by in 0 until b.h) {
                var x = margin
                while (x < a.w - margin) {
                    val bx = x + dx
                    if (bx in 0 until b.w) { val va = a.g[y * a.w + x].toDouble(); val vb = b.g[by * b.w + bx].toDouble(); sa += va; sb += vb; saa += va * va; sbb += vb * vb; sab += va * vb; n++ }
                    x += step
                }
            }
            y += step
        }
        if (n < 30) return -1f
        val cov = sab - sa * sb / n; val v1 = saa - sa * sa / n; val v2 = sbb - sb * sb / n
        return if (v1 <= 1e-6 || v2 <= 1e-6) -1f else (cov / sqrt(v1 * v2)).toFloat()
    }
    private fun search(a: Gray, b: Gray, cx: Int, cy: Int, r: Int, margin: Int, step: Int): Triple<Int, Int, Float> {
        var best = -2f; var bx = cx; var by = cy
        // A tiny preference for the smallest move breaks ties on repeating or one-directional patterns.
        var bestRaw = -2f
        for (dy in cy - r..cy + r) for (dx in cx - r..cx + r) { val raw = ncc(a, b, dx, dy, margin, step); val s = raw - 2e-4f * (abs(dx - cx) + abs(dy - cy)); if (s > best) { best = s; bestRaw = raw; bx = dx; by = dy } }
        return Triple(bx, by, bestRaw)
    }

    /** Where frame [f] sits relative to the reference, in full-size pixels (frame pixel = reference pixel + offset). */
    private fun offset(refSmall: Gray, ref: java.io.File, f: java.io.File, w: Int, h: Int): Triple<Int, Int, Float>? {
        val s = small(f, refSmall.w) ?: return null
        // Coarse: quarter size, up to ~7 % of the width; then the small image; then full size on the centre.
        val q = scale(refSmall, refSmall.w / 4); val qs = scale(s, refSmall.w / 4)
        val (qx, qy, _) = search(q, qs, 0, 0, max(3, q.w * 5 / 100), 4, 1)
        val (sx, sy, sq) = search(refSmall, s, qx * 4, qy * 4, 5, 12, 2)
        if (sq < 0.35f) return null
        val k = w.toFloat() / refSmall.w
        val cw = min(512, w / 3); val ch = min(512, h / 3); val r = k.roundToInt() + 2
        val x0 = (w - cw) / 2; val y0 = (h - ch) / 2
        val ex = (sx * k).roundToInt(); val ey = (sy * k).roundToInt()
        val refCrop = crop(ref, Rect(x0, y0, x0 + cw, y0 + ch)) ?: return Triple(ex, ey, sq)
        val fx0 = (x0 + ex - r).coerceIn(0, w - cw - 2 * r); val fy0 = (y0 + ey - r).coerceIn(0, h - ch - 2 * r)
        val frmCrop = crop(f, Rect(fx0, fy0, fx0 + cw + 2 * r, fy0 + ch + 2 * r)) ?: return Triple(ex, ey, sq)
        val (dx, dy, fq) = search(refCrop, frmCrop, x0 + ex - fx0 - (x0 - x0), y0 + ey - fy0, r, 8, 2)
        // dx,dy are positions of the reference crop's origin inside the frame crop → convert to a frame offset.
        return Triple(fx0 + dx - x0, fy0 + dy - y0, max(fq, sq))
    }
    private fun crop(f: java.io.File, r: Rect): Gray? = try {
        val dec = regionDecoder(f); val b = dec.decodeRegion(r, null); dec.recycle()
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val g = gradient(FloatArray(px.size) { lum(px[it]) }, b.width, b.height); b.recycle(); g
    } catch (_: Exception) { null }

    fun merge(files: List<java.io.File>, sharpen: Boolean = true): Result {
        if (files.size < 2) return Result(null, 0, "Need at least 2 shots")
        val ref = files[0]
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(ref.absolutePath, o)
        val fw = o.outWidth; val fh = o.outHeight
        if (fw <= 0) return Result(null, 0, "Could not read the shots")
        val ss = if (fw.toLong() * fh > 20_000_000L) 2 else 1
        val w = fw / ss; val h = fh / ss
        val refSmall = small(ref, 480) ?: return Result(null, 0, "Could not read the shots")
        val candidates = mutableListOf<Pair<java.io.File, Triple<Int, Int, Float>>>()
        for (f in files.drop(1)) {
            val fo = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.absolutePath, fo)
            if (fo.outWidth != fw || fo.outHeight != fh) continue
            val off = offset(refSmall, ref, f, fw, fh) ?: continue
            android.util.Log.d("UltraMerge", "candidate offset ${off.first},${off.second} q=${off.third}")
            candidates.add(f to off)
        }
        val bestQ = candidates.maxOfOrNull { it.second.third } ?: 0f
        val frames = mutableListOf(Triple(ref, 0, 0))
        for ((f, off) in candidates) if (off.third >= 0.35f && off.third >= bestQ * 0.8f) frames.add(Triple(f, off.first / ss, off.second / ss))
        val decoders = frames.map { regionDecoder(it.first) }
        val opts = BitmapFactory.Options().apply { inSampleSize = ss }
        try {
            // Noise level of the reference (from a middle strip), so "agrees with the reference" scales with the light.
            val probe = decoders[0].decodeRegion(Rect(0, fh / 2 - 32 * ss, fw, fh / 2 + 32 * ss), opts)
            val pp = IntArray(probe.width * probe.height); probe.getPixels(pp, 0, probe.width, 0, 0, probe.width, probe.height)
            val diffs = FloatArray((probe.width - 1) * probe.height); var n = 0
            for (y in 0 until probe.height) for (x in 0 until probe.width - 1) diffs[n++] = abs(lum(pp[y * probe.width + x + 1]) - lum(pp[y * probe.width + x]))
            probe.recycle(); diffs.sort()
            val sigma = (1.4826f * diffs[n / 2] / 1.414f).coerceIn(2f, 25f)
            android.util.Log.d("UltraMerge", "sigma $sigma")
            // Per colour channel: noise there is ~1.5× the brightness noise; two noisy shots differ by √2 of that.
            val sigmaC = sigma / 0.67f * 1.414f
            val lo = 2.2f * sigmaC; val hi = 3.5f * sigmaC
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val strip = 96
            val acc = FloatArray(w * strip * 3); val wsum = FloatArray(w * strip)
            var y0 = 0
            while (y0 < h) {
                val rows = min(strip, h - y0)
                val refB = decoders[0].decodeRegion(Rect(0, y0 * ss, fw, (y0 + rows) * ss), opts)
                val rp = IntArray(w * rows); refB.getPixels(rp, 0, w, 0, 0, min(w, refB.width), min(rows, refB.height)); refB.recycle()
                for (i in 0 until w * rows) { val c = rp[i]; acc[i * 3] = Color.red(c).toFloat(); acc[i * 3 + 1] = Color.green(c).toFloat(); acc[i * 3 + 2] = Color.blue(c).toFloat(); wsum[i] = 1f }
                for (k in 1 until frames.size) {
                    val (_, dx, dy) = frames[k]
                    val sx0 = max(0, dx); val sy0 = max(0, y0 + dy); val sx1 = min(w, w + dx); val sy1 = min(h, y0 + rows + dy)
                    if (sx1 <= sx0 || sy1 <= sy0) continue
                    val b = decoders[k].decodeRegion(Rect(sx0 * ss, sy0 * ss, sx1 * ss, sy1 * ss), opts)
                    val bw = b.width; val bh = b.height; val bp = IntArray(bw * bh); b.getPixels(bp, 0, bw, 0, 0, bw, bh); b.recycle()
                    for (by in 0 until bh) {
                        val oy = sy0 + by - dy - y0; if (oy !in 0 until rows) continue
                        for (bx in 0 until bw) {
                            val ox = sx0 + bx - dx; if (ox !in 0 until w) continue
                            val i = oy * w + ox; val c = bp[by * bw + bx]
                            val r0 = rp[i]
                            val d = max(abs(Color.red(c) - Color.red(r0)), max(abs(Color.green(c) - Color.green(r0)), abs(Color.blue(c) - Color.blue(r0)))).toFloat()
                            val wt = if (d <= lo) 1f else if (d >= hi) 0f else (hi - d) / (hi - lo)
                            if (wt > 0f) { acc[i * 3] += Color.red(c) * wt; acc[i * 3 + 1] += Color.green(c) * wt; acc[i * 3 + 2] += Color.blue(c) * wt; wsum[i] += wt }
                        }
                    }
                }
                for (i in 0 until w * rows) { val s = wsum[i]; rp[i] = Color.rgb((acc[i * 3] / s).roundToInt().coerceIn(0, 255), (acc[i * 3 + 1] / s).roundToInt().coerceIn(0, 255), (acc[i * 3 + 2] / s).roundToInt().coerceIn(0, 255)) }
                out.setPixels(rp, 0, w, 0, y0, w, rows)
                y0 += rows
            }
            // Less noise now, so fine detail can be brought out without making grain.
            if (sharpen) try { DocScanner.sharpen(out, 0.35f) } catch (_: OutOfMemoryError) { }
            return Result(out, frames.size, "Ultra: ${frames.size} shots merged")
        } finally { decoders.forEach { it.recycle() } }
    }

    /** Orientation, time, camera and place from the first shot. */
    fun copyExif(from: java.io.File, to: java.io.File, software: String = "Smart Cam Ultra") {
        try {
            val a = ExifInterface(from.absolutePath); val b = ExifInterface(to.absolutePath)
            for (t in listOf(ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
                    ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
                    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP))
                a.getAttribute(t)?.let { b.setAttribute(t, it) }
            b.setAttribute(ExifInterface.TAG_SOFTWARE, software)
            b.saveAttributes()
        } catch (_: Exception) { }
    }
}

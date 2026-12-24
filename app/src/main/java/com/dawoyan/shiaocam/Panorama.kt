package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Joins 2–3 photos taken while turning right into one panorama:
 * each photo is projected onto a cylinder (so turning becomes a sideways shift), neighbours are
 * lined up by matching their overlap, brightness is evened, seams are feathered and ragged edges cropped.
 */
object Panorama {
    class Result(val bitmap: Bitmap?, val message: String)

    /** Focal length in pixels for an upright image [imageWidth] wide. */
    fun focalPx(focalMm: Float, sensorWmm: Float, sensorHmm: Float, imageWidth: Int, imageHeight: Int, zoom: Float): Float {
        val axisMm = if (imageWidth < imageHeight) min(sensorWmm, sensorHmm) else max(sensorWmm, sensorHmm)
        return if (focalMm > 0f && axisMm > 0f) focalMm * max(1f, zoom) * imageWidth / axisMm
        else imageWidth / (2f * tan(Math.toRadians(32.5).toFloat() / max(1f, zoom)))
    }

    /** Cylindrical projection; pixels with no source get alpha 0. */
    fun cylindrical(src: Bitmap, f: Float): Bitmap {
        val w = src.width; val h = src.height; val cx = (w - 1) / 2f; val cy = (h - 1) / 2f
        val inPx = IntArray(w * h); src.getPixels(inPx, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (x in 0 until w) {
            val theta = (x - cx) / f
            val sx = f * tan(theta) + cx; val c = cos(theta)
            if (sx < 0f || sx > w - 1f) continue
            val x0 = sx.toInt(); val x1 = min(w - 1, x0 + 1); val tx = sx - x0
            for (y in 0 until h) {
                val sy = (y - cy) / c + cy
                if (sy < 0f || sy > h - 1f) continue
                val y0 = sy.toInt(); val y1 = min(h - 1, y0 + 1); val ty = sy - y0
                out[y * w + x] = lerp(lerp(inPx[y0 * w + x0], inPx[y0 * w + x1], tx), lerp(inPx[y1 * w + x0], inPx[y1 * w + x1], tx), ty) or (0xFF shl 24)
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
    private fun lerp(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * t).roundToInt(); val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * t).roundToInt(); val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).roundToInt()
        return Color.rgb(r, g, bl)
    }

    private class Small(val g: FloatArray, val m: BooleanArray, val w: Int, val h: Int)
    private fun small(b: Bitmap, w: Int): Small {
        val h = max(1, (b.height * w.toFloat() / b.width).roundToInt())
        val s = Bitmap.createScaledBitmap(b, w, h, true); val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h); if (s !== b) s.recycle()
        // Gradient magnitude: matches edges, not brightness, so exposure differences don't matter.
        val gray = FloatArray(w * h) { val c = px[it]; (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000f }
        val mask = BooleanArray(w * h) { Color.alpha(px[it]) > 250 }
        val g = FloatArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; g[i] = abs(gray[i + 1] - gray[i - 1]) + abs(gray[i + w] - gray[i - w]) }
        // Only pixels whose whole neighbourhood is real image (the cylinder's empty edges would look like strong edges).
        val keep = BooleanArray(w * h)
        for (y in 2 until h - 2) for (x in 2 until w - 2) { var ok = true; loop@ for (dy in -2..2) for (dx in -2..2) if (!mask[(y + dy) * w + x + dx]) { ok = false; break@loop }; keep[y * w + x] = ok }
        return Small(g, keep, w, h)
    }
    /** Normalised correlation of b placed at (dx, dy) over a. */
    private fun score(a: Small, b: Small, dx: Int, dy: Int, step: Int): Pair<Float, Int> {
        var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0; var n = 0
        val x0 = max(0, dx); val x1 = min(a.w, dx + b.w); val y0 = max(0, dy); val y1 = min(a.h, dy + b.h)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val ia = y * a.w + x; val ib = (y - dy) * b.w + (x - dx)
                if (a.m[ia] && b.m[ib]) { val va = a.g[ia].toDouble(); val vb = b.g[ib].toDouble(); sa += va; sb += vb; saa += va * va; sbb += vb * vb; sab += va * vb; n++ }
                x += step
            }
            y += step
        }
        if (n < 50) return -1f to n
        val cov = sab - sa * sb / n; val va = saa - sa * sa / n; val vb = sbb - sb * sb / n
        return (if (va <= 1e-6 || vb <= 1e-6) -1f else (cov / sqrt(va * vb)).toFloat()) to n
    }
    /** Offset of b relative to a (b turned to the right of a), in full-size pixels, with match quality. */
    fun align(a: Bitmap, b: Bitmap): Triple<Int, Int, Float> {
        val cw = 200; val ca = small(a, cw); val cb = small(b, cw)
        var best = -2f; var bx = 0; var by = 0
        val maxDy = (ca.h * 0.1f).toInt()
        for (dx in (cw * 0.25f).toInt()..(cw * 0.95f).toInt()) for (dy in -maxDy..maxDy) {
            val (s, n) = score(ca, cb, dx, dy, 1)
            if (n < ca.h * cw * 0.04f) continue
            if (s > best) { best = s; bx = dx; by = dy }
        }
        // Refine at a finer scale around the coarse answer.
        val fw = min(a.width, 800); val k = fw.toFloat() / cw; val fa = small(a, fw); val fb = small(b, fw)
        var fbest = -2f; var fx = (bx * k).roundToInt(); var fy = (by * k).roundToInt(); val cx = fx; val cy = fy; val r = k.roundToInt() + 2
        for (dx in cx - r..cx + r) for (dy in cy - r..cy + r) { val (s, _) = score(fa, fb, dx, dy, 2); if (s > fbest) { fbest = s; fx = dx; fy = dy } }
        val scale = a.width.toFloat() / fw
        return Triple((fx * scale).roundToInt(), (fy * scale).roundToInt(), max(best, fbest))
    }

    /** [photos] upright, same size, in shooting order (turning right). [f] focal length in pixels. */
    fun stitch(photos: List<Bitmap>, f: Float): Result {
        if (photos.size < 2) return Result(null, "Take at least 2 photos")
        val warped = photos.map { cylindrical(it, f) }
        val w = warped[0].width; val h = warped[0].height
        val xs = IntArray(warped.size); val ys = IntArray(warped.size)
        for (i in 1 until warped.size) {
            val (dx, dy, q) = align(warped[i - 1], warped[i])
            if (q < 0.25f) { warped.forEach { it.recycle() }; return Result(null, "Couldn't line up photo ${i + 1} — overlap about a third and turn slowly") }
            xs[i] = xs[i - 1] + dx; ys[i] = ys[i - 1] + dy
        }
        // Even out brightness: gain from the mean light in each overlap.
        val gains = FloatArray(warped.size) { 1f }
        for (i in 1 until warped.size) {
            val ox = xs[i] - xs[i - 1]; val oy = ys[i] - ys[i - 1]
            var la = 0.0; var lb = 0.0; var n = 0
            val pa = IntArray(w); val pb = IntArray(w)
            for (y in max(0, oy) until min(h, h + oy) step 4) {
                warped[i - 1].getPixels(pa, 0, w, 0, y, w, 1); warped[i].getPixels(pb, 0, w, 0, y - oy, w, 1)
                for (x in max(0, ox) until w step 4) { val ca = pa[x]; val cb = pb[x - ox]; if (Color.alpha(ca) > 250 && Color.alpha(cb) > 250) { la += Color.red(ca) + Color.green(ca) + Color.blue(ca); lb += Color.red(cb) + Color.green(cb) + Color.blue(cb); n++ } }
            }
            gains[i] = gains[i - 1] * (if (n > 0 && lb > 0) (la / lb).toFloat().coerceIn(0.6f, 1.6f) else 1f)
        }
        val mean = gains.average().toFloat(); for (i in gains.indices) gains[i] /= mean
        val minY = ys.min(); val outW = xs.last() + w; val outH = ys.max() - minY + h
        val out = IntArray(outW * outH); val cover = BooleanArray(outW * outH)
        val feather = max(8, (w * 0.12f).toInt())
        val rows = Array(warped.size) { IntArray(w) }
        for (oy in 0 until outH) {
            for (k in warped.indices) { val sy = oy + minY - ys[k]; if (sy in 0 until h) warped[k].getPixels(rows[k], 0, w, 0, sy, w, 1) else rows[k].fill(0) }
            for (ox in 0 until outW) {
                var r = 0f; var g = 0f; var b = 0f; var wsum = 0f
                for (k in warped.indices) {
                    val sx = ox - xs[k]; if (sx !in 0 until w) continue
                    val c = rows[k][sx]; if (Color.alpha(c) < 250) continue
                    val wt = (min(sx + 1, w - sx).toFloat() / feather).coerceIn(0.02f, 1f)
                    r += Color.red(c) * gains[k] * wt; g += Color.green(c) * gains[k] * wt; b += Color.blue(c) * gains[k] * wt; wsum += wt
                }
                val i = oy * outW + ox
                if (wsum > 0f) { out[i] = Color.rgb((r / wsum).roundToInt().coerceIn(0, 255), (g / wsum).roundToInt().coerceIn(0, 255), (b / wsum).roundToInt().coerceIn(0, 255)); cover[i] = true }
            }
        }
        warped.forEach { it.recycle() }
        // Crop the ragged edges: shrink whichever border still has the most empty pixels.
        var l = 0; var t = 0; var rgt = outW - 1; var btm = outH - 1
        fun emptyRow(y: Int): Int { var e = 0; for (x in l..rgt) if (!cover[y * outW + x]) e++; return e }
        fun emptyCol(x: Int): Int { var e = 0; for (y in t..btm) if (!cover[y * outW + x]) e++; return e }
        while (rgt - l > w / 2 && btm - t > h / 2) {
            val et = emptyRow(t); val eb = emptyRow(btm); val el = emptyCol(l); val er = emptyCol(rgt)
            val worst = max(max(et, eb), max(el, er)); if (worst == 0) break
            val step = 2
            when (worst) { et -> t += step; eb -> btm -= step; el -> l += step; else -> rgt -= step }
        }
        val cw = rgt - l + 1; val ch = btm - t + 1
        val crop = IntArray(cw * ch); for (y in 0 until ch) System.arraycopy(out, (t + y) * outW + l, crop, y * cw, cw)
        return Result(Bitmap.createBitmap(crop, cw, ch, Bitmap.Config.ARGB_8888), "Panorama of ${photos.size} photos")
    }

    /** Test helper: what a camera with focal length [f] sees when turned [yawDeg] inside a 360° cylinder texture. */
    fun renderView(texture: Bitmap, f: Float, yawDeg: Float, w: Int, h: Int): Bitmap {
        val tw = texture.width; val th = texture.height; val tp = IntArray(tw * th); texture.getPixels(tp, 0, tw, 0, 0, tw, th)
        val rTex = tw / (2 * Math.PI.toFloat()); val out = IntArray(w * h); val cx = (w - 1) / 2f; val cy = (h - 1) / 2f
        for (y in 0 until h) for (x in 0 until w) {
            val ang = atan((x - cx) / f) + Math.toRadians(yawDeg.toDouble()).toFloat()
            val dist = sqrt((x - cx) * (x - cx) + f * f)
            val u = ((ang * rTex) % tw + tw) % tw; val v = (y - cy) * rTex / dist + th / 2f
            val ui = u.toInt().coerceIn(0, tw - 1); val vi = v.toInt().coerceIn(0, th - 1)
            out[y * w + x] = tp[vi * tw + ui]
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
}

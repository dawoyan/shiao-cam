package com.dawoyan.shiaocam

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A detected page: corners TL, TR, BR, BL as x0,y0..x3,y3 (normalised 0..1) and its paper size. */
class PageQuad(val pts: FloatArray, val size: PaperSize)

enum class PaperSize(val label: String, val ratio: Float, val widthPt: Int, val heightPt: Int) {
    A4("A4", 1.4142f, 595, 842), LETTER("Letter", 1.2941f, 612, 792), LEGAL("Legal", 1.6471f, 612, 1008),
    ID_CARD("ID card", 1.5858f, 243, 153), RECEIPT("Receipt", 0f, 0, 0), PAGE("Page", 0f, 0, 0);
    val snaps get() = ratio > 0f
}

/**
 * Finds a sheet of paper in a frame, straightens it and makes it look scanned. No OpenCV:
 * paper is the largest bright region (Otsu threshold), its corners are the extreme points
 * along the image axes and the diagonals, and the result is checked to be a solid quadrilateral.
 */
object DocScanner {
    // ---------- detection ----------
    fun detect(gray: IntArray, w: Int, h: Int): PageQuad? {
        if (w < 16 || h < 16) return null
        val blur = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0; var n = 0
            for (dy in -1..1) { val yy = y + dy; if (yy !in 0 until h) continue; for (dx in -1..1) { val xx = x + dx; if (xx !in 0 until w) continue; s += gray[yy * w + xx]; n++ } }
            blur[y * w + x] = s / n
        }
        val hist = IntArray(256); for (v in blur) hist[v.coerceIn(0, 255)]++
        val t = otsu(hist, w * h)
        // Largest bright connected region.
        val label = IntArray(w * h); var best = 0; var bestSize = 0; var next = 1
        val stack = IntArray(w * h)
        for (start in 0 until w * h) {
            if (label[start] != 0 || blur[start] <= t) continue
            var sp = 0; stack[sp++] = start; label[start] = next; var size = 0
            while (sp > 0) {
                val p = stack[--sp]; size++
                val x = p % w; val y = p / w
                if (x > 0) { val q = p - 1; if (label[q] == 0 && blur[q] > t) { label[q] = next; stack[sp++] = q } }
                if (x < w - 1) { val q = p + 1; if (label[q] == 0 && blur[q] > t) { label[q] = next; stack[sp++] = q } }
                if (y > 0) { val q = p - w; if (label[q] == 0 && blur[q] > t) { label[q] = next; stack[sp++] = q } }
                if (y < h - 1) { val q = p + w; if (label[q] == 0 && blur[q] > t) { label[q] = next; stack[sp++] = q } }
            }
            if (size > bestSize) { bestSize = size; best = next }
            next++
        }
        val total = w * h
        if (best == 0 || bestSize < total * 0.08f) return null
        // A bright area running off three or four sides of the frame is a wall or the sky, not a sheet.
        var tTop = false; var tBottom = false; var tLeft = false; var tRight = false
        for (x in 0 until w) { if (label[x] == best) tTop = true; if (label[(h - 1) * w + x] == best) tBottom = true }
        for (y in 0 until h) { if (label[y * w] == best) tLeft = true; if (label[y * w + w - 1] == best) tRight = true }
        if (listOf(tTop, tBottom, tLeft, tRight).count { it } >= 3) return null
        // Corner candidates: extremes along the diagonals (upright pages) and along the axes (tilted pages).
        var tl = 0; var tr = 0; var br = 0; var bl = 0; var minS = Int.MAX_VALUE; var maxS = Int.MIN_VALUE; var minD = Int.MAX_VALUE; var maxD = Int.MIN_VALUE
        var left = 0; var right = 0; var top = 0; var bottom = 0; var minX = w; var maxX = -1; var minY = h; var maxY = -1
        var sumIn = 0L
        for (p in 0 until total) if (label[p] == best) {
            val x = p % w; val y = p / w; val s = x + y; val d = x - y; sumIn += blur[p]
            if (s < minS) { minS = s; tl = p }; if (s > maxS) { maxS = s; br = p }
            if (d > maxD) { maxD = d; tr = p }; if (d < minD) { minD = d; bl = p }
            if (x < minX) { minX = x; left = p }; if (x > maxX) { maxX = x; right = p }
            if (y < minY) { minY = y; top = p }; if (y > maxY) { maxY = y; bottom = p }
        }
        fun pts(vararg idx: Int) = FloatArray(8).also { for (i in 0..3) { it[i * 2] = (idx[i] % w).toFloat(); it[i * 2 + 1] = (idx[i] / w).toFloat() } }
        val diag = pts(tl, tr, br, bl); val axis = order(pts(top, right, bottom, left))
        val quad = if (area(axis) > area(diag) * 1.08f) axis else diag
        val qa = area(quad)
        if (qa < total * 0.08f || qa > total * 0.985f) return null
        // The region must fill its quadrilateral (paper, not a blob) and stand out from the background.
        val fill = bestSize / qa
        if (fill < 0.78f || fill > 1.15f) return null
        val meanIn = sumIn / bestSize.toFloat()
        var sumOut = 0L; var nOut = 0
        for (p in 0 until total) if (label[p] != best) { sumOut += blur[p]; nOut++ }
        if (nOut > 0 && meanIn - sumOut / nOut.toFloat() < 22f) return null
        if (!convex(quad)) return null
        val norm = FloatArray(8) { if (it % 2 == 0) quad[it] / (w - 1) else quad[it] / (h - 1) }
        return PageQuad(norm, classify(quad))
    }

    private fun otsu(hist: IntArray, total: Int): Int {
        var sum = 0.0; for (i in 0..255) sum += i * hist[i].toDouble()
        var sumB = 0.0; var wB = 0; var best = 0.0; var t = 127
        for (i in 0..255) {
            wB += hist[i]; if (wB == 0) continue
            val wF = total - wB; if (wF == 0) break
            sumB += i * hist[i].toDouble()
            val mB = sumB / wB; val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; t = i }
        }
        return t
    }

    /** Puts four points in TL, TR, BR, BL order. */
    fun order(p: FloatArray): FloatArray {
        val idx = (0..3).toList()
        val tl = idx.minByOrNull { p[it * 2] + p[it * 2 + 1] }!!; val br = idx.maxByOrNull { p[it * 2] + p[it * 2 + 1] }!!
        val rest = idx.filter { it != tl && it != br }
        val tr = if (rest.size == 2) rest.maxByOrNull { p[it * 2] - p[it * 2 + 1] }!! else idx.maxByOrNull { p[it * 2] - p[it * 2 + 1] }!!
        val bl = if (rest.size == 2) rest.first { it != tr } else idx.minByOrNull { p[it * 2] - p[it * 2 + 1] }!!
        return floatArrayOf(p[tl * 2], p[tl * 2 + 1], p[tr * 2], p[tr * 2 + 1], p[br * 2], p[br * 2 + 1], p[bl * 2], p[bl * 2 + 1])
    }

    private fun area(q: FloatArray): Float { var a = 0f; for (i in 0..3) { val j = (i + 1) % 4; a += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1] }; return abs(a) / 2f }
    fun convex(q: FloatArray): Boolean {
        var sign = 0
        for (i in 0..3) {
            val a = i; val b = (i + 1) % 4; val c = (i + 2) % 4
            val cross = (q[b * 2] - q[a * 2]) * (q[c * 2 + 1] - q[b * 2 + 1]) - (q[b * 2 + 1] - q[a * 2 + 1]) * (q[c * 2] - q[b * 2])
            val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
            if (s != 0) { if (sign == 0) sign = s else if (s != sign) return false }
        }
        return true
    }
    private fun dist(q: FloatArray, a: Int, b: Int) = hypot(q[a * 2] - q[b * 2], q[a * 2 + 1] - q[b * 2 + 1])

    /** Paper size from the side ratio of the quadrilateral (in pixel units). */
    fun classify(q: FloatArray): PaperSize {
        val wSide = (dist(q, 0, 1) + dist(q, 3, 2)) / 2f; val hSide = (dist(q, 0, 3) + dist(q, 1, 2)) / 2f
        val ratio = max(wSide, hSide) / max(1f, min(wSide, hSide))
        if (ratio >= 2.1f) return PaperSize.RECEIPT
        val best = listOf(PaperSize.A4, PaperSize.LETTER, PaperSize.LEGAL, PaperSize.ID_CARD).minByOrNull { abs(it.ratio - ratio) / it.ratio }!!
        return if (abs(best.ratio - ratio) / best.ratio <= 0.06f) best else PaperSize.PAGE
    }

    /** Small grayscale copy of a bitmap for detection. */
    fun grayOf(bitmap: Bitmap, maxSide: Int = 200): Triple<IntArray, Int, Int> {
        val scale = maxSide.toFloat() / max(bitmap.width, bitmap.height)
        val small = Bitmap.createScaledBitmap(bitmap, max(1, (bitmap.width * scale).roundToInt()), max(1, (bitmap.height * scale).roundToInt()), true)
        val px = IntArray(small.width * small.height); small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
        val g = IntArray(px.size) { val c = px[it]; (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 }
        val r = Triple(g, small.width, small.height); if (small !== bitmap) small.recycle(); return r
    }

    // ---------- page processing ----------
    /** [quad] = corners TL,TR,BR,BL normalised to the photo; [found] = false when the whole frame was kept. */
    class ScanResult(val page: Bitmap, val size: PaperSize, val quad: FloatArray, val found: Boolean, val fromLive: Boolean)
    val FULL_FRAME get() = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
    fun pixelQuad(q: FloatArray, w: Int, h: Int) = FloatArray(8) { if (it % 2 == 0) q[it] * w else q[it] * h }

    /**
     * Finds the page in the photo and makes the scan. If no edges are found there, [liveQuad]
     * (the yellow outline seen at the press, normalised to the photo) is used; else the whole frame.
     */
    fun scanPage(photo: Bitmap, liveQuad: FloatArray? = null): ScanResult {
        val (g, gw, gh) = grayOf(photo, 320)
        val found = detect(g, gw, gh)
        val quad: FloatArray; val fromLive: Boolean
        when {
            found != null -> {
                // Pull the corners in a hair so no strip of desk shows along the page edge.
                quad = found.pts.copyOf(); val cx = (quad[0] + quad[2] + quad[4] + quad[6]) / 4f; val cy = (quad[1] + quad[3] + quad[5] + quad[7]) / 4f
                for (i in 0..3) { quad[i * 2] += (cx - quad[i * 2]) * 0.012f; quad[i * 2 + 1] += (cy - quad[i * 2 + 1]) * 0.012f }
                fromLive = false
            }
            liveQuad != null && convex(pixelQuad(liveQuad, photo.width, photo.height)) -> { quad = liveQuad.copyOf(); fromLive = true }
            else -> return ScanResult(warpPage(photo, FULL_FRAME, PaperSize.PAGE), PaperSize.PAGE, FULL_FRAME, false, false)
        }
        val size = classify(pixelQuad(quad, photo.width, photo.height))
        return ScanResult(warpPage(photo, quad, size), size, quad, true, fromLive)
    }

    /** Cuts out the quadrilateral, straightens it to the paper's proportions, evens the light and sharpens. */
    fun warpPage(photo: Bitmap, quad: FloatArray, size: PaperSize): Bitmap {
        val src = pixelQuad(quad, photo.width, photo.height)
        val topW = dist(src, 0, 1); val botW = dist(src, 3, 2); val leftH = dist(src, 0, 3); val rightH = dist(src, 1, 2)
        var outW = max(topW, botW); var outH = max(leftH, rightH)
        if (size.snaps) { if (outH >= outW) outH = outW * size.ratio else outW = outH * size.ratio }
        val cap = 4000f / max(outW, outH); if (cap < 1f) { outW *= cap; outH *= cap }
        val w = max(1, outW.roundToInt()); val h = max(1, outH.roundToInt())
        val warped = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val m = Matrix(); m.setPolyToPoly(src, 0, floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat()), 0, 4)
        Canvas(warped).drawBitmap(photo, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        evenLight(warped, false)
        sharpen(warped, 1.1f)
        return warped
    }

    /**
     * Paper brightness around each point: the bright end (92nd percentile) of each block, smoothed.
     * Taking the bright end means text and lines never count as background, however dense they are.
     */
    private fun paperLight(b: Bitmap): Triple<FloatArray, Int, Int> {
        val w = b.width; val h = b.height
        val bs = max(12, min(w, h) / 28); val gw = (w + bs - 1) / bs; val gh = (h + bs - 1) / bs
        val grid = FloatArray(gw * gh); val row = IntArray(w); val hist = Array(gw) { IntArray(64) }
        for (gy in 0 until gh) {
            for (hh in hist) hh.fill(0)
            for (y in gy * bs until min(h, gy * bs + bs) step 2) {
                b.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w step 2) { val c = row[x]; hist[x / bs][((Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000) shr 2]++ }
            }
            for (gx in 0 until gw) { val hh = hist[gx]; val n = hh.sum(); var acc = 0; var v = 63; while (v > 0) { acc += hh[v]; if (acc >= n * 0.08f) break; v-- }; grid[gy * gw + gx] = (v * 4 + 2).toFloat() }
        }
        // Blocks that are all ink (big dark areas) borrow from brighter neighbours.
        repeat(2) { val copy = grid.copyOf(); for (gy in 0 until gh) for (gx in 0 until gw) { var m = copy[gy * gw + gx]; for (dy in -1..1) for (dx in -1..1) { val yy = gy + dy; val xx = gx + dx; if (yy in 0 until gh && xx in 0 until gw) m = max(m, copy[yy * gw + xx] * 0.97f) }; grid[gy * gw + gx] = m } }
        val smooth = grid.copyOf(); for (gy in 0 until gh) for (gx in 0 until gw) { var sum = 0f; var n = 0; for (dy in -1..1) for (dx in -1..1) { val yy = gy + dy; val xx = gx + dx; if (yy in 0 until gh && xx in 0 until gw) { sum += grid[yy * gw + xx]; n++ } }; smooth[gy * gw + gx] = sum / n }
        return Triple(smooth, gw, gh)
    }

    /** Divides out the paper's shading so the page is white; bw = grayscale "scan" with deep black text. */
    fun evenLight(b: Bitmap, bw: Boolean) {
        val w = b.width; val h = b.height
        val (grid, gw, gh) = paperLight(b); val bs = max(12, min(w, h) / 28)
        val px = IntArray(w)
        for (y in 0 until h) {
            b.getPixels(px, 0, w, 0, y, w, 1)
            val fy = ((y + .5f) / bs - .5f).coerceIn(0f, (gh - 1).toFloat()); val y0 = fy.toInt(); val y1 = min(gh - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = ((x + .5f) / bs - .5f).coerceIn(0f, (gw - 1).toFloat()); val x0 = fx.toInt(); val x1 = min(gw - 1, x0 + 1); val tx = fx - x0
                val top = grid[y0 * gw + x0] * (1 - tx) + grid[y0 * gw + x1] * tx; val bot = grid[y1 * gw + x0] * (1 - tx) + grid[y1 * gw + x1] * tx
                val bgL = max(40f, top * (1 - ty) + bot * ty)
                val c = px[x]
                if (bw) {
                    val l = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000f
                    val v = curve((l * 255f / bgL).roundToInt(), 0.30f, 0.90f, 1.35f); px[x] = Color.rgb(v, v, v)
                } else {
                    fun ch(v: Int) = curve((v * 255f / bgL).roundToInt(), 0.10f, 0.94f, 1.1f)
                    px[x] = Color.rgb(ch(Color.red(c)), ch(Color.green(c)), ch(Color.blue(c)))
                }
            }
            b.setPixels(px, 0, w, 0, y, w, 1)
        }
    }
    private fun curve(v: Int, black: Float, white: Float, gamma: Float): Int {
        val x = ((v / 255f - black) / (white - black)).coerceIn(0f, 1f)
        return (Math.pow(x.toDouble(), gamma.toDouble()) * 255).roundToInt().coerceIn(0, 255)
    }

    /** Unsharp mask so text edges are crisp; the blur is a true 2×2 average (exact halving), not a skipping resize. */
    fun sharpen(b: Bitmap, amount: Float) {
        val w = b.width; val h = b.height
        if (w < 4 || h < 4) return
        val half = Bitmap.createScaledBitmap(b, w / 2, h / 2, true)
        val blur = Bitmap.createScaledBitmap(half, w, h, true); half.recycle()
        val strip = 128; val px = IntArray(w * strip); val bp = IntArray(w * strip)
        var y = 0
        while (y < h) {
            val rows = min(strip, h - y)
            b.getPixels(px, 0, w, 0, y, w, rows); blur.getPixels(bp, 0, w, 0, y, w, rows)
            for (i in 0 until w * rows) {
                val c = px[i]; val k = bp[i]
                fun ch(a: Int, bb: Int) = (a + amount * (a - bb)).roundToInt().coerceIn(0, 255)
                px[i] = Color.rgb(ch(Color.red(c), Color.red(k)), ch(Color.green(c), Color.green(k)), ch(Color.blue(c), Color.blue(k)))
            }
            b.setPixels(px, 0, w, 0, y, w, rows); y += rows
        }
        blur.recycle()
    }

    /** Decodes a JPEG upright (EXIF orientation applied), limited to about [maxPixels]. */
    fun decodeUpright(file: java.io.File, maxPixels: Long = 16_000_000L): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1; while (bounds.outWidth.toLong() / sample * (bounds.outHeight / sample) > maxPixels) sample *= 2
        val raw = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true }) ?: return null
        val rotation = when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f }
        val flip = ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) == ExifInterface.ORIENTATION_FLIP_HORIZONTAL
        if (rotation == 0f && !flip) return raw
        val m = Matrix().apply { postRotate(rotation); if (flip) postScale(-1f, 1f) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }

    // ---------- session (pages waiting to be saved) ----------
    fun sessionDir(context: Context) = java.io.File(context.filesDir, "doc-session").apply { mkdirs() }
    fun sessionPages(context: Context): List<java.io.File> = sessionDir(context).listFiles { f -> f.name.startsWith("page-") && f.name.endsWith(".jpg") }?.sortedBy { it.name } ?: emptyList()
    fun keyOf(page: java.io.File) = page.name.split("-").getOrElse(1) { page.name }
    fun sourceOf(context: Context, page: java.io.File) = java.io.File(sessionDir(context), "src-${keyOf(page)}.jpg")
    fun quadOf(context: Context, page: java.io.File): FloatArray = try {
        java.io.File(sessionDir(context), "quad-${keyOf(page)}.txt").readText().trim().split(",").map { it.toFloat() }.toFloatArray().takeIf { it.size == 8 } ?: FULL_FRAME
    } catch (_: Exception) { FULL_FRAME }
    /** Stores the scan with its source photo and corners so the corners can be adjusted later. */
    fun savePage(context: Context, key: String, photo: Bitmap?, scan: ScanResult): java.io.File {
        val dir = sessionDir(context)
        photo?.let { p -> java.io.File(dir, "src-$key.jpg").outputStream().use { p.compress(Bitmap.CompressFormat.JPEG, 93, it) } }
        java.io.File(dir, "quad-$key.txt").writeText(scan.quad.joinToString(","))
        return java.io.File(dir, "page-$key-${scan.size.name}.jpg").also { f -> f.outputStream().use { scan.page.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
    }
    /** Re-cuts a page from its source photo with new corners; returns the new page file. */
    fun recrop(context: Context, page: java.io.File, quad: FloatArray): java.io.File? {
        val photo = decodeUpright(sourceOf(context, page)) ?: return null
        val size = classify(pixelQuad(quad, photo.width, photo.height))
        val scan = ScanResult(warpPage(photo, quad, size), size, quad, true, false)
        page.delete()
        val out = savePage(context, keyOf(page), null, scan); photo.recycle(); scan.page.recycle(); return out
    }
    fun sizeOf(page: java.io.File): PaperSize = PaperSize.entries.firstOrNull { page.name.contains("-${it.name}.") } ?: PaperSize.PAGE
    fun clearSession(context: Context) { sessionDir(context).listFiles()?.forEach { it.delete() } }

    // ---------- duplicate pages ----------
    const val SIG_W = 120
    const val SIG_H = 160
    /** Small blurred grey thumbnail at a fixed size, so two shots of the same page can be compared. */
    fun pageSignature(file: java.io.File): FloatArray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(file.absolutePath, o)
        if (o.outWidth <= 0) return null
        var sample = 1; while (o.outWidth / (sample * 2) >= 240 && o.outHeight / (sample * 2) >= 240) sample *= 2
        val b = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val sm = Bitmap.createScaledBitmap(b, SIG_W, SIG_H, true); if (sm !== b) b.recycle()
        val px = IntArray(SIG_W * SIG_H); sm.getPixels(px, 0, SIG_W, 0, 0, SIG_W, SIG_H); sm.recycle()
        return blurSig(FloatArray(px.size) { val c = px[it]; (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000f }, SIG_W, SIG_H)
    }
    fun blurSig(g: FloatArray, w: Int, h: Int): FloatArray = FloatArray(w * h) { i ->
        val x = i % w; val y = i / w; var sum = 0f; var n = 0
        for (dy in -1..1) for (dx in -1..1) { val xx = x + dx; val yy = y + dy; if (xx in 0 until w && yy in 0 until h) { sum += g[yy * w + xx]; n++ } }
        sum / n
    }
    /** Best normalised correlation of two signatures, allowing a small shift (the page is never framed exactly the same twice). */
    fun similarity(a: FloatArray, b: FloatArray, w: Int, h: Int, shift: Int = 5): Float {
        var best = -1f
        for (dy in -shift..shift) for (dx in -shift..shift) {
            var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0; var n = 0
            for (y in maxOf(0, dy) until minOf(h, h + dy)) for (x in maxOf(0, dx) until minOf(w, w + dx)) {
                val va = a[y * w + x].toDouble(); val vb = b[(y - dy) * w + (x - dx)].toDouble()
                sa += va; sb += vb; saa += va * va; sbb += vb * vb; sab += va * vb; n++
            }
            val cov = sab - sa * sb / n; val v1 = saa - sa * sa / n; val v2 = sbb - sb * sb / n
            if (v1 > 1e-6 && v2 > 1e-6) best = maxOf(best, (cov / kotlin.math.sqrt(v1 * v2)).toFloat())
        }
        return best
    }
    fun isSamePage(a: FloatArray, b: FloatArray) = similarity(a, b, SIG_W, SIG_H) > 0.92f
    /** How sharp a page is (energy of fine detail), to keep the better of two duplicate shots. */
    fun sharpness(file: java.io.File): Double {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(file.absolutePath, o)
        var sample = 1; while (o.outWidth / (sample * 2) >= 700) sample *= 2
        val b = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return 0.0
        val w = b.width; val h = b.height; val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h); b.recycle()
        val g = IntArray(px.size) { val c = px[it]; (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 }
        var sum = 0.0; var n = 0
        for (y in 1 until h - 1 step 2) for (x in 1 until w - 1 step 2) { val i = y * w + x; val lap = 4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]; sum += lap.toDouble() * lap; n++ }
        return if (n == 0) 0.0 else sum / n
    }
    /** The key of the page this one duplicates (it is skipped), or null. */
    fun dupOf(context: Context, page: java.io.File): String? = try { java.io.File(sessionDir(context), "dup-${keyOf(page)}.txt").takeIf { it.exists() }?.readText()?.trim() } catch (_: Exception) { null }
    fun markDuplicate(context: Context, skippedKey: String, keptKey: String) { java.io.File(sessionDir(context), "dup-$skippedKey.txt").writeText(keptKey) }
    fun clearDuplicate(context: Context, page: java.io.File) { java.io.File(sessionDir(context), "dup-${keyOf(page)}.txt").delete() }

    // ---------- export ----------
    enum class Output { PDF, LONG_IMAGE, PAGES }

    private fun loadForExport(page: java.io.File, bw: Boolean, maxLong: Int): Bitmap? {
        val src = decodeUpright(page) ?: return null
        val scale = min(1f, maxLong.toFloat() / max(src.width, src.height))
        val b = if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).roundToInt(), (src.height * scale).roundToInt(), true).also { src.recycle() } else src
        val out = if (b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, true).also { b.recycle() }
        if (bw) evenLight(out, true)
        return out
    }

    private fun insert(context: Context, collection: Uri, name: String, mime: String, path: String, write: (java.io.OutputStream) -> Unit): Uri? {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, path); put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val uri = context.contentResolver.insert(collection, values) ?: return null
        return try {
            context.contentResolver.openOutputStream(uri, "w")!!.use(write)
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null); uri
        } catch (e: Exception) { try { context.contentResolver.delete(uri, null, null) } catch (_: Exception) { }; null }
    }

    /** A name that is not used yet in that folder: base, base-2, base-3… (so Android never adds " (1)"). */
    fun uniqueBase(context: Context, base: String, output: Output): String {
        val (collection, path, probe) = when (output) {
            Output.PDF -> Triple(MediaStore.Files.getContentUri("external"), "Documents/Smart Cam/", { b: String -> "$b.pdf" })
            Output.LONG_IMAGE -> Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Smart Cam/Documents/", { b: String -> "$b.jpg" })
            Output.PAGES -> Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Smart Cam/Documents/", { b: String -> "$b-1.jpg" })
        }
        fun taken(name: String): Boolean = try {
            context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(name, path), null)?.use { it.count > 0 } ?: false
        } catch (_: Exception) { false }
        var candidate = base; var n = 2
        while (taken(probe(candidate)) && n < 1000) { candidate = "$base-$n"; n++ }
        return candidate
    }
    /** Makes a typed name safe for a file name (no slashes etc., no extension). */
    fun cleanName(typed: String, fallback: String): String {
        val t = typed.trim().replace(Regex("\\.(pdf|jpe?g)$", RegexOption.IGNORE_CASE), "").replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]+"), "-").trim('-', ' ', '.')
        return t.take(80).ifEmpty { fallback }
    }
    /** File name from the first words on the page: document-<date>-first-words. */
    fun suggestName(date: String, text: String): String {
        val stop = setOf("the", "and", "for", "with", "from", "this", "that", "your", "you", "are", "page", "date", "dear")
        val words = Regex("[\\p{L}\\p{N}]+").findAll(text).map { it.value }
            .filter { w -> (w.length >= 3 && w.any { it.isLetter() } && w.lowercase() !in stop) || (w.length >= 3 && w.all { it.isDigit() }) }
            .take(3).map { it.lowercase() }.toList()
        return (listOf("document", date) + words).joinToString("-").take(60).trimEnd('-')
    }

    class Exported(val uris: List<Uri>, val base: String)
    /** Saves the pages as <base>.pdf, <base>.jpg (long picture) or <base>-1.jpg, -2… (pages). */
    fun export(context: Context, pages: List<java.io.File>, output: Output, bw: Boolean, wantedBase: String): Exported {
        val base = uniqueBase(context, wantedBase, output)
        val saved = mutableListOf<Uri>()
        val imagePath = "Pictures/Smart Cam/Documents"
        when (output) {
            Output.PAGES -> pages.forEachIndexed { i, page ->
                val b = loadForExport(page, bw, 4000) ?: return@forEachIndexed
                insert(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "$base-${i + 1}.jpg", "image/jpeg", imagePath) { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }?.let(saved::add)
                b.recycle()
            }
            Output.LONG_IMAGE -> {
                // All pages one under another at a common width, within memory and JPEG limits.
                val dims = pages.mapNotNull { p -> BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(p.absolutePath, it) }.takeIf { it.outWidth > 0 }?.let { o -> val rot = when (ExifInterface(p.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) { ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> 90; else -> 0 }; if (rot == 90 || rot == 270) o.outHeight to o.outWidth else o.outWidth to o.outHeight } }
                if (dims.isEmpty()) return Exported(saved, base)
                val gap = 24
                val runtime = Runtime.getRuntime(); val budget = (runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())) / 3
                var width = 1400
                fun totalHeight(wd: Int) = dims.sumOf { (w, h) -> (h * wd.toFloat() / w).roundToInt() } + gap * (dims.size + 1)
                while (width > 400 && (width.toLong() * totalHeight(width) * 4 > budget || totalHeight(width) > 60000)) width -= 100
                val long = Bitmap.createBitmap(width + gap * 2, totalHeight(width), Bitmap.Config.ARGB_8888)
                val canvas = Canvas(long); canvas.drawColor(0xFFE6E8EC.toInt())
                var y = gap
                for (page in pages) {
                    val b = loadForExport(page, bw, max(width * 2, 1600)) ?: continue
                    val h = (b.height * width.toFloat() / b.width).roundToInt()
                    canvas.drawBitmap(b, null, android.graphics.Rect(gap, y, gap + width, y + h), Paint(Paint.FILTER_BITMAP_FLAG)); b.recycle()
                    y += h + gap
                }
                insert(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "$base.jpg", "image/jpeg", imagePath) { long.compress(Bitmap.CompressFormat.JPEG, 92, it) }?.let(saved::add)
                long.recycle()
            }
            Output.PDF -> {
                val pdf = PdfDocument()
                try {
                    pages.forEachIndexed { i, page ->
                        val b = loadForExport(page, bw, 1900) ?: return@forEachIndexed
                        val size = sizeOf(page)
                        var pw = if (size.snaps) size.widthPt else 595; var ph = if (size.snaps) size.heightPt else (595f * b.height / b.width).roundToInt()
                        if ((b.width > b.height) != (pw > ph)) { val t = pw; pw = ph; ph = t }
                        val p = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
                        p.canvas.drawColor(Color.WHITE)
                        val s = min(pw.toFloat() / b.width, ph.toFloat() / b.height); val dw = b.width * s; val dh = b.height * s
                        p.canvas.drawBitmap(b, null, android.graphics.RectF((pw - dw) / 2, (ph - dh) / 2, (pw + dw) / 2, (ph + dh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                        pdf.finishPage(p); b.recycle()
                    }
                    val files = MediaStore.Files.getContentUri("external")
                    (insert(context, files, "$base.pdf", "application/pdf", "Documents/Smart Cam") { pdf.writeTo(it) }
                        ?: insert(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, "$base.pdf", "application/pdf", "Download/Smart Cam") { pdf.writeTo(it) })?.let(saved::add)
                } finally { pdf.close() }
            }
        }
        return Exported(saved, base)
    }
}

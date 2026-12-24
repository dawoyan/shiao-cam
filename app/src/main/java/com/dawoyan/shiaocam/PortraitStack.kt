package com.dawoyan.shiaocam

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Portrait stack: the maths that turns a burst of shots of a person into one cleaner portrait.
 *
 * People move a little between shots, so lining up the whole frame (as Ultra does) is not enough: here every small
 * tile finds its own position in the other shots, and a shot is left out wherever it still disagrees with the best
 * one (a blink, a turned head, a passer-by), so there are no double eyes or ghosts.
 * No Android classes in this file, so it runs in plain unit tests. Decoding and saving are in [PortraitStacker].
 */
object PortraitStack {
    /** Brightness (0–255) of a whole shot at reduced size. */
    class Luma(val g: ByteArray, val w: Int, val h: Int) {
        fun at(x: Int, y: Int) = g[y * w + x].toInt() and 255
    }
    /** How good one shot is: open eyes 0–1 (null = no face or unknown) and sharpness of the face (or of the frame). */
    class Score(val eyesOpen: Float?, val sharpness: Double)
    /** Where each tile of the best shot is found in another shot, in pixels of the analysed (reduced) size. */
    class Field(val cols: Int, val rows: Int, val dx: FloatArray, val dy: FloatArray)
    /** Reads ARGB pixels of the rectangle x, y, w, h; the rectangle is always inside the picture. */
    fun interface Pixels { fun read(x: Int, y: Int, w: Int, h: Int): IntArray }

    const val TILE = 32
    private const val WINDOW = 48

    /** The shot everything else is merged into: eyes open first, then the sharpest. */
    fun pickBest(scores: List<Score>): Int {
        val open = scores.mapNotNull { it.eyesOpen }.maxOrNull()
        val good = scores.indices.filter { i -> open == null || (scores[i].eyesOpen ?: -1f) >= min(0.7f, open - 0.1f) }
        return good.maxByOrNull { scores[it].sharpness } ?: 0
    }
    /** Best shot first, then the others; clearly blurrier shots are dropped, they would only soften the face. */
    fun order(scores: List<Score>): List<Int> {
        if (scores.isEmpty()) return emptyList()
        val best = pickBest(scores)
        return listOf(best) + scores.indices.filter { it != best && scores[it].sharpness >= scores[best].sharpness * 0.6 }
    }

    /** Edge strength inside a rectangle; higher = sharper. */
    fun sharpness(l: Luma, x0: Int = 0, y0: Int = 0, x1: Int = l.w, y1: Int = l.h): Double {
        val left = max(1, x0); val top = max(1, y0); val right = min(l.w - 1, x1); val bottom = min(l.h - 1, y1)
        var sum = 0.0; var n = 0
        // 2×2 averages, so that noise in a dark shot does not count as detail.
        fun box(x: Int, y: Int) = l.at(x, y) + l.at(x - 1, y) + l.at(x, y - 1) + l.at(x - 1, y - 1)
        for (y in top + 2 until bottom - 2 step 2) for (x in left + 2 until right - 2 step 2) {
            val e = 4 * box(x, y) - box(x - 2, y) - box(x + 2, y) - box(x, y - 2) - box(x, y + 2)
            sum += e.toDouble() * e; n++
        }
        return if (n == 0) 0.0 else sum / n
    }

    private fun shrink(l: Luma, k: Int): Luma {
        val w = max(1, l.w / k); val h = max(1, l.h / k); val out = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0
            for (yy in y * k until min(l.h, y * k + k)) for (xx in x * k until min(l.w, x * k + k)) s += l.at(xx, yy)
            out[y * w + x] = (s / (k * k)).toByte()
        }
        return Luma(out, w, h)
    }
    /** Mean brightness difference of a window centred at cx, cy when the other shot is shifted by dx, dy. */
    private fun cost(a: Luma, b: Luma, cx: Int, cy: Int, half: Int, dx: Int, dy: Int, step: Int): Float {
        var sum = 0; var n = 0
        val ys = max(0, max(cy - half, -dy)); val ye = min(a.h, min(cy + half, b.h - dy))
        val xs = max(0, max(cx - half, -dx)); val xe = min(a.w, min(cx + half, b.w - dx))
        var y = ys
        while (y < ye) { var x = xs; while (x < xe) { sum += abs(a.at(x, y) - b.at(x + dx, y + dy)); n++; x += step }; y += step }
        return if (n < 16) Float.MAX_VALUE else sum.toFloat() / n
    }

    /** Finds every tile of [ref] in [other]: whole frame first, then roughly per tile, then precisely. */
    fun align(ref: Luma, other: Luma): Field {
        require(ref.w == other.w && ref.h == other.h)
        val ra = shrink(ref, 4); val rb = shrink(other, 4); val ta = shrink(ra, 4); val tb = shrink(rb, 4)
        // Whole frame at 1/16 size: hand shake up to about 8 % of the picture.
        val reach = max(2, ta.w * 8 / 100); var gx = 0; var gy = 0; var gc = Float.MAX_VALUE
        for (dy in -reach..reach) for (dx in -reach..reach) {
            val c = cost(ta, tb, ta.w / 2, ta.h / 2, max(ta.w, ta.h), dx, dy, 1) + 0.02f * (abs(dx) + abs(dy))
            if (c < gc) { gc = c; gx = dx; gy = dy }
        }
        val cols = (ref.w + TILE - 1) / TILE; val rows = (ref.h + TILE - 1) / TILE
        // Each tile at 1/4 size, up to 6 steps (24 analysed pixels) away from the frame's own shift.
        val rx = IntArray(cols * rows); val ry = IntArray(cols * rows)
        for (r in 0 until rows) for (c in 0 until cols) {
            val cx = min(ra.w - 1, (c * TILE + TILE / 2) / 4); val cy = min(ra.h - 1, (r * TILE + TILE / 2) / 4)
            var best = Float.MAX_VALUE; var bx = gx * 4; var by = gy * 4
            for (dy in gy * 4 - 6..gy * 4 + 6) for (dx in gx * 4 - 6..gx * 4 + 6) {
                // The small extra cost keeps plain areas (a wall, a cheek) from following the noise.
                val s = cost(ra, rb, cx, cy, 10, dx, dy, 1) + 0.12f * (abs(dx - gx * 4) + abs(dy - gy * 4))
                if (s < best) { best = s; bx = dx; by = dy }
            }
            rx[r * cols + c] = bx; ry[r * cols + c] = by
        }
        // A single tile that disagrees with all its neighbours is a wrong match: take the middle value of 3×3.
        val mx = median(rx, cols, rows); val my = median(ry, cols, rows)
        val fx = FloatArray(cols * rows); val fy = FloatArray(cols * rows)
        val costs = FloatArray(11 * 11)
        for (r in 0 until rows) for (c in 0 until cols) {
            val i = r * cols + c
            val cx = min(ref.w - 1, c * TILE + TILE / 2); val cy = min(ref.h - 1, r * TILE + TILE / 2)
            var best = Float.MAX_VALUE; var at = 60
            for (k in 0 until 121) {
                val dx = k % 11 - 5; val dy = k / 11 - 5
                costs[k] = cost(ref, other, cx, cy, WINDOW / 2, mx[i] * 4 + dx, my[i] * 4 + dy, 2)
                val s = costs[k] + 0.03f * (abs(dx) + abs(dy))
                if (s < best) { best = s; at = k }
            }
            val dx = at % 11; val dy = at / 11
            // Fraction of a pixel from the neighbours' costs.
            fun part(lo: Float, mid: Float, hi: Float): Float { val d = lo - 2 * mid + hi; return if (lo == Float.MAX_VALUE || hi == Float.MAX_VALUE || d <= 1e-3f) 0f else ((lo - hi) / (2 * d)).coerceIn(-0.5f, 0.5f) }
            fx[i] = mx[i] * 4f + dx - 5 + if (dx in 1..9) part(costs[at - 1], costs[at], costs[at + 1]) else 0f
            fy[i] = my[i] * 4f + dy - 5 + if (dy in 1..9) part(costs[at - 11], costs[at], costs[at + 11]) else 0f
        }
        return Field(cols, rows, fx, fy)
    }
    private fun median(v: IntArray, cols: Int, rows: Int): IntArray {
        val out = IntArray(v.size); val b = IntArray(9)
        for (r in 0 until rows) for (c in 0 until cols) {
            var n = 0
            for (y in max(0, r - 1)..min(rows - 1, r + 1)) for (x in max(0, c - 1)..min(cols - 1, c + 1)) b[n++] = v[y * cols + x]
            java.util.Arrays.sort(b, 0, n); out[r * cols + c] = b[n / 2]
        }
        return out
    }

    private fun red(c: Int) = c shr 16 and 255
    private fun green(c: Int) = c shr 8 and 255
    private fun blue(c: Int) = c and 255

    /** Noise of one colour channel, from neighbouring pixels in the calm half of the middle of the shot. */
    fun noise(px: IntArray, w: Int, h: Int): Float {
        val hist = IntArray(256); var n = 0
        for (y in 0 until h) for (x in 0 until w - 1) { hist[abs(green(px[y * w + x + 1]) - green(px[y * w + x]))]++; n++ }
        var seen = 0; var median = 0
        while (median < 255) { seen += hist[median]; if (seen * 2 >= n) break; median++ }
        return (1.4826f * median / 1.414f).coerceIn(2f, 25f)
    }

    /**
     * Merges [others] into [ref], strip by strip, and hands each finished strip to [write] (y, rows, pixels).
     * [scale] = output pixels per analysed pixel of the fields. Returns how much of the picture used at least 2 shots.
     */
    fun merge(w: Int, h: Int, ref: Pixels, others: List<Pair<Pixels, Field>>, scale: Float, sigma: Float, write: (Int, Int, IntArray) -> Unit): Float {
        val strip = 128; val lo = 1.1f * sigma; val hi = 2.4f * sigma
        val acc = FloatArray(w * strip * 3); val sum = FloatArray(w * strip)
        val warped = IntArray(w * strip); val valid = BooleanArray(w * strip); val sx = IntArray(w); val sy = IntArray(w)
        val diff = Array(3) { IntArray(w * strip) }
        var stacked = 0L; var y0 = 0
        while (y0 < h) {
            val rows = min(strip, h - y0); val n = w * rows
            val rp = ref.read(0, y0, w, rows)
            for (i in 0 until n) { val c = rp[i]; acc[i * 3] = red(c).toFloat(); acc[i * 3 + 1] = green(c).toFloat(); acc[i * 3 + 2] = blue(c).toFloat(); sum[i] = 1f }
            for ((pixels, f) in others) {
                // Rows of the other shot this strip can need.
                val r0 = max(0, ((y0 / scale) / TILE - 1).toInt()); val r1 = min(f.rows - 1, (((y0 + rows) / scale) / TILE + 1).toInt())
                var lowest = Float.MAX_VALUE; var highest = -Float.MAX_VALUE
                for (i in r0 * f.cols until (r1 + 1) * f.cols) { lowest = min(lowest, f.dy[i]); highest = max(highest, f.dy[i]) }
                val top = (y0 + (lowest * scale).toInt() - 2).coerceIn(0, h - 1); val bottom = (y0 + rows + (highest * scale).toInt() + 2).coerceIn(top + 1, h)
                val op = pixels.read(0, top, w, bottom - top)
                for (y in 0 until rows) {
                    offsets(f, y0 + y, w, scale, sx, sy)
                    for (x in 0 until w) {
                        val i = y * w + x; val ox = x + sx[x]; val oy = y0 + y + sy[x] - top
                        valid[i] = ox in 0 until w && oy in 0 until bottom - top
                        val c = if (valid[i]) op[oy * w + ox] else rp[i]
                        warped[i] = c; diff[0][i] = red(c) - red(rp[i]); diff[1][i] = green(c) - green(rp[i]); diff[2][i] = blue(c) - blue(rp[i])
                    }
                }
                // Agreement is judged on 3×3 averages: noise cancels out there, a real change does not.
                for (y in 0 until rows) {
                    val ya = max(0, y - 1); val yb = min(rows - 1, y + 1)
                    for (x in 0 until w) {
                        val i = y * w + x; if (!valid[i]) continue
                        val xa = max(0, x - 1); val xb = min(w - 1, x + 1); val count = (yb - ya + 1) * (xb - xa + 1)
                        var worst = 0
                        for (ch in 0..2) { val d = diff[ch]; var s = 0; for (yy in ya..yb) for (xx in xa..xb) s += d[yy * w + xx]; worst = max(worst, abs(s)) }
                        val d = worst.toFloat() / count
                        val weight = if (d <= lo) 1f else if (d >= hi) 0f else (hi - d) / (hi - lo)
                        if (weight > 0f) { val c = warped[i]; acc[i * 3] += red(c) * weight; acc[i * 3 + 1] += green(c) * weight; acc[i * 3 + 2] += blue(c) * weight; sum[i] += weight }
                    }
                }
            }
            for (i in 0 until n) {
                val s = sum[i]; if (s >= 1.9f) stacked++
                rp[i] = (255 shl 24) or ((acc[i * 3] / s).roundToInt() shl 16) or ((acc[i * 3 + 1] / s).roundToInt() shl 8) or (acc[i * 3 + 2] / s).roundToInt()
            }
            write(y0, rows, rp); y0 += rows
        }
        return stacked.toFloat() / (w.toLong() * h)
    }
    /** Shift of every pixel in one output row, blended smoothly between tile centres. */
    private fun offsets(f: Field, y: Int, w: Int, scale: Float, sx: IntArray, sy: IntArray) {
        val ty = ((y + .5f) / scale / TILE - .5f).coerceIn(0f, f.rows - 1f); val r = min(ty.toInt(), max(0, f.rows - 2)); val r2 = min(r + 1, f.rows - 1); val v = ty - r
        for (x in 0 until w) {
            val tx = ((x + .5f) / scale / TILE - .5f).coerceIn(0f, f.cols - 1f); val c = min(tx.toInt(), max(0, f.cols - 2)); val c2 = min(c + 1, f.cols - 1); val u = tx - c
            fun mix(a: FloatArray) = ((a[r * f.cols + c] * (1 - u) + a[r * f.cols + c2] * u) * (1 - v) + (a[r2 * f.cols + c] * (1 - u) + a[r2 * f.cols + c2] * u) * v) * scale
            sx[x] = mix(f.dx).roundToInt(); sy[x] = mix(f.dy).roundToInt()
        }
    }
}

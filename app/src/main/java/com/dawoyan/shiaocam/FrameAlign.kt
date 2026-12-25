package com.dawoyan.shiaocam

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Lines one hand-held shot up with another for the stack brush. Only clear details (corners) have a say, so a blank
 * wall cannot outvote the objects in front of it, and most of them must agree on one movement of the camera.
 * When they do not, the answer is null: a wrong position would ruin the photo. No Android classes in this file.
 */
object FrameAlign {
    /** For a point of the base, where the same thing is in the other shot. Works in pixels of a [w]×[h] picture. */
    class Map internal constructor(private val w: Int, private val h: Int, private val a: Float, private val b: Float, private val tx: Float, private val ty: Float, private val cols: Int, private val rows: Int, private val rx: FloatArray, private val ry: FloatArray) {
        fun x(x: Float, y: Float) = a * x - b * y + tx + local(rx, x, y)
        fun y(x: Float, y: Float) = b * x + a * y + ty + local(ry, x, y)
        private fun local(v: FloatArray, x: Float, y: Float): Float {
            val gx = (x / CELL - .5f).coerceIn(0f, cols - 1f); val gy = (y / CELL - .5f).coerceIn(0f, rows - 1f)
            val c = min(gx.toInt(), max(0, cols - 2)); val r = min(gy.toInt(), max(0, rows - 2)); val c2 = min(c + 1, cols - 1); val r2 = min(r + 1, rows - 1); val u = gx - c; val t = gy - r
            return (v[r * cols + c] * (1 - u) + v[r * cols + c2] * u) * (1 - t) + (v[r2 * cols + c] * (1 - u) + v[r2 * cols + c2] * u) * t
        }
        /** The other shot redrawn in the position of the base. Where it shows nothing the result is transparent. [src] is [sw]×[sh]. */
        fun warp(src: IntArray, sw: Int, sh: Int): IntArray {
            val out = IntArray(sw * sh); val kx = sw.toFloat() / w; val ky = sh.toFloat() / h
            for (yy in 0 until sh) for (xx in 0 until sw) {
                val px = (xx + .5f) / kx; val py = (yy + .5f) / ky
                val fx = x(px, py) * kx - .5f; val fy = y(px, py) * ky - .5f
                if (fx < -.5f || fy < -.5f || fx > sw - .5f || fy > sh - .5f) continue
                val cx = fx.coerceIn(0f, sw - 1f); val cy = fy.coerceIn(0f, sh - 1f)
                val ix = cx.toInt(); val iy = cy.toInt(); val x2 = min(ix + 1, sw - 1); val y2 = min(iy + 1, sh - 1); val u = cx - ix; val t = cy - iy
                val p = src[iy * sw + ix]; val q = src[iy * sw + x2]; val r = src[y2 * sw + ix]; val s = src[y2 * sw + x2]
                fun ch(n: Int) = (((p shr n and 255) * (1 - u) + (q shr n and 255) * u) * (1 - t) + ((r shr n and 255) * (1 - u) + (s shr n and 255) * u) * t).roundToInt()
                out[yy * sw + xx] = (255 shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
            return out
        }
    }
    private class Match(val x: Float, val y: Float, val ox: Float, val oy: Float)
    private class Model(val a: Float, val b: Float, val tx: Float, val ty: Float) {
        fun error(m: Match) = hypot(a * m.x - b * m.y + tx - m.ox, b * m.x + a * m.y + ty - m.oy)
        val sane get() = hypot(a, b) in .88f..1.14f && abs(atan2(b, a)) < .15f
    }

    /** Long side of the pictures given to [align]. */
    const val SIDE = 640
    private const val CELL = 32
    private const val HALF = 8

    fun align(base: PortraitStack.Luma, other: PortraitStack.Luma): Map? {
        require(base.w == other.w && base.h == other.h) { "Frames have different sizes" }
        val w = base.w; val h = base.h
        val a = smooth(base); val b = smooth(other)
        val corners = corners(a, w, h)
        // Nothing to go by in the whole picture (sky, plain wall): then a shift cannot be seen either.
        if (corners.size < 8) return if (corners(b, w, h).size < 8) map(w, h, Model(1f, 0f, 0f, 0f), emptyList()) else null
        var best: Model? = null; var bestIn = emptyList<Match>(); var bestAll = emptyList<Match>()
        for ((dx, dy) in guesses(a, b, w, h)) {
            val matches = corners.mapNotNull { (x, y) -> match(a, b, w, h, x, y, dx, dy) }
            val (model, inside) = fit(matches) ?: continue
            if (inside.size > bestIn.size) { best = model; bestIn = inside; bestAll = matches }
        }
        val model = best ?: return null
        if (bestIn.size < 8 || bestIn.size < bestAll.size * .35f || bestIn.size < corners.size * .15f) return null
        return map(w, h, model, bestAll)
    }

    private fun smooth(l: PortraitStack.Luma): FloatArray {
        val w = l.w; val h = l.h; val t = FloatArray(w * h); val o = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) t[y * w + x] = (l.at(max(0, x - 1), y) + 2 * l.at(x, y) + l.at(min(w - 1, x + 1), y)) / 4f
        for (y in 0 until h) for (x in 0 until w) o[y * w + x] = (t[max(0, y - 1) * w + x] + 2 * t[y * w + x] + t[min(h - 1, y + 1) * w + x]) / 4
        return o
    }
    /** The clearest corner of every small square; plain areas and straight edges give none. */
    private fun corners(g: FloatArray, w: Int, h: Int): List<Pair<Int, Int>> {
        val m = HALF + 2; val step = max(12, max(w, h) / 32); val found = mutableListOf<Triple<Int, Int, Float>>()
        if (w <= 2 * m + 4 || h <= 2 * m + 4) return emptyList()
        val xx = FloatArray(w * h); val yy = FloatArray(w * h); val xy = FloatArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; val gx = (g[i + 1] - g[i - 1]) / 2; val gy = (g[i + w] - g[i - w]) / 2; xx[i] = gx * gx; yy[i] = gy * gy; xy[i] = gx * gy }
        for (cy in m until h - m step step) for (cx in m until w - m step step) {
            var best = 0f; var bx = 0; var by = 0
            for (y in cy until min(h - m, cy + step) step 2) for (x in cx until min(w - m, cx + step) step 2) {
                var p = 0f; var q = 0f; var r = 0f
                for (v in y - 3..y + 3) for (u in x - 3..x + 3) { val i = v * w + u; p += xx[i]; q += yy[i]; r += xy[i] }
                val s = (p + q - sqrt((p - q) * (p - q) + 4 * r * r)) / 2 / 49
                if (s > best) { best = s; bx = x; by = y }
            }
            if (best > 3f) found.add(Triple(bx, by, best))
        }
        return found.sortedByDescending { it.third }.take(260).map { it.first to it.second }
    }
    /** The few most likely shifts of the whole frame, from its edges at small size. */
    private fun guesses(a: FloatArray, b: FloatArray, w: Int, h: Int): List<Pair<Int, Int>> {
        val k = max(1, max(w, h) / 90); val sw = w / k; val sh = h / k
        fun edges(g: FloatArray): FloatArray {
            val o = FloatArray(sw * sh)
            for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; val sx = x / k; val sy = y / k; if (sx < sw && sy < sh) o[sy * sw + sx] += min(40f, max(0f, abs(g[i + 1] - g[i - 1]) + abs(g[i + w] - g[i - w]) - 6f)) / (k * k) }
            return o
        }
        val ea = edges(a); val eb = edges(b); val rx = sw * 3 / 10; val ry = sh * 3 / 10
        val scored = mutableListOf<Triple<Int, Int, Float>>()
        for (dy in -ry..ry) for (dx in -rx..rx) {
            var sa = 0f; var sb = 0f; var saa = 0f; var sbb = 0f; var sab = 0f; var n = 0
            for (y in max(0, -dy) until min(sh, sh - dy)) for (x in max(0, -dx) until min(sw, sw - dx)) { val p = ea[y * sw + x]; val q = eb[(y + dy) * sw + x + dx]; sa += p; sb += q; saa += p * p; sbb += q * q; sab += p * q; n++ }
            val va = saa - sa * sa / n; val vb = sbb - sb * sb / n
            scored.add(Triple(dx, dy, if (va <= 1e-3f || vb <= 1e-3f) -1f else (sab - sa * sb / n) / sqrt(va * vb)))
        }
        val top = mutableListOf(0 to 0)
        for ((dx, dy, _) in scored.sortedByDescending { it.third }) { if (top.none { abs(it.first - dx) <= 1 && abs(it.second - dy) <= 1 }) top.add(dx to dy); if (top.size == 6) break }
        return top.map { it.first * k to it.second * k }
    }
    private fun ncc(a: FloatArray, b: FloatArray, w: Int, ax: Int, ay: Int, bx: Int, by: Int, step: Int): Float {
        var sa = 0f; var sb = 0f; var saa = 0f; var sbb = 0f; var sab = 0f; var n = 0
        var v = -HALF
        while (v <= HALF) { var u = -HALF; while (u <= HALF) { val p = a[(ay + v) * w + ax + u]; val q = b[(by + v) * w + bx + u]; sa += p; sb += q; saa += p * p; sbb += q * q; sab += p * q; n++; u += step }; v += step }
        val va = saa - sa * sa / n; val vb = sbb - sb * sb / n
        return if (va < n || vb < n) -1f else (sab - sa * sb / n) / sqrt(va * vb)
    }
    private fun match(a: FloatArray, b: FloatArray, w: Int, h: Int, x: Int, y: Int, dx: Int, dy: Int): Match? {
        fun score(ox: Int, oy: Int, step: Int) = if (ox < HALF || oy < HALF || ox >= w - HALF || oy >= h - HALF) -1f else ncc(a, b, w, x, y, ox, oy, step)
        val reach = max(8, max(w, h) * 22 / SIDE); var best = -1f; var bx = 0; var by = 0
        for (v in -reach..reach step 2) for (u in -reach..reach step 2) { val s = score(x + dx + u, y + dy + v, 2); if (s > best) { best = s; bx = x + dx + u; by = y + dy + v } }
        if (best < .5f) return null
        best = -1f; val cx = bx; val cy = by
        for (v in -2..2) for (u in -2..2) { val s = score(cx + u, cy + v, 1); if (s > best) { best = s; bx = cx + u; by = cy + v } }
        if (best < .75f) return null
        fun part(lo: Float, hi: Float): Float { val d = lo - 2 * best + hi; return if (lo < 0 || hi < 0 || d > -1e-4f) 0f else ((lo - hi) / (2 * d)).coerceIn(-.5f, .5f) }
        return Match(x + .5f, y + .5f, bx + .5f + part(score(bx - 1, by, 1), score(bx + 1, by, 1)), by + .5f + part(score(bx, by - 1, 1), score(bx, by + 1, 1)))
    }
    /** The camera movement (shift, small turn, small zoom) that most details agree on. */
    private fun fit(all: List<Match>): Pair<Model, List<Match>>? {
        if (all.size < 6) return null
        val rnd = java.util.Random(11); var best: List<Match> = emptyList()
        repeat(500) {
            val p = all[rnd.nextInt(all.size)]; val q = all[rnd.nextInt(all.size)]
            if (hypot(p.x - q.x, p.y - q.y) < 30) return@repeat
            val m = solve(listOf(p, q)) ?: return@repeat; if (!m.sane) return@repeat
            val inside = all.filter { m.error(it) < 3f }; if (inside.size > best.size) best = inside
        }
        if (best.size < 6) return null
        var model = solve(best) ?: return null
        repeat(4) { val inside = all.filter { model.error(it) < 2.5f }; if (inside.size >= 6) { best = inside; model = solve(inside) ?: model } }
        return if (model.sane) model to best else null
    }
    private fun solve(m: List<Match>): Model? {
        val n = m.size; var cx = 0.0; var cy = 0.0; var ox = 0.0; var oy = 0.0
        for (p in m) { cx += p.x; cy += p.y; ox += p.ox; oy += p.oy }; cx /= n; cy /= n; ox /= n; oy /= n
        var s = 0.0; var c = 0.0; var d = 0.0
        for (p in m) { val x = p.x - cx; val y = p.y - cy; val u = p.ox - ox; val v = p.oy - oy; c += x * u + y * v; s += x * v - y * u; d += x * x + y * y }
        if (d < 1e-3) return null
        val a = c / d; val b = s / d
        return Model(a.toFloat(), b.toFloat(), (ox - a * cx + b * cy).toFloat(), (oy - b * cx - a * cy).toFloat())
    }
    /** Near things move a little more than far ones: nearby details bend the map by a few pixels, moved objects do not. */
    private fun map(w: Int, h: Int, m: Model, matches: List<Match>): Map {
        val cols = max(1, (w + CELL - 1) / CELL); val rows = max(1, (h + CELL - 1) / CELL); val rx = FloatArray(cols * rows); val ry = FloatArray(cols * rows)
        val near = matches.filter { m.error(it) < 9f }
        for (r in 0 until rows) for (c in 0 until cols) {
            val x = (c + .5f) * CELL; val y = (r + .5f) * CELL; var sw = .6f; var sx = 0f; var sy = 0f
            for (p in near) { val d = (p.x - x) * (p.x - x) + (p.y - y) * (p.y - y); if (d > 22000f) continue; val g = exp(-d / 2400f); sw += g; sx += g * (p.ox - (m.a * p.x - m.b * p.y + m.tx)); sy += g * (p.oy - (m.b * p.x + m.a * p.y + m.ty)) }
            rx[r * cols + c] = sx / sw; ry[r * cols + c] = sy / sw
        }
        return Map(w, h, m.a, m.b, m.tx, m.ty, cols, rows, rx, ry)
    }
}

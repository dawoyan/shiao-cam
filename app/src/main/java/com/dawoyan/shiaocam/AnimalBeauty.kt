package com.dawoyan.shiaocam

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Beauty for animals, the opposite of beauty for people: fur is made clearer instead of smoothed, dark fur shows its
 * structure while black stays black, colours get a little richer and the eyes brighter. Nothing is moved or resized.
 * No Android classes in this file.
 */
object AnimalBeauty {
    fun interface Read { fun rows(x: Int, y: Int, w: Int, h: Int): IntArray }
    fun interface Write { fun rows(x: Int, y: Int, w: Int, h: Int, px: IntArray) }
    /** Eyes in picture pixels: x, y, radius of the soft area. */
    class Eye(val x: Float, val y: Float, val r: Float)

    private class Base(val v: FloatArray, val w: Int, val h: Int, val k: Int) {
        fun at(x: Int, y: Int): Float {
            val fx = ((x + .5f) / k - .5f).coerceIn(0f, w - 1f); val fy = ((y + .5f) / k - .5f).coerceIn(0f, h - 1f)
            val ix = min(fx.toInt(), max(0, w - 2)); val iy = min(fy.toInt(), max(0, h - 2)); val x2 = min(ix + 1, w - 1); val y2 = min(iy + 1, h - 1); val u = fx - ix; val t = fy - iy
            return (v[iy * w + ix] * (1 - u) + v[iy * w + x2] * u) * (1 - t) + (v[y2 * w + ix] * (1 - u) + v[y2 * w + x2] * u) * t
        }
    }
    private fun lum(c: Int) = (c shr 16 and 255) * .299f + (c shr 8 and 255) * .587f + (c and 255) * .114f
    private fun smooth(b: Base): Base {
        val o = FloatArray(b.v.size)
        for (y in 0 until b.h) for (x in 0 until b.w) { var s = 0f; var n = 0; for (yy in max(0, y - 1)..min(b.h - 1, y + 1)) for (xx in max(0, x - 1)..min(b.w - 1, x + 1)) { s += b.v[yy * b.w + xx]; n++ }; o[y * b.w + x] = s / n }
        return Base(o, b.w, b.h, b.k)
    }

    /**
     * Improves the animal inside [left], [top], [right], [bottom]. [people] = faces (l,t,r,b) that must stay as they are.
     * [strength] 0–100.
     */
    fun apply(left: Int, top: Int, right: Int, bottom: Int, eyes: List<Eye>, people: List<FloatArray>, strength: Int, read: Read, write: Write) {
        val w = right - left; val h = bottom - top; val s = strength.coerceIn(0, 100) / 100f
        if (w < 24 || h < 24 || s <= 0f) return
        // Two blurred versions: a fine one (single hairs stand out against it) and a coarse one (shape and light).
        val side = max(w, h); val k1 = max(2, side / 450); val k2 = k1 * max(4, side / 45 / k1)
        fun base(k: Int): Base = Base(FloatArray(((w + k - 1) / k) * ((h + k - 1) / k)), (w + k - 1) / k, (h + k - 1) / k, k)
        val b1 = base(k1); val b2 = base(k2); val n1 = IntArray(b1.v.size); val n2 = IntArray(b2.v.size)
        val strip = 64; var y0 = 0
        while (y0 < h) {
            val rows = min(strip, h - y0); val px = read.rows(left, top + y0, w, rows)
            for (y in 0 until rows) for (x in 0 until w) { val l = lum(px[y * w + x]); val i1 = (y0 + y) / k1 * b1.w + x / k1; b1.v[i1] += l; n1[i1]++; val i2 = (y0 + y) / k2 * b2.w + x / k2; b2.v[i2] += l; n2[i2]++ }
            y0 += rows
        }
        for (i in n1.indices) b1.v[i] /= n1[i]; for (i in n2.indices) b2.v[i] /= n2[i]
        val fine = smooth(b1); val coarse = smooth(b2)
        y0 = 0
        while (y0 < h) {
            val rows = min(strip, h - y0); val px = read.rows(left, top + y0, w, rows)
            for (y in 0 until rows) {
                val yy = y0 + y; val v = abs((yy + .5f) / h * 2 - 1)
                for (x in 0 until w) {
                    val u = abs((x + .5f) / w * 2 - 1)
                    // Fades out towards the edge of the box, so no border shows.
                    var m = min(1f, (1 - max(u, v)) / .18f) * min(1f, max(0f, 1.32f - sqrt(u * u + v * v)) / .25f)
                    for (p in people) { val ex = (left + x - (p[0] + p[2]) / 2) / ((p[2] - p[0]) * .75f); val ey = (top + yy - (p[1] + p[3]) / 2) / ((p[3] - p[1]) * .75f); m *= ((sqrt(ex * ex + ey * ey) - .96f) / .25f).coerceIn(0f, 1f) }
                    if (m <= 0f) continue
                    var eye = 0f
                    for (e in eyes) { val dx = left + x - e.x; val dy = top + yy - e.y; val q = 1 - (dx * dx + dy * dy) / (e.r * e.r); if (q > 0) eye = max(eye, q) }
                    val i = y * w + x; val c = px[i]; val r = (c shr 16 and 255).toFloat(); val g = (c shr 8 and 255).toFloat(); val b = (c and 255).toFloat()
                    val l = r * .299f + g * .587f + b * .114f; val f = fine.at(x, yy); val a = coarse.at(x, yy); val amount = s * m
                    // Hair detail; tiny differences are noise and are left alone, strong edges get no halo.
                    val d = l - f; val hair = if (abs(d) < 2f) 0f else (d - if (d > 0) 2f else -2f) * .75f
                    val shape = (f - a) * (.22f + .2f * eye)
                    var nl = l + amount * (hair + shape).coerceIn(-22f, 22f)
                    // Dark fur: a gain, not an added amount, so real black stays black.
                    if (a < 90f) nl *= 1 + amount * .45f * (1 - a / 90f)
                    // Eyes: lift the middle tones, keep pupils dark and highlights as they are.
                    if (eye > 0) nl += amount * eye * 26f * (nl / 255f).coerceIn(0f, 1f) * (1 - (nl / 255f).coerceIn(0f, 1f)) * 2f
                    nl = nl.coerceIn(0f, 255f)
                    val gain = if (l < 1f) 1f else nl / l
                    val spread = max(r, max(g, b)) - min(r, min(g, b)); val colour = 1 + amount * (.14f + .22f * eye) * (1 - spread / 255f)
                    fun ch(o: Float) = (nl + (o * gain - nl) * colour).roundToInt().coerceIn(0, 255)
                    px[i] = (c and -0x1000000) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
                }
            }
            write.rows(left, top + y0, w, rows, px); y0 += rows
        }
    }
}

package com.dawoyan.shiaocam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** A noisy burst of a "person" who moves on their own in front of a background, in a shaking hand. */
class PortraitStackTest {
    private val w = 960; private val h = 720
    private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    private val texture = java.util.Random(3).let { r -> IntArray(64 * 64) { r.nextInt(120) } }
    private fun tex(x: Int, y: Int, cell: Int) = texture[Math.floorMod(Math.floorDiv(y, cell), 64) * 64 + Math.floorMod(Math.floorDiv(x, cell), 64)]

    /** Clean picture: the hand moved the frame by (cx, cy), the person moved by (px, py) as well. */
    private fun scene(cx: Int, cy: Int, px: Int, py: Int, eyesOpen: Boolean = true) = IntArray(w * h) { i ->
        val x = i % w + cx; val y = i / w + cy
        val fx = x - px - 480; val fy = y - py - 330
        when {
            eyesOpen && (hypot(fx + 50.0, fy + 30.0) < 16 || hypot(fx - 50.0, fy + 30.0) < 16) -> rgb(30, 25, 25)
            fx * fx / 1.0 / (130 * 130) + fy * fy / 1.0 / (180 * 180) < 1 -> tex(fx, fy, 5).let { rgb(200 + it / 6, 150 + it / 6, 125 + it / 6) }
            else -> tex(x, y, 9).let { rgb(60 + it, 80 + it, 90 + it / 2) }
        }
    }
    private fun noisy(clean: IntArray, seed: Long, sigma: Double = 14.0): IntArray {
        val r = java.util.Random(seed); fun n(v: Int) = (v + r.nextGaussian() * sigma).toInt()
        return IntArray(clean.size) { val c = clean[it]; rgb(n(c shr 16 and 255), n(c shr 8 and 255), n(c and 255)) }
    }
    private fun luma(px: IntArray): PortraitStack.Luma {
        val hw = w / 2; val hh = h / 2
        return PortraitStack.Luma(ByteArray(hw * hh) { i ->
            val x = i % hw * 2; val y = i / hw * 2; var s = 0
            for (yy in y..y + 1) for (xx in x..x + 1) { val c = px[yy * w + xx]; s += ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 }
            (s / 4).toByte()
        }, hw, hh)
    }
    private fun source(px: IntArray) = PortraitStack.Pixels { x, y, ww, hh -> IntArray(ww * hh) { px[(y + it / ww) * w + x + it % ww] } }
    private fun merge(shots: List<IntArray>): Pair<IntArray, Float> {
        val out = IntArray(w * h); val ref = luma(shots[0])
        val used = PortraitStack.merge(w, h, source(shots[0]), shots.drop(1).map { source(it) to PortraitStack.align(ref, luma(it)) }, 2f, PortraitStack.noise(shots[0], w, h)) { y, rows, px -> System.arraycopy(px, 0, out, y * w, rows * w) }
        return out to used
    }
    private fun error(a: IntArray, b: IntArray, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        var e = 0L; var n = 0
        for (y in y0 until y1) for (x in x0 until x1) { val p = a[y * w + x]; val q = b[y * w + x]; for (s in listOf(16, 8, 0)) e += abs((p shr s and 255) - (q shr s and 255)); n += 3 }
        return e.toDouble() / n
    }
    private val moves = listOf(intArrayOf(0, 0, 0, 0), intArrayOf(6, -4, 10, 4), intArrayOf(-8, 5, -14, 6), intArrayOf(12, 9, 4, -12), intArrayOf(-5, -11, 18, 8), intArrayOf(3, 7, -9, -10))

    @Test fun cleansAMovingFace() {
        val clean = scene(0, 0, 0, 0)
        val shots = moves.mapIndexed { i, m -> noisy(scene(m[0], m[1], m[2], m[3]), i + 1L) }
        val (out, used) = merge(shots)
        val faceBefore = error(shots[0], clean, 400, 220, 560, 450); val faceAfter = error(out, clean, 400, 220, 560, 450)
        val backBefore = error(shots[0], clean, 60, 60, 300, 660); val backAfter = error(out, clean, 60, 60, 300, 660)
        println("face $faceBefore -> $faceAfter, background $backBefore -> $backAfter, stacked $used")
        assertTrue("face $faceBefore -> $faceAfter", faceAfter < faceBefore * 0.6)
        assertTrue("background $backBefore -> $backAfter", backAfter < backBefore * 0.6)
        assertTrue("stacked $used", used > 0.85f)
    }
    @Test fun aBlinkInOtherShotsLeavesNoGhost() {
        val clean = scene(0, 0, 0, 0)
        val shots = moves.mapIndexed { i, m -> noisy(scene(m[0], m[1], m[2], m[3], eyesOpen = i % 2 == 0), i + 20L) }
        val out = merge(shots).first
        val before = error(shots[0], clean, 412, 282, 448, 318); val after = error(out, clean, 412, 282, 448, 318)
        println("eye $before -> $after")
        assertTrue("eye $before -> $after", after < before)
    }
    @Test fun picksOpenEyesBeforeSharpness() {
        fun s(e: Float?, sharp: Double) = PortraitStack.Score(e, sharp)
        assertEquals(1, PortraitStack.pickBest(listOf(s(.1f, 900.0), s(.95f, 500.0), s(.9f, 400.0))))
        assertEquals(2, PortraitStack.pickBest(listOf(s(null, 10.0), s(null, 20.0), s(null, 30.0))))
        assertEquals(listOf(1, 2), PortraitStack.order(listOf(s(.9f, 100.0), s(.9f, 500.0), s(.2f, 400.0))))
        // Everyone blinked: still the best there is, never a crash.
        assertEquals(0, PortraitStack.pickBest(listOf(s(.1f, 50.0), s(.05f, 40.0))))
    }
    @Test fun blurLowersSharpness() {
        val px = noisy(scene(0, 0, 0, 0), 9, 4.0); val l = luma(px)
        val soft = PortraitStack.Luma(ByteArray(l.g.size) { i -> val x = i % l.w; val y = i / l.w; var s = 0; var n = 0; for (yy in maxOf(0, y - 3)..minOf(l.h - 1, y + 3)) for (xx in maxOf(0, x - 3)..minOf(l.w - 1, x + 3)) { s += l.at(xx, yy); n++ }; (s / n).toByte() }, l.w, l.h)
        assertTrue(PortraitStack.sharpness(soft) < PortraitStack.sharpness(l) * 0.6)
    }
    @Test fun smallPicturesWork() {
        val l = PortraitStack.Luma(ByteArray(20 * 15) { it.toByte() }, 20, 15)
        val f = PortraitStack.align(l, l); assertEquals(1, f.cols); assertEquals(1, f.rows)
        val px = IntArray(40 * 30) { rgb(it % 255, 9, 9) }; val src = PortraitStack.Pixels { x, y, ww, hh -> IntArray(ww * hh) { px[(y + it / ww) * 40 + x + it % ww] } }
        val out = IntArray(40 * 30); PortraitStack.merge(40, 30, src, listOf(src to f), 2f, 3f) { y, r, p -> System.arraycopy(p, 0, out, y * 40, r * 40) }
        assertTrue(out.contentEquals(px))
    }
}

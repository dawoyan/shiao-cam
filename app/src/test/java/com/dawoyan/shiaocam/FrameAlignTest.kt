package com.dawoyan.shiaocam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Pictures like the ones people take: mostly blank wall, a lamp, some things at the bottom, a hand that moved. */
class FrameAlignTest {
    private val w = 320; private val h = 640
    private class Thing(val x: Float, val y: Float, val rx: Float, val ry: Float, val round: Boolean, val v: Int, val stripe: Int)
    private fun things(seed: Long): List<Thing> { val r = java.util.Random(seed); return List(26) { Thing(r.nextInt(420) - 50f, 455f + r.nextInt(230), 9f + r.nextInt(38), 9f + r.nextInt(45), r.nextBoolean(), 20 + r.nextInt(210), 4 + r.nextInt(9)) } }
    private fun paint(x: Float, y: Float, things: List<Thing>): Int {
        for (t in things.asReversed()) { val u = (x - t.x) / t.rx; val v = (y - t.y) / t.ry; if (if (t.round) u * u + v * v < 1 else abs(u) < 1 && abs(v) < 1) return (t.v + if (((y - t.y) / t.stripe).toInt() % 2 == 0) 0 else 22).coerceIn(0, 255) }
        val d = hypot((x - 215) / .8f, y - 280); if (d in 45f..68f) return 235 - ((d - 45) * 2).toInt()
        if (abs(x - (160 + (600 - y) * .08f)) < 5 && y > 345) return if ((y / 4).toInt() % 2 == 0) 60 else 110
        return (185 - y / 40 - x / 60).toInt()
    }
    /** What the camera sees after moving by dx, dy, turning and zooming around the middle. */
    private fun shot(things: List<Thing>, dx: Float = 0f, dy: Float = 0f, deg: Double = 0.0, zoom: Float = 1f, seed: Long = 1, noise: Double = 4.0): PortraitStack.Luma {
        val r = java.util.Random(seed); val c = cos(Math.toRadians(deg)).toFloat() / zoom; val s = sin(Math.toRadians(deg)).toFloat() / zoom
        return PortraitStack.Luma(ByteArray(w * h) { i -> val x = i % w - w / 2f; val y = i / w - h / 2f; (paint(c * x - s * y + w / 2f + dx, s * x + c * y + h / 2f + dy, things) + r.nextGaussian() * noise).toInt().coerceIn(0, 255).toByte() }, w, h)
    }
    private fun argb(l: PortraitStack.Luma) = IntArray(l.g.size) { val v = l.g[it].toInt() and 255; (255 shl 24) or (v shl 16) or (v shl 8) or v }
    /** Mean difference to the clean base over the objects, where the other shot shows anything; and how much it covers. */
    private fun check(base: PortraitStack.Luma, warped: IntArray): Pair<Double, Double> {
        var e = 0L; var n = 0; var seen = 0
        for (y in 430 until h - 4) for (x in 4 until w - 4) { seen++; val p = warped[y * w + x]; if (p ushr 24 == 0) continue; e += abs((p and 255) - base.at(x, y)); n++ }
        return e.toDouble() / maxOf(1, n) to n.toDouble() / seen
    }
    private fun lined(name: String, things: List<Thing>, dx: Float, dy: Float, deg: Double, zoom: Float) {
        val base = shot(things); val other = shot(things, dx, dy, deg, zoom, 2)
        val map = FrameAlign.align(base, other); assertNotNull("$name: not lined up", map)
        val (error, cover) = check(base, map!!.warp(argb(other), w, h))
        assertTrue("$name: error $error", error < 9.0); assertTrue("$name: covers $cover", cover > .6)
    }

    @Test fun blankWallDoesNotDecide() {
        lined("small shake", things(3), 6f, -4f, 0.0, 1f)
        lined("phone lowered", things(3), 12f, 45f, 0.0, 1f)
        lined("large sideways move", things(3), 62f, 8f, 0.0, 1f)
        lined("turned", things(3), -14f, 10f, 2.5, 1f)
        lined("closer", things(3), 10f, 12f, -1.0, 1.05f)
    }
    @Test fun sixtyRandomScenes() {
        val r = java.util.Random(77); val failed = mutableListOf<String>(); var refused = 0
        repeat(60) { n ->
            val dx = r.nextInt(101) - 50f; val dy = r.nextInt(81) - 40f; val deg = r.nextDouble() * 5 - 2.5; val zoom = .96f + r.nextFloat() * .08f
            val t = things(100L + n); val base = shot(t); val other = shot(t, dx, dy, deg, zoom, 5L + n)
            val map = FrameAlign.align(base, other)
            if (map == null) { refused++; return@repeat }
            val (error, _) = check(base, map.warp(argb(other), w, h)); if (error > 10) failed.add("$n: $dx,$dy turn $deg zoom $zoom error $error")
        }
        // Saying "does not line up" is allowed now and then; a wrong position never is.
        println("refused $refused, wrong ${failed.size}"); assertTrue(failed.joinToString("\n"), failed.isEmpty()); assertTrue("refused $refused", refused <= 3)
    }
    @Test fun nothingIsInventedOutsideTheSource() {
        val t = things(3); val base = shot(t); val other = shot(t, -60f, 0f, 0.0, 1f, 2)
        val out = FrameAlign.align(base, other)!!.warp(argb(other), w, h)
        // The base shows 60 columns the other shot never saw: they must stay empty instead of being smeared.
        var filled = 0; for (y in 0 until h) for (x in w - 54 until w) if (out[y * w + x] ushr 24 != 0) filled++
        assertEquals(0, filled)
    }
    @Test fun differentPicturesAreRefused() {
        var accepted = 0; for (i in 0 until 12) if (FrameAlign.align(shot(things(500L + i)), shot(things(900L + i), 0f, 0f, 0.0, 1f, 2).let { l -> PortraitStack.Luma(ByteArray(l.g.size) { l.g[l.g.size - 1 - it] }, w, h) }) != null) accepted++
        assertEquals(0, accepted)
    }
    @Test fun aMovedObjectUncoversWhatWasBehindIt() {
        val back = things(3); val moved = Thing(90f, 540f, 34f, 34f, false, 250, 6); val later = Thing(230f, 540f, 34f, 34f, false, 250, 6)
        val base = shot(back + moved); val other = shot(back + later, 8f, 5f, 0.0, 1f, 2); val clean = shot(back)
        val out = FrameAlign.align(base, other)!!.warp(argb(other), w, h)
        var e = 0; for (y in 512 until 568) for (x in 62 until 118) e += abs((out[y * w + x] and 255) - clean.at(x, y))
        assertTrue("behind the object: ${e / 3136.0}", e / 3136.0 < 10)
    }
    @Test fun plainPicturesStayInPlace() {
        val flat = PortraitStack.Luma(ByteArray(160 * 120) { 90 }, 160, 120); val px = IntArray(160 * 120) { (255 shl 24) or it }
        assertTrue(FrameAlign.align(flat, flat)!!.warp(px, 160, 120).contentEquals(px))
        assertNull(FrameAlign.align(PortraitStack.Luma(ByteArray(w * h) { 90 }, w, h), shot(things(3))))
        assertNotNull(FrameAlign.align(PortraitStack.Luma(ByteArray(64) { 9 }, 8, 8), PortraitStack.Luma(ByteArray(64) { 9 }, 8, 8)))
    }
    /** What spoiled real photos before 0.25.2: the hand moves further and the light changes a little. The old rule fails here. */
    @Test fun largeMovesInChangingLight() {
        var oldWrong = 0; val wrong = mutableListOf<String>(); val r = java.util.Random(5)
        repeat(30) { n ->
            val t = things(100L + n); val dx = r.nextInt(141) - 70f; val dy = r.nextInt(141) - 70f
            val base = shot(t); val o = shot(t, dx, dy, 0.0, 1f, 5L + n); val other = PortraitStack.Luma(ByteArray(o.g.size) { ((o.g[it].toInt() and 255) + 14).coerceIn(0, 255).toByte() }, w, h)
            val f = PortraitStack.align(base, other); if (hypot(f.dx.sortedArray()[f.dx.size / 2] + dx, f.dy.sortedArray()[f.dy.size / 2] + dy) > 8) oldWrong++
            val m = FrameAlign.align(base, other); if (m == null || hypot(m.x(160f, 560f) - 160 + dx, m.y(160f, 560f) - 560 + dy) > 4) wrong.add("$n: $dx,$dy")
        }
        assertTrue("wrong: $wrong", wrong.isEmpty()); assertTrue("these scenes must be hard enough to catch the old bug: $oldWrong", oldWrong >= 10)
    }
}

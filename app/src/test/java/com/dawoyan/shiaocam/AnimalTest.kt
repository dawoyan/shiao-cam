package com.dawoyan.shiaocam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** Drawn animal heads and fur; how it does on real animals has to be seen on a phone. */
class AnimalTest {
    private fun head(w: Int, h: Int, cx: Float, cy: Float, d: Float, fur: Int): FloatArray {
        val rnd = java.util.Random(4)
        return FloatArray(w * h) { i ->
            val x = i % w - cx; val y = i / w - cy
            val v = when {
                hypot(x + d / 2, y) < d * .11f || hypot(x - d / 2, y) < d * .11f -> 18
                hypot(x * .8f, y - d * .85f) < d * .13f -> 25
                hypot(x, (y - d * .3f) * .9f) < d * 1.25f -> fur
                else -> 100
            }
            (v + rnd.nextGaussian() * 4).toFloat().coerceIn(0f, 255f)
        }
    }
    @Test fun findsHeadOfLightAndBrownFur() {
        for (fur in listOf(205, 150)) for (d in listOf(50f, 80f)) {
            val f = AnimalFace.find(head(240, 200, 120f, 80f, d, fur), 240, 200)
            assertNotNull("fur $fur d $d", f)
            assertEquals(120 - d / 2, f!!.leftX, 5f); assertEquals(120 + d / 2, f.rightX, 5f); assertEquals(80 + d * .85f, f.noseY, d * .2f)
        }
    }
    @Test fun emptyWallHasNoFace() {
        val r = java.util.Random(1); assertNull(AnimalFace.find(FloatArray(240 * 180) { 120 + r.nextInt(14).toFloat() }, 240, 180))
        assertNull(AnimalFace.find(FloatArray(100), 10, 10))
    }
    @Test fun peoplesFacesAreSkipped() {
        assertNull(AnimalFace.find(head(240, 200, 120f, 80f, 70f, 190), 240, 200, listOf(floatArrayOf(40f, 20f, 200f, 170f))))
    }

    private val w = 400; private val h = 300
    private fun fur(base: Int, amp: Int) = java.util.Random(2).let { r -> IntArray(w * h) { val v = (base + (if ((it % w) / 3 % 2 == 0) amp else -amp) + r.nextInt(5) - 2).coerceIn(0, 255); (255 shl 24) or (v shl 16) or (v * 8 / 10 shl 8) or (v * 6 / 10) } }
    private fun run(px: IntArray, strength: Int = 100, people: List<FloatArray> = emptyList()): IntArray {
        val o = px.copyOf()
        AnimalBeauty.apply(50, 40, 350, 260, listOf(AnimalBeauty.Eye(160f, 120f, 20f)), people, strength, { x, y, ww, hh -> IntArray(ww * hh) { o[(y + it / ww) * w + x + it % ww] } }, { x, y, ww, hh, p -> for (i in p.indices) o[(y + i / ww) * w + x + i % ww] = p[i] })
        return o
    }
    private fun red(c: Int) = c shr 16 and 255
    private fun contrast(p: IntArray): Double { var s = 0.0; for (y in 100 until 200) for (x in 200 until 300) s += abs(red(p[y * w + x]) - red(p[y * w + x + 3])); return s / 10000 }
    @Test fun furGetsClearerNotSmoother() { val a = fur(130, 12); val b = contrast(a); val c = contrast(run(a)); assertTrue("$b -> $c", c > b * 1.2) }
    @Test fun blackStaysBlackAndDarkFurOpensUp() {
        assertTrue(run(IntArray(w * h) { 255 shl 24 }).all { it == 255 shl 24 })
        val a = fur(40, 6); val o = run(a); fun mean(p: IntArray) = (100 until 200).sumOf { y -> (200 until 300).sumOf { red(p[y * w + it]) } } / 10000.0
        assertTrue("${mean(a)} -> ${mean(o)}", mean(o) > mean(a) * 1.1 && mean(o) < mean(a) * 1.5)
    }
    @Test fun nothingOutsideTheBoxOrOnPeopleChanges() {
        val a = fur(130, 12); val o = run(a, people = listOf(floatArrayOf(200f, 100f, 260f, 180f)))
        for (y in 0 until h) for (x in 0 until w) if (x < 50 || y < 40 || x >= 350 || y >= 260 || (x in 200..259 && y in 100..179)) assertEquals("$x,$y", a[y * w + x], o[y * w + x])
        assertTrue(run(a, 0).contentEquals(a))
    }
}

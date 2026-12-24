package com.dawoyan.shiaocam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class DocScannerTest {
    /** Dark desk with a bright page (corners TL,TR,BR,BL in pixels) carrying dark text lines, plus noise. */
    private fun scene(w: Int, h: Int, corners: FloatArray, bg: Int = 70, paper: Int = 215): IntArray {
        val rnd = java.util.Random(7)
        val img = IntArray(w * h) { bg + rnd.nextInt(25) - 12 }
        fun inside(x: Float, y: Float): Boolean {
            var sign = 0
            for (i in 0..3) { val j = (i + 1) % 4; val c = (corners[j * 2] - corners[i * 2]) * (y - corners[i * 2 + 1]) - (corners[j * 2 + 1] - corners[i * 2 + 1]) * (x - corners[i * 2]); val s = if (c > 0) 1 else -1; if (sign == 0) sign = s else if (s != sign) return false }
            return true
        }
        for (y in 0 until h) for (x in 0 until w) if (inside(x + .5f, y + .5f)) img[y * w + x] = if (y % 9 < 2 && x % 17 < 13) 60 else paper + rnd.nextInt(16) - 8
        return img
    }
    private fun rect(cx: Float, cy: Float, pw: Float, ph: Float, deg: Double): FloatArray {
        val a = Math.toRadians(deg); val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val pts = listOf(-pw / 2 to -ph / 2, pw / 2 to -ph / 2, pw / 2 to ph / 2, -pw / 2 to ph / 2)
        return FloatArray(8).also { pts.forEachIndexed { i, (x, y) -> it[i * 2] = cx + x * c - y * s; it[i * 2 + 1] = cy + x * s + y * c } }
    }
    private fun assertCorners(expected: FloatArray, found: PageQuad, w: Int, h: Int, tol: Float) {
        for (i in 0..3) {
            val ex = expected[i * 2] / (w - 1); val ey = expected[i * 2 + 1] / (h - 1)
            assertTrue("corner $i x ${found.pts[i * 2]} vs $ex", abs(found.pts[i * 2] - ex) < tol)
            assertTrue("corner $i y ${found.pts[i * 2 + 1]} vs $ey", abs(found.pts[i * 2 + 1] - ey) < tol)
        }
    }

    @Test fun findsUprightA4() {
        val w = 150; val h = 200; val page = rect(75f, 100f, 90f, 127f, 0.0)
        val q = DocScanner.detect(scene(w, h, page), w, h); assertNotNull(q)
        assertCorners(page, q!!, w, h, .04f); assertEquals(PaperSize.A4, q.size)
    }
    @Test fun findsTiltedA4() {
        val w = 150; val h = 200; val page = rect(75f, 100f, 85f, 120f, 12.0)
        val q = DocScanner.detect(scene(w, h, page), w, h); assertNotNull(q)
        assertCorners(DocScanner.order(page), q!!, w, h, .05f); assertEquals(PaperSize.A4, q.size)
    }
    @Test fun findsStronglyTiltedPage() {
        val w = 200; val h = 200; val page = rect(100f, 100f, 80f, 113f, 35.0)
        val q = DocScanner.detect(scene(w, h, page), w, h); assertNotNull(q)
        assertCorners(DocScanner.order(page), q!!, w, h, .06f)
    }
    @Test fun findsLetterAndReceipt() {
        val w = 160; val h = 200
        assertEquals(PaperSize.LETTER, DocScanner.detect(scene(w, h, rect(80f, 100f, 100f, 129.4f, 0.0)), w, h)!!.size)
        assertEquals(PaperSize.RECEIPT, DocScanner.detect(scene(w, h, rect(80f, 100f, 50f, 170f, 0.0)), w, h)!!.size)
    }
    @Test fun noPageInEmptyFrame() {
        val w = 150; val h = 200; val rnd = java.util.Random(3)
        assertNull(DocScanner.detect(IntArray(w * h) { 100 + rnd.nextInt(30) }, w, h))
    }
    @Test fun brightWallIsNotAPage() {
        val w = 150; val h = 200
        assertNull(DocScanner.detect(scene(w, h, floatArrayOf(-5f, -5f, 155f, -5f, 155f, 120f, -5f, 140f)), w, h))
    }
    @Test fun namesFromFirstWords() {
        assertEquals("document-2026-12-19-invoice-acme-hardware", DocScanner.suggestName("2026-12-19", "INVOICE\nAcme Hardware Ltd. No 117"))
        assertEquals("document-2026-12-19", DocScanner.suggestName("2026-12-19", "  -- ? "))
        assertEquals("document-2026-12-19-договор-аренды-квартиры", DocScanner.suggestName("2026-12-19", "Договор аренды квартиры"))
    }
    @Test fun cleansTypedNames() {
        assertEquals("tax-2026", DocScanner.cleanName(" tax/2026.pdf ", "x"))
        assertEquals("fallback", DocScanner.cleanName("  ", "fallback"))
        assertEquals("my scan", DocScanner.cleanName("my scan", "x"))
    }
    /** A text page as the signature sees it: white paper with dark lines of random length. */
    private fun textPage(seed: Long, dx: Int = 0, dy: Int = 0, noise: Int = 0): FloatArray {
        val w = DocScanner.SIG_W; val h = DocScanner.SIG_H; val rnd = java.util.Random(seed); val nz = java.util.Random(seed + 99)
        val lines = (0 until 22).map { 10 + rnd.nextInt(90) }
        val g = FloatArray(w * h) { i -> val x = i % w - dx; val y = i / w - dy; val row = (y - 12) / 6
            val ink = y >= 12 && (y - 12) % 6 < 2 && row in lines.indices && x in 10 until 10 + lines[row]
            (if (ink) 40f else 235f) + if (noise > 0) nz.nextInt(noise * 2 + 1) - noise else 0 }
        return DocScanner.blurSig(g, w, h)
    }
    @Test fun samePageShotTwiceIsFound() {
        assertTrue(DocScanner.isSamePage(textPage(1), textPage(1, dx = 3, dy = -2, noise = 12)))
    }
    @Test fun differentPagesAreNotDuplicates() {
        for (other in 2L..6L) assertTrue("page 1 vs $other", !DocScanner.isSamePage(textPage(1), textPage(other)))
    }
}

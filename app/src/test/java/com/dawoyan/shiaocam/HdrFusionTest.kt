package com.dawoyan.shiaocam

import org.junit.Assert.*
import org.junit.Test

class HdrFusionTest {
    private fun gray(v: Int) = (0xff shl 24) or (v shl 16) or (v shl 8) or v
    @Test fun preservesPersonRegardlessOfBackgroundExposure() {
        val portrait = gray(245)
        assertEquals(portrait, HdrFusion.blend(portrait, gray(180), .5f, 1f))
    }
    @Test fun darkerExposureRestoresHighlightContrast() {
        val a = HdrFusion.blend(gray(250), gray(165), .5f, 0f) and 255
        val b = HdrFusion.blend(gray(250), gray(190), .5f, 0f) and 255
        assertTrue("bracket should show distinct highlights: $a, $b", a < b && b < 250)
    }
    @Test fun rejectsMotionAndClippedDonors() {
        val midHighlight = gray(220)
        assertEquals(midHighlight, HdrFusion.blend(midHighlight, gray(45), .5f, 0f))
        assertEquals(gray(250), HdrFusion.blend(gray(250), gray(255), .5f, 0f))
        assertEquals(gray(20), HdrFusion.blend(gray(20), gray(0), 2f, 0f))
    }
}

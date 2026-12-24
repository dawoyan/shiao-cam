package com.dawoyan.shiaocam

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class StackBrushDeviceTest {
    @Test fun alignsShiftedDonorToBase() {
        val w = 256; val h = 192
        val random = java.util.Random(42)
        val colors = IntArray(w * h) { val v = random.nextInt(256); (0xff shl 24) or (v shl 16) or (v shl 8) or v }
        val shifted = IntArray(w * h) { i -> val x = i % w; val y = i / w; colors[(y - 3).coerceIn(0, h - 1) * w + (x - 5).coerceIn(0, w - 1)] }
        val base = Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
        val donor = Bitmap.createBitmap(shifted, w, h, Bitmap.Config.ARGB_8888)
        val aligned = StackBrush.align(base, donor)
        val out = IntArray(w * h); aligned.getPixels(out, 0, w, 0, 0, w, h)
        var before = 0L; var after = 0L
        for (y in 24 until h - 24) for (x in 24 until w - 24) { val i = y * w + x; val v = colors[i] and 255; before += abs(v - (shifted[i] and 255)); after += abs(v - (out[i] and 255)) }
        assertTrue("Alignment should reduce the shift error: $before -> $after", after < before / 2)
        base.recycle(); donor.recycle(); aligned.recycle()
    }
}

package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** Six noisy, hand-shake-shifted shots of one scene (one with a passer-by) merge into a cleaner photo without a ghost. */
@RunWith(AndroidJUnit4::class)
class UltraMergeDeviceTest {
    private val w = 1200; private val h = 900
    private fun scene(): Bitmap {
        val b = Bitmap.createBitmap(w + 40, h + 40, Bitmap.Config.ARGB_8888); val c = Canvas(b); val rnd = java.util.Random(5); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF8899AA.toInt())
        repeat(400) { p.color = Color.rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)); val x = rnd.nextFloat() * (w + 40); val y = rnd.nextFloat() * (h + 40); c.drawRect(x, y, x + 6 + rnd.nextFloat() * 60, y + 6 + rnd.nextFloat() * 60, p) }
        p.color = Color.BLACK; p.textSize = 28f; for (i in 0 until 20) c.drawText("Fine print line $i — small detail", 30f, 40f + i * 42f, p)
        return b
    }
    /** Crop at (20+dx, 20+dy) with heavy noise; [walker] draws a red block (something moving through one shot). */
    private fun shot(src: Bitmap, dx: Int, dy: Int, seed: Long, walker: Boolean): Bitmap {
        val px = IntArray(w * h); src.getPixels(px, 0, w, 20 + dx, 20 + dy, w, h)
        val rnd = java.util.Random(seed)
        val n = { v: Int -> (v + rnd.nextGaussian() * 22).toInt().coerceIn(0, 255) }
        for (i in px.indices) { val c = px[i]; px[i] = Color.rgb(n(Color.red(c)), n(Color.green(c)), n(Color.blue(c))) }
        if (walker) for (y in 600 until 760) for (x in 800 until 900) px[y * w + x] = Color.rgb(230, 20, 20)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
    private fun error(a: Bitmap, clean: IntArray, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        var e = 0.0; var n = 0
        for (y in y0 until y1 step 2) for (x in x0 until x1 step 2) { val c = a.getPixel(x, y); val k = clean[y * w + x]; e += abs(Color.red(c) - Color.red(k)) + abs(Color.green(c) - Color.green(k)) + abs(Color.blue(c) - Color.blue(k)); n++ }
        return e / n / 3
    }
    @Test fun mergesBurstWithoutGhosts() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val src = scene(); val clean = IntArray(w * h); src.getPixels(clean, 0, w, 20, 20, w, h)
        val shifts = listOf(0 to 0, 3 to -2, -4 to 1, 2 to 5, -1 to -4, 5 to 3)
        val files = shifts.mapIndexed { i, (dx, dy) ->
            val f = java.io.File(ctx.cacheDir, "ultra-test-$i.jpg"); f.outputStream().use { shot(src, dx, dy, i.toLong(), i == 3).compress(Bitmap.CompressFormat.JPEG, 95, it) }; f
        }
        val single = android.graphics.BitmapFactory.decodeFile(files[0].absolutePath)
        val r = UltraMerge.merge(files, sharpen = false)
        assertNotNull(r.message, r.bitmap)
        val merged = r.bitmap!!
        java.io.File(ctx.getExternalFilesDir(null), "ultra-single.jpg").outputStream().use { single.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        java.io.File(ctx.getExternalFilesDir(null), "ultra-merged.jpg").outputStream().use { merged.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        val eSingle = error(single, clean, 50, 50, 700, 550); val eMerged = error(merged, clean, 50, 50, 700, 550)
        assertTrue("good shots used: ${r.used}", r.used >= 5)
        assertTrue("noise single=$eSingle merged=$eMerged", eMerged < eSingle * 0.6)
        // Where the red block was in one shot only, the result must still look like the scene (no pink ghost).
        var red = 0; for (y in 620 until 740 step 4) for (x in 810 until 890 step 4) { val c = merged.getPixel(x, y); if (Color.red(c) > 180 && Color.green(c) < 80 && Color.blue(c) < 80) red++ }
        assertTrue("ghost pixels $red", red < 10)
        // …and no pink tint either: as close to the real scene there as a single shot is.
        val eWalk = error(merged, clean, 810, 620, 890, 740)
        assertTrue("walker area error $eWalk vs single $eSingle", eWalk < eSingle)
    }
}

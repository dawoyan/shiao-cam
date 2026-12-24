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

/** Renders three views of a scene while "turning right" 30° each, then checks they stitch into one wide picture. */
@RunWith(AndroidJUnit4::class)
class PanoramaDeviceTest {
    private fun scene(): Bitmap {
        val b = Bitmap.createBitmap(3600, 1400, Bitmap.Config.ARGB_8888); val c = Canvas(b); val rnd = java.util.Random(11)
        c.drawColor(0xFF8FB8DE.toInt()); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFF6B8E4E.toInt(); c.drawRect(0f, 900f, 3600f, 1400f, p)
        repeat(140) { p.color = Color.rgb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)); val x = rnd.nextFloat() * 3600; val y = 300 + rnd.nextFloat() * 900; val s = 30 + rnd.nextFloat() * 160; if (it % 2 == 0) c.drawRect(x, y, x + s, y + s * 1.5f, p) else c.drawCircle(x, y, s / 2, p) }
        p.color = Color.BLACK; p.textSize = 90f; for (i in 0 until 12) c.drawText("HOUSE $i", i * 300f + 20, 260f, p)
        return b
    }
    @Test fun stitchesThreeTurnedViews() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val tex = scene(); val f = 900f
        val views = listOf(0f, 30f, 60f).mapIndexed { i, yaw ->
            val v = Panorama.renderView(tex, f, yaw, 900, 1200)
            if (i == 1) { // second shot a bit darker, like auto exposure changing
                val px = IntArray(v.width * v.height); v.getPixels(px, 0, v.width, 0, 0, v.width, v.height)
                for (k in px.indices) { val c = px[k]; px[k] = Color.rgb((Color.red(c) * .8f).toInt(), (Color.green(c) * .8f).toInt(), (Color.blue(c) * .8f).toInt()) }
                Bitmap.createBitmap(px, v.width, v.height, Bitmap.Config.ARGB_8888)
            } else v
        }
        views.forEachIndexed { i, v -> java.io.File(ctx.getExternalFilesDir(null), "pano-in-$i.jpg").outputStream().use { v.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        val r = Panorama.stitch(views, f)
        assertNotNull(r.message, r.bitmap)
        val pano = r.bitmap!!
        java.io.File(ctx.getExternalFilesDir(null), "pano-out.jpg").outputStream().use { pano.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        // 60° of turning at f=900 is ~942 px of cylinder plus one view (~830 px after warping), minus cropped edges.
        assertTrue("pano ${pano.width}x${pano.height}", pano.width in 1500..1900 && pano.height > 900)
    }
}

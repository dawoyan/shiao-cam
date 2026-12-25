package com.dawoyan.shiaocam

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ActivityScenario
import android.view.MotionEvent
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class StackBrushDeviceTest {
    @Test fun brushReplacesPaintedObjectWithDonorPixels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val base = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }
            val source = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
            val brush = StackBrush(instrumentation.targetContext, base)
            val parent = android.widget.FrameLayout(instrumentation.targetContext); parent.addView(brush)
            brush.layout(0, 0, 100, 100)
            brush.draw(android.graphics.Canvas(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)))
            brush.setDonor(source); brush.brushSize = 20f
            val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 50f, 50f, 0)
            brush.onTouchEvent(event); event.recycle()
            assertTrue("painted pixel should come from the source", base.getPixel(50, 50) == android.graphics.Color.GREEN)
            assertTrue("unpainted pixel should remain original", base.getPixel(5, 5) == android.graphics.Color.RED)
        }
    }
    /** A tall photo with a blank wall and things at the bottom, painted all over in the letterboxed editor with a shot from a moved phone. */
    @Test fun paintingAMovedShotDoesNotSpoilThePhoto() {
        val w = 600; val h = 1200; val random = java.util.Random(8)
        val things = List(45) { floatArrayOf(random.nextFloat() * 800 - 100, 850 + random.nextFloat() * 500, 25 + random.nextFloat() * 90, 25 + random.nextFloat() * 90, random.nextInt(0x1000000).toFloat()) }
        fun photo(dx: Float, dy: Float): Bitmap {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); c.drawColor(0xFFC6B9A9.toInt()); c.translate(-dx, -dy)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            for (t in things) { p.color = t[4].toInt() or (0xFF shl 24); c.drawRoundRect(t[0], t[1], t[0] + t[2], t[1] + t[3], 14f, 14f, p) }
            p.color = 0xFF556677.toInt(); p.textSize = 40f; c.drawText("LAMP 42", 260f, 820f, p)
            return b
        }
        val clean = photo(0f, 0f); val result = clean.copy(Bitmap.Config.ARGB_8888, true)
        val source = StackBrush.align(clean, photo(110f, 50f)); assertTrue("shots line up", source != null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val brush = StackBrush(instrumentation.targetContext, result); android.widget.FrameLayout(instrumentation.targetContext).addView(brush)
            brush.layout(0, 0, 700, 1000); brush.draw(android.graphics.Canvas(Bitmap.createBitmap(700, 1000, Bitmap.Config.ARGB_8888)))
            brush.setDonor(source); brush.brushSize = 60f
            for (y in 0..1000 step 40) for ((action, x) in listOf(MotionEvent.ACTION_DOWN to 60f, MotionEvent.ACTION_MOVE to 350f, MotionEvent.ACTION_MOVE to 640f)) { val e = MotionEvent.obtain(0, 0, action, x, y.toFloat(), 0); brush.onTouchEvent(e); e.recycle() }
        }
        var bad = 0; var n = 0
        for (y in 0 until h step 3) for (x in 0 until w step 3) { val a = clean.getPixel(x, y); val b = result.getPixel(x, y); n++; if (abs((a shr 8 and 255) - (b shr 8 and 255)) > 45) bad++ }
        assertTrue("spoiled ${100f * bad / n}% of the photo", bad < n * .03)
    }
    @Test fun alignsShiftedDonorToBase() {
        val w = 256; val h = 192
        val random = java.util.Random(42)
        val colors = IntArray(w * h) { val v = random.nextInt(256); (0xff shl 24) or (v shl 16) or (v shl 8) or v }
        val shifted = IntArray(w * h) { i -> val x = i % w; val y = i / w; colors[(y - 3).coerceIn(0, h - 1) * w + (x - 5).coerceIn(0, w - 1)] }
        val base = Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
        val donor = Bitmap.createBitmap(shifted, w, h, Bitmap.Config.ARGB_8888)
        val aligned = StackBrush.align(base, donor)!!
        val out = IntArray(w * h); aligned.getPixels(out, 0, w, 0, 0, w, h)
        var before = 0L; var after = 0L
        for (y in 24 until h - 24) for (x in 24 until w - 24) { val i = y * w + x; val v = colors[i] and 255; before += abs(v - (shifted[i] and 255)); after += abs(v - (out[i] and 255)) }
        assertTrue("Alignment should reduce the shift error: $before -> $after", after < before / 2)
        base.recycle(); donor.recycle(); aligned.recycle()
    }
    @Test fun movingObjectDoesNotFollowTheBackgroundAlignment() {
        val w = 256; val h = 192; val random = java.util.Random(33)
        val background = IntArray(w * h) { val v = 40 + random.nextInt(150); (0xff shl 24) or (v shl 16) or (v shl 8) or v }
        val basePixels = background.copyOf(); val donorPixels = background.copyOf()
        for (y in 65 until 110) for (x in 70 until 115) basePixels[y * w + x] = android.graphics.Color.RED
        for (y in 65 until 110) for (x in 150 until 195) donorPixels[y * w + x] = android.graphics.Color.RED
        val base = Bitmap.createBitmap(basePixels, w, h, Bitmap.Config.ARGB_8888)
        val donor = Bitmap.createBitmap(donorPixels, w, h, Bitmap.Config.ARGB_8888)
        val aligned = StackBrush.align(base, donor)!!
        var recovered = 0
        for (y in 70 until 105) for (x in 75 until 110) if (aligned.getPixel(x, y) != android.graphics.Color.RED) recovered++
        assertTrue("The donor should expose the old object location", recovered > 1100)
        base.recycle(); donor.recycle(); aligned.recycle()
    }
    @Test fun stackEditorShowsSourceControlsAndPaintablePhoto() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        var directory: java.io.File? = null
        try {
            scenario.onActivity { activity ->
                directory = java.io.File(activity.filesDir, "stack-ui-test").apply { mkdirs() }
                for (i in 0..1) {
                    val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(if (i == 0) android.graphics.Color.RED else android.graphics.Color.GREEN) }
                    java.io.File(directory, "shot-$i.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }; bitmap.recycle()
                }
                java.io.File(directory, "best.txt").writeText("shot-0.jpg")
                val method = MainActivity::class.java.getDeclaredMethod("openStackEditor", android.net.Uri::class.java, java.io.File::class.java, java.io.File::class.java)
                method.isAccessible = true; method.invoke(activity, android.net.Uri.parse("content://test/photo"), directory, null)
            }
            var found = false
            repeat(100) {
                if (!found) {
                    Thread.sleep(100)
                    scenario.onActivity { activity ->
                        val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
                        fun all(v: android.view.View): List<android.view.View> = listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
                        val views = all(root)
                        val image = views.filterIsInstance<StackBrush>().firstOrNull()
                        val source = views.filterIsInstance<android.widget.TextView>().firstOrNull { it.text.toString().startsWith("Source ") }
                        val compare = views.filterIsInstance<android.widget.TextView>().firstOrNull { it.text.toString() == "Show source" }
                        found = image != null && image.width > 0 && image.height > 0 && source?.isShown == true && compare?.isShown == true && compare.isEnabled
                    }
                }
            }
            assertTrue("Brush photo and replacement controls should be visible and ready", found)
        } finally { scenario.close(); directory?.deleteRecursively() }
    }
}

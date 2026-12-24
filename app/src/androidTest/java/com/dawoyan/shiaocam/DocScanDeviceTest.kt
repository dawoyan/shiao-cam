package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real page pipeline on a photo of a tilted page on a desk (pushed to the app's files dir as desk.png). */
@RunWith(AndroidJUnit4::class)
class DocScanDeviceTest {
    @Test fun scansDeskPhoto() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val desk = java.io.File(ctx.getExternalFilesDir(null), "desk.png"); org.junit.Assume.assumeTrue("desk.png was not pushed", desk.exists())
        val photo = BitmapFactory.decodeFile(desk.absolutePath)!!
        val result = DocScanner.scanPage(photo.copy(Bitmap.Config.ARGB_8888, true)); val page = result.page; val size = result.size
        assertTrue("page edges found", result.found && !result.fromLive)
        java.io.File(ctx.getExternalFilesDir(null), "scan.jpg").outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        val bw = page.copy(Bitmap.Config.ARGB_8888, true); DocScanner.evenLight(bw, true)
        java.io.File(ctx.getExternalFilesDir(null), "scan-bw.jpg").outputStream().use { bw.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        assertEquals(PaperSize.A4, size)
        assertTrue("page ${page.width}x${page.height}", page.height > page.width)
    }
    @Test fun usesLiveOutlineWhenPhotoHasNoEdges() {
        // Flat grey photo: nothing to find, so the outline seen live (a tilted A4 shape) must be used.
        val photo = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF808080.toInt()) }
        val live = floatArrayOf(0.20f, 0.15f, 0.82f, 0.18f, 0.80f, 0.78f, 0.18f, 0.75f)
        val r = DocScanner.scanPage(photo, live)
        assertTrue("found=${r.found} fromLive=${r.fromLive}", r.found && r.fromLive)
        assertTrue("page ${r.page.width}x${r.page.height}", r.page.height > r.page.width)
        val none = DocScanner.scanPage(photo, null)
        assertTrue("whole frame kept", !none.found && none.page.width == 900 && none.page.height == 1200)
    }
}

package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.pow
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class PortraitHdrDeviceTest {
    @Test fun combinesDarkerBackgroundWhileKeepingThePerson() {
        val directory = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "hdr-test").apply { mkdirs() }
        val w = 320; val h = 240
        val random = java.util.Random(20)
        val pixels = IntArray(w*h) { i ->
            val x = i % w; val y = i / w
            val value = if (y < 60) 250 else 60 + random.nextInt(140)
            if (x in 130..190 && y in 80..200) 0xffbb5544.toInt() else (0xff shl 24) or (value shl 16) or (value shl 8) or value
        }
        fun channel(v: Int) = ((v / 255.0).pow(2.2).times(.5).pow(1 / 2.2) * 255).roundToInt().coerceIn(0,255)
        val darker = IntArray(w*h) { i -> val c = pixels[i]; (0xff shl 24) or (channel(c shr 16 and 255) shl 16) or (channel(c shr 8 and 255) shl 8) or channel(c and 255) }
        fun write(name: String, data: IntArray, time: String): java.io.File {
            val file = java.io.File(directory, name); val bitmap = Bitmap.createBitmap(data,w,h,Bitmap.Config.ARGB_8888)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }; bitmap.recycle()
            ExifInterface(file.absolutePath).apply { setAttribute(ExifInterface.TAG_EXPOSURE_TIME,time); setAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS,"100"); saveAttributes() }
            return file
        }
        try {
            val reference = write("portrait.jpg", pixels, "0.01")
            val donor = write("dark.jpg", darker, "0.005")
            val metadata = ExifInterface(reference.absolutePath)
            assertTrue("test exposure time was saved: ${metadata.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)}", metadata.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0) > 0.0)
            assertTrue("test ISO was saved: ${metadata.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)}", metadata.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0) > 0)
            val mask = FloatArray(32*24) { i -> if (i % 32 in 13..19 && i / 32 in 8..20) 1f else 0f }
            val result = PortraitHdr.combine(reference, listOf(donor)) { PortraitHdr.Mask(32,24,mask) }
            assertEquals("a valid bracket should be used: ${result.message}", 1, result.used)
            val output = result.bitmap ?: throw AssertionError(result.message)
            val decoded = BitmapFactory.decodeFile(reference.absolutePath)
            assertEquals("person should remain the chosen portrait", decoded.getPixel(160, 130), output.getPixel(160, 130))
            assertTrue("sky should be darkened using the bracket", (output.getPixel(50, 25) and 255) < (decoded.getPixel(50,25) and 255))
            decoded.recycle(); output.recycle()
            assertNull("without a reliable person mask use the original", PortraitHdr.combine(reference, listOf(donor)) { null }.bitmap)
        } finally { directory.deleteRecursively() }
    }
}

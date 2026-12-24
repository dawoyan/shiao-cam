package com.dawoyan.shiaocam

import android.graphics.ImageDecoder
import android.media.ExifInterface
import androidx.heifwriter.HeifWriter
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** Encodes a JPEG with its rotation applied, keeping its EXIF and GPS metadata. */
object HeicEncoder {
    fun encode(jpeg: File, output: File): Boolean {
        var metadataCopy: File? = null
        var bitmap: android.graphics.Bitmap? = null
        try {
            val info = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(jpeg.absolutePath, info)
            val runtime = Runtime.getRuntime()
            val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            if (info.outWidth <= 0 || info.outHeight <= 0 || info.outWidth.toLong() * info.outHeight * 8L > available * 3L / 4L) return false
            bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(jpeg)) { decoder, _, _ -> decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
            metadataCopy = File.createTempFile("heic-exif-", ".jpg", jpeg.parentFile)
            jpeg.copyTo(metadataCopy, overwrite = true)
            val metadata = ExifInterface(metadataCopy.absolutePath)
            metadata.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            metadata.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, bitmap.width.toString())
            metadata.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, bitmap.height.toString())
            metadata.saveAttributes()
            val exif = readExifBlock(metadataCopy)
            val writer = HeifWriter.Builder(output.absolutePath, bitmap.width, bitmap.height, HeifWriter.INPUT_MODE_BITMAP)
                .setQuality(85).setGridEnabled(true).build()
            try {
                writer.start()
                writer.addBitmap(bitmap)
                if (exif != null) writer.addExifData(0, exif, 0, exif.size)
                writer.stop(30000)
            } finally { writer.close() }
            if (output.length() == 0L) return false
            val expected = android.graphics.Bitmap.createScaledBitmap(bitmap, 96, 96, true)
            val actual = ImageDecoder.decodeBitmap(ImageDecoder.createSource(output)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(96, 96)
            }
            try {
                val a = IntArray(96 * 96); val b = IntArray(96 * 96)
                expected.getPixels(a, 0, 96, 0, 0, 96, 96); actual.getPixels(b, 0, 96, 0, 0, 96, 96)
                var difference = 0L
                for (i in a.indices) for (shift in intArrayOf(0, 8, 16)) difference += kotlin.math.abs(((a[i] shr shift) and 255) - ((b[i] shr shift) and 255))
                val valid = difference.toDouble() / (a.size * 3) <= 22.0
                if (!valid) android.util.Log.w("SmartCamHeic", "HEIC encoder output did not match the source; keeping JPEG")
                return valid
            } finally { if (expected !== bitmap) expected.recycle(); actual.recycle() }
        } catch (e: Exception) { android.util.Log.e("SmartCamHeic", "HEIC encoding failed", e); return false } catch (e: OutOfMemoryError) { android.util.Log.e("SmartCamHeic", "HEIC encoding exceeded memory", e); return false }
        finally { bitmap?.recycle(); metadataCopy?.delete() }
    }

    private fun readExifBlock(file: File): ByteArray? {
        DataInputStream(FileInputStream(file)).use { input ->
            if (input.readUnsignedShort() != 0xffd8) return null
            while (true) {
                var marker = input.readUnsignedByte()
                while (marker != 0xff) marker = input.readUnsignedByte()
                do { marker = input.readUnsignedByte() } while (marker == 0xff)
                if (marker == 0xda || marker == 0xd9) return null
                if (marker in 0xd0..0xd7 || marker == 0x01) continue
                val length = input.readUnsignedShort() - 2
                if (length < 0) throw IOException("Invalid JPEG segment")
                val data = ByteArray(length); input.readFully(data)
                if (marker == 0xe1 && data.size >= 6 && data[0] == 0x45.toByte() && data[1] == 0x78.toByte() && data[2] == 0x69.toByte() && data[3] == 0x66.toByte() && data[4] == 0.toByte() && data[5] == 0.toByte()) return data
            }
        }
    }
}

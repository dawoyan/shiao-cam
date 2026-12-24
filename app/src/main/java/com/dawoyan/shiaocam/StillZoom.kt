package com.dawoyan.shiaocam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Reads how much zoom the camera really applied to each still photo.
 *
 * Some camera HALs apply CameraX's zoom (CONTROL_ZOOM_RATIO / SCALER_CROP_REGION) to the
 * preview stream but ignore it on the still-capture request, so the preview shows 2×/3× while
 * the saved JPEG is 1×. The probe is attached to ImageCapture as a session capture callback
 * (CameraX passes it to still requests too) and reports the effective zoom of the next still.
 */
class StillZoomProbe : CameraCaptureSession.CaptureCallback() {
    class Pending {
        private val latch = CountDownLatch(1)
        @Volatile private var applied: Float? = null
        /** Sensor start-of-exposure time of the still frame (elapsedRealtime base on most phones), 0 if unknown. */
        @Volatile var sensorTimestampNs = 0L
        internal fun report(zoom: Float, timestamp: Long) { applied = zoom; sensorTimestampNs = timestamp; latch.countDown() }
        /** Effective zoom of the captured still, or null if the camera never reported it. */
        fun await(millis: Long): Float? { latch.await(millis, TimeUnit.MILLISECONDS); return applied }
    }

    /** Sensor active array of the bound camera, the 1× reference for the crop region. */
    @Volatile var activeArray: Rect? = null
    private val pending = java.util.concurrent.ConcurrentLinkedQueue<Pending>()

    /** Call right before takePicture: still results are handed out in order, so several photos can be in flight. */
    fun arm(): Pending = Pending().also { pending.add(it) }

    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
        if (pending.isEmpty()) return
        val intent = request.get(CaptureRequest.CONTROL_CAPTURE_INTENT)
        if (intent != CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE && intent != CaptureRequest.CONTROL_CAPTURE_INTENT_VIDEO_SNAPSHOT && intent != CaptureRequest.CONTROL_CAPTURE_INTENT_ZERO_SHUTTER_LAG) return
        val target = pending.poll() ?: return
        target.report(effectiveZoom(result), result.get(CaptureResult.SENSOR_TIMESTAMP) ?: 0L)
    }

    private fun effectiveZoom(result: CaptureResult): Float {
        // With CONTROL_ZOOM_RATIO the crop region is reported in the zoomed coordinate system,
        // so the total zoom is the ratio times whatever extra crop the region adds.
        val ratio = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) result.get(CaptureResult.CONTROL_ZOOM_RATIO) ?: 1f else 1f
        val crop = result.get(CaptureResult.SCALER_CROP_REGION)
        val active = activeArray
        val cropZoom = if (crop != null && active != null && crop.width() > 0 && crop.height() > 0)
            minOf(active.width().toFloat() / crop.width(), active.height().toFloat() / crop.height()).coerceAtLeast(1f) else 1f
        return ratio * cropZoom
    }
}

object StillZoom {
    private val exifTags = listOf(
        ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_APERTURE_VALUE,
        ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE)

    /** How much more zoom the saved photo needs; 1 when the camera already applied (nearly) all of it. */
    fun missingFactor(requested: Float, applied: Float): Float {
        if (applied <= 0f) return 1f
        val factor = requested / applied
        return if (factor > 1.03f) factor else 1f
    }

    /**
     * Crops the centre of the JPEG at [uri] by [factor] (2 = half the width and height) and writes it
     * back in place, keeping the EXIF data. The centre crop is the same field of view CameraX zoom gives,
     * and it is independent of the EXIF orientation. Returns false if the photo could not be rewritten.
     */
    fun cropCenter(context: Context, uri: Uri, factor: Float): Boolean {
        if (factor <= 1f) return true
        val resolver = context.contentResolver
        var temp: java.io.File? = null; var bitmap: Bitmap? = null
        try {
            val exif = resolver.openInputStream(uri)!!.use { ExifInterface(it) }
            @Suppress("DEPRECATION")
            val decoder = resolver.openInputStream(uri)!!.use { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) BitmapRegionDecoder.newInstance(it) else BitmapRegionDecoder.newInstance(it, false) } ?: return false
            try {
                val w = decoder.width; val h = decoder.height
                val cw = (w / factor).roundToInt().coerceIn(1, w); val ch = (h / factor).roundToInt().coerceIn(1, h)
                val left = (w - cw) / 2; val top = (h - ch) / 2
                val runtime = Runtime.getRuntime(); val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
                var sample = 1
                while (cw.toLong() / sample * (ch / sample) * 4L > available / 2) sample *= 2
                bitmap = decoder.decodeRegion(Rect(left, top, left + cw, top + ch), BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
            } finally { decoder.recycle() }
            val out = bitmap!!
            temp = java.io.File.createTempFile("zoom-", ".jpg", context.cacheDir)
            temp.outputStream().use { if (!out.compress(Bitmap.CompressFormat.JPEG, 95, it)) return false }
            val outExif = ExifInterface(temp.absolutePath)
            for (tag in exifTags) exif.getAttribute(tag)?.let { outExif.setAttribute(tag, it) }
            val previousZoom = exif.getAttributeDouble(ExifInterface.TAG_DIGITAL_ZOOM_RATIO, 1.0).takeIf { it > 0 } ?: 1.0
            outExif.setAttribute(ExifInterface.TAG_DIGITAL_ZOOM_RATIO, "${((previousZoom * factor) * 100).roundToInt()}/100")
            exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0).takeIf { it > 0 }?.let { outExif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, (it * factor).roundToInt().toString()) }
            outExif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, out.width.toString())
            outExif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, out.height.toString())
            outExif.saveAttributes()
            resolver.openOutputStream(uri, "wt")!!.use { dst -> temp.inputStream().use { it.copyTo(dst) } }
            return true
        } catch (_: Exception) { return false } catch (_: OutOfMemoryError) { return false }
        finally { bitmap?.recycle(); temp?.delete() }
    }
}

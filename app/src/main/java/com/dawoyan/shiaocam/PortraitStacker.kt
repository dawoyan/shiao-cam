package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Portrait stack on the phone: rates the shots (open eyes, sharp face), then merges them with [PortraitStack]. */
object PortraitStacker {
    fun best(shots: List<File>): File = shots[PortraitStack.pickBest(rate(shots))]
    /** [bitmap] is null when nothing could be merged; [best] is the best single shot, to save instead. */
    class Result(val bitmap: Bitmap?, val best: File, val used: Int)

    fun stack(shots: List<File>): Result {
        val scores = rate(shots)
        val order = PortraitStack.order(scores)
        val best = shots[order[0]]
        val single = Result(null, best, 1)
        val (fw, fh) = size(best); if (fw <= 0 || order.size < 2) return single
        var out: Bitmap? = null
        val open = mutableListOf<BitmapRegionDecoder>()
        try {
            // Very large sensors (50 MP…) are merged at half size: that is what fits in memory, and binning also cuts noise.
            val ss = if (fw.toLong() * fh > 20_000_000L) 2 else 1
            val w = fw / ss; val h = fh / ss
            val ref = luma(best) ?: return single
            val turn = orientation(best)
            val others = mutableListOf<Pair<PortraitStack.Pixels, PortraitStack.Field>>()
            for (i in order.drop(1)) {
                val f = shots[i]
                if (size(f) != (fw to fh) || orientation(f) != turn) continue
                val l = luma(f) ?: continue
                if (l.w != ref.w || l.h != ref.h) continue
                val field = PortraitStack.align(ref, l)
                others.add(pixels(decoder(f).also { open.add(it) }, ss) to field)
            }
            if (others.isEmpty()) return single
            val refPixels = pixels(decoder(best).also { open.add(it) }, ss)
            val probe = min(64, h); val sigma = PortraitStack.noise(refPixels.read(0, (h - probe) / 2, w, probe), w, probe)
            val merged = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); out = merged
            val share = PortraitStack.merge(w, h, refPixels, others, w.toFloat() / ref.w, sigma) { y, rows, px -> merged.setPixels(px, 0, w, 0, y, w, rows) }
            android.util.Log.d("PortraitStack", "best ${order[0]} of ${shots.size}, merged ${others.size + 1}, sigma $sigma, stacked $share")
            // Gentle: strong sharpening makes skin look harsh.
            try { DocScanner.sharpen(merged, 0.2f) } catch (_: OutOfMemoryError) { }
            out = null
            return Result(merged, best, others.size + 1)
        } catch (e: Exception) { android.util.Log.w("PortraitStack", "merge failed", e); return single }
        catch (_: OutOfMemoryError) { return single }
        finally { out?.recycle(); open.forEach { it.recycle() } }
    }

    /** Rates every shot; without a face (or if detection fails) the sharpness of the middle of the frame decides. */
    private fun rate(shots: List<File>): List<PortraitStack.Score> {
        val detector = FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL).build())
        try {
            // Every shot is measured in the same place (faces of the first shot that has any), so the numbers compare.
            var area: Rect? = null; var animalArea: Rect? = null
            val eyes = arrayOfNulls<Float>(shots.size); val lumas = arrayOfNulls<PortraitStack.Luma>(shots.size)
            for ((i, f) in shots.withIndex()) try {
                val b = DocScanner.decodeUpright(f, 4_000_000L) ?: continue
                val faces = try { Tasks.await(detector.process(InputImage.fromBitmap(b, 0))) } catch (_: Exception) { emptyList() }
                // People in the portrait, not small faces far behind them.
                val largest = faces.maxOfOrNull { it.boundingBox.width() } ?: 0
                val main = faces.filter { it.boundingBox.width() * 2 >= largest }
                eyes[i] = main.mapNotNull { face -> listOfNotNull(face.leftEyeOpenProbability, face.rightEyeOpenProbability).minOrNull() }.minOrNull()
                if (area == null && main.isNotEmpty()) area = Rect(main[0].boundingBox).apply { main.forEach { union(it.boundingBox) } }
                // No person: a pet's face decides which shot is sharpest.
                if (i == 0 && main.isEmpty()) animalArea = try { AnimalFinder.find(b).firstOrNull()?.let { it.head ?: it.body } } catch (_: Exception) { null }
                lumas[i] = toLuma(b); b.recycle()
            } catch (_: OutOfMemoryError) { }
            return shots.indices.map { i ->
                val l = lumas[i]
                val r = area ?: animalArea ?: l?.let { Rect(it.w / 4, it.h / 4, it.w * 3 / 4, it.h * 3 / 4) }
                PortraitStack.Score(eyes[i], if (l == null || r == null) 0.0 else PortraitStack.sharpness(l, r.left, r.top, r.right, r.bottom))
            }
        } finally { detector.close() }
    }

    private fun size(f: File): Pair<Int, Int> { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.absolutePath, o); return o.outWidth to o.outHeight }
    private fun orientation(f: File) = ExifInterface(f.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    private fun decoder(f: File): BitmapRegionDecoder =
        @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(f.absolutePath) else BitmapRegionDecoder.newInstance(f.absolutePath, false)!!

    /** Brightness at up to about 2100 pixels on the long side, in the file's own orientation. */
    private fun luma(f: File): PortraitStack.Luma? {
        val (w, h) = size(f); if (w <= 0) return null
        var sample = 1; while (max(w, h) / sample > 2100) sample *= 2
        val b = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return toLuma(b).also { b.recycle() }
    }
    private fun toLuma(b: Bitmap): PortraitStack.Luma {
        val w = b.width; val h = b.height; val out = ByteArray(w * h); val row = IntArray(w)
        for (y in 0 until h) { b.getPixels(row, 0, w, 0, y, w, 1); for (x in 0 until w) { val c = row[x]; out[y * w + x] = (((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000f).roundToInt().toByte() } }
        return PortraitStack.Luma(out, w, h)
    }
    private fun pixels(d: BitmapRegionDecoder, ss: Int) = PortraitStack.Pixels { x, y, w, h ->
        val b = d.decodeRegion(Rect(x * ss, y * ss, (x + w) * ss, (y + h) * ss), BitmapFactory.Options().apply { inSampleSize = ss }) ?: throw java.io.IOException("Could not read a shot")
        if (b.width < w || b.height < h) { b.recycle(); throw java.io.IOException("Unexpected shot size") }
        IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h); b.recycle() }
    }
}

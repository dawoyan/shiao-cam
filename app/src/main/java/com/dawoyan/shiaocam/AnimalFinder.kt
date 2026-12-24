package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabel
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds animals and their faces on the device. ML Kit has no animal face detector, so its object detector gives the
 * subjects, its labeler tells which of them are animals, and [AnimalFace] looks for the face inside each one.
 * Everything here blocks: call it from a background thread.
 */
object AnimalFinder {
    /** [body] and the face in pixels of the picture; [head] is null when the face was not found clearly enough. */
    class Animal(val name: String, val body: Rect, val head: Rect?, val eyes: List<AnimalBeauty.Eye>)

    // Names used by ML Kit's label list, most telling first.
    private val names = listOf("cat", "dog", "bird", "horse", "duck", "penguin", "bear", "cattle", "bull", "turtle", "crocodile", "butterfly", "insect", "herd",
        "himalayan", "shikoku", "shetland sheepdog", "kitten", "puppy", "rabbit", "hamster", "sheep", "goat", "cow", "pet", "animal", "mammal")
    private val breeds = mapOf("himalayan" to "cat", "kitten" to "cat", "shikoku" to "dog", "shetland sheepdog" to "dog", "puppy" to "dog", "herd" to "animal", "mammal" to "animal")
    private val sure = setOf("cat", "dog", "bird", "horse", "duck", "penguin", "bear", "cattle", "bull", "himalayan", "shikoku", "shetland sheepdog")
    private val human = setOf("skin", "smile", "hair", "beard", "moustache", "eyelash", "selfie", "bangs", "lipstick", "bride", "model", "baby", "person")
    private val objects by lazy { ObjectDetection.getClient(ObjectDetectorOptions.Builder().setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE).enableMultipleObjects().build()) }
    private val labeler by lazy { ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build()) }

    /** "Cat", "Dog"… when the labels show an animal, else null. */
    fun nameOf(labels: List<ImageLabel>): String? {
        val seen = labels.map { it.text.lowercase(Locale.US) }
        val name = names.firstOrNull { it in seen } ?: return null
        return (breeds[name] ?: name).replaceFirstChar { it.uppercase(Locale.US) }
    }

    /** Is this "human" face really an animal's? ML Kit's face detector sometimes takes a cat or dog for a person. */
    fun isAnimal(picture: Bitmap, face: Rect): Boolean = try { showsAnimal(labels(picture, padded(face, .4f, picture))) } catch (_: Exception) { false }
    /** Labels of a face alone are shaky, so a specific animal must be surer than every sign of a person. */
    internal fun showsAnimal(found: List<ImageLabel>): Boolean {
        fun best(names: Set<String>) = found.filter { it.text.lowercase(Locale.US) in names }.maxOfOrNull { it.confidence } ?: 0f
        return best(sure) > max(.6f, best(human))
    }
    internal fun labels(picture: Bitmap, area: Rect): List<ImageLabel> {
        val crop = Bitmap.createBitmap(picture, area.left, area.top, area.width(), area.height())
        try { return Tasks.await(labeler.process(InputImage.fromBitmap(crop, 0))) } finally { if (crop !== picture) crop.recycle() }
    }

    /** Animals in an upright picture, largest first. [people] = people's faces, never taken for an animal's. */
    fun find(picture: Bitmap, people: List<Rect> = emptyList()): List<Animal> {
        // The detector works on a small copy anyway; making it here keeps large photos quick.
        val k = min(1f, 1280f / max(picture.width, picture.height))
        val small = if (k < 1f) Bitmap.createScaledBitmap(picture, max(1, (picture.width * k).roundToInt()), max(1, (picture.height * k).roundToInt()), true) else picture
        try {
            val image = InputImage.fromBitmap(small, 0)
            val boxes = try { Tasks.await(objects.process(image)).map { it.boundingBox } } catch (_: Exception) { emptyList() }
            var found = boxes.mapNotNull { b ->
                val area = padded(b, .05f, small)
                if (area.width() < 48 || area.height() < 48) null else labelArea(small, area)?.let { it to area }
            }
            // A close-up fills the frame and is often no separate "object".
            if (found.isEmpty()) nameOf(Tasks.await(labeler.process(image)))?.let { found = listOf(it to Rect(0, 0, small.width, small.height)) }
            val kept = mutableListOf<Pair<String, Rect>>()
            for (f in found.sortedByDescending { it.second.width() * it.second.height() }) if (kept.none { overlap(it.second, f.second) > .5f }) kept.add(f)
            val blocked = people.map { Rect((it.left * k).toInt(), (it.top * k).toInt(), (it.right * k).toInt(), (it.bottom * k).toInt()) }
            return kept.map { (name, area) -> animal(small, name, area, blocked, 1f / k) }
        } finally { if (small !== picture) small.recycle() }
    }

    private fun animal(small: Bitmap, name: String, area: Rect, people: List<Rect>, up: Float): Animal {
        val body = Rect((area.left * up).toInt(), (area.top * up).toInt(), (area.right * up).toInt(), (area.bottom * up).toInt())
        val k = AnimalFace.SIDE.toFloat() / max(area.width(), area.height())
        val w = max(1, (area.width() * k).toInt()); val h = max(1, (area.height() * k).toInt())
        val crop = Bitmap.createBitmap(small, area.left, area.top, area.width(), area.height())
        val tiny = Bitmap.createScaledBitmap(crop, w, h, true)
        val px = IntArray(w * h); tiny.getPixels(px, 0, w, 0, 0, w, h)
        if (tiny !== crop) tiny.recycle(); if (crop !== small) crop.recycle()
        val gray = FloatArray(px.size) { val c = px[it]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000f }
        val face = AnimalFace.find(gray, w, h, people.map { floatArrayOf((it.left - area.left) * k, (it.top - area.top) * k, (it.right - area.left) * k, (it.bottom - area.top) * k) })
            ?: return Animal(name, body, null, emptyList())
        fun x(v: Float) = (area.left + v / k) * up
        fun y(v: Float) = (area.top + v / k) * up
        val box = face.box()
        val head = Rect(x(box[0]).toInt(), y(box[1]).toInt(), x(box[2]).toInt(), y(box[3]).toInt())
        if (!head.intersect(body)) return Animal(name, body, null, emptyList())
        // The eyes are only known roughly, so their area is wide and soft.
        val r = hypot(face.rightX - face.leftX, face.rightY - face.leftY) / k * up * .34f
        return Animal(name, body, head, listOf(AnimalBeauty.Eye(x(face.leftX), y(face.leftY), r), AnimalBeauty.Eye(x(face.rightX), y(face.rightY), r)))
    }
    private fun labelArea(picture: Bitmap, area: Rect): String? {
        if (area.width() < 32 || area.height() < 32) return null
        return nameOf(labels(picture, area))
    }
    private fun padded(r: Rect, by: Float, b: Bitmap): Rect {
        val dx = (r.width() * by).toInt(); val dy = (r.height() * by).toInt()
        val left = (r.left - dx).coerceIn(0, b.width - 1); val top = (r.top - dy).coerceIn(0, b.height - 1)
        return Rect(left, top, (r.right + dx).coerceIn(left + 1, b.width), (r.bottom + dy).coerceIn(top + 1, b.height))
    }
    /** Shared part of the smaller of two areas. */
    private fun overlap(a: Rect, b: Rect): Float {
        val w = min(a.right, b.right) - max(a.left, b.left); val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        return if (w <= 0 || h <= 0) 0f else w.toFloat() * h / max(1f, min(a.width().toFloat() * a.height(), b.width().toFloat() * b.height()))
    }
}

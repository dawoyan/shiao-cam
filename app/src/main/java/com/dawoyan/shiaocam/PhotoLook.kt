package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import org.json.JSONObject

/** Adjustments operate on the camera's JPEG companion, not the sensor DNG. */
data class PhotoLook(val base: String = "Natural", val temperature: Int = 0, val tint: Int = 0,
                     val exposure: Int = 0, val contrast: Int = 0, val saturation: Int = 0, val sharpen: Int = 0) {
    fun json(): JSONObject = JSONObject().put("base", base).put("temperature", temperature).put("tint", tint)
        .put("exposure", exposure).put("contrast", contrast).put("saturation", saturation).put("sharpen", sharpen)
    companion object {
        fun fromJson(json: JSONObject?): PhotoLook {
            if (json == null) return PhotoLook()
            return PhotoLook(json.optString("base", "Natural").takeIf { it in listOf("Natural", "iPhone", "Pixel") } ?: "Natural",
                json.optInt("temperature").coerceIn(-100,100), json.optInt("tint").coerceIn(-100,100),
                json.optInt("exposure").coerceIn(-100,100), json.optInt("contrast").coerceIn(-100,100),
                json.optInt("saturation").coerceIn(-100,100), json.optInt("sharpen").coerceIn(0,100))
        }
    }
}

object PhotoLookRenderer {
    fun render(source: Bitmap, look: PhotoLook): Bitmap {
        val baseTemperature = when (look.base) { "iPhone" -> 18; "Pixel" -> -20; else -> 0 }
        val baseContrast = when (look.base) { "iPhone" -> 8; "Pixel" -> 22; else -> 0 }
        val baseSaturation = when (look.base) { "iPhone" -> 15; "Pixel" -> 30; else -> 0 }
        val temperature = (look.temperature + baseTemperature).coerceIn(-100, 100) / 100f
        val tint = look.tint / 100f
        val contrast = (1f + (look.contrast + baseContrast).coerceIn(-100, 100) * .006f)
        val exposure = look.exposure * .75f
        val offset = 128f * (1f - contrast) + exposure
        val neutral = if (look.base == "Pixel") neutralCorrection(source) else 1f to 1f
        val wb = floatArrayOf(
            contrast * neutral.first * (1f + .24f * temperature + .08f * tint), 0f, 0f, 0f, offset,
            0f, contrast * (1f - .12f * tint), 0f, 0f, offset,
            0f, 0f, contrast * neutral.second * (1f - .24f * temperature + .08f * tint), 0f, offset,
            0f, 0f, 0f, 1f, 0f)
        val matrix = ColorMatrix().apply { setSaturation((1f + (look.saturation + baseSaturation).coerceIn(-100,100) * .008f).coerceAtLeast(0f)); postConcat(ColorMatrix(wb)) }
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(output).drawBitmap(source, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) })
        if (look.sharpen > 0 && output.width > 2 && output.height > 2) sharpen(output, look.sharpen / 100f * .8f)
        return output
    }
    // Neutral highlights are a bounded reference; avoid shifting strongly colored subjects.
    private fun neutralCorrection(bitmap: Bitmap): Pair<Float, Float> {
        val step = maxOf(1, minOf(bitmap.width, bitmap.height) / 96)
        var red = 0L; var green = 0L; var blue = 0L; var samples = 0
        var y = step / 2
        while (y < bitmap.height) { var x = step / 2
            while (x < bitmap.width) {
                val color = bitmap.getPixel(x, y); val r = (color shr 16) and 255; val g = (color shr 8) and 255; val b = color and 255
                val hi = maxOf(r,g,b); val lo = minOf(r,g,b)
                if (lo >= 70 && hi <= 245 && hi - lo <= hi * .18f) { red += r; green += g; blue += b; samples++ }
                x += step
            }; y += step
        }
        if (samples < 32 || red == 0L || blue == 0L) return 1f to 1f
        return (green.toFloat() / red).coerceIn(.90f, 1.10f) to (green.toFloat() / blue).coerceIn(.90f, 1.10f)
    }
    private fun sharpen(bitmap: Bitmap, amount: Float) {
        val width = bitmap.width; val height = bitmap.height
        var previous = IntArray(width); var current = IntArray(width); var next = IntArray(width)
        val out = IntArray(width)
        bitmap.getPixels(previous, 0, width, 0, 0, width, 1)
        bitmap.getPixels(current, 0, width, 0, 1, width, 1)
        for (y in 1 until height - 1) {
            bitmap.getPixels(next, 0, width, 0, y + 1, width, 1)
            out[0] = current[0]; out[width-1] = current[width-1]
            for (x in 1 until width-1) {
                val c = current[x]; val l = current[x-1]; val r = current[x+1]; val u = previous[x]; val d = next[x]
                fun channel(shift: Int): Int {
                    val v = (c shr shift) and 255
                    val neighbours = ((l shr shift) and 255) + ((r shr shift) and 255) + ((u shr shift) and 255) + ((d shr shift) and 255)
                    return (v + amount * (v - neighbours / 4f)).toInt().coerceIn(0,255)
                }
                out[x] = (c and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
            }
            bitmap.setPixels(out, 0, width, 0, y, width, 1)
            val reuse = previous; previous = current; current = next; next = reuse
        }
    }
}

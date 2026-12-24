package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.roundToInt

/** Gently lift only underexposed, backlit faces, feathering the adjustment toward their edges. */
object FaceLight {
    private fun brightness(color: Int): Float = ((color shr 16 and 255) * .299f + (color shr 8 and 255) * .587f + (color and 255) * .114f)
    fun apply(bitmap: Bitmap, faces: List<Rect>): Boolean {
        val w = bitmap.width; val h = bitmap.height
        if (!bitmap.isMutable || w < 2 || h < 2) return false
        val valid = faces.filter { it.width() >= 16 && it.height() >= 16 }
        if (valid.isEmpty()) return false
        var background = 0f; var backgroundCount = 0
        val sx = max(1, w / 80); val sy = max(1, h / 80)
        for (y in sy / 2 until h step sy) for (x in sx / 2 until w step sx) {
            if (valid.none { it.contains(x, y) }) { background += brightness(bitmap.getPixel(x, y)); backgroundCount++ }
        }
        if (backgroundCount == 0) return false
        background /= backgroundCount
        var changed = false
        for (face in valid) {
            val left = face.left.coerceIn(0, w - 1); val right = face.right.coerceIn(left + 1, w)
            val top = face.top.coerceIn(0, h - 1); val bottom = face.bottom.coerceIn(top + 1, h)
            val cx = (left + right) / 2f; val cy = (top + bottom) / 2f
            val rx = (right - left) * .5f; val ry = (bottom - top) * .5f
            var faceLight = 0f; var samples = 0
            for (y in top until bottom step max(1, (bottom - top) / 40)) for (x in left until right step max(1, (right - left) / 40)) {
                val dx = (x - cx) / rx; val dy = (y - cy) / ry
                if (dx * dx + dy * dy < .45f) { faceLight += brightness(bitmap.getPixel(x, y)); samples++ }
            }
            if (samples == 0) continue
            faceLight /= samples
            if (faceLight >= 145f || background < faceLight + 12f) continue
            val lift = min(48f, min((135f - faceLight) * .75f, (background - faceLight) * .45f)).coerceAtLeast(0f)
            if (lift < 3f) continue
            val row = IntArray(right - left)
            for (y in top until bottom) {
                bitmap.getPixels(row, 0, row.size, left, y, row.size, 1)
                for (i in row.indices) {
                    val dx = (left + i - cx) / rx; val dy = (y - cy) / ry
                    val distance = sqrt(dx * dx + dy * dy)
                    val edge = ((1f - distance) / .35f).coerceIn(0f, 1f)
                    if (edge <= 0f) continue
                    val color = row[i]; val amount = lift * edge * edge * (1f - (brightness(color) / 255f).coerceIn(0f, 1f) * .65f)
                    fun channel(shift: Int) = ((color shr shift and 255) + amount).roundToInt().coerceIn(0,255)
                    row[i] = (color and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
                }
                bitmap.setPixels(row, 0, row.size, left, y, row.size, 1)
            }
            changed = true
        }
        return changed
    }
}

package com.dawoyan.shiaocam

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Conservative exposure fusion. The selected portrait stays unchanged inside the person mask. */
object HdrFusion {
    private fun linear(v: Int) = (v / 255f).pow(2.2f)
    private fun srgb(v: Float) = (v.coerceIn(0f, 1f).pow(1f / 2.2f) * 255).roundToInt().coerceIn(0, 255)
    fun blend(base: Int, candidate: Int, exposureRatio: Float, person: Float): Int {
        if (exposureRatio !in .2f..5f || person >= .98f) return base
        val br = base shr 16 and 255; val bg = base shr 8 and 255; val bb = base and 255
        val cr = candidate shr 16 and 255; val cg = candidate shr 8 and 255; val cb = candidate and 255
        val baseLight = (br * .299f + bg * .587f + bb * .114f) / 255f
        val candidateLight = (cr * .299f + cg * .587f + cb * .114f) / 255f
        // Prefer the dark frame for highlights and bright frame for shadows. Avoid clipped candidates.
        val region = when {
            exposureRatio < .9f -> ((baseLight - .68f) / .27f).coerceIn(0f, 1f)
            exposureRatio > 1.1f -> ((.32f - baseLight) / .25f).coerceIn(0f, 1f)
            else -> 0f
        }
        if (region == 0f || candidateLight < .025f || candidateLight > .97f) return base
        val predicted = (linear((baseLight * 255).roundToInt()) * exposureRatio).coerceIn(0f, 1f)
        val measured = linear((candidateLight * 255).roundToInt())
        // For non-clipped reference pixels, disagreeing exposure-normalized brightness indicates motion.
        if (baseLight in .08f..0.94f && abs(predicted - measured) > .16f) return base
        val weight = region * (1f - person.coerceIn(0f, 1f)) * .85f
        // Keep some of the darker exposure in highlights, so clipped detail is not clipped again.
        val normalization = if (exposureRatio < 1f) exposureRatio.pow(.45f) else exposureRatio
        fun channel(b: Int, c: Int) = srgb(linear(b) * (1f - weight) + (linear(c) / normalization).coerceIn(0f, 1f) * weight)
        return (0xff shl 24) or (channel(br, cr) shl 16) or (channel(bg, cg) shl 8) or channel(bb, cb)
    }
}

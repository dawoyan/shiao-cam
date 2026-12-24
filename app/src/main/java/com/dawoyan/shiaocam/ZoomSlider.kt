package com.dawoyan.shiaocam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

/**
 * Vertical zoom slider for the right edge: top = most zoom. The label shows the magnification
 * compared with the main camera (lens factor × zoom), e.g. "2.4×". Log scale, so 1×–2× is as easy as 4×–8×.
 */
class ZoomSlider(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    var min = 1f; private set
    var max = 4f; private set
    var value = 1f; private set
    /** Magnification of the current lens compared with the main camera. */
    var lensFactor = 1f
    var onZoom: ((Float) -> Unit)? = null
    private var dragging = false
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88FFFFFF.toInt(); strokeWidth = 3 * d; strokeCap = Paint.Cap.ROUND }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAAFFFFFF.toInt(); strokeWidth = 2 * d }
    private val tickText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt(); textSize = 10 * d; textAlign = Paint.Align.RIGHT; setShadowLayer(3 * d, 0f, 0f, Color.BLACK) }
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD600.toInt() }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6202329.toInt() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD600.toInt(); textSize = 14 * d; isFakeBoldText = true; textAlign = Paint.Align.CENTER }

    fun setRange(min: Float, max: Float) { this.min = min; this.max = kotlin.math.max(min + 0.01f, max); invalidate() }
    fun setValue(v: Float) { if (!dragging) { value = v.coerceIn(min, max); invalidate() } }

    private val top get() = 24 * d
    private val bottom get() = height - 24 * d
    private val trackX get() = width - 20 * d
    private fun yOf(v: Float): Float { val t = (ln(v) - ln(min)) / (ln(max) - ln(min)); return bottom - t * (bottom - top) }
    private fun vOf(y: Float): Float { val t = ((bottom - y) / (bottom - top)).coerceIn(0f, 1f); return exp(ln(min) + t * (ln(max) - ln(min))) }
    private fun fmt(v: Float) = if (v >= 10f) String.format(Locale.US, "%.0f×", v) else String.format(Locale.US, "%.1f×", v).replace(".0×", "×")

    override fun onDraw(c: Canvas) {
        c.drawLine(trackX, top, trackX, bottom, track)
        for (m in listOf(1f, 2f, 5f, 10f, 20f, 50f)) {
            val z = m / lensFactor; if (z < min - 1e-3f || z > max + 1e-3f) continue
            val y = yOf(z); c.drawLine(trackX - 6 * d, y, trackX + 6 * d, y, tick)
            if (!dragging) c.drawText(fmt(m), trackX - 10 * d, y + 4 * d, tickText)
        }
        val y = yOf(value); c.drawCircle(trackX, y, if (dragging) 11 * d else 8 * d, thumb)
        val text = fmt(value * lensFactor); val w = label.measureText(text) + 18 * d
        val cx = trackX - 22 * d - w / 2
        c.drawRoundRect(RectF(cx - w / 2, y - 14 * d, cx + w / 2, y + 14 * d), 14 * d, 14 * d, pill)
        c.drawText(text, cx, y + 5 * d, label)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (e.x < width - 56 * d) return false; dragging = true; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = false; invalidate(); return true }
        }
        if (dragging) { value = vOf(e.y); onZoom?.invoke(value); invalidate() }
        return true
    }
}

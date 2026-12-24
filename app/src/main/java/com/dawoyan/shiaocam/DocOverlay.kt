package com.dawoyan.shiaocam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View

/** Yellow outline of the page the camera sees, with its paper size, smoothed between frames. */
class DocOverlay(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * density; color = 0xFFFFD600.toInt(); strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x30FFD600 }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD600.toInt() }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFD600.toInt() }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1B1B1B.toInt(); textSize = 14 * density; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private var pts: FloatArray? = null
    private var label = ""
    private var lastSeen = 0L
    private val path = Path()
    var hint = "Point at a page"
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 15 * density; textAlign = Paint.Align.CENTER; setShadowLayer(4 * density, 0f, 1 * density, Color.BLACK) }
    val hasPage get() = pts != null && SystemClock.elapsedRealtime() - lastSeen < 700

    /** [view] = corners TL,TR,BR,BL in this view's pixels, or null when no page is seen. */
    fun update(view: FloatArray?, size: String) {
        val now = SystemClock.elapsedRealtime()
        if (view != null) {
            val old = pts
            pts = if (old == null || now - lastSeen > 700) view.copyOf() else FloatArray(8) { old[it] * .55f + view[it] * .45f }
            label = size; lastSeen = now
        }
        invalidate()
        postDelayed({ invalidate() }, 750)
    }
    fun clear() { pts = null; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val p = pts
        if (p == null || SystemClock.elapsedRealtime() - lastSeen > 700) {
            canvas.drawText(hint, width / 2f, height * .42f, hintPaint); return
        }
        path.reset(); path.moveTo(p[0], p[1]); path.lineTo(p[2], p[3]); path.lineTo(p[4], p[5]); path.lineTo(p[6], p[7]); path.close()
        canvas.drawPath(path, fill); canvas.drawPath(path, stroke)
        for (i in 0..3) canvas.drawCircle(p[i * 2], p[i * 2 + 1], 6 * density, dot)
        val cx = (p[0] + p[2] + p[4] + p[6]) / 4f; val y = (p[1] + p[3] + p[5] + p[7]) / 4f
        val tw = text.measureText(label) + 24 * density
        canvas.drawRoundRect(RectF(cx - tw / 2, y - 14 * density, cx + tw / 2, y + 12 * density), 13 * density, 13 * density, pillPaint)
        canvas.drawText(label, cx, y + 5 * density, text)
    }
}

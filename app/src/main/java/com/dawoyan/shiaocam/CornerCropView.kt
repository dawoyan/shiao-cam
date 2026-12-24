package com.dawoyan.shiaocam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Page corners over the photo.
 * - Drag a corner: only that point moves, so both of its edges change angle.
 * - Drag an edge: it moves parallel to itself, its ends sliding along the neighbouring edges.
 * - While dragging, a round magnifier at the top shows the point up close with a crosshair.
 */
class CornerCropView(context: Context, private val photo: Bitmap, start: FloatArray) : View(context) {
    private val d = resources.displayMetrics.density
    /** Corners TL, TR, BR, BL in photo pixels. */
    private val q = DocScanner.pixelQuad(start, photo.width, photo.height)
    private val fit = RectF(); private var scale = 1f
    private var corner = -1; private var edge = -1
    private var lastX = 0f; private var lastY = 0f; private var grabDx = 0f; private var grabDy = 0f
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint().apply { color = 0x99000000.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = 0xFFFFD600.toInt() }
    private val lineActive = Paint(line).apply { strokeWidth = 4f * d; color = 0xFFFFFFFF.toInt() }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD600.toInt() }
    private val knobRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.WHITE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * d; color = Color.WHITE }
    private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * d; color = 0xFFFF3B30.toInt() }
    var onChange: (() -> Unit)? = null

    /** Current corners, normalised 0..1. */
    fun quad(): FloatArray = FloatArray(8) { if (it % 2 == 0) q[it] / photo.width else q[it] / photo.height }
    fun setQuad(n: FloatArray) { val p = DocScanner.pixelQuad(n, photo.width, photo.height); p.copyInto(q); invalidate(); onChange?.invoke() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val pad = 20 * d
        scale = min((w - 2 * pad) / photo.width, (h - 2 * pad) / photo.height)
        val dw = photo.width * scale; val dh = photo.height * scale
        fit.set((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2)
    }
    private fun vx(i: Int) = fit.left + q[i * 2] * scale
    private fun vy(i: Int) = fit.top + q[i * 2 + 1] * scale

    override fun onDraw(c: Canvas) {
        c.drawBitmap(photo, null, fit, bmpPaint)
        val page = Path().apply { moveTo(vx(0), vy(0)); for (i in 1..3) lineTo(vx(i), vy(i)); close() }
        val outside = Path().apply { addRect(fit, Path.Direction.CW); addPath(page); fillType = Path.FillType.EVEN_ODD }
        c.drawPath(outside, shade)
        for (i in 0..3) { val j = (i + 1) % 4; c.drawLine(vx(i), vy(i), vx(j), vy(j), if (edge == i || corner == i || corner == j) lineActive else line) }
        for (i in 0..3) { val j = (i + 1) % 4; c.drawCircle((vx(i) + vx(j)) / 2, (vy(i) + vy(j)) / 2, 5 * d, knob) }
        for (i in 0..3) { val r = if (corner == i) 9 * d else 12 * d; c.drawCircle(vx(i), vy(i), r, knob); c.drawCircle(vx(i), vy(i), r, knobRing) }
        if (corner >= 0 || edge >= 0) drawMagnifier(c)
    }

    /** Round magnifier at the top (on the side away from the finger), 3× the screen size. */
    private fun drawMagnifier(c: Canvas) {
        val fx: Float; val fy: Float
        if (corner >= 0) { fx = q[corner * 2]; fy = q[corner * 2 + 1] } else { val j = (edge + 1) % 4; fx = (q[edge * 2] + q[j * 2]) / 2; fy = (q[edge * 2 + 1] + q[j * 2 + 1]) / 2 }
        val r = 64 * d; val margin = 14 * d
        val focusVx = fit.left + fx * scale; val focusVy = fit.top + fy * scale
        val left = focusVx < width / 2f && focusVy < r * 2 + margin * 3
        val cx = if (left) width - margin - r else margin + r; val cy = margin + r
        val zoom = scale * 3f
        c.save()
        val circle = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        c.clipPath(circle); c.drawColor(Color.BLACK)
        val m = Matrix().apply { setScale(zoom, zoom); postTranslate(cx - fx * zoom, cy - fy * zoom) }
        c.drawBitmap(photo, m, bmpPaint)
        val pts = FloatArray(8) { if (it % 2 == 0) cx + (q[it] - fx) * zoom else cy + (q[it] - fy) * zoom }
        for (i in 0..3) { val j = (i + 1) % 4; c.drawLine(pts[i * 2], pts[i * 2 + 1], pts[j * 2], pts[j * 2 + 1], line) }
        c.restore()
        c.drawCircle(cx, cy, r, ring)
        val s = 10 * d
        c.drawLine(cx - s, cy, cx - 3 * d, cy, cross); c.drawLine(cx + 3 * d, cy, cx + s, cy, cross)
        c.drawLine(cx, cy - s, cx, cy - 3 * d, cross); c.drawLine(cx, cy + 3 * d, cx, cy + s, cross)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                corner = (0..3).filter { hypot(e.x - vx(it), e.y - vy(it)) < 36 * d }.minByOrNull { hypot(e.x - vx(it), e.y - vy(it)) } ?: -1
                edge = if (corner >= 0) -1 else (0..3).filter { segDist(e.x, e.y, it) < 28 * d }.minByOrNull { segDist(e.x, e.y, it) } ?: -1
                if (corner >= 0) { grabDx = vx(corner) - e.x; grabDy = vy(corner) - e.y }
                lastX = e.x; lastY = e.y
                parent?.requestDisallowInterceptTouchEvent(true); invalidate()
                return corner >= 0 || edge >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (corner >= 0) {
                    val old = q.copyOf()
                    q[corner * 2] = ((e.x + grabDx - fit.left) / scale).coerceIn(0f, photo.width.toFloat())
                    q[corner * 2 + 1] = ((e.y + grabDy - fit.top) / scale).coerceIn(0f, photo.height.toFloat())
                    if (!valid()) old.copyInto(q)
                } else if (edge >= 0) moveEdge((e.x - lastX) / scale, (e.y - lastY) / scale)
                lastX = e.x; lastY = e.y; invalidate(); onChange?.invoke()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { corner = -1; edge = -1; invalidate() }
        }
        return true
    }

    /** Parallel move along the edge's normal; the ends slide along the neighbouring edges' lines. */
    private fun moveEdge(dx: Float, dy: Float) {
        val a = edge; val b = (edge + 1) % 4; val prev = (edge + 3) % 4; val next = (edge + 2) % 4
        val ex = q[b * 2] - q[a * 2]; val ey = q[b * 2 + 1] - q[a * 2 + 1]; val len = hypot(ex, ey); if (len < 1f) return
        val nx = -ey / len; val ny = ex / len; val dist = dx * nx + dy * ny
        val ax = q[a * 2] + nx * dist; val ay = q[a * 2 + 1] + ny * dist; val bx = q[b * 2] + nx * dist; val by = q[b * 2 + 1] + ny * dist
        val old = q.copyOf()
        val na = intersect(ax, ay, bx, by, q[prev * 2], q[prev * 2 + 1], q[a * 2], q[a * 2 + 1]) ?: (ax to ay)
        val nb = intersect(ax, ay, bx, by, q[b * 2], q[b * 2 + 1], q[next * 2], q[next * 2 + 1]) ?: (bx to by)
        q[a * 2] = na.first; q[a * 2 + 1] = na.second; q[b * 2] = nb.first; q[b * 2 + 1] = nb.second
        if (!valid()) old.copyInto(q)
    }
    private fun intersect(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, x4: Float, y4: Float): Pair<Float, Float>? {
        val den = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4); if (abs(den) < 1e-3f) return null
        val t = ((x1 - x3) * (y3 - y4) - (y1 - y3) * (x3 - x4)) / den
        return (x1 + t * (x2 - x1)) to (y1 + t * (y2 - y1))
    }
    private fun valid(): Boolean {
        val slack = max(photo.width, photo.height) * 0.01f
        for (i in 0..3) if (q[i * 2] < -slack || q[i * 2] > photo.width + slack || q[i * 2 + 1] < -slack || q[i * 2 + 1] > photo.height + slack) return false
        for (i in 0..3) { val j = (i + 1) % 4; if (hypot(q[j * 2] - q[i * 2], q[j * 2 + 1] - q[i * 2 + 1]) < min(photo.width, photo.height) * 0.05f) return false }
        return DocScanner.convex(q)
    }
    private fun segDist(px: Float, py: Float, i: Int): Float {
        val j = (i + 1) % 4; val ax = vx(i); val ay = vy(i); val bx = vx(j); val by = vy(j)
        val l2 = (bx - ax) * (bx - ax) + (by - ay) * (by - ay); if (l2 < 1f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * (bx - ax) + (py - ay) * (by - ay)) / l2).coerceIn(0.1f, 0.9f)
        return hypot(px - (ax + t * (bx - ax)), py - (ay + t * (by - ay)))
    }
}

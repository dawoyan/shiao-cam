package com.dawoyan.shiaocam

import android.content.Context
import android.graphics.Matrix
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.min

/** Pinch, double tap and drag without losing the zoom when a new preview bitmap is rendered. */
class ZoomablePhotoView(context: Context) : ImageView(context) {
    private var zoom = 1f
    private var panX = 0f; private var panY = 0f
    private var lastX = 0f; private var lastY = 0f
    private val matrixValue = Matrix()
    init { scaleType = ScaleType.MATRIX; contentDescription = "Photo preview; pinch or double tap to zoom, drag to move" }
    private fun updateMatrix() {
        val image = drawable ?: return
        if (width <= 0 || height <= 0 || image.intrinsicWidth <= 0 || image.intrinsicHeight <= 0) return
        val fit = min(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight)
        val w = image.intrinsicWidth * fit * zoom; val h = image.intrinsicHeight * fit * zoom
        panX = panX.coerceIn(-max(0f, (w - width) / 2f), max(0f, (w - width) / 2f))
        panY = panY.coerceIn(-max(0f, (h - height) / 2f), max(0f, (h - height) / 2f))
        matrixValue.reset(); matrixValue.postScale(fit * zoom, fit * zoom)
        matrixValue.postTranslate((width - w) / 2f + panX, (height - h) / 2f + panY)
        imageMatrix = matrixValue
    }
    private fun zoomAt(next: Float, x: Float, y: Float) {
        val bounded = next.coerceIn(1f, 6f); val factor = bounded / zoom
        panX = (panX - (x - width / 2f)) * factor + (x - width / 2f)
        panY = (panY - (y - height / 2f)) * factor + (y - height / 2f)
        zoom = bounded; updateMatrix()
    }
    private val scales = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean { zoomAt(zoom * detector.scaleFactor, detector.focusX, detector.focusY); return true }
    })
    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { zoomAt(if (zoom > 1.01f) 1f else 2.5f, e.x, e.y); return true }
    })
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); updateMatrix() }
    override fun setImageBitmap(bitmap: android.graphics.Bitmap?) { super.setImageBitmap(bitmap); updateMatrix() }
    override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) { super.setImageDrawable(drawable); updateMatrix() }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scales.onTouchEvent(event); taps.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y }
            MotionEvent.ACTION_MOVE -> { if (!scales.isInProgress && event.pointerCount == 1 && zoom > 1f) { panX += event.x - lastX; panY += event.y - lastY; updateMatrix() }; lastX = event.x; lastY = event.y }
            MotionEvent.ACTION_POINTER_UP -> { val i = if (event.actionIndex == 0) 1 else 0; if (i < event.pointerCount) { lastX = event.getX(i); lastY = event.getY(i) } }
        }
        return true
    }
}

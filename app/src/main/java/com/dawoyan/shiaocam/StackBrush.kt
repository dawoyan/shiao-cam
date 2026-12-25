package com.dawoyan.shiaocam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.min
import kotlin.math.roundToInt

/** A donor frame is aligned to the base, then painted through a round brush. */
class StackBrush(context: Context, val result: Bitmap) : View(context) {
    private var donor: Bitmap? = null
    var showingDonor = false
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val transform = Matrix()
    private var scale = 1f
    private var left = 0f
    private var top = 0f
    private var lastX = 0f
    private var lastY = 0f
    var brushSize = 48f
    fun setDonor(bitmap: Bitmap?) { donor = bitmap; invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(android.graphics.Color.BLACK)
        scale = min(width.toFloat() / result.width, height.toFloat() / result.height)
        left = (width - result.width * scale) / 2; top = (height - result.height * scale) / 2
        transform.reset(); transform.postScale(scale, scale); transform.postTranslate(left, top)
        canvas.drawBitmap(if (showingDonor) donor ?: result else result, transform, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val source = donor ?: return true
        if (showingDonor) return true
        val x = (event.x - left) / scale; val y = (event.y - top) / scale
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { lastX = x; lastY = y; parent.requestDisallowInterceptTouchEvent(true) }
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
            paint.shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            // A soft edge, so that small differences in light do not show as an outline.
            val stroke = brushSize / scale; paint.strokeWidth = stroke; paint.maskFilter = android.graphics.BlurMaskFilter(maxOf(.5f, stroke * .1f), android.graphics.BlurMaskFilter.Blur.NORMAL)
            Canvas(result).drawLine(lastX, lastY, x + .01f, y + .01f, paint)
            lastX = x; lastY = y; invalidate()
        }
        return true
    }

    companion object {
        /** [other] redrawn in the position of [base], transparent where it shows nothing; null when the two do not line up. */
        fun align(base: Bitmap, other: Bitmap): Bitmap? {
            require(base.width == other.width && base.height == other.height) { "Frames have different sizes" }
            val w = base.width; val h = base.height
            val factor = min(1f, FrameAlign.SIDE.toFloat() / maxOf(w, h))
            val sw = maxOf(1, (w * factor).roundToInt()); val sh = maxOf(1, (h * factor).roundToInt())
            fun luma(bitmap: Bitmap): PortraitStack.Luma {
                val small = Bitmap.createScaledBitmap(bitmap, sw, sh, true)
                val pixels = IntArray(sw * sh); small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
                if (small !== bitmap) small.recycle()
                return PortraitStack.Luma(ByteArray(pixels.size) { i -> val c = pixels[i]; (((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000).toByte() }, sw, sh)
            }
            val map = FrameAlign.align(luma(base), luma(other)) ?: return null
            val src = IntArray(w * h); other.getPixels(src, 0, w, 0, 0, w, h)
            return Bitmap.createBitmap(map.warp(src, w, h), w, h, Bitmap.Config.ARGB_8888)
        }
    }
}

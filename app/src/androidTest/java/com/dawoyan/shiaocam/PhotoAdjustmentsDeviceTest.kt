package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoAdjustmentsDeviceTest {
    @Test fun backlitFaceIsLiftedAndBackgroundIsLeftAlone() {
        val photo = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(215,215,215)) }
        val face = Rect(55, 25, 105, 90)
        Canvas(photo).drawRect(face, android.graphics.Paint().apply { color = Color.rgb(70,60,50) })
        val before = photo.getPixel(80, 55); val background = photo.getPixel(10, 10)
        assertTrue(FaceLight.apply(photo, listOf(face)))
        assertTrue("face should become brighter", Color.red(photo.getPixel(80,55)) > Color.red(before))
        assertEquals("background should remain unchanged", background, photo.getPixel(10,10))
        photo.recycle()
    }
    @Test fun aWellLitFaceIsNotChanged() {
        val photo = Bitmap.createBitmap(120,120,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(180,180,180)) }
        assertFalse(FaceLight.apply(photo, listOf(Rect(30,30,90,90))))
        photo.recycle()
    }
    @Test fun zoomSurvivesAChangedPreviewBitmap() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        instrument.runOnMainSync {
            val view = ZoomablePhotoView(instrument.targetContext)
            val first = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
            view.setImageBitmap(first); view.layout(0, 0, 300, 200)
            fun scale(): Float { val v = FloatArray(9); view.imageMatrix.getValues(v); return v[Matrix.MSCALE_X] }
            val initial = scale()
            fun send(time: Long, action: Int) { val e = MotionEvent.obtain(time,time,action,150f,100f,0); view.onTouchEvent(e); e.recycle() }
            send(1000, MotionEvent.ACTION_DOWN); send(1050, MotionEvent.ACTION_UP)
            send(1150, MotionEvent.ACTION_DOWN); send(1200, MotionEvent.ACTION_UP)
            val zoomed = scale(); assertTrue("double tap should zoom", zoomed > initial * 2f)
            view.setImageBitmap(Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888))
            assertEquals("rerender must preserve zoom", zoomed, scale(), .001f)
        }
    }
}

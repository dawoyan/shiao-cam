package com.dawoyan.shiaocam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The real detectors on real photos (cat.png: "Chelsea", CC0; person.png: NASA portrait, public domain; both from scikit-image). */
@RunWith(AndroidJUnit4::class)
class AnimalDeviceTest {
    private fun photo(name: String): Bitmap = InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { BitmapFactory.decodeStream(it) }
    @Test fun catIsFoundWithItsFace() {
        val cat = photo("cat.png"); val found = AnimalFinder.find(cat)
        assertEquals(1, found.size); assertEquals("Cat", found[0].name)
        assertNotNull("face", found[0].head); assertTrue("nose inside ${found[0].head}", found[0].head!!.contains(265, 240)); assertEquals(2, found[0].eyes.size)
        assertTrue("labels ${AnimalFinder.labels(cat, Rect(0, 0, cat.width, cat.height)).map { it.text + it.confidence }}", AnimalFinder.isAnimal(cat, Rect(100, 50, 380, 280)))
    }
    @Test fun catInALargerPictureIsFound() {
        val cat = photo("cat.png"); val big = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888); big.eraseColor(0xFF7D9C82.toInt())
        android.graphics.Canvas(big).drawBitmap(cat, 700f, 500f, null)
        val found = AnimalFinder.find(big); assertTrue("found ${found.map { it.name + it.body }}", found.any { it.name == "Cat" && Rect.intersects(it.body, Rect(750, 550, 1100, 750)) })
    }
    @Test fun aPersonIsNoAnimal() {
        val person = photo("person.png"); val found = AnimalFinder.find(person)
        assertTrue("found ${found.map { it.name }}", found.isEmpty()); 
        for (face in listOf(Rect(170, 60, 290, 210), Rect(150, 30, 310, 250), Rect(190, 90, 270, 190)))
            assertFalse("labels ${AnimalFinder.labels(person, face).map { it.text + it.confidence }}", AnimalFinder.isAnimal(person, face))
    }
}

package com.cbreader.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleTest {
    private val w = 200
    private val h = 300
    private val grey = 0xFF606060.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    /** Grey art with a white balloon (x 40..120, y 50..100) holding a black line of "text". */
    private fun page() = IntArray(w * h) { grey }.also { px ->
        for (y in 50..100) for (x in 40..120) px[y * w + x] = white
        for (x in 50..110) px[75 * w + x] = black
    }

    @Test fun tapOnTextFindsBalloon() {
        val b = findBubble(page(), w, h, 80, 75)!!
        assertTrue(b.exact)
        assertEquals(listOf(40, 50, 120, 100), listOf(b.left, b.top, b.right, b.bottom))
    }

    @Test fun tapOnArtIsNotABubble() = assertNull(findBubble(page(), w, h, 170, 250))

    @Test fun balloonOpenToWhiteGutterFallsBackToBoxAroundTap() {
        val px = page()
        for (y in 0 until h) for (x in 0..5) px[y * w + x] = white // white page margin
        for (x in 0..40) px[60 * w + x] = white // balloon touches it
        assertFalse(findBubble(px, w, h, 80, 75)!!.exact)
    }

    @Test fun naturalOrder() =
        assertEquals(listOf("p1.jpg", "p2.jpg", "p10.jpg"), listOf("p10.jpg", "p2.jpg", "p1.jpg").sortedWith(::naturalCompare))
}

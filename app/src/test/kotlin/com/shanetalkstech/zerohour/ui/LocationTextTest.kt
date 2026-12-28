package com.shanetalkstech.zerohour.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for the location rules in LocationText.kt. */
class LocationTextTest {

    /** A pasted address ends up on one line, and nothing else changes. */
    @Test
    fun lineBreaksAndTabsBecomeBlanks() {
        assertEquals("12 Elm St Suite 4", onOneLine("12 Elm St\nSuite 4"))
        assertEquals("a  b c", onOneLine("a\r\nb\tc"))
        assertEquals("Café, 2nd floor ", onOneLine("Café, 2nd floor "))
    }

    /** The cursor is kept by position, so the length must never change. */
    @Test
    fun theLengthStaysTheSame() {
        val pasted = "one\r\n\r\ntwo\tthree  four"
        assertEquals(pasted.length, onOneLine(pasted).length)
    }

    /** With 8 columns left a long location is shortened into them; with 7 it is left out. */
    @Test
    fun aLongLocationNeedsUsefulRoom() {
        val title = "x".repeat(23)
        assertTrue(hasRoomForLocation(title, "Elm St office", 23 + 3 + 8))
        assertFalse(hasRoomForLocation(title, "Elm St office", 23 + 3 + 7))
    }

    /** A short location is shown in less room, as long as all of it fits. */
    @Test
    fun aShortLocationShowsWhenItFitsWhole() {
        val title = "x".repeat(28)
        assertTrue(hasRoomForLocation(title, "Gym", 28 + 3 + 3))
        assertFalse(hasRoomForLocation(title, "Gym", 28 + 3 + 2))
    }

    /** A title that fills the line, or is too long for it, leaves no room. */
    @Test
    fun aTitleNeverMakesRoomForItsLocation() {
        assertFalse(hasRoomForLocation("x".repeat(30), "Gym", 30))
        assertFalse(hasRoomForLocation("x".repeat(60), "Gym", 30))
    }
}

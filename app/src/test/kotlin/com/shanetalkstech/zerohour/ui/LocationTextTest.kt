package com.shanetalkstech.zerohour.ui

import org.junit.Assert.assertEquals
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
}

package com.shanetalkstech.zerohour.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Tests for the note rules in NoteText.kt. */
class NoteTextTest {

    /** A note of several lines is shown as one, with single blanks. */
    @Test
    fun lineBreaksBecomeSingleBlanks() {
        assertEquals("Bring: card letter", oneLineNote("Bring:\n  card\r\n\r\n\tletter\n"))
        assertEquals("Ask about parking", oneLineNote("Ask about parking"))
    }

    /** Nothing to read means no line in the list. */
    @Test
    fun noNoteOrOnlyBlanksShowsNothing() {
        assertNull(oneLineNote(null))
        assertNull(oneLineNote(""))
        assertNull(oneLineNote(" \n\t "))
    }
}

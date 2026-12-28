package com.shanetalkstech.zerohour.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /** Everything is on show: no "more" icon. */
    @Test
    fun nothingHiddenWhenAllOfItIsShown() {
        assertFalse(hasHiddenText(cut = false, notes = null, notesShown = true))
        assertFalse(hasHiddenText(cut = false, notes = null, notesShown = false))
        assertFalse(hasHiddenText(cut = false, notes = "Ask about parking", notesShown = true))
        // A blank line at the end, or a note of only blanks, hides nothing.
        assertFalse(hasHiddenText(cut = false, notes = "Ask about parking\n\n", notesShown = true))
        assertFalse(hasHiddenText(cut = false, notes = " \n ", notesShown = false))
    }

    /** A text that ends in "…" is reason enough, with or without a note. */
    @Test
    fun aCutTextIsHidden() {
        assertTrue(hasHiddenText(cut = true, notes = null, notesShown = true))
        assertTrue(hasHiddenText(cut = true, notes = "Short", notesShown = true))
    }

    /** With the notes switched off, any note is hidden. */
    @Test
    fun aNoteThatIsSwitchedOffIsHidden() {
        assertTrue(hasHiddenText(cut = false, notes = "Ask about parking", notesShown = false))
    }

    /** Lines the list ran together can only be read as typed in the details. */
    @Test
    fun severalNoteLinesAreHidden() {
        assertTrue(hasHiddenText(cut = false, notes = "Card\nLetter", notesShown = true))
    }
}

package com.shanetalkstech.zerohour.ui

// Small rules about how a list shows an item's note, kept apart from the
// screens so plain unit tests can check them (no phone needed).

/** One or more blanks, tabs or line breaks in a row. */
private val BLANKS = Regex("\\s+")

/**
 * [notes] on a single line, for a list: line breaks, tabs and runs of blanks
 * each become one blank. Null when there is no note, or nothing but blanks in
 * it (a synced item could hold anything), so the caller shows no line at all.
 */
fun oneLineNote(notes: String?): String? =
    // `?.` skips the rest when there is no note; `takeIf` turns an empty
    // result into null as well.
    notes?.replace(BLANKS, " ")?.trim()?.takeIf { it.isNotEmpty() }

/**
 * True when a list doesn't show everything an item's details say, so its line
 * gets the "there is more to read" icon. That is when:
 *
 * - [cut]: a location or note ended in "…" (the list measures this itself);
 * - the item has [notes], but the lists don't show them ([notesShown], a
 *   setting);
 * - the note has text on more than one line, which the list ran together.
 *
 * A location never has line breaks: core puts it on one line.
 */
fun hasHiddenText(cut: Boolean, notes: String?, notesShown: Boolean): Boolean {
    // Only lines with something on them count: a blank line at the end of a
    // note isn't worth opening the details for.
    val noteLines = notes?.lines()?.count { it.isNotBlank() } ?: 0
    return cut || noteLines > 1 || (noteLines == 1 && !notesShown)
}

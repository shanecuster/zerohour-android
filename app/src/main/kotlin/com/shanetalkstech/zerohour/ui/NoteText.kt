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

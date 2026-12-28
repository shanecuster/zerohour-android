package com.shanetalkstech.zerohour.ui

// Small rules about a task's or event's location, kept apart from the screens
// so plain unit tests can check them (no phone needed).

/** What goes between a title and its location in the lists, as in the terminal app. */
const val LOCATION_SEPARATOR = " · "

/**
 * The least room, in columns, a location is shortened into ("Elm St …").
 * With less, it is only shown when all of it fits ("Gym").
 */
private const val MIN_LOCATION_CELLS = 8

/**
 * [text] with every line break and tab turned into a blank, for the form's
 * one-line location box. A pasted address often has line breaks, and a
 * one-line box would show only its first line.
 *
 * Each character is replaced by exactly one other, so the cursor position
 * next to it stays right. Runs of blanks are left alone here (otherwise you
 * couldn't type a blank between two words); core turns them into one, and
 * trims the ends, when the form is saved.
 */
fun onOneLine(text: String): String =
    // `map` gives the new character for each old one; `joinToString("")` puts
    // them back together as a text.
    text.map { if (it == '\n' || it == '\r' || it == '\t') ' ' else it }.joinToString("")

/**
 * True when a list line [columns] wide has useful room for [location] after
 * [title]. The terminal app's rule: the title gets its space first, so it is
 * never shortened for a location; the location gets what is left, and is
 * left out when that would be only a few letters.
 */
fun hasRoomForLocation(title: String, location: String, columns: Int): Boolean {
    // Negative when the title alone is already too long; then nothing fits.
    val room = columns - cellCount(title) - cellCount(LOCATION_SEPARATOR)
    return room >= MIN_LOCATION_CELLS || cellCount(location) <= room
}

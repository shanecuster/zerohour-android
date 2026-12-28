package com.shanetalkstech.zerohour.ui

// Small rules about a task's or event's location, kept apart from the screens
// so plain unit tests can check them (no phone needed).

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
 * How many columns a list line's title starts from the left edge: the widths
 * of the icon columns in front of it ([iconCells]), each with the one blank
 * after it. The details under the title start at the same column, so they
 * line up with it.
 *
 * `vararg` lets the caller pass as many widths as there are icon columns: a
 * task has two, an event has one, or two when the bell is shown.
 */
fun titleIndent(vararg iconCells: Int): Int = iconCells.sumOf { it + 1 }

package com.shanetalkstech.zerohour.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import com.shanetalkstech.zerohour.R
import uniffi.zerohour_ffi.ColorSlot
import uniffi.zerohour_ffi.MainScreen

/** What the details box shows of one task or event. */
data class ItemDetails(
    /** The title as typed. */
    val title: String,
    /** The whole location, or null if there is none. */
    val location: String?,
    /** The whole note with its line breaks, or null if there is none. */
    val notes: String?,
    /** [ColorSlot.TASK] or [ColorSlot.EVENT]: the box's colour. */
    val slot: ColorSlot,
)

/**
 * The details of the task or event with this [id], or null when it isn't in
 * the lists (any more): a sync may have deleted it or ticked it off.
 *
 * The box looks its item up by ID each time the lists are read again, so it
 * also shows changes a sync brings in while it is open.
 */
fun MainScreen.detailsOf(id: String): ItemDetails? =
    // `?.let` turns a found row into its details. `?:` tries the events when
    // no task has this ID.
    tasks.find { it.id == id }?.let { ItemDetails(it.plainTitle, it.location, it.notes, ColorSlot.TASK) }
        ?: events.find { it.id == id }?.let { ItemDetails(it.title, it.location, it.notes, ColorSlot.EVENT) }

/**
 * Everything the list had no room for, in a box over the list, only to read:
 *
 * ```
 * ╭ Details ───────────────────────╮
 * │ Doctor appointment             │
 * │                                │
 * │ ⌂ Oak Ave Medical Center,      │
 * │   north building, 2nd floor    │
 * │                                │
 * │ ¶ Bring:                       │
 * │   - the insurance card         │
 * │   - the referral letter        │
 * │                                │
 * │ [ close ]             [ edit ] │
 * ╰────────────────────────────────╯
 * ```
 *
 * It is as tall as its text, up to the whole screen; a longer text scrolls,
 * while the two buttons stay in view. A long press selects text, to copy an
 * address for example. The texts have the normal text colour, not the lists'
 * muted one, because here they are what you came to read.
 *
 * [columns] is the screen's width in cells (the box is never wider than the
 * screen or [CONFIRM_BOX_CELLS]). [locationIcon] and [noteIcon] are the
 * lists' icons. [onEdit] runs for "edit", [onClose] for "close".
 */
@Composable
fun DetailsBox(
    look: TuiLook,
    columns: Int,
    details: ItemDetails,
    locationIcon: String,
    noteIcon: String,
    onEdit: () -> Unit,
    onClose: () -> Unit,
) {
    val color = look.color(details.slot)
    TuiBox(
        look = look,
        borderColor = color,
        // The box paints its own background, because it sits on top of the list.
        modifier = Modifier
            .width(look.cell.columns(minOf(CONFIRM_BOX_CELLS, columns)))
            .background(look.color(ColorSlot.BACKGROUND)),
        title = AnnotatedString(
            stringResource(R.string.details_title),
            SpanStyle(color = color, fontWeight = FontWeight.Bold),
        ),
    ) {
        Column {
            // `weight` gives the texts the height the buttons leave.
            // `fill = false`: they take only what they need of it, so a short
            // text makes a small box. More than fits scrolls.
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectableTexts(look) {
                    BasicText(
                        text = details.title,
                        style = look.text.copy(
                            color = look.color(ColorSlot.FOREGROUND),
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                    details.location?.let {
                        WholeDetail(look, locationIcon, ColorSlot.TASK, R.string.location_icon_name, it)
                    }
                    // A note of only blanks counts as no note, as in the lists.
                    details.notes?.takeIf { it.isNotBlank() }?.let {
                        WholeDetail(look, noteIcon, ColorSlot.OK, R.string.note_icon_name, it.trim())
                    }
                }
            }
            Spacer(Modifier.height(look.cell.rows(1)))
            // "close" on the left and "edit" at the right edge: the Spacer
            // with `weight(1f)` takes all the width between them.
            Row(modifier = Modifier.fillMaxWidth()) {
                TapText(
                    look,
                    stringResource(R.string.close_button),
                    look.color(ColorSlot.MUTED),
                    onClick = onClose,
                )
                Spacer(Modifier.weight(1f))
                TapText(
                    look,
                    stringResource(R.string.edit_button),
                    look.color(ColorSlot.ACCENT),
                    onClick = onEdit,
                    bold = true,
                )
            }
        }
    }
}

/**
 * A column of texts that can be selected with a long press and copied.
 *
 * The handles and the highlight would be Compose's own blue; the theme's
 * accent and selection colours replace them. A `CompositionLocal` is a value
 * everything inside a block can read without passing it down by hand:
 * `CompositionLocalProvider` sets it for [content] only.
 */
@Composable
private fun SelectableTexts(look: TuiLook, content: @Composable () -> Unit) {
    val colors = remember(look.palette) {
        TextSelectionColors(
            handleColor = look.color(ColorSlot.ACCENT),
            backgroundColor = look.color(ColorSlot.SELECTION),
        )
    }
    CompositionLocalProvider(LocalTextSelectionColors provides colors) {
        SelectionContainer { Column { content() } }
    }
}

/**
 * One whole detail after a blank row: its [icon] in the colour [slot] (named
 * [iconName] for screen readers), then all of [text], wrapped in its own
 * column so every line starts under the first.
 */
@Composable
private fun WholeDetail(look: TuiLook, icon: String, slot: ColorSlot, iconName: Int, text: String) {
    val description = stringResource(iconName)
    Spacer(Modifier.height(look.cell.rows(1)))
    Row(modifier = Modifier.fillMaxWidth()) {
        // Left out of the selection, so copying an address copies only that.
        DisableSelection {
            BasicText(
                text = icon,
                modifier = Modifier
                    .width(look.cell.columns(titleIndent(cellCount(icon))))
                    .clearAndSetSemantics { contentDescription = description },
                style = look.text.copy(color = look.color(slot)),
                maxLines = 1,
            )
        }
        BasicText(
            text = text,
            modifier = Modifier.weight(1f),
            style = look.text.copy(color = look.color(ColorSlot.FOREGROUND)),
        )
    }
}

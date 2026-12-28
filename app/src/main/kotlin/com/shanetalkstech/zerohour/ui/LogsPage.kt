package com.shanetalkstech.zerohour.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import com.shanetalkstech.zerohour.R
import com.shanetalkstech.zerohour.about.shareText
import com.shanetalkstech.zerohour.log.ErrorLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.zerohour_ffi.ColorSlot

/**
 * The Error log page, opened from "Error log ›" on the About page:
 *
 * ```
 * ╭ Error log ───────────────────────────╮
 * │ Kept on this phone only. Copy or     │
 * │ share it to report a problem.        │
 * │                                      │
 * │ 2026-12-04 22:47:30 -0500 | 0.4.4 …  │
 * │ ...the details, newest entry first   │
 * │                                      │
 * │ [ copy ]  [ share ]  [ clear ]       │
 * │ [ close ]                            │
 * ╰──────────────────────────────────────╯
 * ```
 *
 * The log lives only on this phone (see [ErrorLog]). It leaves the phone
 * only when the person taps "copy" or "share" here. "clear" first asks
 * "Clear the log?" and deletes nothing until the answer is yes. Back, or
 * "[ close ]", runs [onClose] (while the question is showing, back answers
 * "keep" instead).
 */
@Composable
fun LogsPage(look: TuiLook, onClose: () -> Unit) {
    val context = LocalContext.current

    // Bumped after a clear, so the entries are read from the file again.
    var version by remember { mutableIntStateOf(0) }

    // Every entry, newest first (null while reading). Each entry is its header
    // line (starting with "@@ ", the file's own separator, which is not shown)
    // followed by the details.
    var entries by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(version) {
        entries = withContext(Dispatchers.IO) { ErrorLog.entries().map { it.removePrefix("@@ ") } }
    }

    // True while "Clear the log?" is showing; saved so turning the phone does
    // not dismiss the question.
    var confirmingClear by rememberSaveable { mutableStateOf(false) }

    // A short line saying what just happened (copied, cleared, or a problem).
    var notice by remember { mutableStateOf("") }
    var noticeIsError by remember { mutableStateOf(false) }

    // Back answers "keep" while the question is showing, otherwise it closes.
    BackHandler(onBack = { if (confirmingClear) confirmingClear = false else onClose() })

    val list = entries
    val accent = look.color(ColorSlot.ACCENT)
    val foreground = look.color(ColorSlot.FOREGROUND)
    val muted = look.color(ColorSlot.MUTED)

    // The texts are read here so the click handlers below (which are not
    // composable) can use them.
    val copiedText = stringResource(R.string.logs_copied)
    val copyFailedText = stringResource(R.string.logs_copy_failed)
    val shareFailedText = stringResource(R.string.logs_share_failed)
    val clearedText = stringResource(R.string.logs_cleared)
    val clearFailedText = stringResource(R.string.logs_clear_failed)
    val shareChooser = stringResource(R.string.logs_share_chooser)
    val shareHead = stringResource(R.string.logs_share_head)

    TuiBox(
        look = look,
        borderColor = accent,
        modifier = Modifier.fillMaxSize(),
        title = AnnotatedString(
            " ${stringResource(R.string.logs_title)} ",
            SpanStyle(color = accent, fontWeight = FontWeight.Bold),
        ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // The entries take the space left over; the buttons stay below.
            Column(modifier = Modifier.weight(1f)) {
                when {
                    list == null -> MutedText(look, "…")
                    list.isEmpty() -> MutedText(look, stringResource(R.string.logs_empty))
                    else -> {
                        MutedText(look, stringResource(R.string.logs_hint))
                        Spacer(Modifier.height(look.cell.rows(1)))
                        // `LazyColumn` only draws the entries on screen, so a
                        // long log stays fast.
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(list) { entry ->
                                val header = entry.substringBefore('\n')
                                val details = entry.substringAfter('\n', "").trimEnd()
                                BasicText(
                                    text = header,
                                    style = look.text.copy(color = accent, fontWeight = FontWeight.Bold),
                                )
                                if (details.isNotEmpty()) {
                                    BasicText(text = details, style = look.text.copy(color = muted))
                                }
                                Spacer(Modifier.height(look.cell.rows(1)))
                            }
                        }
                    }
                }
            }

            if (notice.isNotEmpty()) {
                BasicText(
                    text = notice,
                    style = look.text.copy(color = look.color(if (noticeIsError) ColorSlot.DANGER else ColorSlot.MUTED)),
                )
            }

            if (confirmingClear) {
                BasicText(
                    text = stringResource(R.string.logs_clear_question),
                    style = look.text.copy(color = foreground),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(look.cell.columns(2))) {
                    TapText(
                        look,
                        stringResource(R.string.logs_clear_yes),
                        look.color(ColorSlot.DANGER),
                        onClick = {
                            confirmingClear = false
                            val ok = ErrorLog.clear()
                            notice = if (ok) clearedText else clearFailedText
                            noticeIsError = !ok
                            version++
                        },
                        largeTarget = true,
                    )
                    TapText(
                        look,
                        stringResource(R.string.logs_clear_no),
                        accent,
                        onClick = { confirmingClear = false },
                        largeTarget = true,
                    )
                }
            } else {
                // Copy, share and clear only make sense with something to act on.
                if (!list.isNullOrEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(look.cell.columns(2))) {
                        TapText(look, stringResource(R.string.logs_copy), accent, largeTarget = true, onClick = {
                            val ok = copyToClipboard(context, logText(shareHead, list))
                            notice = if (ok) copiedText else copyFailedText
                            noticeIsError = !ok
                        })
                        TapText(look, stringResource(R.string.logs_share), accent, largeTarget = true, onClick = {
                            val ok = shareText(context, logText(shareHead, list), shareChooser)
                            notice = if (ok) "" else shareFailedText
                            noticeIsError = !ok
                        })
                        TapText(look, stringResource(R.string.logs_clear), accent, largeTarget = true, onClick = {
                            notice = ""
                            confirmingClear = true
                        })
                    }
                }
                TapText(look, stringResource(R.string.close_button), muted, onClick = onClose)
            }
        }
    }
}

/**
 * The whole log as one piece of text for copying or sharing: a first line
 * naming the app and the Android version and device, then each entry
 * (newest first) with a blank line between.
 */
private fun logText(head: String, entries: List<String>): String {
    val device = "Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"
    return "$head ($device)\n\n" + entries.joinToString("\n") { it.trimEnd() + "\n" }
}

/** Puts [text] on the clipboard. Returns false if Android has no clipboard to give. */
private fun copyToClipboard(context: Context, text: String): Boolean {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return false
    return try {
        clipboard.setPrimaryClip(ClipData.newPlainText("zerohour error log", text))
        true
    } catch (e: RuntimeException) {
        false
    }
}

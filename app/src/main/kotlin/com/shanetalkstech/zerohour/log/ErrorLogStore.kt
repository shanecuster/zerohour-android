package com.shanetalkstech.zerohour.log

import java.io.File
import java.io.IOException

/**
 * The file behind the error log: appends entries to one text file and keeps
 * that file from growing past a fixed size by throwing away the OLDEST
 * entries first.
 *
 * This class knows nothing about Android (it only uses `java.io.File`), on
 * purpose: that lets the size limit and the trimming be tested with ordinary
 * unit tests on a computer, with no phone or emulator. The Android-specific
 * parts (where the file lives, the app version, the crash handler) are in
 * [ErrorLog].
 *
 * ## File format
 * The file is plain text, so it can be read, copied or shared as it is. It is
 * a list of entries, oldest first. Each entry starts with a header line that
 * begins with [MARKER] ("@@ "), followed by any number of body lines:
 *
 * ```
 * @@ 2026-12-04 21:30:05 | 0.4.2 (11) | refresh
 * UnknownHostException: no address for example.com
 *     at ...
 * ```
 *
 * A body line that happens to start with "@@ " would look like the start of a
 * new entry, so [append] puts one space in front of such a line.
 *
 * ## Size limit
 * When the file grows past [maxBytes], whole entries are dropped from the
 * start (the oldest) until it is at most [trimToBytes]. Trimming down to a
 * smaller size than the limit, instead of to the limit itself, means the file
 * is rewritten once in a while instead of after every single new entry. The
 * newest entry is never dropped.
 *
 * Every public function takes a lock first (`synchronized`), because errors
 * can be logged from several threads at once (the screen, background work, the
 * crash handler) and two writers must not interleave their text.
 *
 * @property file the log file. Its folder is created when first needed.
 * @property maxBytes the size above which the oldest entries are dropped.
 * @property trimToBytes the size to trim down to. Must be smaller than [maxBytes].
 * @property maxEntryChars the longest one entry's text may be (in characters);
 *   a longer one is cut and marked, so one huge stack trace cannot fill the file.
 */
class ErrorLogStore(
    private val file: File,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val trimToBytes: Int = DEFAULT_TRIM_TO_BYTES,
    private val maxEntryChars: Int = DEFAULT_MAX_ENTRY_CHARS,
) {

    /**
     * Adds one entry to the end of the file, then trims the file if it has
     * grown past [maxBytes].
     *
     * Logging an error must never cause an error of its own, so any problem
     * with the file (disk full, folder missing, no permission) is swallowed
     * and reported only as a `false` return value.
     *
     * @param header one line saying when, which version and where, such as
     *   "2026-12-04 21:30:05 | 0.4.2 (11) | refresh". Line breaks in it are
     *   replaced with spaces so it stays one line.
     * @param body the details (the error text and stack trace). May have many
     *   lines. Cut to [maxEntryChars] if longer.
     * @return `true` if the entry was written, `false` if the file could not
     *   be written.
     */
    fun append(header: String, body: String): Boolean = synchronized(lock) {
        try {
            // Make sure the folder exists. `?.` skips the call if the file has
            // no parent folder (it always does here, but the type allows null).
            file.parentFile?.mkdirs()
            file.appendText(buildEntry(header, body), Charsets.UTF_8)
            // Only parse and rewrite the file when it is actually too big.
            if (file.length() > maxBytes) trim()
            true
        } catch (e: IOException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    /**
     * Every entry in the file, oldest first, each as its full text (header
     * line plus body, ending in a line break).
     *
     * Text before the first header line (which only a damaged file would
     * have) is ignored. A missing or unreadable file gives an empty list.
     */
    fun entries(): List<String> = synchronized(lock) {
        try {
            if (!file.exists()) emptyList() else parse(file.readText(Charsets.UTF_8))
        } catch (e: IOException) {
            emptyList()
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    /** The file's current size in bytes (0 if it does not exist). */
    fun sizeBytes(): Long = synchronized(lock) { if (file.exists()) file.length() else 0L }

    /**
     * Deletes the whole log.
     *
     * @return `true` if the log is gone afterwards (including when there was
     *   nothing to delete), `false` if the file could not be deleted.
     */
    fun clear(): Boolean = synchronized(lock) {
        try {
            !file.exists() || file.delete()
        } catch (e: SecurityException) {
            false
        }
    }

    /**
     * Builds the text of one entry: the header line, then the body with
     * "@@ " at the start of a line made harmless, cut to [maxEntryChars].
     */
    private fun buildEntry(header: String, body: String): String {
        // The header must be a single line, or the next line would be read as body.
        val oneLineHeader = header.replace('\n', ' ').replace('\r', ' ')

        // Cut a very long body, and say so. `take(n)` keeps the first n characters.
        val shortBody = if (body.length > maxEntryChars) {
            body.take(maxEntryChars) + "\n[truncated]"
        } else {
            body
        }

        // A body line that begins with the marker would be mistaken for a new
        // entry when the file is read back, so give such lines a leading space.
        val safeBody = shortBody.lines().joinToString("\n") { line ->
            if (line.startsWith(MARKER)) " $line" else line
        }
        return "$MARKER$oneLineHeader\n$safeBody\n"
    }

    /**
     * Cuts [text] into entries at each line that starts with [MARKER].
     * Everything before the first such line is dropped.
     */
    private fun parse(text: String): List<String> {
        val entries = mutableListOf<StringBuilder>()
        for (line in text.split('\n')) {
            // A header line starts a new entry.
            if (line.startsWith(MARKER)) entries.add(StringBuilder())
            // `lastOrNull() ?: continue` skips any junk before the first header.
            val current = entries.lastOrNull() ?: continue
            current.append(line).append('\n')
        }
        // Every entry ends with exactly one line break (splitting on '\n' leaves
        // an empty piece after the file's final line break, which would
        // otherwise add a stray blank line to the last entry).
        return entries.map { it.toString().trimEnd('\n') + "\n" }
    }

    /**
     * Drops the oldest entries until the file is at most [trimToBytes], then
     * rewrites it. The newest entry always stays, even if it alone is larger.
     * Called with [lock] already held.
     */
    private fun trim() {
        val kept = ArrayDeque(parse(file.readText(Charsets.UTF_8)))

        // Total size in BYTES (not characters): accented letters and symbols
        // take more than one byte in UTF-8, and the limit is about the file.
        var total = kept.sumOf { it.toByteArray(Charsets.UTF_8).size.toLong() }
        while (kept.size > 1 && total > trimToBytes) {
            total -= kept.removeFirst().toByteArray(Charsets.UTF_8).size
        }

        // Write the shortened log to a side file first and then rename it over
        // the real one. A rename replaces the file in one step, so a crash or
        // a full disk in the middle cannot leave a half-written log.
        val temp = File(file.path + ".tmp")
        temp.writeText(kept.joinToString(""), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            // Rename refused: write straight over the log instead.
            file.writeText(kept.joinToString(""), Charsets.UTF_8)
            temp.delete()
        }
    }

    companion object {
        /** The start of every entry's header line. */
        const val MARKER = "@@ "

        /** The log may grow to this many bytes (128 KB) before it is trimmed. */
        const val DEFAULT_MAX_BYTES = 128 * 1024

        /** A trim shrinks the log to this many bytes (96 KB), the oldest entries first. */
        const val DEFAULT_TRIM_TO_BYTES = 96 * 1024

        /** One entry's text is cut at this many characters (16,000). */
        const val DEFAULT_MAX_ENTRY_CHARS = 16_000

        /** Held while the file is read or changed, so writers take turns. */
        private val lock = Any()
    }
}

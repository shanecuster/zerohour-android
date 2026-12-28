package com.shanetalkstech.zerohour.log

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Tests for [ErrorLogStore]: writing, reading back, the size limit, and the
 * rule that only the OLDEST entries are thrown away.
 *
 * These are plain JVM unit tests, run with `./gradlew testDebugUnitTest` (or
 * the green arrow in Android Studio). They need no phone or emulator because
 * [ErrorLogStore] only uses `java.io.File`.
 */
class ErrorLogStoreTest {

    /**
     * A fresh, empty temporary folder for each test, deleted afterwards by
     * JUnit. Each test makes its log file inside it, so tests never see each
     * other's files.
     */
    @get:Rule
    val folder = TemporaryFolder()

    /** A log file path in the temporary folder (the file itself is not created yet). */
    private fun logFile(): File = File(folder.root, "errors.log")

    /** A small store with tight limits so tests can reach the limit quickly. */
    private fun smallStore(file: File) =
        ErrorLogStore(file, maxBytes = 1_000, trimToBytes = 600, maxEntryChars = 400)

    /** An entry written can be read back with its header and body. */
    @Test
    fun appendedEntryIsReadBack() {
        val store = ErrorLogStore(logFile())

        assertTrue(store.append("2026-12-04 21:30:05 | 0.4.2 (11) | refresh", "boom\n  at A.b"))

        val entries = store.entries()
        assertEquals(1, entries.size)
        assertEquals(
            "@@ 2026-12-04 21:30:05 | 0.4.2 (11) | refresh\nboom\n  at A.b\n",
            entries[0],
        )
    }

    /** Entries come back oldest first, in the order they were written. */
    @Test
    fun entriesKeepTheirOrder() {
        val store = ErrorLogStore(logFile())
        store.append("one", "first")
        store.append("two", "second")
        store.append("three", "third")

        val headers = store.entries().map { it.lineSequence().first() }

        assertEquals(listOf("@@ one", "@@ two", "@@ three"), headers)
    }

    /** A missing file is an empty log, not an error. */
    @Test
    fun missingFileIsAnEmptyLog() {
        val store = ErrorLogStore(logFile())

        assertTrue(store.entries().isEmpty())
        assertEquals(0L, store.sizeBytes())
    }

    /**
     * The file never stays above its limit: after many appends it is within
     * [ErrorLogStore.maxBytes], the newest entry is still there, and the
     * oldest one is gone.
     */
    @Test
    fun oldestEntriesAreDroppedWhenTheFileGetsTooBig() {
        val file = logFile()
        val store = smallStore(file)

        // Each entry is about 100 bytes, so 50 of them (5,000 bytes) go far
        // past the 1,000-byte limit and force several trims.
        for (i in 1..50) {
            store.append("entry $i", "x".repeat(80))
            assertTrue("after entry $i the file is ${file.length()} bytes", file.length() <= 1_000)
        }

        val headers = store.entries().map { it.lineSequence().first() }
        assertEquals("the newest entry survives", "@@ entry 50", headers.last())
        assertFalse("the oldest entry is gone", headers.contains("@@ entry 1"))
        // What is left is a run of the newest entries with no gaps.
        val numbers = headers.map { it.removePrefix("@@ entry ").toInt() }
        assertEquals((numbers.first()..50).toList(), numbers)
    }

    /** Trimming removes whole entries only, never half of one. */
    @Test
    fun trimmingKeepsEntriesWhole() {
        val store = smallStore(logFile())
        for (i in 1..30) store.append("entry $i", "line a\nline b\nline c")

        for (entry in store.entries()) {
            assertTrue(entry.startsWith("@@ entry "))
            assertTrue("a cut entry would lose its last line", entry.endsWith("line c\n"))
        }
    }

    /**
     * The limit is in BYTES. Accented letters and symbols take two or three
     * bytes each in UTF-8, so counting characters would let the file grow too
     * far.
     */
    @Test
    fun theLimitCountsBytesNotCharacters() {
        val file = logFile()
        val store = smallStore(file)

        // "é" is 2 bytes in UTF-8, so each 60-character body is about 120 bytes.
        for (i in 1..40) store.append("entry $i", "é".repeat(60))

        assertTrue("file is ${file.length()} bytes", file.length() <= 1_000)
    }

    /** One huge error is cut and marked, so it cannot fill the whole file. */
    @Test
    fun aVeryLongEntryIsTruncated() {
        val store = ErrorLogStore(logFile(), maxEntryChars = 100)

        store.append("big", "y".repeat(5_000))

        val entry = store.entries().single()
        assertTrue(entry.contains("[truncated]"))
        assertTrue("entry is ${entry.length} chars", entry.length < 200)
    }

    /**
     * A body line that starts with the marker must not be mistaken for the
     * start of a second entry when the file is read back.
     */
    @Test
    fun aBodyLineLikeAHeaderDoesNotSplitTheEntry() {
        val store = ErrorLogStore(logFile())

        store.append("real", "message\n@@ looks like a header\nmore")

        assertEquals(1, store.entries().size)
    }

    /** A line break in the header is replaced, so the header stays one line. */
    @Test
    fun aHeaderStaysOnOneLine() {
        val store = ErrorLogStore(logFile())

        store.append("one\ntwo", "body")

        val entry = store.entries().single()
        assertEquals("@@ one two", entry.lineSequence().first())
    }

    /** Junk before the first header (only a damaged file has any) is ignored. */
    @Test
    fun textBeforeTheFirstHeaderIsIgnored() {
        val file = logFile()
        file.writeText("stray text\nmore stray text\n@@ real\nbody\n")
        val store = ErrorLogStore(file)

        val entries = store.entries()

        assertEquals(1, entries.size)
        assertEquals("@@ real\nbody\n", entries[0])
    }

    /** Clearing removes the log, and clearing an empty log is fine too. */
    @Test
    fun clearEmptiesTheLog() {
        val file = logFile()
        val store = ErrorLogStore(file)
        store.append("one", "body")

        assertTrue(store.clear())
        assertTrue(store.entries().isEmpty())
        assertFalse(file.exists())
        assertTrue("clearing nothing still succeeds", store.clear())
    }

    /** After a clear, new entries start a fresh log. */
    @Test
    fun appendingAfterAClearStartsAgain() {
        val store = ErrorLogStore(logFile())
        store.append("old", "body")
        store.clear()

        store.append("new", "body")

        assertEquals(listOf("@@ new\nbody\n"), store.entries())
    }

    /**
     * Writing to a place that cannot exist must not throw: a logger that
     * crashes the app would be worse than no logger. The folder "blocker" is
     * a plain file here, so a log file "inside" it can never be created.
     */
    @Test
    fun anUnwritableLocationReturnsFalseInsteadOfThrowing() {
        val blocker = folder.newFile("blocker")
        val store = ErrorLogStore(File(blocker, "errors.log"))

        assertFalse(store.append("one", "body"))
        assertTrue(store.entries().isEmpty())
    }
}

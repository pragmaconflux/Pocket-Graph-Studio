package com.abrah.nightmare

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class StreamExportTest {
    private val calls = mutableListOf<String>()
    private fun export(failure: String) = runBlocking {
        StreamStorage.pendingExport(create = {
            calls.add("create")
            if (failure == "create") throw IOException("storage full")
            "new-row"
        }, write = { row ->
            calls.add("write " + row)
            if (failure == "write") throw IOException("out of space")
            if (failure == "cancel") throw CancellationException()
        }, publish = { row ->
            calls.add("publish " + row)
            failure != "publish"
        }, remove = { calls.add("remove " + it) })
    }

    @get:org.junit.Rule val temp = org.junit.rules.TemporaryFolder()

    @Test fun expiredOrEmptyPreviewsCannotBeExported() {
        val empty = temp.newFile("empty.mp4")
        val exports = StreamExports<String>()
        assertFalse(exports.requestPicker(empty, false))
        assertNull(exports.movieSource(empty, false))
        empty.writeBytes(byteArrayOf(1))
        exports.staged(empty, empty.length(), null)
        assertTrue(exports.requestPicker(empty, false))
        empty.writeBytes(byteArrayOf())
        assertNull(exports.finishPicker(true, empty, null))
        empty.delete()
        assertFalse(exports.playable(empty))
        assertFalse(exports.playable(null))
    }

    @Test fun pickerNeverSubstitutesAnotherPreview() {
        val a = temp.newFile("a.mp4").apply { writeBytes(byteArrayOf(1)) }
        val b = temp.newFile("b.mp4").apply { writeBytes(byteArrayOf(2)) }
        val exports = StreamExports<String>()
        exports.staged(a, a.length(), null)
        exports.staged(b, b.length(), a)
        assertTrue(exports.requestPicker(a, false))
        assertFalse(exports.requestPicker(b, false))
        assertEquals(a, exports.finishPicker(true, b, a))
        assertNull(exports.finishPicker(true, b, a))
        assertTrue(exports.requestPicker(a, false))
        assertNull(exports.finishPicker(false, b, a))
        assertTrue(exports.requestPicker(a, false))
        assertNull(exports.finishPicker(true, b, null))
        assertTrue(exports.requestPicker(b, false))
        b.delete()
        assertNull(exports.finishPicker(true, b, a))
    }

    @Test fun moviesSaveIsPerPreviewAndExcludesDrafts() {
        val a = temp.newFile("a.mp4").apply { writeBytes(byteArrayOf(1)) }
        val b = temp.newFile("b.mp4").apply { writeBytes(byteArrayOf(2)) }
        val exports = StreamExports<String>()
        exports.staged(a, a.length(), null)
        exports.staged(b, b.length(), a)
        assertFalse(exports.requestPicker(a, true))
        assertNull(exports.movieSource(a, true))
        assertEquals(a, exports.movieSource(a, false))
        exports.record(a, "first", b, a)
        assertNull(exports.movieSource(a, false))
        assertEquals(b, exports.movieSource(b, false))
        exports.record(b, "second", b, a)
        assertEquals("first", exports.published(a))
        assertEquals("second", exports.published(b))
        assertNull(exports.movieSource(b, false))
    }

    @Test fun confirmedRemovalReenablesOnlyTheSelectedMovie() = runBlocking {
        val a = temp.newFile("a.mp4").apply { writeText("one") }
        val b = temp.newFile("b.mp4").apply { writeText("two") }
        val exports = StreamExports<String>()
        exports.staged(a, a.length(), null)
        exports.staged(b, b.length(), a)
        exports.record(a, "first", b, a)
        exports.record(b, "second", b, a)
        exports.recordDocument(a, b, a)
        assertFalse(exports.refreshMovie(a) { true })
        assertFalse(exports.refreshMovie(a) { null })
        assertFalse(exports.refreshMovie(a) { throw SecurityException("provider") })
        assertNull(exports.movieSource(a, false))
        assertFalse(exports.refreshMovie(a) {
            exports.record(a, "newer", b, a)
            false
        })
        assertEquals("newer", exports.published(a))
        assertTrue(exports.refreshMovie(a) { it != "newer" })
        assertEquals(a, exports.movieSource(a, false))
        assertTrue(exports.saveHint(a, false).contains("chosen location"))
        assertNull(exports.movieSource(b, false))
        assertEquals("second", exports.published(b))
        assertFalse(exports.refreshMovie(a) { error("no saved row") })
    }

    @Test fun cancelledQueryDoesNotForgetTheSavedMovie() {
        val file = temp.newFile()
        val exports = StreamExports<String>()
        exports.record(file, "movie", file, null)
        assertThrows(CancellationException::class.java) {
            runBlocking { exports.refreshMovie(file) { throw CancellationException() } }
        }
        assertEquals("movie", exports.published(file))
    }

    @Test fun documentSaveFollowsTheOriginalClipAndSurvivesPreviewExpiry() {
        val latest = temp.newFile().apply { writeBytes(byteArrayOf(1)) }
        val previous = temp.newFile().apply { writeBytes(byteArrayOf(2)) }
        val exports = StreamExports<String>()
        exports.staged(previous, previous.length(), null)
        exports.staged(latest, latest.length(), previous)
        assertTrue(exports.requestPicker(previous, false))
        assertNull(exports.finishPicker(false, latest, previous))
        assertTrue(exports.saveHint(previous, false).contains("Temporary"))
        assertTrue(exports.requestPicker(previous, false))
        val source = requireNotNull(exports.finishPicker(true, latest, previous))
        exports.recordDocument(source, latest, previous)
        assertTrue(exports.saveHint(previous, false).contains("chosen location"))
        assertFalse(exports.saveHint(previous, false).contains("Movies"))
        assertEquals(previous, exports.movieSource(previous, false))
        assertTrue(exports.saveHint(latest, false).contains("Temporary"))
        exports.record(previous, "movie", latest, previous)
        assertTrue(previous.delete())
        val hint = exports.saveHint(previous, true)
        assertTrue(hint.contains("expired") && hint.contains(StreamStorage.MOVIES) && hint.contains("chosen"))
        assertNull(exports.movieSource(previous, false))
        assertFalse(exports.saveHint(latest, true).contains("Saved"))
    }

    @Test fun replacedOrMissingPreviewsCannotBeRevivedByMatchingLength() {
        val a = temp.newFile("first.mp4").apply { writeText("123") }
        val b = temp.newFile("next.mp4").apply { writeText("456") }
        val exports = StreamExports<String>()
        exports.staged(a, 3, null)
        exports.staged(b, 3, a)
        assertTrue(exports.requestPicker(a, false))
        assertTrue(a.setLastModified(a.lastModified() - 60000))
        assertNull(exports.finishPicker(true, b, a))
        assertNull(exports.movieSource(a, false))
        assertTrue(exports.playable(b))
        assertTrue(a.delete())
        exports.staged(a, 3, b)
        a.writeText("456")
        assertFalse(exports.playable(a))
        assertTrue(exports.playable(b))
    }

    @Test fun changedLengthsBlockBothRoutesEvenWithAnOpenPicker() {
        val f = temp.newFile()
        val exports = StreamExports<String>()
        for (size in listOf(4, 12)) {
            f.writeBytes(ByteArray(8))
            exports.staged(f, 8L, null)
            assertEquals(f, exports.movieSource(f, false))
            assertTrue(exports.requestPicker(f, false))
            f.writeBytes(ByteArray(size))
            assertNull(exports.finishPicker(true, f, null))
            assertFalse(exports.requestPicker(f, false))
            assertNull(exports.movieSource(f, false))
            assertEquals(8L, exports.expected(f))
        }
    }

    @Test fun successPublishesAfterWriting() {
        assertEquals("new-row", export(""))
        assertEquals(listOf("create", "write new-row", "publish new-row"), calls)
    }

    @Test fun failedCreationLeavesOtherMediaAlone() {
        assertTrue(runCatching { export("create") }.exceptionOrNull() is IOException)
        assertEquals(listOf("create"), calls)
    }

    @Test fun incompleteCopiesAreNeverPublished() {
        for (failure in listOf("cancel", "write")) {
            calls.clear()
            val error = runCatching { export(failure) }.exceptionOrNull()
            assertTrue(if (failure == "cancel") error is CancellationException else error is IOException)
            assertEquals(listOf("create", "write new-row", "remove new-row"), calls)
        }
    }

    @Test fun failedPublicationCleansOnlyTheCreatedRow() {
        assertTrue(runCatching { export("publish") }.isFailure)
        assertEquals(listOf("create", "write new-row", "publish new-row", "remove new-row"), calls)
    }
}

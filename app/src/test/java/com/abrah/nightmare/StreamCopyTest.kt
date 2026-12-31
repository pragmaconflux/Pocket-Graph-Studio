package com.abrah.nightmare

import android.net.Uri
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StreamCopyTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun reportRequiresSuccessfulCloseAndProtectsStorageDetails() = runBlocking {
        val data = "384 × 384 · 29.5 °C"
        val result = java.io.ByteArrayOutputStream()
        val saved = StreamExportAttempt(StreamDestination.REPORT)
        StreamStorage.writeReport(data, saved) { result }
        assertArrayEquals(data.toByteArray(), result.toByteArray())
        assertEquals("Measurements saved.", saved.result(CancellationException()))
        val failed = StreamExportAttempt(StreamDestination.REPORT)
        val failure = runCatching {
            StreamStorage.writeReport(data, failed) {
                object : java.io.ByteArrayOutputStream() {
                    override fun close() { throw java.io.IOException("private document path") }
                }
            }
        }.exceptionOrNull() as java.io.IOException
        val message = failed.result(failure)
        assertTrue(message.contains("incomplete"))
        assertFalse(message.contains("private") || message.contains("MP4"))
        val early = StreamExportAttempt(StreamDestination.REPORT)
        val output = java.io.ByteArrayOutputStream()
        val job = launch { StreamStorage.writeReport(data, early) { cancel(); output } }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(0, output.size())
        assertTrue(early.result().contains("incomplete"))
    }

    @Test fun copiesAcrossBufferBoundariesAndTruncatesOldTail() = runBlocking {
        val data = ByteArray(524301) { (it * 31).toByte() }
        val source = dir.newFile().apply { writeBytes(data) }
        val out = dir.newFile().apply { writeBytes(ByteArray(data.size + 1024)) }
        val updates = mutableListOf<StreamProgress.Display>()
        StreamStorage.save(RuntimeEnvironment.getApplication(), source, Uri.fromFile(out), source.length()) {
            updates.add(it)
        }
        assertEquals(listOf(49, 99, null), updates.map { it.progress?.step })
        assertEquals("Finishing MP4 save…", updates.last().label)
        assertArrayEquals(data, out.readBytes())
    }

    @Test fun cancellationDuringCopyStopsUpdatesAndLeavesSourceIntact() = runBlocking {
        val source = dir.newFile().apply { writeBytes(ByteArray(800000)) }
        val out = dir.newFile()
        val steps = mutableListOf<Int?>()
        val attempt = StreamExportAttempt(StreamDestination.MP4)
        val job = launch {
            StreamStorage.save(RuntimeEnvironment.getApplication(), source, Uri.fromFile(out), source.length(), attempt::opened) {
                steps.add(it.progress?.step)
                cancel()
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(attempt.result().contains("incomplete"))
        assertEquals(listOf(32), steps)
        assertEquals(800000L, source.length())
        assertEquals(262144L, out.length())
    }

    @Test fun errorsAreActionableAndLateCancellationPreservesSuccess() {
        val picker = StreamExportAttempt(StreamDestination.MP4)
        assertEquals("Save stopped.", picker.result())
        for (failure in listOf(SecurityException("private"), java.io.FileNotFoundException("private"),
            java.io.IOException("private"), UnsupportedOperationException("private"), IllegalStateException("private"))) {
            assertFalse(picker.result(failure).contains("private"))
            assertFalse(picker.result(failure).contains("incomplete"))
        }
        picker.opened()
        assertTrue(picker.result(java.io.IOException()).contains("incomplete"))
        picker.completed()
        assertEquals("MP4 saved.", picker.result(CancellationException()))
        val movie = StreamExportAttempt(StreamDestination.MOVIES)
        movie.opened()
        assertFalse(movie.result().contains("incomplete"))
        movie.completed()
        assertTrue(movie.result().contains(StreamStorage.MOVIES))
    }

    @Test fun stalePreviewStampCannotOverwriteDestinationOrPublishAMixedCopy() = runBlocking {
        val file = dir.newFile().apply { writeBytes(ByteArray(800000)) }
        val out = dir.newFile().apply { writeText("original") }
        val selection = StreamExports<String>()
        selection.staged(file, file.length(), null)
        val first = selection.source(file)
        assertTrue(file.setLastModified(file.lastModified() - 60000))
        val attempt = StreamExportAttempt(StreamDestination.MP4)
        val failure = runCatching {
            StreamStorage.save(RuntimeEnvironment.getApplication(), file, Uri.fromFile(out),
                first.bytes, attempt::opened, first)
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("original", out.readText())
        assertFalse(attempt.result().contains("incomplete"))
        selection.staged(file, file.length(), null)
        val current = selection.source(file)
        val events = mutableListOf<String>()
        val aborted = runCatching {
            StreamStorage.pendingExport(create = { events.add("create"); Uri.fromFile(out) }, write = {
                StreamStorage.save(RuntimeEnvironment.getApplication(), file, it,
                    current.bytes, attempt::opened, current) {
                    if (it.progress?.step == 32) assertTrue(file.setLastModified(file.lastModified() - 60000))
                }
            }, publish = { events.add("publish") }, remove = { events.add("remove") })
        }.exceptionOrNull()
        assertTrue(aborted is IllegalStateException)
        assertEquals(listOf("create", "remove"), events)
        assertTrue(attempt.result().contains("incomplete"))
    }

    @Test fun stagingOnlyReleasesTracksForTheInspectedFile() = runBlocking {
        val source = dir.newFile().apply { writeText("verified") }
        val target = java.io.File(dir.root, "staged.mp4")
        var released = 0
        suspend fun stage(inspect: () -> String) =
            StreamStorage.stageChecked(source, target, { released++ }, inspect)
        assertTrue(runCatching { stage {
            check(source.setLastModified(source.lastModified() - 60000))
            "video"
        } }.isFailure)
        assertFalse(target.exists())
        val job = launch { stage { cancel(); "cancelled" } }
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(target.exists())
        target.writeText("other")
        assertTrue(runCatching { stage { "occupied" } }.isFailure)
        assertEquals("other", target.readText())
        assertEquals(0, released)
        assertTrue(target.delete())
        assertEquals("checked", stage { "checked" })
        assertEquals("verified", target.readText())
        assertFalse(source.exists())
        assertEquals(1, released)
    }

    @Test fun staleAndCancelledCopiesNeverOpenTheDestination() = runBlocking {
        val source = dir.newFile().apply { writeText("src") }
        val out = dir.newFile().apply { writeText("untouched") }
        suspend fun save(size: Long) =
            StreamStorage.save(RuntimeEnvironment.getApplication(), source, Uri.fromFile(out), size)
        assertTrue(runCatching { save(4) }.exceptionOrNull() is IllegalStateException)
        assertEquals("untouched", out.readText())
        val job = launch {
            cancel()
            save(3)
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals("untouched", out.readText())
    }
}

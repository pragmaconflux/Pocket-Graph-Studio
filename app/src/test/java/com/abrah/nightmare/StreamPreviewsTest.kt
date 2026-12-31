package com.abrah.nightmare

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamPreviewsTest {
    @get:Rule val dir = TemporaryFolder()
    private val now = System.currentTimeMillis()
    private fun old(file: File = StreamPreviews.destination(dir.root)) = file.apply {
        writeText("fixture")
        check(setLastModified(now - 2 * 86_400_000L))
    }

    @Test fun renderCancellationReportsOnlyPlayableResults() {
        val exports = StreamExports<String>()
        assertEquals("Stopped.", exports.renderStopped(null, null, null, "Ready"))
        val original = old()
        val result = old()
        exports.staged(original, original.length(), null)
        assertEquals("Stopped. Your previous preview is still available.",
            exports.renderStopped(original, original, original, "Ready"))
        exports.staged(result, result.length(), original)
        assertEquals("Draft ready", exports.renderStopped(original, result, result, "Draft ready"))
        assertEquals("Clip ready", exports.renderStopped(null, result, result, "Clip ready"))
        result.writeText("x")
        assertEquals("Stopped.", exports.renderStopped(original, result, result, "Ready"))
        assertTrue(exports.playable(original))
    }

    @Test fun sweepPreservesComparisonsOtherFilesAndRecentClips() {
        val current = old()
        val previous = old()
        val stale = old()
        val recent = StreamPreviews.destination(dir.root).apply { writeText("new") }
        val folder = StreamPreviews.destination(dir.root).apply { check(mkdir()) }
        val nested = old(StreamPreviews.destination(folder))
        check(folder.setLastModified(stale.lastModified()))
        val protected = listOf("movie.mp4", "streamcore-test.mp4", stale.name + ".part",
            stale.name.replaceRange(24, 25, "3"), "streamcore-h3.av", "checkpoint.json")
            .map { old(File(dir.root, it)) }
        assertEquals(1, StreamPreviews.prune(dir.root, current, previous, now))
        assertFalse(stale.exists())
        assertTrue((protected + listOf(current, previous, recent, folder, nested)).all { it.exists() })
    }

    @Test fun limitsDeletionAndHandlesMissingCache() {
        repeat(18) { old() }
        assertEquals(16, StreamPreviews.prune(dir.root, null, null))
        assertEquals(2, StreamPreviews.prune(dir.root, null, null))
        assertEquals(0, StreamPreviews.prune(File(dir.root, "gone"), null, null))
    }

    @Test fun sweepsOnlyRecognizableAbandonedEncodingWork() {
        val abandoned = listOf("mux" to ".audio", "retry" to ".mp4", "video" to ".mp4").map { (kind, ext) ->
            old(File.createTempFile("streamcore-work-$kind-", ext, dir.root))
        }
        val unrelated = listOf("video-123.mp4", "streamcore-work-mux-2.mp4",
            "streamcore-work-retry-me.mp4", "streamcore-work-video-3.mp4.bak").map { old(File(dir.root, it)) }
        val recent = File.createTempFile("streamcore-work-video-", ".mp4", dir.root)
        assertEquals(3, StreamPreviews.prune(dir.root, null, null))
        assertTrue(abandoned.none { it.exists() })
        assertTrue((unrelated + recent).all { it.exists() })
    }

    @Test fun skipsSymlinks() {
        val target = old(File(dir.root, "original"))
        val link = StreamPreviews.destination(dir.root).toPath()
        try { Files.createSymbolicLink(link, target.toPath()) }
        catch (e: java.io.IOException) { org.junit.Assume.assumeNoException(e) }
        assertEquals(0, StreamPreviews.prune(dir.root, null, null))
        assertTrue(Files.isSymbolicLink(link))
        assertTrue(target.exists())
    }
}

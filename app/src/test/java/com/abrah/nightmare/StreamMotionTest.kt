package com.abrah.nightmare

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StreamMotionTest {
    @get:Rule val folder = TemporaryFolder()
    private val cache get() = folder.root
    private val latent get() = StreamLatents.file(cache)
    private val record get() = File(cache, "stream-motion.json")

    private fun fixture(): StreamRecovery.Motion {
        val d = StreamDraft(scene = "A boat", camera = "Still", dialogue = "Hi", voice = "Low",
            seed = "76", frames = 22, live = true, serial = true, width = 384, height = 384)
        latent.writeBytes(java.nio.ByteBuffer.allocate(104).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putLong(0x5047534341563031L).putLong(2).array())
        val preview = StreamPreviews.destination(cache).apply { writeText("movie") }
        return StreamRecovery.Motion(d, requireNotNull(StreamLatents.fingerprint(latent)), preview, preview.length())
    }

    @Test fun canRecoverWithoutPreviewButNeverWithoutExactLatents() {
        val motion = fixture()
        StreamRecovery.keepMotion(cache, motion)
        assertEquals(motion, StreamRecovery.findMotion(cache))
        assertTrue(motion.preview.delete())
        assertEquals(motion, StreamRecovery.findMotion(cache))
        latent.writeBytes(latent.readBytes().apply { this[lastIndex] = 5 })
        assertNull(StreamRecovery.findMotion(cache))
        assertTrue(latent.delete())
        assertNull(StreamRecovery.findMotion(cache))
        StreamRecovery.forgetMotion(cache)
        assertFalse(record.exists())
    }

    @Test fun sweepPreservesKeptPreviewAfterRestartUntilForgotten() {
        val motion = fixture()
        StreamRecovery.keepMotion(cache, motion)
        val stale = StreamPreviews.destination(cache).apply { writeText("unused") }
        val old = System.currentTimeMillis() - 2L * 86_400_000
        assertTrue(stale.setLastModified(old))
        assertTrue(motion.preview.setLastModified(old))
        assertEquals(1, StreamPreviews.prune(cache, null, null))
        assertFalse(stale.exists())
        assertEquals("movie", motion.preview.readText())
        assertEquals(motion, StreamRecovery.findMotion(cache))
        assertTrue(StreamRecovery.forgetMotion(cache))
        assertEquals(1, StreamPreviews.prune(cache, null, null))
        assertFalse(motion.preview.exists())
        assertTrue(latent.exists())
    }

    @Test fun interruptedReplacementRetainsTheOldTensorAndRecoveryRecord() {
        val saved = fixture()
        StreamRecovery.keepMotion(cache, saved)
        val next = StreamLatents.prepare(cache)
        next.writeText("truncated")
        val partial = File(next.path + ".part").apply { writeText("partial") }
        assertNull(StreamLatents.promote(cache))
        StreamLatents.clearPending(cache)
        assertFalse(next.exists())
        assertFalse(partial.exists())
        assertEquals(saved, StreamRecovery.findMotion(cache))
        assertTrue(saved.preview.isFile)
        val updated = latent.readBytes().apply { this[lastIndex] = 1 }
        StreamLatents.prepare(cache).writeBytes(updated)
        assertEquals(saved, StreamRecovery.findMotion(cache))
        assertEquals(PocketPack.digest(updated.inputStream()), StreamLatents.promote(cache))
        assertFalse(next.exists())
        assertArrayEquals(updated, latent.readBytes())
        assertNull(StreamRecovery.findMotion(cache))
    }

    @Test fun invalidSettingsCannotReplaceExistingRecord() {
        val motion = fixture()
        StreamRecovery.keepMotion(cache, motion)
        for (bad in listOf(motion.copy(preview = File(cache, "../" + motion.preview.name)),
            motion.copy(preview = File(cache, "personal.mp4")),
            motion.copy(draft = motion.draft.copy(input = ClipInput.FIRST)),
            motion.copy(draft = motion.draft.copy(scene = "a".repeat(262144))))) {
            assertThrows(IllegalArgumentException::class.java) { StreamRecovery.keepMotion(cache, bad) }
            assertEquals(motion, StreamRecovery.findMotion(cache))
        }
        record.writeText(record.readText().replace("A boat", "A goat"))
        assertNull(StreamRecovery.findMotion(cache))
    }
}

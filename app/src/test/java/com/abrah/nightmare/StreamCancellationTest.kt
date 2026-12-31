package com.abrah.nightmare

import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StreamCancellationTest {
    private val queue = ArrayDeque<Runnable>()
    private val dispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.addLast(block) }
    }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private fun core() = StreamCore(RuntimeEnvironment.getApplication(), scope,
        { error("Unexpected engine launch") }, { error("Unexpected lock acquisition") })
    private fun drain() { while (queue.isNotEmpty()) queue.removeFirst().run() }

    @Test fun stopBeforeDispatchUnlocksNextOperation() {
        val stream = core()
        stream.render()
        assertTrue(stream.active)
        stream.cancel()
        assertTrue(stream.stopping)
        assertEquals("Stopping…", stream.status)
        stream.cancel()
        assertTrue(stream.active)
        stream.render()
        assertEquals("Stopping…", stream.status)
        drain()
        assertFalse(stream.stopping)
        assertFalse(stream.active)
        assertEquals("Stopped.", stream.status)
        stream.render()
        drain()
        assertEquals("Confirm permission to use H3.", stream.status)
        stream.cancel()
        assertEquals("Confirm permission to use H3.", stream.status)
        assertFalse(stream.active)
        scope.cancel()
    }

    @Test fun latentAvailabilityDoesNotDependOnPreviewFile() {
        val stream = core()
        val file = java.io.File(RuntimeEnvironment.getApplication().cacheDir, "streamcore-h3.av")
        check(!file.exists())
        try {
            assertFalse(stream.latentAvailable())
            file.createNewFile()
            assertFalse(stream.latentAvailable())
            file.writeBytes(byteArrayOf(1, 2, 3))
            assertFalse(stream.latentAvailable())
            val bytes = java.nio.ByteBuffer.allocate(104).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putLong(0x5047534341563031L).putLong(2).array()
            file.writeBytes(bytes)
            assertFalse(stream.canDecode)
            stream.rememberDraft(stream.draft)
            assertNull(stream.preview)
            assertTrue(stream.latentAvailable())
            assertTrue(stream.canDecode)
            file.writeBytes(bytes.apply { this[lastIndex] = 1 })
            assertFalse(stream.latentAvailable())
            stream.draft = stream.draft.copy(scene = "Another scene")
            assertFalse(stream.canDecode)
            java.io.RandomAccessFile(file, "rw").use { it.setLength(66L shl 20) }
            assertFalse(stream.latentAvailable())
        } finally {
            file.delete()
            scope.cancel()
        }
    }

    @Test fun failedPickersKeepDraftAndReleaseThePendingSelection() {
        val stream = core()
        val draft = stream.draft.copy(scene = "Keep this scene", picture = "content://example/old")
        stream.draft = draft
        for (kind in StreamPicker.entries.filter { it != StreamPicker.MP4 }) {
            stream.pick(kind) { throw android.content.ActivityNotFoundException("private") }
            assertEquals(kind.guidance, stream.status)
            assertEquals(draft, stream.draft)
            assertFalse(stream.active)
        }
        val exports = StreamExports<String>()
        val file = java.io.File.createTempFile("selection", ".mp4", RuntimeEnvironment.getApplication().cacheDir)
        try {
            file.writeText("preview")
            exports.staged(file, file.length(), null)
            assertTrue(exports.requestPicker(file, false))
            assertEquals(StreamPicker.MP4.guidance, exports.launch(StreamPicker.MP4) { throw SecurityException("secret") })
            assertTrue(exports.requestPicker(file, false))
            assertThrows(CancellationException::class.java) {
                exports.launch(StreamPicker.MP4) { throw CancellationException() }
            }
            assertTrue(exports.requestPicker(file, false))
            assertNull(exports.launch(StreamPicker.MP4) {})
            assertEquals(file, exports.finishPicker(true, file, null))
        } finally {
            file.delete()
            scope.cancel()
        }
    }

    @Test fun cancelledParentDoesNotStrandControls() {
        val stream = core()
        scope.cancel()
        stream.pack(null)
        drain()
        assertFalse(stream.active)
        assertEquals("Stopped.", stream.status)
    }
}

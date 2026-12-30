package com.abrah.nightmare

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamLatentsTest {
    @get:Rule val folder = TemporaryFolder()
    private fun sample(count: Long = 2) = ByteBuffer.allocate(104).order(ByteOrder.LITTLE_ENDIAN)
        .putLong(0x5047534341563031L).putLong(count).array()

    @Test fun changesAnywhereInTheFileInvalidateReplay() {
        val file = folder.newFile()
        val bytes = sample()
        file.writeBytes(bytes)
        val hash = requireNotNull(StreamLatents.fingerprint(file))
        assertEquals(PocketPack.digest(bytes.inputStream()), hash)
        assertTrue(StreamLatents.matches(file, hash))
        for (index in listOf(0, 22, 103)) {
            file.writeBytes(bytes.clone().apply { this[index] = 7 })
            assertFalse(StreamLatents.matches(file, hash))
        }
        assertTrue(file.delete())
        assertFalse(StreamLatents.matches(file, hash))
        assertFalse(StreamLatents.matches(file, null))
    }

    @Test fun refusesTruncatedOversizedAndInconsistentLayouts() {
        val file = File(folder.root, "draft.av")
        for (bytes in listOf(sample(0), sample(-1), sample(Long.MAX_VALUE), sample(1), sample(3),
            sample().copyOf(95), sample().copyOf(103), sample().copyOf(105), ByteArray(104))) {
            file.writeBytes(bytes)
            assertNull(StreamLatents.fingerprint(file))
        }
        assertNull(StreamLatents.fingerprint(folder.root))
    }
}

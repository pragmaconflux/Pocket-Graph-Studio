package com.abrah.nightmare.npu

import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StreamPcmTest {
    @Test fun muxUsesBoundedVideoSamples() {
        assertEquals(65536, AudioMux.videoBufferSize(1))
        assertEquals(65536, AudioMux.videoBufferSize(65536))
        assertEquals(131072, AudioMux.videoBufferSize(65537))
        assertEquals(16 shl 20, AudioMux.videoBufferSize(16L shl 20))
        for (n in listOf(-1L, 0L, (16L shl 20) + 1, Long.MAX_VALUE))
            assertTrue(runCatching { AudioMux.videoBufferSize(n) }.isFailure)
    }

    @get:org.junit.Rule val temp = org.junit.rules.TemporaryFolder()

    @Test fun failedMuxPublicationCannotTruncateOriginal() {
        val original = temp.newFile("original.mp4").apply { writeText("silent movie") }
        val staged = temp.newFile("staged.audio")
        val elsewhere = java.io.File(temp.newFolder("other"), "out").apply { writeText("unrelated") }
        for (bad in listOf(staged, elsewhere, original, temp.root, java.io.File(temp.root, "missing"))) {
            assertTrue(runCatching { AudioMux.publishMux(bad, original) }.isFailure)
            assertEquals("silent movie", original.readText())
        }
        staged.writeText("with audio")
        AudioMux.publishMux(staged, original)
        assertFalse(staged.exists())
        assertEquals("with audio", original.readText())
        assertEquals("unrelated", elsewhere.readText())
    }

    private val count = 40002
    private fun bytes(): ByteArray {
        val b = ByteBuffer.allocate(20 + count * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("NMA1".toByteArray()).putInt(32000).putInt(2).putLong(count / 2L)
        repeat(count) { b.putFloat((it % 4097 - 2048) / 1024f) }
        return b.array()
    }
    private fun read(data: ByteArray, size: Long = data.size.toLong()) =
        StreamPcm(DataInputStream(data.inputStream()), size)

    @Test fun virtualHeaderAndExistingAudioAreEquivalentToNma1() {
        val data = bytes()
        val payload = temp.newFile("raw").apply { writeBytes(data.copyOfRange(20, data.size)) }
        val fmt = temp.newFile("format").apply { writeText("32000 2 20001") }
        val header = requireNotNull(AudioMux.partHeader(payload, fmt))
        assertArrayEquals(data.copyOf(20), header)
        val out = ShortBuffer.allocate(count)
        java.io.SequenceInputStream(header.inputStream(), payload.inputStream()).use {
            val source = StreamPcm(DataInputStream(it), payload.length() + 20, compare = true)
            source.feed(out, 2) { false }
            assertTrue(runCatching { source.finishDigest() }.isFailure)
            source.feed(out, count - 2) { false }
            assertEquals(com.abrah.nightmare.PocketPack.digest(data.inputStream()), source.finishDigest())
        }
        assertArrayEquals(AudioMux.readNma1(data)!!.samples, out.array())
        fmt.writeText("32000 2 20002")
        assertNull(AudioMux.partHeader(payload, fmt))
        assertTrue(payload.isFile)
    }

    @Test fun cancellingComparisonKeepsAudioAndFormatForRetry() = runBlocking {
        val payload = temp.newFile("saved.audio").apply { writeBytes(bytes().copyOfRange(20, 20 + count * 4)) }
        val fmt = temp.newFile("saved.fmt").apply { writeText("32000 2 20001") }
        val original = payload.readBytes()
        val header = requireNotNull(AudioMux.partHeader(payload, fmt))
        val job = launch {
            cancel()
            java.io.SequenceInputStream(header.inputStream(), payload.inputStream()).use {
                val source = StreamPcm(DataInputStream(it), payload.length() + 20, compare = true)
                source.feed(ShortBuffer.allocate(count), count) { true }
            }
            fail("Cancelled comparison finished")
        }
        job.join()
        assertTrue(job.isCancelled)
        assertArrayEquals(original, payload.readBytes())
        assertArrayEquals(header, AudioMux.partHeader(payload, fmt))
        assertEquals(2, temp.root.listFiles()!!.size)
    }

    @Test fun matchesWholeFileAcrossChunksAndCodecBuffers() {
        val data = bytes()
        val source = read(data)
        val out = ShortBuffer.allocate(count)
        assertEquals(32000, source.rate)
        assertEquals(2, source.channels)
        assertEquals(count, source.count)
        source.feed(out, 2) { false }
        source.feed(out, 40000) { false }
        assertArrayEquals(AudioMux.readNma1(data)!!.samples, out.array())
    }

    @Test fun rejectsBadSizeNonFiniteTailAndPartialChannels() {
        val data = bytes()
        val out = ShortBuffer.allocate(count)
        assertThrows(IllegalArgumentException::class.java) { read(data, data.size - 1L) }
        assertThrows(IllegalArgumentException::class.java) { read(data).feed(out, 1) { false } }
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putFloat(data.size - 4, Float.NaN)
        assertThrows(IllegalArgumentException::class.java) { read(data).feed(out, count) { false } }
    }

    @Test fun onlyActualCodecProgressExtendsTheDeadline() {
        var time = 0L
        var stop = false
        val watch = AudioMux.AudioWatch({ stop }, { time })
        time = 19999
        watch.checkActive()
        watch.progress()
        time += 19999
        watch.checkActive()
        time++
        assertThrows(IllegalStateException::class.java) { watch.checkActive() }
        stop = true
        assertThrows(CancellationException::class.java) { watch.checkActive() }
    }

    @Test fun stopsBetweenChunksAndRefusesTrailingData() {
        val out = ShortBuffer.allocate(count)
        var checks = 0
        assertThrows(CancellationException::class.java) {
            read(bytes()).feed(out, count) { ++checks == 2 }
        }
        assertEquals(16384, out.position())
        out.clear()
        val data = bytes()
        assertThrows(IllegalStateException::class.java) {
            read(data + byteArrayOf(1), data.size.toLong()).feed(out, count) { false }
        }
    }
}

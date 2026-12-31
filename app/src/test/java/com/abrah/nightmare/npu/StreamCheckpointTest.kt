package com.abrah.nightmare.npu

import java.io.RandomAccessFile
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamCheckpointTest {
    @get:Rule val temp = TemporaryFolder()
    private val saved by lazy {
        StreamCheckpoint(temp.newFile("raw"), temp.newFile("marker"),
            temp.newFile("audio"), temp.newFile("format")).apply {
            marker.writeText("1 22")
            raw.writeBytes(ByteArray(20 + 22 * 2 * 2 * 3))
            format.writeText("32000 2 29333")
            RandomAccessFile(audio, "rw").use { it.setLength(29333L * 8) }
        }
    }
    @Test fun shortFinalPartAndInterruptedAudioAppend() {
        saved.marker.writeText("1 39")
        saved.raw.writeBytes(ByteArray(20 + 60 * 12))
        saved.format.writeText("32000 2 80000")
        RandomAccessFile(saved.audio, "rw").use { it.setLength(80000L * 8) }
        assertEquals(1 to 39, saved.resume(2, 39, 2, 2, 24, true, 22))
        saved.marker.writeText("2 60")
        assertNull(saved.resume(2, 39, 2, 2, 24, true))
        assertEquals(2 to 60, saved.resume(2, 39, 2, 2, 24, true, 22))
    }

    private fun resume() = saved.resume(3, 22, 2, 2, 24, true)

    @Test fun invalidCheckpointSlotsStopBeforeOpeningTheVideoWriter() {
        val folder = temp.newFolder("partial")
        fun slot(name: String) = java.io.File(folder, name)
        val raw = slot("video").apply { writeText("untouched") }
        val checkpoint = StreamCheckpoint(raw, slot("parts"), slot("audio"), slot("format"))
        checkpoint.checkLocations(slot("scratch"))
        assertThrows(IllegalStateException::class.java) { checkpoint.checkLocations(raw) }
        assertThrows(IllegalStateException::class.java) { checkpoint.checkLocations(temp.newFile()) }
        for (bad in listOf(checkpoint.marker, checkpoint.audio, checkpoint.format)) {
            assertTrue(bad.mkdir())
            assertThrows(IllegalStateException::class.java) {
                runBlocking { checkpoint.writeVideo(true) { it.setLength(0) } }
            }
            assertTrue(bad.delete())
        }
        assertEquals("untouched", raw.readText())
    }

    @Test fun onlyUnpublishedScratchIsReleasedOnCancellation() {
        val dir = temp.newFolder()
        fun file(name: String) = java.io.File(dir, name)
        val attempt = StreamCheckpoint(file("frames"), file("commit"), file("audio"), file("format"))
        fun interrupted(commit: Boolean) {
            assertThrows(kotlinx.coroutines.CancellationException::class.java) {
                runBlocking {
                    attempt.writeVideo(true) {
                        it.write(ByteArray(64))
                        attempt.audio.writeText("pcm")
                        attempt.format.writeText("fmt")
                        if (commit) StreamCheckpoint.publish(attempt.marker, "1 22")
                        throw kotlinx.coroutines.CancellationException("stopped")
                    }
                }
            }
        }
        interrupted(false)
        assertTrue(attempt.fresh())
        interrupted(true)
        assertEquals(4, dir.listFiles()!!.size)
        assertEquals("1 22", attempt.marker.readText())
        assertTrue(attempt.marker.delete())
        assertThrows(java.io.IOException::class.java) {
            runBlocking { attempt.writeVideo(true) { throw java.io.IOException("interrupted") } }
        }
        assertEquals(3, dir.listFiles()!!.size)
        assertEquals(64L, attempt.raw.length())
    }

    @Test fun skipsUnconsumedIntermediateEncodesAndRetainsTheCanvasPath() {
        fun intermediateFrames(stream: Boolean, parts: Int) = (0 until parts).sumOf { part ->
            val frames = 1 + (part + 1) * 21
            if (StreamCheckpoint.needsPreview(stream, part, parts, frames)) frames else 0
        }
        assertEquals(22, intermediateFrames(false, 2))
        assertEquals(954, intermediateFrames(false, 10))
        assertEquals(0, intermediateFrames(true, 10))
        assertEquals(0, intermediateFrames(true, 2))
        assertEquals(0, intermediateFrames(false, 1))
        assertFalse(StreamCheckpoint.needsPreview(false, 0, 3, 1))
    }

    @Test fun checkpointHeaderIsReadableWithoutAnIntermediateMovie() {
        val header = java.nio.ByteBuffer.allocate(20).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("NMV1".toByteArray()).putInt(2).putInt(2).putInt(22).putInt(24).array()
        val payload = saved.raw.readBytes().drop(20)
        RandomAccessFile(saved.raw, "rw").use { StreamCheckpoint.syncVideo(it, header) }
        assertArrayEquals(header, saved.raw.readBytes().copyOf(20))
        assertEquals(payload, saved.raw.readBytes().drop(20))
        assertEquals(1 to 22, resume())
    }

    @Test fun capsCanvasBeforeScalingAndSkipsLoopsInStreamCore() {
        val store = com.abrah.nightmare.ClipStore
        for (n in listOf(1, 49, 120, 121, 122)) {
            assertArrayEquals((0 until n step 2).toList().toIntArray(), store.loopIndices(n))
        }
        val indices = store.loopIndices(1231)
        assertEquals(61, indices.size)
        assertEquals(0, indices.first())
        assertEquals(1230, indices.last())
        assertTrue(indices.toList().zipWithNext().all { (a, b) -> b - a in listOf(20, 22) })
        repeat(2) {
            assertEquals(indices.toList(), (0 until 1231).filter { indices.binarySearch(it) >= 0 })
        }
        assertTrue(store.loopIndices(1231, false).isEmpty())
    }

    @Test fun sequentialFramesSkipSeeksAndFallbackRewindsExactlyOnce() {
        val raw = temp.newFile("contiguous.nmv")
        raw.outputStream().use { out ->
            out.write(WanVideoNode.nmvHeader(2, 2, 1231, 24))
            repeat(1231) { frame -> out.write(ByteArray(12) { frame.toByte() }) }
        }
        var seeks = 0
        object : RandomAccessFile(raw, "r") {
            override fun seek(pos: Long) { seeks++; super.seek(pos) }
        }.use { file ->
            val source = WanVideoNode.FrameReader(file, WanVideoNode.readFrameHeader(file))
            val rgb = ByteArray(12)
            fun read(frame: Int) {
                source.read(frame, rgb)
                assertTrue(rgb.all { it == frame.toByte() })
            }
            repeat(1231, ::read)
            assertEquals(0, seeks)
            repeat(22, ::read)
            assertEquals(1, seeks)
            read(21)
            read(22)
            read(7)
            assertEquals(3, seeks)
            assertThrows(IllegalArgumentException::class.java) { source.read(1231, rgb) }
            assertThrows(IllegalArgumentException::class.java) { source.read(1, ByteArray(11)) }
        }
    }

    @Test fun encoderDigestMatchesTheRawFileAfterSoftwareRestart() = runBlocking {
        val raw = temp.newFile("compare.nmv")
        val frames = List(22) { k -> ByteArray(12) { (it + k).toByte() } }
        raw.outputStream().use { out ->
            out.write(WanVideoNode.nmvHeader(2, 2, 22, 24))
            frames.forEach { out.write(it) }
        }
        val digest = WanVideoNode.FrameDigest(WanVideoNode.FrameHeader(2, 2, 22, 24))
        digest.frame(0, ByteArray(12))
        assertThrows(IllegalStateException::class.java) { digest.finish() }
        assertThrows(IllegalStateException::class.java) { digest.frame(2, frames[2]) }
        frames.forEachIndexed(digest::frame)
        assertEquals(raw.inputStream().use { com.abrah.nightmare.PocketPack.digest(it) }, digest.finish())
    }

    @Test fun rejectsUnsafeFrameBuffersBeforeCodecStartup() {
        val raw = temp.newFile("frame-check")
        RandomAccessFile(raw, "rw").use { f ->
            fun read(w: Int, h: Int, n: Int, fps: Int, size: Long = 32L): WanVideoNode.FrameHeader {
                f.seek(0)
                f.write(WanVideoNode.nmvHeader(w, h, n, fps))
                f.setLength(size)
                f.seek(0)
                return WanVideoNode.readFrameHeader(f)
            }
            for (size in listOf(19L, 31L, 33L))
                assertThrows(IllegalStateException::class.java) { read(2, 2, 1, 24, size) }
            for (bad in listOf(-1, 0, Int.MAX_VALUE)) {
                assertThrows(IllegalStateException::class.java) { read(bad, 2, 1, 24) }
                assertThrows(IllegalStateException::class.java) { read(2, bad, 1, 24) }
                assertThrows(IllegalStateException::class.java) { read(2, 2, bad, 24) }
                assertThrows(IllegalStateException::class.java) { read(2, 2, 1, bad) }
            }
            assertThrows(IllegalStateException::class.java) { read(1344, 1344, 1, 24, 20L + 3 * 1344 * 1344) }
            assertEquals(1344, read(1344, 768, 1, 24, 20L + 3 * 1344 * 768).width)
            assertEquals(720, read(1280, 720, 1, 16, 20L + 3 * 1280 * 720).height)
        }
    }

    @Test fun invalidContinuationFailsBeforeAppendingAnyFrames() {
        val part = temp.newFile("part.nmv")
        val header = java.nio.ByteBuffer.allocate(20).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("NMV1".toByteArray()).putInt(2).putInt(2).putInt(22).putInt(24).array()
        val complete = header + ByteArray(22 * 12)
        val prior = saved.raw.readBytes()
        fun checkPart() = RandomAccessFile(part, "r").use {
            StreamCheckpoint.validatePart(it, header, 22L * 12)
        }
        for (bad in listOf(complete.copyOf(19), complete.copyOf(complete.size - 1),
            complete.copyOf(complete.size + 1)) + listOf(0, 4, 8, 12, 16).map { offset ->
                complete.clone().apply { this[offset] = 30 }
            }) {
            part.writeBytes(bad)
            assertThrows(IllegalStateException::class.java) { checkPart() }
            assertArrayEquals(prior, saved.raw.readBytes())
            assertEquals(1 to 22, resume())
        }
        part.writeBytes(complete)
        checkPart()
    }

    @Test fun cancelledAppendPreservesCommittedPrefixAndRetryDropsOverlap() = runBlocking {
        val part = temp.newFile("continuation")
        part.writeBytes(ByteArray(20) + ByteArray(22 * 12) { (it / 12).toByte() })
        val before = saved.raw.readBytes()
        suspend fun append(transform: (ByteArray) -> Unit): Int =
            RandomAccessFile(part, "r").use { input ->
                RandomAccessFile(saved.raw, "rw").use { output ->
                    StreamCheckpoint.appendFrames(input, output, ByteArray(12), 22, 22, transform)
                }
            }
        val job = launch {
            append { if (it[0].toInt() == 4) cancel() }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(before.size + 3L * 12, saved.raw.length())
        assertArrayEquals(before, saved.raw.readBytes().copyOf(before.size))
        assertEquals(1 to 22, resume())
        assertEquals(43, append { it[0] = (it[0] + 1).toByte() })
        val expected = ByteArray(21 * 12) { (it / 12 + 1 + if (it % 12 == 0) 1 else 0).toByte() }
        assertArrayEquals(before + expected, saved.raw.readBytes())
    }

    @Test fun firstAppendRetainsFrameZero() = runBlocking {
        val part = temp.newFile("first").apply { writeBytes(ByteArray(20) + byteArrayOf(7,8,9,1,2,3)) }
        val destination = temp.newFile("assembled")
        RandomAccessFile(part, "r").use { input ->
            RandomAccessFile(destination, "rw").use { output ->
                assertEquals(2, StreamCheckpoint.appendFrames(input, output, ByteArray(3), 0, 2) {})
            }
        }
        assertArrayEquals(part.readBytes(), destination.readBytes())
    }

    @Test fun interruptedReplacementPreservesPreviousCheckpoint() {
        for (file in listOf(saved.marker, saved.format)) {
            val previous = file.readText()
            val result = runCatching {
                StreamCheckpoint.replace(file) {
                    it.write("2 ".toByteArray())
                    throw java.io.IOException("Simulated interrupted write")
                }
            }
            assertTrue(result.exceptionOrNull() is java.io.IOException)
            assertEquals(previous, file.readText())
            assertEquals(1 to 22, resume())
            assertFalse(temp.root.listFiles()!!.any { it.extension == "tmp" })
        }
    }

    private fun complete() {
        saved.raw.appendBytes(ByteArray(21 * 12))
        RandomAccessFile(saved.audio, "rw").use { it.setLength(57333L * 8) }
        StreamCheckpoint.publish(saved.format, "32000 2 57333")
        StreamCheckpoint.publish(saved.marker, "2 43")
    }

    private fun readyForEncode() = saved.resume(2, 22, 2, 2, 24, true)

    @Test fun encodingRetrySurvivesMuxFailureAndCancellation() {
        complete()
        val pcm = temp.newFile("render.pcm")
        val unrelated = temp.newFile("other.parts")
        for (failure in listOf(java.io.IOException("Mux failed"), java.util.concurrent.CancellationException())) {
            val result = runCatching {
                assertEquals(2 to 43, readyForEncode())
                assertEquals(pcm, AudioMux.finishParts(saved.audio, saved.format, pcm, preserve = true))
                assertEquals(57333L * 8 + 20, pcm.length())
                throw failure
            }
            assertSame(failure, result.exceptionOrNull())
            pcm.delete()
            assertEquals(2 to 43, readyForEncode())
        }
        assertEquals(pcm, AudioMux.finishParts(saved.audio, saved.format, pcm, preserve = true))
        assertEquals(57333 * 2, AudioMux.readNma1(pcm.readBytes())!!.samples.size)
        saved.release()
        assertNull(readyForEncode())
        assertTrue(unrelated.exists())
        assertFalse(listOf(saved.raw, saved.audio, saved.format, saved.marker).any { it.exists() })
    }

    @Test fun incompleteFinalMediaCannotSkipGeneration() {
        complete()
        assertEquals(2 to 43, readyForEncode())
        saved.format.writeText("32000 2 57332")
        assertNull(readyForEncode())
        saved.format.writeText("32000 2 57333")
        saved.raw.appendBytes(byteArrayOf(1))
        assertNull(readyForEncode())
        RandomAccessFile(saved.raw, "rw").use { it.setLength(it.length() - 1) }
        saved.audio.delete()
        assertNull(readyForEncode())
        assertNull(AudioMux.finishParts(saved.audio, saved.format, temp.newFile(), preserve = true))
    }

    @Test fun markerIsTheLastCommit() {
        saved.raw.appendBytes(ByteArray(21 * 12))
        RandomAccessFile(saved.audio, "rw").use { it.setLength(57333L * 8) }
        StreamCheckpoint.publish(saved.format, "32000 2 57333")
        assertEquals(1 to 22, resume())
        StreamCheckpoint.publish(saved.marker, "2 43")
        assertEquals(2 to 43, resume())
    }

    @Test fun validatesBothTracks() {
        assertEquals(1 to 22, resume())
        saved.raw.appendBytes(ByteArray(123))
        saved.audio.appendBytes(ByteArray(25))
        assertEquals(1 to 22, resume())
        saved.audio.delete()
        assertNull(resume())
        assertEquals(1 to 22, saved.resume(3, 22, 2, 2, 24, false))
    }

    @Test fun rejectsTornVideoAndMalformedMarkers() {
        for (text in listOf("1 garbage 22", "1 23", "1", "2 22", "1 2147483647", "1 22".repeat(40))) {
            saved.marker.writeText(text)
            assertNull(resume())
        }
        saved.marker.writeText("1 22")
        RandomAccessFile(saved.raw, "rw").use { it.setLength(it.length() - 1) }
        assertNull(resume())
    }

    @Test fun rejectsInconsistentAudio() {
        for (text in listOf("32000 2 29334", "32000 2 1", "0 2 29333", "32000 0 29333",
            "32000 2 9223372036854775807", "32000 2", "32000 2 29333 extra")) {
            saved.format.writeText(text)
            assertNull(resume())
        }
    }

    @Test fun acceptsCompleteAudioWriteBeforeMarkerCommit() {
        saved.format.writeText("32000 2 57333")
        RandomAccessFile(saved.audio, "rw").use { it.setLength(57333L * 8) }
        assertEquals(1 to 22, resume())
    }
}

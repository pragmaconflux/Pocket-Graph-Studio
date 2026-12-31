package com.abrah.nightmare.npu

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamVideoWriterTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun drainStopsWhenCaughtUpAndStillPollsForEndOfStream() {
        // A format change or a codec config packet does not write a frame.
        assertTrue(VideoWriter.needsOutput(1, 0L, false))
        assertFalse(VideoWriter.needsOutput(1, 1L, false))
        // A timeout can leave more than one frame pending at the next call.
        for (pending in 1..3) assertTrue(VideoWriter.needsOutput(243, 243L-pending, false))
        assertFalse(VideoWriter.needsOutput(243, 243L, false))
        assertTrue(VideoWriter.needsOutput(243, 242L, true))
        assertTrue(VideoWriter.needsOutput(243, 243L, true))
    }

    @Test fun encoderCreationRetriesOnceAndSkipsDiscoveryOnSuccess() {
        val names = mutableListOf<String?>()
        var lookups = 0
        fun run(failSoftware: Boolean) {
            VideoWriter.withFallback({ lookups++; "software" }, { false }, {}) { name ->
                names.add(name)
                VideoWriter.openEncoder(name) {
                    if (name == null || failSoftware) throw java.io.IOException("unavailable")
                }
            }
        }
        VideoWriter.withFallback({ error("unexpected discovery") }, { false }, {}) { assertNull(it) }
        run(false)
        assertEquals(listOf(null, "software"), names)
        val failed = assertThrows(VideoWriter.EncoderStalled::class.java) { run(true) }
        assertEquals("software", failed.codecName)
        assertTrue(failed.cause is java.io.IOException)
        assertEquals(2, lookups)
        assertEquals(4, names.size)
    }

    @Test fun noRetryOnCancellationOutputFailureOrIdenticalCodec() {
        var calls = 0
        var stopped = false
        assertThrows(java.io.IOException::class.java) {
            VideoWriter.withFallback({ error("unexpected lookup") }, { false }, {}) {
                calls++
                throw java.io.IOException("disk full")
            }
        }
        assertThrows(VideoWriter.EncoderStalled::class.java) {
            VideoWriter.withFallback({ "software" }, { false }, {}) {
                calls++
                throw VideoWriter.EncoderStalled("stalled", "software")
            }
        }
        assertThrows(CancellationException::class.java) {
            VideoWriter.withFallback({ stopped = true; "software" }, { stopped }, {}) {
                calls++
                VideoWriter.openEncoder<Unit>(null) { throw IllegalStateException("busy") }
            }
        }
        assertThrows(CancellationException::class.java) {
            VideoWriter.openEncoder<Unit>(null) { throw CancellationException() }
        }
        assertEquals(3, calls)
    }

    @Test fun videoWatchRefreshesDeadlineAndLatchesTheFirstReason() {
        var time = 100L
        var cancelled = false
        val watch = VideoWriter.VideoWatch({ cancelled }, { time })
        time += 19_999
        assertNull(watch.reason())
        watch.progress()
        time += 19_999
        assertNull(watch.reason())
        time++
        assertEquals(VideoWriter.StopReason.STALLED, watch.reason())
        watch.progress()
        cancelled = true
        assertEquals(VideoWriter.StopReason.STALLED, watch.reason())
        val stop = VideoWriter.VideoWatch({ cancelled }, { time })
        time += 20_000
        assertEquals(VideoWriter.StopReason.CANCELLED, stop.reason())
        cancelled = false
        stop.progress()
        assertEquals(VideoWriter.StopReason.CANCELLED, stop.reason())
    }

    @Test fun prematureOrSurplusOutputRequestsCodecFallback() {
        var stops = 0
        for (n in listOf(0L, 42L, 44L, 43L)) {
            val e = assertThrows(VideoWriter.EncoderStalled::class.java) {
                VideoWriter.finishVideo("avc", 43, n, n != 43L) { stops++ }
            }
            assertEquals("avc", e.codecName)
        }
        assertEquals(0, stops)
        VideoWriter.finishVideo("avc", 43, 43L, true) { stops++ }
        assertEquals(1, stops)
    }

    @Test fun noReplacementUntilFinalizedAndStillActive() {
        val out = temp.newFile("preview.mp4").apply { writeText("old") }
        fun unchanged() {
            assertEquals("old", out.readText())
            assertEquals(listOf(out), temp.root.listFiles()!!.toList())
        }
        assertThrows(IllegalStateException::class.java) {
            VideoWriter.stageVideo(out, { false }) { tmp ->
                tmp.writeText("broken")
                VideoWriter.finishVideo("avc", 43, 43L, true) { error("muxer stop") }
            }
        }
        unchanged()
        assertThrows(IllegalStateException::class.java) { VideoWriter.stageVideo(out, { false }) {} }
        unchanged()
        var cancelled = false
        assertThrows(CancellationException::class.java) {
            VideoWriter.stageVideo(out, { cancelled }) {
                it.writeText("unfinished")
                cancelled = true
            }
        }
        unchanged()
        assertThrows(CancellationException::class.java) {
            VideoWriter.stageVideo(out, { true }) { fail("unexpected encode") }
        }
        unchanged()
        assertEquals(out, VideoWriter.stageVideo(out, { false }) {
            it.writeText("done")
            assertEquals("old", out.readText())
        })
        assertEquals("done", out.readText())
        assertEquals(listOf(out), temp.root.listFiles()!!.toList())
    }
}

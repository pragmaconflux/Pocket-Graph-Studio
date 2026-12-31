package com.abrah.nightmare

import org.junit.Assert.*
import org.junit.Test

class StreamProgressTest {
    @Test fun plainLanguageForStagesAndElapsedTime() {
        assertEquals("1 min 2 sec", StreamProgress.elapsed(62540))
        assertEquals("0 sec", StreamProgress.elapsed(-1))
        assertEquals("1 hr 1 min", StreamProgress.elapsed(3660000))
        assertEquals("Getting ready…", StreamProgress.friendly("Running h3_1"))
        assertEquals("Making your video…", StreamProgress.friendly("Sampling · step 2 of 4"))
        assertEquals("Putting the video together…", StreamProgress.friendly("Encoding frame 12 of 22"))
        assertEquals("Adding sound…", StreamProgress.friendly("Adding saved audio…"))
        assertTrue(StreamProgress.waiting("Cooling before part 2").contains("cools down"))
        assertTrue(StreamProgress.waiting("Waiting for memory").contains("free memory"))
    }

    @Test fun compareOnlyFreshRunsWithoutInterPartPauses() {
        val serial = StreamSession.Timing(109960)
        val auto = StreamSession.Timing(116130)
        assertEquals("Latest run took 6.17 s longer.", auto.comparedWith(serial))
        assertEquals("Latest run took 6.17 s less.", serial.comparedWith(auto))
        assertTrue(serial.comparedWith(serial).contains("matched"))
        assertTrue(serial.comparedWith(serial.copy(elapsedMs = 0)).contains("unavailable"))
        for (partial in listOf(auto.copy(resumed = 1), auto.copy(pausedMs = 900))) {
            assertTrue(partial.comparedWith(serial).contains("skipped"))
            assertTrue(serial.comparedWith(partial).contains("skipped"))
        }
    }

    @Test fun progressResetsBetweenPhasesAndParts() {
        fun display(step: Int, phase: String? = null, replay: Boolean = false) =
            StreamProgress.display(step, 4, replay, phase)
        assertNull(display(0).progress)
        assertEquals(1f, display(3).progress!!.fraction, 0f)
        assertEquals("Sampling · step 3 of 3", display(3).label)
        assertNull(display(4).progress)
        assertNull(display(2, "Encoding").progress)
        assertEquals("Encoding", display(2, "Encoding").label)
        assertNull(display(2, replay = true).progress)
        assertEquals(1f / 3, display(1).progress!!.fraction, 0f)
        assertNull(StreamProgress.display(0, Int.MIN_VALUE, false, null).progress)
    }

    @Test fun reportsDecoderStagesWithoutInventingPercentages() {
        val stats = StreamPolicy.Stats()
        fun current() = StreamProgress.measuredStage(stats.stage())
        assertNull(current())
        stats.observe("generating latent video completed, taking 425.11s")
        assertEquals("Creating sound…", StreamProgress.friendly(current()!!.label))
        assertNull(current()!!.progress)
        stats.observe("decoding audio latent completed, taking 99.91s")
        assertEquals("Building video frames…", StreamProgress.friendly(current()!!.label))
        assertEquals(current(), StreamProgress.display(4, 5, false, null, stats.stage()))
        assertEquals(current(), StreamProgress.display(4, 5, true, "Running", stats.stage()))
        assertNull(current()!!.progress)
        stats.observe("decode_first_stage completed, taking 85.85s")
        assertNull(current())
        stats.observe("generating latent video completed, taking 45.18s")
        stats.observe("get_learned_condition completed, taking 2.51s")
        assertEquals("Making your video…", current()!!.label)
        assertTrue(stats.phases().contains("Audio decode 99.91 s"))
        assertTrue(stats.phases().contains("Video decode 85.85 s"))
    }

    @Test fun promptCompletionEndsPreparationWithoutCountingAnUnfinishedStep() {
        val stats = StreamPolicy.Stats()
        fun display(step: Int = 0, replay: Boolean = false, phase: String? = null) =
            StreamProgress.display(step, 5, replay, phase, stats.stage())
        stats.observe("get_learned_condition completed, taking n/as")
        assertEquals("Preparing video…", display().label)
        stats.observe("get_learned_condition completed, taking 5.45s")
        assertEquals("Making your video…", display().label)
        assertNull(display().progress)
        assertEquals("Decoding cached draft…", display(replay = true).label)
        assertNull(StreamProgress.measuredStage(stats.stage(), true))
        assertEquals("Encoding", display(phase = "Encoding").label)
        assertEquals(1, display(step = 1).progress!!.step)
        stats.observe("streamed step 132.5s: exec 120, stall 0, weights 11; 0 loads overlapped")
        assertEquals(StreamPolicy.Stats.Stage.NONE, stats.stage())
        stats.observe("generating latent video completed, taking 550.29s")
        assertEquals("Creating sound…", display().label)
    }

    @Test fun encodingReportsTheFirstLastAndRestartedFrame() {
        val frames = (0 until 43).mapNotNull { StreamProgress.encoding(it, 43)?.progress?.step }
        assertEquals(listOf(1, 9, 17, 25, 33, 41, 43), frames)
        assertEquals("Encoding frame 1 of 43", StreamProgress.encoding(0, 43)?.label)
        assertNull(StreamProgress.encoding(0, 0))
        assertNull(StreamProgress.encoding(43, 43))
        assertEquals(1f, StreamProgress.encoding(0, 1)!!.progress!!.fraction, 0f)
    }

    @Test fun onlyMeasuredSamplingStepsHaveFractions() {
        for ((step, count) in listOf(0 to 0, 0 to 4, 5 to 4, -1 to 4, 1 to -1))
            assertNull(StreamProgress.sampling(step, count, false))
        assertNull(StreamProgress.sampling(2, 4, true))
        val half = requireNotNull(StreamProgress.sampling(2, 4, false))
        assertEquals(0.5f, half.fraction, 0f)
        assertEquals("Sampling · step 2 of 4", half.label)
        assertEquals(1f, StreamProgress.sampling(4, 4, false)!!.fraction, 0f)
    }
}

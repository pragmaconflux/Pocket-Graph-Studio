package com.abrah.nightmare

import org.junit.Assert.*
import org.junit.Test

class MossProbeTest {
    @Test fun nativeProjectionSignalsDoNotCountAsPromptEncodingHits() {
        val previous = StudioMetrics.current
        val trial = StudioMetrics()
        try {
            StudioMetrics.current = trial
            StudioMetrics.native("PG_MOSS_PROJECTION requested")
            StudioMetrics.native("PG_MOSS_PROJECTION stage unexpected private data")
            assertTrue(trial.projectionStages.isEmpty())
            StudioMetrics.native("PG_MOSS_PROJECTION stage adapter")
            repeat(2) { StudioMetrics.native("PG_MOSS_PROJECTION stage queued") }
            assertEquals(setOf("adapter","queued"),trial.projectionStages)
            assertEquals(0, trial.projectionHits.get())
            repeat(3) { StudioMetrics.native("PG_MOSS_PROJECTION reused") }
            assertEquals(3, trial.projectionHits.get())
            assertEquals(0, trial.queuedTextHits.get())
            assertFalse(trial.textHit)
        } finally {
            StudioMetrics.current = previous
        }
    }

    @Test fun resolutionTrialReusesOnlyPlainTextAndKeepsSeeds() {
        val control = probeSeries(170593567, 1024).map { it.pipeline().first }
        val mixed = probeSeries(170593567, 1024, resize = true).map { it.pipeline().first }
        assertEquals(listOf(512,1024,512), mixed.map { it.width })
        assertEquals(control, mixed.map { it.copy(width = 1024, height = 1024) })
        assertTrue(mixed.all { it.width == it.height })
        assertThrows(IllegalArgumentException::class.java) { probeSeries(0, 512, resize = true) }
    }

    @Test fun guidanceProbeChangesOnlyFixedGuidance() {
        val plans = probeSeries(170593567, 512, guidance = true).map { it.pipeline().first }
        assertEquals(listOf(1.25, 1.5, 1.75), plans.map { it.cfg })
        assertTrue(plans.all { it.copy(cfg = 1.25) == plans.first() && !it.taper && it.steps == 4 })
        assertThrows(IllegalArgumentException::class.java) { probeSeries(1, 1024, guidance = true) }
        assertThrows(IllegalArgumentException::class.java) { probeSeries(1, 512, alternate = true, guidance = true) }
    }

    @Test fun alternatingProbeReturnsToFirstPromptWithANewSeed() {
        val p = probeSeries(170593567, 512, alternate = true).map { it.pipeline().first }
        assertEquals(3, p.size)
        assertTrue(p[0].positive.contains("brass lantern"))
        assertTrue(p[1].positive.contains("silver lantern"))
        assertEquals(p[0].copy(positive = p[1].positive, seed = 170593568), p[1])
        assertEquals(p[0].copy(seed = 170593569), p[2])
        assertThrows(IllegalArgumentException::class.java) { probeSeries(0, 1024, alternate = true) }
    }

    @Test fun coldAndWarmChangeOnlySeedThenOnlyPrompt() {
        for (size in listOf(512, 1024)) {
            val graphs = probeSeries(170593567, size)
            assertEquals(if (size == 512) 2 else 3, graphs.size)
            val plans = graphs.map { graph ->
                val pipe = graph.pipeline()
                assertFalse(pipe.save)
                assertTrue(pipe.stages.isEmpty())
                pipe.first
            }
            val initial = plans.first()
            assertEquals(size, initial.width)
            assertEquals(size, initial.height)
            assertEquals(4, initial.steps)
            assertEquals(170593567, initial.seed)
            assertEquals(initial.copy(seed = initial.seed + 1), plans[1])
            if (size == 1024) {
                assertTrue(initial.positive.contains("brass lantern"))
                assertEquals(plans[1].copy(positive = initial.positive.replace("brass", "silver")), plans[2])
            }
        }
    }
}

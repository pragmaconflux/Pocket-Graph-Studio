package com.abrah.nightmare

import org.junit.Assert.*
import org.junit.Test

class StreamLengthTest {
    @Test fun tenSecondsAtDifferentSizes() {
        val high = StreamLengths(listOf(22, 39), false)
        assertEquals(StreamLength(39, 7, 240, 22), high.plan("10"))
        assertEquals(StreamLength(39, 10, 360, 22), high.plan("15"))
        assertEquals(StreamLength(39, 10), high.plan("15.9"))
        assertEquals(StreamLength(56, 5, 240, 22), StreamLengths(listOf(22,39,56), false).plan("10"))
        assertEquals(StreamLength(243, 1, 240), StreamLengths(listOf(22,39,243), false).plan("10"))
        assertNull(StreamLengths(listOf(22, 39), true).plan("10"))
        assertNull(StreamLengths(emptyList(), false).plan("10"))
        for (bad in listOf("", "0", "-2", "16", "1e1", "NaN", "1.2.3")) assertNull(high.plan(bad))
        assertEquals(StreamLength(22, 1), high.plan("0,9"))
    }

    @Test fun lastPartIncludesTheSharedOpeningFrame() {
        val options = StreamLengths(listOf(22, 39), false)
        val ten = requireNotNull(options.plan("10"))
        assertEquals(250, ten.total)
        assertEquals(StreamLength(39, 2, null, 22), options.plan("2.5"))
        assertEquals(StreamLength(39, 2, 61), options.plan("2.54"))
        assertEquals(240, StreamDraft(parts = ten.parts, frames = ten.frames, trimTo = ten.trimTo,
            tail = ten.tail).outputFrames)
    }

    @Test fun everyManualTenthFitsWithTheShortestSupportedEnding() {
        val lengths = com.abrah.nightmare.npu.H3Node.LENGTHS
        for (n in 1..lengths.size) {
            val available = lengths.take(n)
            val options = StreamLengths(available, false)
            for (tenths in 9..kotlin.math.round(options.max!!.toDouble() * 10).toInt()) {
                val plan = requireNotNull(options.plan((tenths / 10.0).toString()))
                val last = plan.tail ?: plan.frames
                val wanted = plan.trimTo ?: plan.total
                assertTrue(last in available && last <= plan.frames)
                assertTrue(wanted <= plan.total && kotlin.math.abs(plan.seconds - tenths / 10.0) < 0.051)
                assertFalse(available.any { it < last && plan.total - last + it >= wanted })
                assertTrue(plan.parts == 1 || 1 + (plan.parts - 1) * (available.last() - 1) < wanted)
            }
        }
    }

    @Test fun dimensionsRespectGridAndArea() {
        assertTrue(validVideoSize(512, 384))
        assertTrue(validVideoSize(1344, 768))
        assertFalse(validVideoSize(1344, 800))
        assertFalse(validVideoSize(513, 384))
        assertFalse(validVideoSize(352, 384))
    }
}

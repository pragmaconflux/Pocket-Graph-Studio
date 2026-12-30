package com.abrah.nightmare

import org.junit.Assert.*
import org.junit.Test

class StreamLengthTest {
    @Test fun tenSecondsAtDifferentSizes() {
        val high = StreamLengths(listOf(22, 39), false)
        assertEquals(StreamLength(39, 7, 240), high.plan("10"))
        assertEquals(StreamLength(39, 10, 360), high.plan("15"))
        assertEquals(StreamLength(39, 10), high.plan("15.9"))
        assertEquals(StreamLength(56, 5, 240), StreamLengths(listOf(22,39,56), false).plan("10"))
        assertEquals(StreamLength(243, 1, 240), StreamLengths(listOf(22,39,243), false).plan("10"))
        assertNull(StreamLengths(listOf(22, 39), true).plan("10"))
        assertNull(StreamLengths(emptyList(), false).plan("10"))
        for (bad in listOf("", "0", "-2", "16", "1e1", "NaN", "1.2.3")) assertNull(high.plan(bad))
        assertEquals(StreamLength(22, 1), high.plan("0,9"))
    }

    @Test fun dimensionsRespectGridAndArea() {
        assertTrue(validVideoSize(512, 384))
        assertTrue(validVideoSize(1344, 768))
        assertFalse(validVideoSize(1344, 800))
        assertFalse(validVideoSize(513, 384))
        assertFalse(validVideoSize(352, 384))
    }
}

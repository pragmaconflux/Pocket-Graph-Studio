package com.abrah.nightmare

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class StreamPartWaitTest {
    private val normal = StreamPartWait.Sample(0, 36.0, false, 512L * StreamPolicy.MIB)

    @Test fun combinedPressureClearsIndependentlyAtExistingThresholds() = runBlocking {
        val readings = listOf(normal.copy(battery = 40.0, low = true),
            normal.copy(battery = 38.0), normal.copy(headroom = normal.headroom - 1), normal)
        val seen = mutableListOf<String>()
        var i = 0
        StreamPartWait.await(3, 2, 40.0, { readings[i] }, { text, _ -> seen.add(text) }, { i * 2500L }, { i++ })
        assertEquals(3, i)
        assertTrue(seen[0].startsWith("Cooling and waiting for memory"))
        assertEquals("Cooling before part 2 of 3 · 1 saved · 2 s", seen[1])
        assertTrue(seen[2].startsWith("Waiting for memory"))
    }

    @Test fun stopAndTimeoutNeverProceedIntoAnotherPart() = runBlocking {
        var reads = 0
        val job = launch {
            StreamPartWait.await(2, 2, 40.0, { reads++; normal.copy(low = true) },
                { _, _ -> }, { 0L }, { cancel() })
            fail("continued after stop")
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, reads)
        var time = 0L
        val error = runCatching {
            StreamPartWait.await(2, 2, 40.0, { normal.copy(low = true) },
                { _, _ -> }, { time }, { time += 900000L })
        }.exceptionOrNull()
        assertTrue(error?.message?.contains("Free memory") == true)
    }
}

package com.abrah.nightmare.npu

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamJoinMixTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun louderPeaksAfterNoiseCleanupCannotClip() {
        val n = 64000
        val data = ByteBuffer.allocate(n*8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n) { frame ->
            val x = if (frame < n/2) 0.20f else 0.10f
            data.putFloat(x).putFloat(-x)
        }
        val file = temp.newFile().apply { writeBytes(data.array()) }
        val format = temp.newFile().apply { writeText("32000 2 $n") }
        val header = requireNotNull(AudioMux.partHeader(file,format))
        val mix = requireNotNull(StreamJoinMix.analyze(file,header,intArrayOf(24)) { false })
        val cleaned = FloatArray(n*2) { 0.10f }
        cleaned[n+801] = -0.899f
        mix.protectCleanedPeaks(cleaned)
        assertEquals(1f, mix.gain(400), 0f)
        assertEquals(-0.98f, cleaned[n+801] * mix.gain(n/2 + 400), 0.00001f)
    }

    @Test fun exactBoundaryWithUnevenBuffersAndNoCheckpointChanges() {
        val cut = (56*32000+12)/24
        val n = 2*cut
        val data = ByteBuffer.allocate(n*8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n) { frame ->
            val x = if (frame < cut) 0.15f else -0.3f
            data.putFloat(x).putFloat(-x)
        }
        val file = temp.newFile().apply { writeBytes(data.array()) }
        val format = temp.newFile().apply { writeText("32000 2 $n") }
        val header = requireNotNull(AudioMux.partHeader(file,format))
        val mix = requireNotNull(StreamJoinMix.analyze(file,header,intArrayOf(56)) { false })
        val all = header + data.array()
        val pcm = StreamPcm(java.io.DataInputStream(all.inputStream()),all.size.toLong(),true,false,mix)
        val out = ShortBuffer.allocate(2*n)
        while (out.hasRemaining()) pcm.feed(out,minOf(out.remaining(),1954)) { false }
        assertEquals(2*n,out.position())
        assertEquals(0,out[cut*2-2].toInt())
        assertEquals(0,out[cut*2].toInt())
        assertEquals((0.15f*32767).toInt(),out[0].toInt())
        assertTrue(out[cut*2+512].toInt() in -7100..-6900)
        assertEquals(-out[cut*2+512].toInt(),out[cut*2+513].toInt())
        assertEquals(com.abrah.nightmare.PocketPack.digest(all.inputStream()),pcm.finishDigest())
        assertArrayEquals(data.array(),file.readBytes())
        assertNull(StreamJoinMix.analyze(file,header,intArrayOf()) { false })
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            StreamJoinMix.analyze(file,header,intArrayOf(56)) { true }
        }
    }
}

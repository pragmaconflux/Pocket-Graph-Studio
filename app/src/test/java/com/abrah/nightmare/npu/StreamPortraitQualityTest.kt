package com.abrah.nightmare.npu

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class StreamPortraitQualityTest {
    @Test fun unusedFallbackClosesWithoutStartingWorkersAndCannotReopen() {
        val unused = PortraitResize(5, 3, parallel = true)
        unused.close()
        unused.close()
        assertThrows(IllegalStateException::class.java) { unused.scale(IntArray(15)) }
        val used = PortraitResize(5, 3, parallel = true)
        used.use {
            val first = it.scale(IntArray(15))
            assertSame(first, it.scale(IntArray(15) { -1 }))
            assertTrue(first.all { pixel -> pixel == -1 })
        }
        assertThrows(IllegalStateException::class.java) { used.scale(IntArray(15)) }
    }

    @Test fun constantAndStepEdgesPreserveColourWithoutHalos() {
        val scale = PortraitResize(4,4)
        val dark = 0xff304060.toInt()
        val light = 0xffb04030.toInt()
        assertTrue(scale.scale(IntArray(16) { dark }).all { it == dark })
        val result = scale.scale(IntArray(16) { if (it % 4 < 2) dark else light })
        assertEquals(100, result.size)
        for (i in result.indices) {
            assertEquals(64, result[i] ushr 8 and 255)
            assertTrue((result[i] and 255) in 48..96)
            assertTrue((result[i] ushr 16 and 255) in 48..176)
            assertEquals(result[i%10], result[i])
        }
        assertEquals(dark, result[0])
        assertEquals(light, result[9])
        assertTrue((result[4] ushr 16 and 255) < 87)
    }

    @Test fun fullSizeRowsMatchOriginalScalerAcrossFrames() {
        val rng = java.util.Random(1280)
        val bytes = java.nio.ByteBuffer.allocate(720*1280*4)
        val crc = java.util.zip.CRC32()
        PortraitResize(parallel = true).use { fast ->
            for (expected in listOf(2552972422L,3167089511L,2430169890L)) {
                val src = IntArray(288*512) { rng.nextInt() or (255 shl 24) }
                bytes.asIntBuffer().put(fast.scale(src))
                crc.update(bytes.array())
                assertEquals(expected, crc.value)
            }
        }
    }

    @Test fun samePixelsAsOriginalForLandscapeSquareAndCroppedExports() {
        // Four sequential frames per shape from the original integer filter.
        fun checkShape(w: Int, h: Int, width: Int, height: Int, expected: Long) {
            val rng = java.util.Random(270527)
            val bytes = java.nio.ByteBuffer.allocate(width * height * 4)
            val crc = java.util.zip.CRC32()
            PortraitResize(w, h, parallel = true, width = width, height = height).use { scale ->
                repeat(4) {
                    val src = IntArray(w * h) { rng.nextInt() or (255 shl 24) }
                    bytes.asIntBuffer().put(scale.scale(src))
                    crc.update(bytes.array())
                }
            }
            assertEquals(expected, crc.value)
        }
        checkShape(512, 288, 1280, 720, 2435472576L)
        checkShape(384, 384, 640, 640, 3507524698L)
        checkShape(288, 512, 768, 1344, 2197850495L)
        checkShape(192, 672, 384, 1344, 1367301791L)
    }

    @Test fun rgbPackingHonoursStripOffsetsAndFinalShortRow() {
        val pixels = intArrayOf(0,0,1234)
        WanVideoNode.unpackRgb(byteArrayOf(7,8,9,-1,0,1,2,-128,3),3,pixels,2)
        assertArrayEquals(intArrayOf(0xffff0001.toInt(),0xff028003.toInt(),1234),pixels)
    }

    @Test fun parallelScalingPreservesEveryPixelAcrossFrames() {
        val rng = java.util.Random(44)
        val serial = PortraitResize(34, 42)
        PortraitResize(34, 42, parallel = true).use { fast ->
            repeat(5) {
                val frame = IntArray(34*42) { rng.nextInt() }
                assertArrayEquals(serial.scale(frame), fast.scale(frame))
            }
        }
    }

    @Test fun speechReducesNoiseDuringWordsWithoutShiftingThem() {
        val input = FloatArray(64000)
        val rng = java.util.Random(42)
        var power = 0.0
        for (i in 0 until 32000) {
            val voice = if (i < 8000) 0f else (0.2*sin(2*PI*500*i/32000)).toFloat()
            val noise = (0.02*rng.nextGaussian()).toFloat()
            input[2*i] = voice+noise
            input[2*i+1] = voice-noise
            if (i >= 9000) power += noise*noise
        }
        val result = VoiceCleanup().process(input) { false }
        assertEquals(input.size,result.size)
        var error = 0.0
        for (i in 9000 until 32000) {
            val target = 0.2*sin(2*PI*500*i/32000)
            error += (result[2*i]-target).pow(2)
        }
        assertTrue(error < power*0.25)
        assertTrue(result.all { it.isFinite() && abs(it) <= 0.901f })
        assertTrue(VoiceCleanup().process(FloatArray(64000)) { false }.all { it == 0f })
    }

    @Test fun changingStereoNoiseDuringVoicedSound() {
        val mono = FloatArray(64000)
        val noisy = FloatArray(mono.size)
        val rng = java.util.Random(37)
        for (i in 0 until 32000) {
            val v = (0.18*sin(2*PI*i*320/32000) + 0.045*sin(2*PI*i*2900/32000)).toFloat()
            for (c in 0..1) {
                val j = i*2+c
                mono[j] = v
                noisy[j] = v + (0.03*rng.nextGaussian()).toFloat()
            }
        }
        val filter = VoiceCleanup()
        val clean = filter.process(mono) { false }
        val result = filter.process(noisy) { false }
        assertArrayEquals(clean, filter.process(mono) { false }, 0f)
        // Prior fixed stereo narrowing scored 15.8665 on this exact signal.
        val error = result.indices.sumOf { (result[it]-clean[it]).toDouble().pow(2) }
        assertTrue("Squared error $error", error < 15.0)
    }

    @Test fun quietConsonantDetailSurvivesALouderVowel() {
        // Both tones start after a pause and land on FFT bins. Measure in phase
        // so a delay or unrelated high-frequency noise cannot pass as clarity.
        fun tone(frame: Int, hz: Double) = sin(2*PI*hz*frame/32000)
        val input = FloatArray(64000) {
            val frame = it/2
            if (frame < 8192) 0f else
                (0.2*tone(frame,312.5) + 0.008*tone(frame,4375.0)).toFloat()
        }
        val result = VoiceCleanup().process(input) { false }
        fun amplitude(hz: Double) = (12288 until 28672).sumOf {
            result[2*it]*tone(it,hz)
        } / 8192
        val detail = amplitude(4375.0)
        val vowel = amplitude(312.5)
        assertTrue("Detail $detail", detail in 0.010..0.014)
        assertTrue("Vowel $vowel", vowel in 0.15..0.19)
        assertTrue(result.take(8192).all { it == 0f })
    }

    @Test fun speechConversionAcrossChunksKeepsFrameCount() {
        val n = 64000
        val bytes = java.nio.ByteBuffer.allocate(20+n*4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.putInt(0x31414d4e).putInt(32000).putInt(2).putLong(n/2L)
        repeat(n) { bytes.putFloat(if (it/2 == 18000) 0.5f else 0f) }
        val pcm = StreamPcm(java.io.DataInputStream(bytes.array().inputStream()), bytes.capacity().toLong(), true, true)
        val out = java.nio.ShortBuffer.allocate(n)
        pcm.feed(out, 1920) { false }
        pcm.feed(out, n-1920) { false }
        assertEquals(n, out.position())
        assertTrue(out[36000] > 10000)
        assertEquals(64, pcm.finishDigest().length)
    }
}

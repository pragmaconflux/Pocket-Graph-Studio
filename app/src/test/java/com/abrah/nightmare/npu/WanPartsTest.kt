package com.abrah.nightmare.npu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ [WanParts]: each part's prompt, and the colour lock that stops a long clip drifting darker part by part. */
class WanPartsTest {
    private fun originalStats(rgb: ByteArray, stride: Int = 4): WanParts.Stats {
        val sum = DoubleArray(3)
        val sq = DoubleArray(3)
        var n = 0
        var i = 0
        val step = 3 * stride
        while (i + 2 < rgb.size) {
            for (c in 0 until 3) {
                val v = (rgb[i + c].toInt() and 0xFF).toDouble()
                sum[c] += v; sq[c] += v * v
            }
            n++
            i += step
        }
        val mean = FloatArray(3) { (sum[it] / n).toFloat() }
        val sd = FloatArray(3) { kotlin.math.sqrt(maxOf(0.0, sq[it] / n - (sum[it] / n) * (sum[it] / n))).toFloat() }
        return WanParts.Stats(mean, sd)
    }

    @Test fun channelSumsMatchConventionalStatisticsExactly() {
        val rng = java.util.Random(569)
        for (pixels in listOf(1, 2, 31, 257, 384 * 384, 1152 * 640)) {
            val frame = ByteArray(pixels * 3 + pixels % 3).also { rng.nextBytes(it) }
            for (stride in listOf(1, 2, 4, 9, 5555)) {
                val old = originalStats(frame, stride)
                val now = WanParts.stats(frame, stride)
                assertTrue(old.mean.contentEquals(now.mean))
                assertTrue(old.sd.contentEquals(now.sd))
            }
        }
        val white = ByteArray(384 * 384 * 3) { -1 }
        assertTrue(WanParts.stats(white, 1).sd.all { it == 0f })
        assertTrue(WanParts.stats(white, Int.MAX_VALUE).mean.all { it == 255f })
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { WanParts.stats(white, 0) }
    }



    @Test fun firstFrameSeedsTheSameSmoothingAcrossPartsAndResume() {
        val rng = java.util.Random(77)
        for (first in listOf(ByteArray(369), ByteArray(369) { -1 },
                frame(230, 7, 64), ByteArray(384 * 384 * 3).also { rng.nextBytes(it) })) {
            val original = WanParts.Lock(originalStats(first))
            val expected = first.copyOf()
            original.apply(expected)
            val now = WanParts.Lock.fromFirstFrame(first)
            assertTrue(first.contentEquals(expected))
            var resumed: WanParts.Lock? = null
            repeat(12) { index ->
                if (index == 6) {
                    original.restart()
                    now.restart()
                    resumed = WanParts.Lock(WanParts.stats(first))
                }
                val next = ByteArray(first.size).also { rng.nextBytes(it) }
                val baseline = next.copyOf()
                original.apply(baseline)
                val current = next.copyOf()
                now.apply(current)
                assertTrue(current.contentEquals(baseline))
                resumed?.let {
                    it.apply(next)
                    assertTrue(next.contentEquals(baseline))
                }
            }
        }
    }

    @Test fun onlySkipWhenEveryChannelRoundsToIdentity() {
        val means = floatArrayOf(95f, 127f, 130f)
        val sd = floatArrayOf(35f, 42f, 16f)
        val base = WanParts.Stats(means, sd)
        for (channel in 0..2) for (delta in listOf(0f, 0.49f, -0.49f, 0.51f, -0.51f)) {
            val adjusted = means.copyOf().also { it[channel] += delta }
            val rgb = ByteArray(3 * 256) { (it / 3).toByte() }
            val expected = ByteArray(rgb.size) {
                val c = it % 3
                Math.round((it / 3 - means[c]) + adjusted[c]).coerceIn(0, 255).toByte()
            }
            WanParts.match(rgb, base, WanParts.Stats(adjusted, sd))
            assertTrue(expected.contentEquals(rgb))
        }
    }

    @Test fun aBlankOrMissingLineRepeatsThePartBefore() {
        assertEquals(listOf("a", "b", "b", "c"), WanParts.promptsFor("a", "b\n\nc", 4))
        assertEquals(listOf("a", "a", "a"), WanParts.promptsFor("a", "", 3))
        assertEquals(listOf("a", "x"), WanParts.promptsFor("a", "  x  \ny\nz", 2))
        assertEquals(listOf("a"), WanParts.promptsFor("a", "b", 1))
    }

    @Test fun theCountIsOneToTen() {
        assertEquals(1, WanParts.countOf(emptyMap()))
        assertEquals(10, WanParts.countOf(mapOf(WanParts.PARTS to "40")))
        assertEquals(1, WanParts.countOf(mapOf(WanParts.PARTS to "0")))
    }

    private fun frame(r: Int, g: Int, b: Int, n: Int = 4096): ByteArray =
        ByteArray(n * 3) { i -> val v = when (i % 3) { 0 -> r; 1 -> g; else -> b } + ((i / 3) % 17 - 8) * 3; v.coerceIn(0, 255).toByte() }

    private fun mean(rgb: ByteArray) = WanParts.stats(rgb, 1).mean

    /** ⭐ The tester's drift, part by part (mean 71 → 50, red rising against green): held near the first frame's. */
    @Test fun aDarkeningRedderSequenceIsHeldToTheFirstFrame() {
        val first = frame(80, 70, 63)
        val lock = WanParts.Lock(WanParts.stats(first))
        lock.apply(first.copyOf())
        var last = first
        for (k in 1..40) {
            val drift = k / 40.0
            last = frame((80 - 23 * drift).toInt(), (70 - 30 * drift).toInt(), (63 - 26 * drift).toInt())
            lock.apply(last)
        }
        val m = mean(last)
        assertEquals(80f, m[0], 4f)
        assertEquals(70f, m[1], 4f)
        assertEquals(63f, m[2], 4f)
    }

    /**
     * ⚠⚠ A part that comes out brighter than the frame it started from (S25: 67 → 85 at the first join) must be held on
     * its FIRST frame: smoothed across the join it flashed and faded over 6 frames.
     */
    @Test fun aJumpAtAJoinIsHeldOnItsFirstFrame() {
        val first = frame(80, 70, 63)
        val lock = WanParts.Lock(WanParts.stats(first))
        repeat(20) { lock.apply(first.copyOf()) }
        val jumped = frame(100, 90, 80)
        lock.restart()
        lock.apply(jumped)
        assertEquals(70f, mean(jumped)[1], 3f)
    }

    /** ⚠ A frame meant to look very different is nudged, never repainted: the shift and gain are held. */
    @Test fun aBigChangeIsOnlyNudged() {
        val anchor = WanParts.stats(frame(200, 200, 200))
        val dark = frame(40, 40, 40)
        WanParts.match(dark, WanParts.stats(dark), anchor)
        val m = mean(dark)
        assertTrue("moved at most 40% of the anchor's mean: ${m[0]}", m[0] <= 40 + WanParts.MAX_SHIFT * 200 + 1)
        assertTrue("but towards it: ${m[0]}", m[0] > 45)
    }

    @Test fun allInputBytesMatchOriginalColourTransform() {
        val rng = kotlin.random.Random(840)
        fun stats() = WanParts.Stats(FloatArray(3) { rng.nextFloat() * 255 },
            FloatArray(3) { if (rng.nextBoolean()) 0f else rng.nextFloat() * 128 })
        repeat(64) {
            val cur = stats()
            val anchor = stats()
            val pixels = ByteArray(768) { (it / 3).toByte() }
            val expected = ByteArray(768) { index ->
                val c = index % 3
                val gain = if (cur.sd[c] < 1f) 1f else
                    (anchor.sd[c] / cur.sd[c]).coerceIn(1f / WanParts.MAX_GAIN, WanParts.MAX_GAIN)
                val room = WanParts.MAX_SHIFT * maxOf(anchor.mean[c], 8f)
                val target = cur.mean[c] + (anchor.mean[c] - cur.mean[c]).coerceIn(-room, room)
                Math.round((index / 3 - cur.mean[c]) * gain + target).coerceIn(0, 255).toByte()
            }
            WanParts.match(pixels, cur, anchor)
            org.junit.Assert.assertArrayEquals(expected, pixels)
        }
    }

    @Test fun theFirstFrameIsUnchanged() {
        val f = frame(90, 60, 30)
        val copy = f.copyOf()
        WanParts.Lock(WanParts.stats(f)).apply(copy)
        val a = mean(f); val b = mean(copy)
        for (c in 0 until 3) assertEquals(a[c], b[c], 0.5f)
    }

    /** ⚠ Motion transfer makes its own parts: the knobs stay off its page. */
    @Test fun motionTransferHasNoPartKnobs() {
        assertTrue(WanFunNode.widgets.none { it.name in WanParts.KNOBS })
        assertTrue(WanVideoNode.widgets.map { it.name }.containsAll(WanParts.KNOBS))
        assertTrue(WanA14Node.widgets.map { it.name }.containsAll(WanParts.KNOBS))
    }
}

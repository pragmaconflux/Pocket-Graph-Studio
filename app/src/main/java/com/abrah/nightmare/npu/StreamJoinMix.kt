package com.abrah.nightmare.npu

import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException

/** Export-only envelope. Never rewrite a committed audio prefix or shift the time line. */
internal class StreamJoinMix private constructor(
    private val cuts: IntArray, private val gains: FloatArray, private val ramp: FloatArray
) {
    private var section = 0

    // PCM arrives in order, even when one encoder buffer spans a cut.
    fun gain(frame: Int): Float {
        while (section < cuts.size && frame >= cuts[section]) section++
        val from = if (section == 0) Int.MAX_VALUE else frame - cuts[section-1]
        val to = if (section == cuts.size) Int.MAX_VALUE else cuts[section] - frame - 1
        val edge = minOf(from, to)
        return gains[section] * if (edge < ramp.size) ramp[edge] else 1f
    }

    // Optional noise cleanup can raise peaks after the original track was
    // analyzed. Preserve stereo balance and headroom across the whole part.
    fun protectCleanedPeaks(samples: FloatArray) {
        var start = 0
        for (i in gains.indices) {
            val end = cuts.getOrNull(i)?.times(2) ?: samples.size
            if (gains[i] > 1f) {
                var peak = 0f
                for (j in start until end) peak = maxOf(peak, abs(samples[j]))
                if (peak * gains[i] > 0.98f) gains[i] = 0.98f / peak
            }
            start = end
        }
    }

    companion object {
        fun analyze(raw: File, header: ByteArray, joins: IntArray, cancelled: () -> Boolean): StreamJoinMix? {
            if (joins.isEmpty()) return null
            val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val rate = b.getInt(4)
            val channels = b.getInt(8)
            val count = b.getLong(12)
            if (rate != 32000 || channels != 2) return null
            require(count in 1..(rate*120L) && joins.size < WanParts.MAX)
            val cuts = IntArray(joins.size) { ((joins[it].toLong()*rate + 12)/24).toInt() }
            val gains = FloatArray(cuts.size+1) { 1f }
            // Match active levels conservatively. A transient or a long pause
            // should not determine the voice level. Both channels share one gain.
            val window = rate / 25
            val bytes = ByteArray(window * channels * 4)
            val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            var anchor = 0.0
            var start = 0
            DataInputStream(raw.inputStream().buffered()).use { data ->
                for (i in gains.indices) {
                    val end = cuts.getOrNull(i) ?: count.toInt()
                    require(end > start && end <= count)
                    var peak = 0f
                    val levels = ArrayList<Double>()
                    while (start < end) {
                        if (cancelled()) throw CancellationException("Audio analysis stopped")
                        val frames = minOf(window,end-start)
                        val size = frames*channels
                        data.readFully(bytes,0,size*4)
                        var power = 0.0
                        for (j in 0 until size) {
                            val sample = floats[j]
                            require(sample.isFinite())
                            peak = maxOf(peak,abs(sample))
                            power += sample.toDouble()*sample
                        }
                        val rms = sqrt(power/size)
                        if (rms >= 0.012 && frames >= window/2) levels.add(rms)
                        start += frames
                    }
                    if (levels.size < 3) continue
                    levels.sort()
                    val level = levels[levels.size*3/4]
                    if (anchor == 0.0) anchor = level
                    val ratio = (anchor/level).coerceIn(0.708,1.412).toFloat()
                    gains[i] = minOf(ratio,maxOf(1f,0.98f/peak))
                }
            }
            // Identical sample count and A/V alignment. Only the 4 ms either
            // side of a hard join fade to silence, suppressing boundary clicks.
            val ramp = FloatArray(rate/250) { (0.5 - 0.5*cos(Math.PI*it/(rate/250))).toFloat() }
            return StreamJoinMix(cuts, gains, ramp)
        }
    }
}

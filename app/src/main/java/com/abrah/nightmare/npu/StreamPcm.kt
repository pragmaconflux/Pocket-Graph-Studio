package com.abrah.nightmare.npu

import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlinx.coroutines.CancellationException

/** Sequential NMA1 conversion. Scratch space stays fixed even for long multipart clips. */
internal class StreamPcm(private val input: DataInputStream, length: Long, compare: Boolean = false, speech: Boolean = false,
                         private val mix: StreamJoinMix? = null) {
    private val hash = if (compare) java.security.MessageDigest.getInstance("SHA-256") else null
    val rate: Int
    val channels: Int
    val count: Int
    private var position = 0
    private val bytes = ByteArray(64 * 1024)
    private val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    private val shorts = ShortArray(floats.capacity())

    init {
        val header = ByteBuffer.wrap(ByteArray(20).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
        hash?.update(header.array())
        require(header.int == 0x31414d4e) { "Missing NMA1 audio header." }
        rate = header.int
        channels = header.int
        val frames = header.long
        require(rate in 1..384000 && channels in 1..8 && frames in 1..(Int.MAX_VALUE / channels).toLong())
        require(length == 20 + frames * channels * 4) { "Incomplete soundtrack." }
        count = (frames * channels).toInt()
    }

    // Only bounded speech cleanup buffers a whole track. Longer jobs stream the join envelope.
    private var pending = speech && rate == 32000 && channels == 2 && count <= 12 * rate * channels
    private var cleaned: FloatArray? = null

    private fun prepareSpeech(cancelled: () -> Boolean) {
        val source = FloatArray(count)
        var offset = 0
        while (offset < count) {
            if (cancelled()) throw CancellationException("Audio conversion stopped")
            val n = minOf(shorts.size, count - offset)
            input.readFully(bytes, 0, n * 4)
            hash?.update(bytes, 0, n * 4)
            for (i in 0 until n) {
                val x = floats[i]
                require(x.isFinite()) { "Invalid audio sample." }
                source[offset + i] = x
            }
            offset += n
        }
        cleaned = VoiceCleanup().process(source) { cancelled() }.also { mix?.protectCleanedPeaks(it) }
        pending = false
    }

    fun finishDigest(): String {
        check(position == count)
        return checkNotNull(hash).digest().joinToString("") { "%02x".format(it) }
    }

    fun feed(out: ShortBuffer, n: Int, cancelled: () -> Boolean) {
        require(n in 1..(count - position) && n <= out.remaining() && n % channels == 0)
        if (pending) prepareSpeech(cancelled)
        val speech = cleaned
        var left = n
        while (left > 0) {
            if (cancelled()) throw CancellationException("Audio conversion stopped")
            val amount = minOf(shorts.size, left)
            if (speech == null) {
                input.readFully(bytes, 0, amount * 4)
                hash?.update(bytes, 0, amount * 4)
            }
            for (i in 0 until amount) {
                val value = speech?.get(position + i) ?: floats[i]
                require(value.isFinite()) { "Invalid audio sample." }
                val adjusted = if (mix == null) value else value * mix.gain((position+i)/channels)
                shorts[i] = (adjusted.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            }
            out.put(shorts, 0, amount)
            left -= amount
            position += amount
        }
        if (position == count) check(input.read() == -1) { "Soundtrack grew during encoding." }
    }
}

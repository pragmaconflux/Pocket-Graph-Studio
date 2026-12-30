package com.abrah.nightmare.npu

import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlinx.coroutines.CancellationException

/** Sequential NMA1 conversion. Scratch space stays fixed even for long multipart clips. */
internal class StreamPcm(private val input: DataInputStream, length: Long, compare: Boolean = false) {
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

    fun finishDigest(): String {
        check(position == count)
        return checkNotNull(hash).digest().joinToString("") { "%02x".format(it) }
    }

    fun feed(out: ShortBuffer, n: Int, cancelled: () -> Boolean) {
        require(n in 1..(count - position) && n <= out.remaining() && n % channels == 0)
        var left = n
        while (left > 0) {
            if (cancelled()) throw CancellationException("Audio conversion stopped")
            val amount = minOf(shorts.size, left)
            input.readFully(bytes, 0, amount * 4)
            hash?.update(bytes, 0, amount * 4)
            for (i in 0 until amount) {
                val sample = floats[i]
                require(sample.isFinite()) { "Invalid audio sample." }
                shorts[i] = (sample.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            }
            out.put(shorts, 0, amount)
            left -= amount
            position += amount
        }
        if (position == count) check(input.read() == -1) { "Soundtrack grew during encoding." }
    }
}

package com.abrah.nightmare.npu

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ **Keep audio** on Motion transfer (the user's ask, 2026-10-27: "keep original clip's audio, you can match by
 * frames"): the clip covers exactly [startUs] to [startUs] + its own length of the driving video, at any frame
 * rate and with Smooth motion too (2x the frames at 2x the rate is the same span). So the driving video's audio
 * samples over that span are copied into the clip as they are, no re-encode, next to its video samples.
 *
 * ⚠ To the audio frame (AAC: ~21 ms): a sample is kept when it STARTS inside the span.
 */
object AudioMux {

    /** Never copy over a working video if the filesystem cannot commit the new one. */
    internal fun publishMux(staged: File, clip: File) {
        require(staged.absoluteFile.parentFile == clip.absoluteFile.parentFile && staged.absoluteFile != clip.absoluteFile)
        check(Files.isRegularFile(staged.toPath(), NOFOLLOW_LINKS) && staged.length() > 0L &&
            Files.isRegularFile(clip.toPath(), NOFOLLOW_LINKS)) { "Incomplete mux output." }
        Files.move(staged.toPath(), clip.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }


    /** ⚠ Pure: whether an audio sample at [sampleUs] belongs to a span starting at [startUs] and [lengthUs] long. */
    fun inSpan(sampleUs: Long, startUs: Long, lengthUs: Long): Boolean = sampleUs >= startUs && sampleUs < startUs + lengthUs

    /**
     * ⭐ [clip] with [source]'s audio over [startUs] for the clip's length, written over [clip]. False (and
     * [clip] untouched) when the source has no audio track or anything fails: a clip without sound beats no clip.
     */
    fun mux(context: Context, clip: File, source: Uri, startUs: Long, log: (String) -> Unit): Boolean {
        var temporary: File? = null
        val audio = MediaExtractor()
        val video = MediaExtractor()
        return try {
            audio.setDataSource(context, source, null)
            val at = (0 until audio.trackCount).firstOrNull {
                audio.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: run { log("  keep audio: the driving video has no sound"); return false }
            video.setDataSource(clip.absolutePath)
            val vt = (0 until video.trackCount).first {
                video.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            audio.selectTrack(at)
            video.selectTrack(vt)
            val vf = video.getTrackFormat(vt)
            val af = audio.getTrackFormat(at)
            val lengthUs = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else 0L
            val tmp = File.createTempFile("streamcore-work-mux-", ".audio", clip.absoluteFile.parentFile).also { temporary = it }
            val muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var copied = 0
            try {
                val v = muxer.addTrack(vf)
                val a = muxer.addTrack(af)
                muxer.start()
                val buf = ByteBuffer.allocate(4 shl 20)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val len = video.readSampleData(buf, 0)
                    if (len < 0) break
                    val key = video.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    info.set(0, len, video.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(v, buf, info)
                    video.advance()
                }
                audio.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (true) {
                    val len = audio.readSampleData(buf, 0)
                    if (len < 0) break
                    val t = audio.sampleTime
                    if (t >= startUs + lengthUs) break
                    if (inSpan(t, startUs, lengthUs)) {
                        info.set(0, len, t - startUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        muxer.writeSampleData(a, buf, info)
                        copied++
                    }
                    audio.advance()
                }
                muxer.stop()
            } finally {
                runCatching { muxer.release() }
            }
            publishMux(tmp, clip)
            log("  keep audio: $copied sound frames over ${"%.1f".format(lengthUs / 1e6)} s")
            true
        } catch (e: Exception) {
            log("  keep audio failed (${e.message ?: e.javaClass.simpleName}); the clip has no sound")
            false
        } finally {
            audio.release()
            temporary?.delete()
            video.release()
        }
    }
    /** ⭐ A soundtrack as 16-bit PCM: [samples] interleaved by channel. */
    class Pcm(val rate: Int, val channels: Int, val samples: ShortArray) {
        val seconds: Double get() = samples.size.toDouble() / channels.coerceAtLeast(1) / rate.coerceAtLeast(1)
    }

    /**
     * ⚠ Pure: backend 050's soundtrack file ("NMA1", int32 LE sample rate and channels, int64 sample frames, then
     * float32 samples interleaved by channel) as 16-bit PCM, clipped to full scale. Null when it is not one.
     */
    fun readNma1(bytes: ByteArray): Pcm? {
        if (bytes.size < 20 || String(bytes, 0, 4, Charsets.US_ASCII) != "NMA1") return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.position(4)
        val rate = b.int
        val channels = b.int
        val frames = b.long
        if (rate !in 1..384000 || channels !in 1..8 || frames <= 0) return null
        // Derive allocation size from the payload, never from an unchecked 64-bit count.
        val stride = channels * Float.SIZE_BYTES
        if (b.remaining() % stride != 0 || frames != (b.remaining() / stride).toLong()) return null
        val out = ShortArray(b.remaining() / Float.SIZE_BYTES)
        for (i in out.indices) {
            val sample = b.float
            if (!sample.isFinite()) return null
            out[i] = (sample.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        return Pcm(rate, channels, out)
    }

    /**
     * ⭐⭐ MiniMax H3's soundtrack into [clip]: [pcm] (backend 050's NMA1) encoded to AAC-LC by the phone's encoder and
     * muxed beside the clip's video samples, which are copied as they are, written over [clip]. False (and [clip]
     * untouched) when anything fails: a clip without sound beats no clip, and the log says so.
     */
    fun muxPcm(clip: File, pcm: File, cancelled: () -> Boolean = { false },
               digest: ((String) -> Unit)? = null, speech: Boolean = false, log: (String) -> Unit): Boolean =
        muxSource(clip, pcm, null, cancelled, digest, log, speech)

    internal fun muxParts(clip: File, raw: File, format: File, cancelled: () -> Boolean,
                          digest: ((String) -> Unit)? = null, speech: Boolean = false,
                          joins: IntArray = intArrayOf(), log: (String) -> Unit): Boolean {
        val header = partHeader(raw, format) ?: return false
        return muxSource(clip, raw, header, cancelled, digest, log, speech, joins)
    }

    private fun muxSource(clip: File, pcm: File, header: ByteArray?, cancelled: () -> Boolean,
                          digest: ((String) -> Unit)?, log: (String) -> Unit, speech: Boolean = false,
                          joins: IntArray = intArrayOf()): Boolean {
        return try {
            pcm.inputStream().use { stream ->
                val source = if (header == null) stream else java.io.SequenceInputStream(header.inputStream(), stream)
                val mix = header?.let { StreamJoinMix.analyze(pcm, it, joins, cancelled) }
                val sound = StreamPcm(java.io.DataInputStream(source), stream.channel.size() + (header?.size ?: 0),
                    digest != null, speech, mix)
                encodePcm(clip, sound.rate, sound.channels, sound.count, log, cancelled) { buffer, _, n ->
                    sound.feed(buffer, n, cancelled)
                }.also { encoded -> if (encoded) digest?.invoke(sound.finishDigest()) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            log("  sound: unreadable soundtrack")
            false
        }
    }

    fun muxPcm(clip: File, sound: Pcm, log: (String) -> Unit): Boolean =
        encodePcm(clip, sound.rate, sound.channels, sound.samples.size, log) { buffer, offset, n ->
            buffer.put(sound.samples, offset, n)
        }

    internal class AudioWatch(
        private val cancelled: () -> Boolean,
        private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() }
    ) {
        private var last = now()
        fun progress() { last = now() }
        fun checkActive() {
            if (cancelled()) throw kotlinx.coroutines.CancellationException("Audio encoding stopped")
            check(now() - last < 20_000L) { "The AAC encoder stopped making progress." }
        }
    }

    internal fun videoBufferSize(bytes: Long): Int {
        require(bytes in 1L..(16L shl 20)) { "Unsupported video sample size" }
        var capacity = 64 shl 10
        while (capacity < bytes) capacity *= 2
        return capacity
    }

    /** Feed each AAC output directly to MediaMuxer before returning it to the codec. */
    private class PcmMux(private val muxer: MediaMuxer, private val video: MediaExtractor,
                         private val cancelled: () -> Boolean) {
        private var v = -1
        private var a = -1
        private var packets = 0
        private var frames = 0
        private var buffer = ByteBuffer.allocateDirect(0)
        private val vi = MediaCodec.BufferInfo()
        private val ai = MediaCodec.BufferInfo()

        fun start(vf: MediaFormat, af: MediaFormat) {
            check(a < 0) { "AAC format changed twice" }
            v = muxer.addTrack(vf)
            a = muxer.addTrack(af)
            muxer.start()
        }

        private fun videoThrough(us: Long) {
            while (video.sampleTrackIndex >= 0 && video.sampleTime <= us) {
                if (cancelled()) throw kotlinx.coroutines.CancellationException("Audio mux stopped")
                val size = video.sampleSize
                if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect(videoBufferSize(size))
                buffer.clear()
                val len = video.readSampleData(buffer, 0)
                check(len > 0 && len.toLong() == size) { "Incomplete video sample" }
                val key = video.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                vi.set(0, len, video.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(v, buffer, vi)
                frames++
                if (!video.advance()) break
            }
        }

        fun packet(data: ByteBuffer, info: MediaCodec.BufferInfo) {
            check(a >= 0) { "No AAC format" }
            videoThrough(info.presentationTimeUs)
            ai.set(info.offset, info.size, info.presentationTimeUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
            muxer.writeSampleData(a, data, ai)
            packets++
        }

        fun finish(log: (String) -> Unit) {
            check(packets > 0) { "The AAC encoder returned no audio." }
            videoThrough(Long.MAX_VALUE)
            check(frames > 0) { "Missing video samples" }
            muxer.stop()
            log("  muxed $frames frames and $packets AAC packets, video buffer " + buffer.capacity() + " bytes")
        }
    }

    private fun encodePcm(clip: File, rate: Int, channels: Int, count: Int, log: (String) -> Unit,
                          cancelled: () -> Boolean = { false },
                          fill: (java.nio.ShortBuffer, Int, Int) -> Unit): Boolean {
        var temporary: File? = null
        val video = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            video.setDataSource(clip.absolutePath)
            val vt = (0 until video.trackCount).first {
                video.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            video.selectTrack(vt)
            val vf = video.getTrackFormat(vt)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
                // ⚠ 256 KB, not 16: each input buffer is a round trip to the codec service, and 30 s of 48 kHz stereo in
                // 16 KB buffers (~700) took 12 s whatever the wait (Music, S25, 2026-12-02).
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 256 shl 10)
            }
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { codec = it }
            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            val tmp = File.createTempFile("streamcore-work-mux-", ".audio", clip.absoluteFile.parentFile).also { temporary = it }
            val muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val output = PcmMux(muxer, video, cancelled)
                val info = MediaCodec.BufferInfo()
                var fed = 0
                var inputDone = false
                val watch = AudioWatch(cancelled)
                while (true) {
                    watch.checkActive()
                    if (!inputDone) {
                        val ii = c.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            val buf = c.getInputBuffer(ii)!!
                            buf.clear()
                            val n = minOf(buf.capacity() / 2 / channels * channels, count - fed)
                            val pts = (fed / channels).toLong() * 1_000_000L / rate
                            check(n > 0 || fed == count) { "Audio input buffer is too small." }
                            if (n <= 0) {
                                c.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                fill(buf.order(ByteOrder.nativeOrder()).asShortBuffer(), fed, n)
                                c.queueInputBuffer(ii, 0, n * 2, pts, 0)
                                fed += n
                            }
                            watch.progress()
                        }
                    }
                    // ⚠⚠ Drain EVERY ready output on each pass, not one: an input buffer frees only once its AAC frames (1,024
                    // samples each) are taken, so one frame per pass, then a 10 ms wait for an input buffer, encoded at
                    // ~10 ms a frame: 13.6 s for a 30 s song, 29.9 s for 60 s (Music, S25, 2026-12-02). Only the drain after
                    // end of stream waits.
                    var eos = false
                    while (true) {
                        watch.checkActive()
                        val oi = c.dequeueOutputBuffer(info, if (inputDone) 10_000 else 0)
                        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            output.start(vf, c.outputFormat)
                            watch.progress()
                            continue
                        }
                        if (oi < 0) break
                        try {
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                                output.packet(checkNotNull(c.getOutputBuffer(oi)), info)
                                watch.progress()
                            }
                        } finally {
                            c.releaseOutputBuffer(oi, false)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { eos = true; break }
                    }
                    if (eos) break
                }
                check(inputDone && fed == count) { "AAC ended before all samples were submitted" }
                output.finish(log)
            } finally {
                runCatching { muxer.release() }
            }
            if (cancelled()) throw kotlinx.coroutines.CancellationException("Audio mux stopped")
            publishMux(tmp, clip)
            log("  sound: ${"%.1f".format(count.toDouble() / channels / rate)} s at ${rate / 1000} kHz, ${if (channels == 2) "stereo" else "${channels} channels"}")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            log("  sound failed (${e.message ?: e.javaClass.simpleName}); the clip has no sound")
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            temporary?.delete()
            video.release()
        }
    }

    private const val AAC_BITRATE = 192_000
    /**
     * ⭐ A PART's soundtrack ([pcm], backend 050's NMA1) appended to the film's ([into], float32 interleaved), its first
     * [dropFrames] video frames' worth of samples left out: a later part's frame 0 repeats the clip's last frame and is
     * dropped ([WanVideoNode]'s parts), so its sound goes too and the joins stay in sync. [fmt] holds "rate channels
     * frames" of what [into] holds, rewritten after each part, so a resumed run trims [into] back to it first.
     */
    fun appendPart(pcm: File, into: File, fmt: File, dropFrames: Int, fps: Int,
                   startFrame: Int = -1, endFrame: Int = -1) {
        require(fps > 0 && dropFrames >= 0)
        val timed = startFrame >= 0
        require(if (timed) endFrame > startFrame else endFrame == -1)
        java.io.RandomAccessFile(pcm, "r").use { input ->
            val header = ByteArray(20)
            input.readFully(header)
            val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            check(b.int == 0x31414d4e) { "Invalid NMA1 soundtrack." }
            val rate = b.int
            val channels = b.int
            val frames = b.long
            check(rate in 1..384000 && channels in 1..8 && frames > 0)
            val stride = channels * 4L
            check((input.length() - 20) % stride == 0L && frames == (input.length() - 20) / stride) {
                "Incomplete audio part."
            }
            // Round absolute boundaries so encoder block padding never shifts subsequent parts.
            fun sample(frame: Int) = (rate.toLong() * frame + fps / 2) / fps
            val drop = rate.toLong() * dropFrames / fps
            val previous = if (fmt.exists()) fmt.readText().trim().split(' ').map { it.toLong() } else null
            if (previous != null) check(previous.size == 3 && previous[0] == rate.toLong() &&
                previous[1] == channels.toLong() && previous[2] in 0..(into.length() / stride)) {
                "Incompatible audio checkpoint."
            }
            val held = previous?.get(2) ?: 0L
            val start = if (timed) sample(startFrame) else held
            val keep = frames - drop
            val target = if (timed) sample(endFrame) - start else keep
            val tolerance = rate * 150L / 1000
            check(keep > 0 && target > 0 && kotlin.math.abs(target - keep) <= tolerance) {
                "Audio part length differs from video by more than 150 ms."
            }
            check(start == 0L || (held > 0 && held + tolerance >= start)) { "Missing audio checkpoint." }
            input.seek(20 + drop * stride)
            // A crash after committing audio but before the video marker may leave
            // the audio one part ahead. Roll its metadata back before overwriting it.
            if (held > start) StreamCheckpoint.publish(fmt, "$rate $channels $start")
            java.io.RandomAccessFile(into, "rw").use { output ->
                output.setLength(minOf(start, held) * stride)
                output.seek(start * stride)
                val block = ByteArray(64 * 1024)
                var remaining = minOf(target, keep) * stride
                while (remaining > 0) {
                    val count = minOf(remaining, block.size.toLong()).toInt()
                    input.readFully(block, 0, count)
                    output.write(block, 0, count)
                    remaining -= count
                }
                output.setLength((start + target) * stride)
                output.fd.sync()
            }
            StreamCheckpoint.publish(fmt, "$rate $channels ${start + target}")
        }
    }

    internal fun partHeader(into: File, fmt: File): ByteArray? {
        if (fmt.length() !in 1L..96L) return null
        val f = runCatching { fmt.readText().trim().split(' ').map { it.toLong() } }.getOrNull() ?: return null
        if (f.size != 3 || !into.isFile) return null
        val (rate, channels, frames) = f
        val bytes = into.length()
        if (rate !in 1..384000L || channels !in 1..8L || frames <= 0 ||
            bytes % (4 * channels) != 0L || frames != bytes / (4 * channels)) return null
        val head = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        head.put("NMA1".toByteArray(Charsets.US_ASCII)).putInt(rate.toInt()).putInt(channels.toInt()).putLong(frames)
        return head.array()
    }

    /** ⭐ The joined parts' soundtrack ([appendPart]) as one NMA1 file at [out], or null when no part had sound. */
    fun finishParts(into: File, fmt: File, out: File, preserve: Boolean = false): File? {
        val header = partHeader(into, fmt) ?: return null
        val bytes = into.length()
        StreamCheckpoint.replace(out) { o ->
            o.write(header)
            into.inputStream().use { i -> check(i.copyTo(o) == bytes) { "Audio checkpoint changed." } }
        }
        if (!preserve) {
            into.delete()
            fmt.delete()
        }
        return out
    }
}

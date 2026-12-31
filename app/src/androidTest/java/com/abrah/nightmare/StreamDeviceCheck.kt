package com.abrah.nightmare

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import java.io.File
import com.abrah.nightmare.npu.StreamCheckpoint
import com.abrah.nightmare.npu.WanVideoNode
import com.abrah.nightmare.npu.AudioMux
import com.abrah.nightmare.npu.WanParts

/** Test APK only. Never expose a render entry point in the Studio application manifest. */
class StreamDeviceCheck : Instrumentation() {
    private lateinit var options: Bundle
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        options = arguments ?: Bundle()
        start()
    }

    private fun report(text: String) {
        android.util.Log.i("StreamCheck", text)
        sendStatus(1, Bundle().apply { putString("stream", text + "\n") })
    }

    private fun await(seconds: Long, status: () -> String, busy: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000
        var next = 0L
        while (busy()) {
            val now = SystemClock.elapsedRealtime()
            check(now < deadline) { "Timed out at " + status() }
            if (now >= next) { report(status()); next = now + 15000 }
            Thread.sleep(300)
        }
        report(status())
    }

    private fun referenceMatch(rgb: ByteArray, cur: WanParts.Stats, anchor: WanParts.Stats) {
        val gain = FloatArray(3) { c ->
            if (cur.sd[c] < 1f) 1f else (anchor.sd[c] / cur.sd[c]).coerceIn(1f / WanParts.MAX_GAIN, WanParts.MAX_GAIN)
        }
        val target = FloatArray(3) { c ->
            val room = WanParts.MAX_SHIFT * maxOf(anchor.mean[c], 8f)
            cur.mean[c] + (anchor.mean[c] - cur.mean[c]).coerceIn(-room, room)
        }
        var i = 0
        while (i + 2 < rgb.size) {
            for (c in 0 until 3) {
                val v = (rgb[i + c].toInt() and 0xFF)
                val o = (v - cur.mean[c]) * gain[c] + target[c]
                rgb[i + c] = Math.round(o).coerceIn(0, 255).toByte()
            }
            i += 3
        }
    }

    private fun stripCheck(w: Int, h: Int) {
        val data = kotlin.random.Random(81).nextBytes(w * h * 3)
        val full = IntArray(w * h)
        val strip = IntArray(WanVideoNode.uploadCapacity(w, h))
        val a = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            fun upload(p: IntArray, dst: android.graphics.Bitmap) = kotlin.system.measureNanoTime {
                WanVideoNode.uploadRgb(data, p, dst)
            }
            val before = LongArray(13)
            val after = LongArray(13)
            repeat(17) { i ->
                data[data.lastIndex - i] = i.toByte()
                if (i % 2 == 0) before[i % 13] = upload(full, a)
                after[i % 13] = upload(strip, b)
                if (i % 2 != 0) before[i % 13] = upload(full, a)
                check(a.sameAs(b))
            }
            val raw = File.createTempFile("strip-check-", ".nmv", targetContext.cacheDir)
            try {
                raw.outputStream().use { out ->
                    out.write(WanVideoNode.nmvHeader(w, h, 1, 24))
                    out.write(data)
                }
                java.io.RandomAccessFile(raw, "r").use { file ->
                    val header = WanVideoNode.readFrameHeader(file)
                    val hash = WanVideoNode.FrameDigest(header)
                    val reader = WanVideoNode.FrameReader(file, header)
                    val scratch = ByteArray(strip.size * 3)
                    val expected = raw.inputStream().use { PocketPack.digest(it) }
                    repeat(2) {
                        reader.upload(0, scratch, strip, b, hash)
                        check(hash.finish() == expected && a.sameAs(b))
                    }
                    report("Strip comparison and rewind matched " + data.size + " bytes via " + scratch.size)
                }
            } finally {
                raw.delete()
            }
            report(w.toString() + "x" + h + " upload median us full " + before.sorted()[6] / 1000 +
                " strip " + after.sorted()[6] / 1000 + " scratch bytes " + strip.size * 4)
        } finally {
            a.recycle()
            b.recycle()
        }
    }

    private fun uploadCheck() {
        val size = 384
        val count = size * size
        val data = kotlin.random.Random(81).nextBytes(count * 3)
        val pixels = IntArray(count)
        val rgba = java.nio.ByteBuffer.allocateDirect(count * 4)
        fun bitmap() = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val a = bitmap()
        val b = bitmap()
        val before = LongArray(7)
        val after = LongArray(7)
        try {
            fun original() = kotlin.system.measureNanoTime {
                rgba.clear()
                var s = 0
                while (s < data.size) {
                    rgba.put(data[s]).put(data[s+1]).put(data[s+2]).put(0xff.toByte())
                    s += 3
                }
                rgba.flip()
                a.copyPixelsFromBuffer(rgba)
            }
            repeat(9) { i ->
                data[i] = i.toByte()
                if (i % 2 == 0) before[i % 7] = original()
                after[i % 7] = kotlin.system.measureNanoTime { WanVideoNode.uploadRgb(data, pixels, b) }
                if (i % 2 != 0) before[i % 7] = original()
                check(a.sameAs(b)) { "RGB upload changed pixels" }
            }
            report("384x384 upload median us original " + before.sorted()[3] / 1000 +
                " packed " + after.sorted()[3] / 1000)
        } finally {
            a.recycle()
            b.recycle()
        }
    }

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

    private fun statsCheck(w: Int, h: Int) {
        val data = ByteArray(w * h * 3).also { java.util.Random(569).nextBytes(it) }
        val baseline = LongArray(15)
        val measured = LongArray(15)
        repeat(23) { index ->
            lateinit var old: WanParts.Stats
            lateinit var now: WanParts.Stats
            fun reference() { baseline[index % 15] = kotlin.system.measureNanoTime { old = originalStats(data) } }
            fun current() { measured[index % 15] = kotlin.system.measureNanoTime { now = WanParts.stats(data) } }
            if (index % 2 == 0) { reference(); current() } else { current(); reference() }
            check(old.mean.contentEquals(now.mean) && old.sd.contentEquals(now.sd))
            data[index * 12] = index.toByte()
        }
        report(w.toString() + "x" + h + " statistics median us original " + baseline.sorted()[7] / 1000 +
            " sums " + measured.sorted()[7] / 1000)
    }

    private fun colourCheck() {
        statsCheck(384, 384)
        statsCheck(1152, 640)
        val data = kotlin.random.Random(76).nextBytes(384 * 384 * 3)
        val cur = WanParts.stats(data)
        val anchor = WanParts.Stats(floatArrayOf(93f, 126f, 156f), floatArrayOf(35f, 69f, 88f))
        val before = LongArray(9)
        val after = LongArray(9)
        val a = data.copyOf()
        val b = data.copyOf()
        repeat(11) { index ->
            data.copyInto(a)
            data.copyInto(b)
            fun original() = kotlin.system.measureNanoTime { referenceMatch(a, cur, anchor) }
            if (index % 2 == 0) before[index % 9] = original()
            after[index % 9] = kotlin.system.measureNanoTime { WanParts.match(b, cur, anchor) }
            if (index % 2 != 0) before[index % 9] = original()
            check(a.contentEquals(b)) { "Colour matching changed pixels" }
        }
        report("384x384 colour median us original " + before.sorted()[4] / 1000 +
            " table " + after.sorted()[4] / 1000)
        val identity = LongArray(17)
        data.copyInto(b)
        repeat(23) { index ->
            identity[index % identity.size] = kotlin.system.measureNanoTime { WanParts.match(b, cur, cur) }
            check(b.contentEquals(data))
        }
        report("384x384 identity colour median us " + identity.sorted()[8] / 1000)
    }

    private fun deletedHandleCheck(dir: File) {
        val fixture = File(dir, "handle-test")
        val links = File(dir, "fixture-links")
        try {
            fixture.writeText("old")
            LabShared.Session(targetContext, links, Array(5) { "part-" + it }).use { session ->
                session.files[0] = android.os.ParcelFileDescriptor.open(fixture, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                val original = session.snapshot(0)
                check(original.size == 3L)
                val moved = File(dir, "renamed-handle")
                check(fixture.renameTo(moved))
                try {
                    fixture.writeText("new")
                    check(session.files[0].statSize == 3L)
                    val changed = runCatching {
                        SharedH3.checkDocuments(listOf(original.key())) {
                            android.os.ParcelFileDescriptor.open(fixture, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                                .use { handle -> session.snapshot(0, handle).key() }
                        }
                    }.exceptionOrNull()
                    check(changed is StudioFileCheck.Failure)
                    report("Rejected renamed model fixture with readable old handle")
                } finally {
                    fixture.delete()
                    check(moved.renameTo(fixture))
                }
                check(fixture.delete())
                fixture.writeText("new")
                check(session.files[0].statSize == 3L)
                val failure = runCatching { session.snapshot(0) }.exceptionOrNull()
                check(failure is StudioFileCheck.Failure) { "Deleted descriptor accepted" }
                check(fixture.readText() == "new")
            }
            report("Rejected a deleted handle after same-size replacement")
        } finally {
            fixture.delete()
            check(links.delete())
        }
    }

    private fun motionCheck(dir: File) {
        val latent = StreamLatents.file(dir)
        val preview = StreamPreviews.destination(dir)
        try {
            val data = java.nio.ByteBuffer.allocate(104).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putLong(0x5047534341563031L).putLong(2).putLong(76).putLong(384).putLong(384)
                .putLong(22).putLong(0).putLong(2).array()
            latent.writeBytes(data)
            val draft = StreamDraft(scene = "Boat", seed = "76", width = 384, height = 384, frames = 22)
            val saved = StreamRecovery.Motion(draft, requireNotNull(StreamLatents.fingerprint(latent)), preview, 500)
            StreamRecovery.keepMotion(dir, saved)
            check(!preview.exists() && StreamRecovery.findMotion(dir) == saved)
            latent.writeBytes(data.apply { this[lastIndex] = 1 })
            check(StreamRecovery.findMotion(dir) == null)
            latent.writeBytes(data.apply { this[lastIndex] = 0 })
            val record = File(dir, "stream-motion.json")
            record.writeText(record.readText().replace("Boat", "Goat"))
            check(StreamRecovery.findMotion(dir) == null)
            report("Motion recovery passed without preview, rejected modified data and recipe")
        } finally {
            StreamRecovery.forgetMotion(dir)
            latent.delete()
        }
    }

    private fun portraitExportCheck() {
        val dir = java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(), "portrait-").toFile()
        try {
            val raw = File(dir, "frames.nmv")
            val rgb = ByteArray(288*512*3)
            val source = File(targetContext.cacheDir, "check-portrait720.mp4")
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(source.path)
                val pixels = IntArray(288*512)
                raw.outputStream().buffered().use { sink ->
                    sink.write(WanVideoNode.nmvHeader(288,512,243,24))
                    for (i in 0 until 243) {
                        val frame = requireNotNull(retriever.getFrameAtIndex(minOf(i,239)))
                        val small = android.graphics.Bitmap.createScaledBitmap(frame,288,512,true)
                        small.getPixels(pixels,0,288,0,0,288,512)
                        small.recycle()
                        if (small !== frame) frame.recycle()
                        for (j in pixels.indices) {
                            rgb[3*j] = (pixels[j] ushr 16).toByte()
                            rgb[3*j+1] = (pixels[j] ushr 8).toByte()
                            rgb[3*j+2] = pixels[j].toByte()
                        }
                        sink.write(rgb)
                    }
                }
            } finally { retriever.release() }
            val out = File(dir,"test.mp4")
            for (crisp in listOf(false,true)) {
                val ms = kotlin.system.measureTimeMillis {
                    val (first,last) = WanVideoNode.encodeClip(raw,out,canvasLoop=false,portrait=true,crisp=crisp)
                    check(first.width == 720 && last.height == 1280)
                    first.recycle()
                    last.recycle()
                }
                report("Portrait export sharp=$crisp, $ms ms, " + out.length() + " bytes")
                out.delete()
            }
        } finally { dir.deleteRecursively() }
    }

    private fun durationCheck(w: Int, h: Int, exportOnly: Boolean = false) {
        val dir = java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(), "duration-").toFile()
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            val base = StreamDraft(width = w, height = h)
            val plan = if (exportOnly) StreamLength(243, 1, 240)
                else requireNotNull(StreamLengths(base.lengths(), false).plan("10"))
            val request = base.copy(frames = plan.frames, parts = plan.parts, trimTo = plan.trimTo, tail = plan.tail)
            check(request.outputFrames == 240 && (exportOnly || request.tail == 22))
            val out = File(dir, "input.mp4")
            val staged = File(dir, "result.mp4")
            val audio = File(dir, "input.pcm")
            val fmt = File(dir, "input.format")
            com.abrah.nightmare.npu.VideoWriter.encode(request.totalFrames, w, h, 24, out) { index ->
                bitmap.eraseColor(android.graphics.Color.rgb(index % 256, 64, 128))
                bitmap
            }
            val samples = request.totalFrames * 32000 / 24
            audio.writeBytes(ByteArray(samples * 8))
            StreamCheckpoint.publish(fmt, "32000 2 $samples")
            check(AudioMux.muxParts(out, audio, fmt, { false }) {})
            val clip = Value.Video(out.path, request.totalFrames, w, h, "duration")
            val result = kotlinx.coroutines.runBlocking { StreamStorage.stage(clip, request, staged) {} }
            check(!out.exists())
            StreamStorage.inspect(clip.copy(path = staged.path, frames = 240))
            report("$w x $h, " + plan.parts + " parts, 240 frames, " + result)
        } finally {
            bitmap.recycle()
            dir.deleteRecursively()
        }
    }

    private fun codecCheck() {
        val dir = java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(), "codec-").toFile()
        val key = "1234567890abcdef"
        val video = File(dir, "video").apply { check(mkdir()) }
        fun track(ext: String) = File(video, "wan_" + key + ext)
        val raw = track(".nmv")
        val out = File(dir, "clip.mp4")
        val staged = File(dir, "preview.mp4")
        val exported = File(dir, "export.mp4")
        val pcm = File(dir, "audio.pcm")
        val audio = track(".audio")
        val fmt = track(".audio.fmt")
        val marker = track(".parts")
        val checkpoint = StreamCheckpoint(raw, marker, audio, fmt)
        try {
            fun header(count: Int) = java.nio.ByteBuffer.allocate(20).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put("NMV1".toByteArray()).putInt(192).putInt(192).putInt(count).putInt(24).array()
            val part = File(dir, "part.nmv")
            val buf = ByteArray(192 * 192 * 3)
            try {
                kotlinx.coroutines.runBlocking {
                    java.io.RandomAccessFile(raw, "rw").use { all ->
                        var held = 0
                        repeat(2) { index ->
                            part.outputStream().buffered().use { output ->
                                output.write(header(22))
                                repeat(22) { frame ->
                                    buf.fill(((index * 21 + frame) * 5).toByte())
                                    output.write(buf)
                                }
                            }
                            java.io.RandomAccessFile(part, "r").use { input ->
                                StreamCheckpoint.validatePart(input, header(22), 22L * buf.size)
                                held = StreamCheckpoint.appendFrames(input, all, buf, held, 22) {}
                            }
                            StreamCheckpoint.syncVideo(all, header(held))
                        }
                        check(held == 43 && all.length() == 20 + 43L * buf.size)
                        all.seek(20)
                        repeat(held) { frame ->
                            all.readFully(buf)
                            check(buf.all { it == (frame * 5).toByte() })
                        }
                        report("Two 22-frame parts assembled into 43 exact frames")
                    }
                }
            } finally { part.delete() }
            audio.writeBytes(ByteArray(57333 * 8))
            StreamCheckpoint.publish(fmt, "32000 2 57333")
            StreamCheckpoint.publish(marker, "2 43")
            fun ready() = checkpoint.resume(2, 22, 192, 192, 24, true) == (2 to 43)
            check(ready())
            val clip = Value.Video(out.path, 43, 192, 192, "fixture")
            var encodedHash: String? = null
            val (poster, last) = WanVideoNode.encodeClip(raw, out, digest = { encodedHash = it })
            check(poster.getPixel(0, 0) == android.graphics.Color.BLACK)
            check(last.getPixel(0, 0) == android.graphics.Color.rgb(210, 210, 210))
            report("Graph endpoints intact at 0 and 210, direct retry uses no poster copies")
            check(encodedHash == raw.inputStream().use { PocketPack.digest(it) })
            report("Inline comparison matched " + raw.length() + " raw bytes")
            val loop = checkNotNull(ClipStore.get(out.absolutePath))
            check(loop.size == 22)
            check(runCatching { StreamStorage.inspect(clip) }.isFailure)
            check(ready())
            check(AudioMux.finishParts(audio, fmt, pcm, preserve = true) == pcm)
            fun hasTemporaryMux() = dir.listFiles()!!.any { it.name.startsWith("streamcore-work-mux-") && it.extension == "audio" }
            val original = out.inputStream().use { PocketPack.digest(it) }
            val stopEncode = java.util.concurrent.atomic.AtomicBoolean(false)
            val interrupted = runCatching {
                WanVideoNode.encodeClip(raw, out, stopEncode::get, progress = {
                    if (it.progress?.step == 9) stopEncode.set(true)
                })
            }
            check(interrupted.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            check(original == out.inputStream().use { PocketPack.digest(it) } && ready())
            check(ClipStore.get(out.absolutePath) === loop)
            check(dir.listFiles()!!.none { it.name.startsWith("streamcore-work-video-") && it.extension == "mp4" })
            report("Cancelled frame 9 retained prior MP4, loop and recovery tracks")
            val aborted = runCatching { AudioMux.muxPcm(out, pcm, { hasTemporaryMux() }) {} }
            check(aborted.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            check(!hasTemporaryMux() && original == out.inputStream().use { PocketPack.digest(it) } && ready())
            var audioHash: String? = null
            check(AudioMux.muxPcm(out, pcm, digest = { audioHash = it }) { if ("muxed" in it) report(it) })
            check(audioHash == pcm.inputStream().use { PocketPack.digest(it) })
            report("Inline comparison matched " + pcm.length() + " audio bytes")
            report("Audio mux cancellation preserved video and checkpoint, retry succeeded")
            check(runCatching { StreamStorage.inspect(clip.copy(frames = 42)) }.isFailure)
            check(runCatching { StreamStorage.inspect(clip.copy(w = 128)) }.isFailure)
            StreamStorage.trim(out, staged, 30) {}
            StreamStorage.inspect(clip.copy(path = staged.path, frames = 30))
            check(staged.delete())
            val request = StreamDraft(width = 192, height = 192, frames = 22, parts = 2,
                scene = "Fixture", seed = "123")
            StreamRecovery.remember(dir, key, request, complete = true)
            val saved = requireNotNull(StreamRecovery.find(dir))
            check(saved.completion != null) { "Completed tracks not recognized" }
            kotlinx.coroutines.runBlocking {
                check(runCatching {
                    StreamStorage.stage(clip, request.copy(parts = 3), staged, checkpoint::release)
                }.isFailure && ready() && out.isFile)
                check(runCatching {
                    StreamStorage.stage(clip, request, File(dir, "missing/out.mp4"), checkpoint::release)
                }.isFailure && ready() && out.isFile)
                java.nio.file.Files.createSymbolicLink(staged.toPath(), File(dir, "absent").toPath())
                check(runCatching {
                    StreamStorage.stage(clip, request, staged, checkpoint::release)
                }.isFailure && ready() && out.isFile && java.nio.file.Files.isSymbolicLink(staged.toPath()))
                check(staged.delete())
                staged.writeText("occupied")
                check(runCatching {
                    StreamStorage.stage(clip, request, staged, checkpoint::release)
                }.isFailure && ready() && out.isFile && staged.readText() == "occupied")
                check(staged.delete())
                val cancelled = runCatching {
                    StreamRetry.stage(dir, saved, staged, { _, _ -> throw kotlinx.coroutines.CancellationException() }) {}
                }
                check(cancelled.exceptionOrNull() is kotlinx.coroutines.CancellationException && ready() && !staged.exists())
                var checked = false
                val updates = mutableListOf<StreamProgress.Display>()
                val result = StreamRetry.stage(dir, saved, staged, { source, sound ->
                    check(source == raw && File(sound) == audio)
                    check(dir.listFiles()!!.none { it.name.startsWith("retry-") && it.extension == "pcm" })
                }) {
                    updates.add(it)
                    dir.listFiles()?.singleOrNull { it.name.startsWith("streamcore-work-retry-") && it.extension == "mp4" &&
                        it.length() > 0L }?.let { retry ->
                        check(retry.absolutePath !in ClipStore)
                        checked = true
                    }
                }
                val frames = updates.mapNotNull { it.progress?.step }
                check(frames.takeLast(7) == listOf(1, 9, 17, 25, 33, 41, 43))
                check(updates.takeLast(2).all { it.progress == null })
                report("Encoding frame updates " + frames.joinToString(","))
                check(checked && ClipStore.get(out.absolutePath) === loop)
                report("Canvas loop retained 22 thumbnails, direct retry created none")
                check(!ready() && staged.isFile && StreamRecovery.find(dir) == null)
                report("Direct MP4 retry without inference passed after cancellation")
                val target = android.net.Uri.fromFile(exported)
                exported.writeText("untouched")
                check(runCatching {
                    StreamStorage.save(targetContext, staged, target, staged.length() + 1)
                }.isFailure && exported.readText() == "untouched")
                StreamStorage.save(targetContext, staged, target, staged.length())
                check(exported.inputStream().use { PocketPack.digest(it) } ==
                    staged.inputStream().use { PocketPack.digest(it) })
                report("Private MP4 copy verified " + exported.length() + " bytes")
                val selection = StreamExports<String>()
                selection.staged(staged, staged.length(), null)
                check(selection.requestPicker(staged, false))
                val heldPreview = File(dir, "held-preview")
                check(staged.renameTo(heldPreview))
                try {
                    java.nio.file.Files.createSymbolicLink(staged.toPath(), exported.toPath())
                    check(!selection.playable(staged))
                    check(staged.delete())
                    check(exported.renameTo(staged))
                    try {
                        check(staged.setLastModified(heldPreview.lastModified()))
                        check(selection.finishPicker(true, staged, null) == null)
                    } finally {
                        check(staged.renameTo(exported))
                    }
                } finally {
                    if (java.nio.file.Files.isSymbolicLink(staged.toPath())) staged.delete()
                    check(heldPreview.renameTo(staged))
                }
                check(selection.playable(staged))
                report("Picker rejected linked and same-size replacement previews")
                report("43-frame codec and staging retry passed · " + result)
            }
            val evicted = StreamDraft(scene = "Cache fixture", seed = "46", width = 384, height = 384,
                frames = 22, parts = 2)
            // Isolated, sparse files only. The real checkpoint directory is never enumerated.
            marker.writeText("1 22")
            fmt.writeText("32000 2 29333")
            java.io.RandomAccessFile(raw, "rw").use { it.setLength(20 + 22L * 384 * 384 * 3) }
            java.io.RandomAccessFile(audio, "rw").use { it.setLength(29333L * 8) }
            StreamRecovery.remember(dir, key, evicted)
            check(StreamRecovery.find(dir, evicted)?.done == 1)
            check(audio.delete())
            val remaining = StreamRecovery.inventory(dir).remnants.getValue(key)
            check(remaining.slots.size == 3 && remaining.bytes == raw.length() + fmt.length() + marker.length())
            val held = File(dir, "held.nmv")
            check(raw.renameTo(held))
            try {
                java.nio.file.Files.createSymbolicLink(raw.toPath(), exported.toPath())
                val length = exported.length()
                check(runCatching { checkpoint.checkLocations() }.isFailure)
                check(runCatching {
                    kotlinx.coroutines.runBlocking { checkpoint.writeVideo(false) { error("unexpected writer") } }
                }.exceptionOrNull()?.message?.startsWith("Video cache unavailable") == true)
                check(exported.length() == length)
                check(StreamRecovery.inventory(dir).remnants.isEmpty())
                check(runCatching { StreamRecovery.clearLeftovers(dir, remaining) }.isFailure)
                check(exported.isFile && marker.isFile && fmt.isFile)
            } finally {
                if (java.nio.file.Files.isSymbolicLink(raw.toPath())) check(raw.delete())
                check(held.renameTo(raw))
            }
            StreamRecovery.clearLeftovers(dir, remaining)
            check(!raw.exists() && !marker.exists() && !fmt.exists() && staged.isFile && exported.isFile)
            report("Rejected a symlink and cleared " + remaining.bytes + " verified temporary bytes")
            val missing = StreamRecovery.inventory(dir).missing.single()
            check(missing.draft == evicted && StreamRecovery.find(dir) == null)
            StreamRecovery.forgetMissing(dir, missing)
            check(StreamRecovery.inventory(dir).missing.isEmpty() && staged.isFile && exported.isFile)
            report("Settings-only recovery preserved both private MP4 fixtures")
            if (options.getString("extended") == "true") {
                val began = SystemClock.elapsedRealtime()
                val frames = 1 + 8 * 21
                raw.outputStream().buffered().use { stream ->
                    stream.write(header(frames))
                    repeat(frames) { frame ->
                        buf.fill((frame % 128).toByte())
                        stream.write(buf)
                    }
                }
                val samples = frames * 32000 / 24
                audio.writeBytes(ByteArray(samples * 8))
                fmt.writeText("32000 2 " + samples)
                WanVideoNode.encodeClip(raw, out)
                val thumbs = checkNotNull(ClipStore.get(out.absolutePath))
                check(thumbs.size == ClipStore.MAX_FILM)
                check(AudioMux.muxParts(out, audio, fmt, { false }) { if ("muxed" in it) report(it) })
                val longClip = clip.copy(frames = frames)
                val digest = out.inputStream().use { PocketPack.digest(it) }
                var inspected = 0
                val stopped = runCatching {
                    StreamStorage.inspect(longClip) {
                        if (++inspected == 100) throw kotlinx.coroutines.CancellationException()
                    }
                }
                check(stopped.exceptionOrNull() is kotlinx.coroutines.CancellationException && inspected == 100)
                check(out.inputStream().use { PocketPack.digest(it) } == digest)
                val timing = StreamStorage.inspect(longClip)
                report("169 frames, " + thumbs.size + " thumbnails, stopped at sample 100, verified retry in " +
                    (SystemClock.elapsedRealtime() - began) + " ms · " + timing)
            }
        } finally {
            listOf(raw, out, staged, exported, pcm, audio, fmt, marker, File(dir, "clip.mp4.audio")).forEach { it.delete() }
            File(dir, "stream-resume.json").delete()
            check(video.delete() && dir.delete()) { "Codec test left temporary files" }
        }
    }

    private fun recovery() {
        val dir = java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(), "recovery-").toFile()
        val saved = StreamCheckpoint(File(dir, "video"), File(dir, "marker"),
            File(dir, "audio"), File(dir, "format"))
        fun read() = saved.resume(3, 22, 2, 2, 24, true)
        try {
            deletedHandleCheck(dir)
            motionCheck(dir)
            saved.raw.writeBytes(ByteArray(20 + 22 * 12))
            saved.audio.writeBytes(ByteArray(29333 * 8))
            StreamCheckpoint.publish(saved.format, "32000 2 29333")
            StreamCheckpoint.publish(saved.marker, "1 22")
            check(read() == (1 to 22))
            val failure = runCatching {
                StreamCheckpoint.replace(saved.marker) {
                    it.write(50)
                    throw java.io.IOException("Test interruption")
                }
            }
            check(failure.exceptionOrNull()?.message == "Test interruption" && read() == (1 to 22))
            saved.raw.appendBytes(ByteArray(21 * 12))
            saved.audio.appendBytes(ByteArray(28000 * 8))
            StreamCheckpoint.publish(saved.format, "32000 2 57333")
            check(read() == (1 to 22))
            StreamCheckpoint.publish(saved.marker, "2 43")
            check(read() == (2 to 43))
            saved.raw.writeBytes(ByteArray(16))
            check(read() == null)
            val link = StreamPreviews.destination(dir)
            val stale = StreamPreviews.destination(dir)
            try {
                val then = System.currentTimeMillis() - 172_800_000L
                stale.writeText("expired")
                check(stale.setLastModified(then) && saved.raw.setLastModified(then))
                java.nio.file.Files.createSymbolicLink(link.toPath(), saved.raw.toPath())
                check(StreamPreviews.prune(dir, null, null) == 1)
                check(!stale.exists() && java.nio.file.Files.isSymbolicLink(link.toPath()) && saved.raw.isFile)
                report("Preview cleanup preserved symlink and checkpoint")
            } finally {
                link.delete()
                stale.delete()
            }
            report("Checkpoint interruption, retry and truncation passed")
        } finally {
            listOf(saved.raw, saved.marker, saved.audio, saved.format).forEach { it.delete() }
            check(dir.delete()) { "Recovery test left temporary files" }
        }
    }

    override fun onStart() {
        try {
            val mode = options.getString("mode") ?: "setup"
            check(mode in listOf("portraitExport", "portrait720", "shortTail", "portrait", "duration", "setup", "verify", "serial", "auto", "draft", "parts", "pair", "reverse", "link", "stop", "recovery"))
            val activity = startActivitySync(Intent(targetContext, StudioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as StudioActivity
            lateinit var setup: PocketSetup
            runOnMainSync { setup = ViewModelProvider(activity)[PocketSetup::class.java] }
            await(180, { setup.status }, { setup.busy })
            check(setup.supported) { setup.status }
            report("Studio ready, arch " + setup.runtimeArch + ", MOSS " + setup.ready)
            if (mode == "portraitExport") {
                portraitExportCheck()
            } else if (mode == "duration") {
                durationCheck(960, 544)
                durationCheck(1152, 640)
                durationCheck(720, 1280, exportOnly = true)
            } else if (mode == "recovery") {
                recovery()
                colourCheck()
                uploadCheck()
                if (options.getString("extended") == "true") {
                    stripCheck(1152, 640)
                    stripCheck(768, 1344)
                }
                codecCheck()
                if (SharedH3.valid()) {
                    check(SharedH3.available(targetContext))
                    report("All five shared FastH3 documents match the verified handles")
                } else report("Shared FastH3 not linked")
            } else if (mode != "setup") {
                check(options.getString("permission") == "confirmed") { "Model permission confirmation required" }
                lateinit var studio: StudioEngine
                runOnMainSync {
                    studio = ViewModelProvider(activity)[StudioEngine::class.java]
                    studio.panel = STREAM_PANEL
                }
                val stream = studio.stream
                runOnMainSync { stream.authorized = true }
                if (mode == "link") {
                    val chosen = java.util.concurrent.CountDownLatch(1)
                    var picked: android.net.Uri? = null
                    runOnMainSync {
                        val picker = activity.activityResultRegistry.register("test-shared-h3",
                            androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) {
                            picked = it
                            chosen.countDown()
                        }
                        picker.launch(android.provider.DocumentsContract.buildDocumentUri(
                            "com.android.externalstorage.documents", "primary:PSG/H3"))
                    }
                    report("Waiting for folder selection")
                    check(chosen.await(10, java.util.concurrent.TimeUnit.MINUTES)) { "No folder selected." }
                    val uri = checkNotNull(picked) { "Folder selection cancelled." }
                    check(android.provider.DocumentsContract.getTreeDocumentId(uri) == "primary:PSG/H3")
                    runOnMainSync { stream.pack(uri) }
                    await(1200, { stream.status }, { stream.active })
                    check(SharedH3.valid()) { stream.status }
                    check(ModelCatalog.MINIMAX_H3.ownDir(targetContext).listFiles().orEmpty().none { it.isFile })
                }
                if (mode == "verify") {
                    runOnMainSync { stream.pack(null) }
                    await(1200, { stream.status }, { stream.active })
                }
                check(StreamStorage.ready(targetContext, ModelCatalog.MINIMAX_H3) &&
                    !stream.failedCheck(ModelCatalog.MINIMAX_H3)) { stream.status }
                val portrait = mode == "portrait"
                BackendProcess.diagnosticEnv = buildMap {
                    if (portrait && options.getString("profile") == "true") put(OpTotals.PROFILE, "1")
                    if (mode == "parts" && options.getString("reuse") == "check") put("PG_CHECK_REPEAT_TEXT", "1")
                    if (mode == "parts" && options.getString("reuse") == "off") put("PG_NO_REPEAT_TEXT", "1")
                }
                fun render(name: String) {
                    val before = stream.preview
                    val video = File(targetContext.cacheDir, "video")
                    val existing = video.listFiles().orEmpty().filter { it.extension == "parts" }.toSet()
                    runOnMainSync {
                        if (name == "portrait720") {
                            val audioMode = options.getString("speechTest") ?: "cleanup"
                            require(audioMode in listOf("original", "studio", "cleanup", "both"))
                            val precise = (options.getString("preciseAudio") ?: "false").toBooleanStrict()
                            report("Speech test $audioMode, high precision $precise, seed 42")
                            stream.draft = StreamDraft(
                                scene = "A woman in a blue jacket walks toward the camera on a city sidewalk in warm evening light. She smiles as she speaks.",
                                camera = "Steady tracking shot, medium framing.",
                                voice = "Clear, relaxed adult female voice.",
                                dialogue = "You know, sometimes I think we spend so much time worrying about tomorrow that we forget to enjoy what is right in front of us.",
                                sound = "Gentle footsteps, light breeze.", seed = "42",
                                preciseAudio = precise,
                                studioMic = audioMode == "studio" || audioMode == "both",
                                clearSpeech = audioMode == "cleanup" || audioMode == "both").portrait720()
                            report("Source 288 x 512, export 720 x 1280, battery " + BatteryHeat.celsius(targetContext))
                        } else if (name != "replay") stream.draft = StreamDraft(
                            scene = "A red paper boat drifts across a shallow pool. The camera stays still.",
                            sound = "Gentle splashes and soft wind.", width = if (portrait) 640 else 384,
                            height = if (portrait) 1152 else 384,
                            frames = if (portrait || name == "shortTail") 39 else 22,
                            tail = if (name == "shortTail") 22 else null, seed = "42", serial = name == "serial" ||
                                (portrait && options.getString("serial") == "true"),
                            compare = name == "auto" || name == "serial",
                            parts = if (name == "parts" || name == "stop" || name == "shortTail") 2 else 1)
                        stream.render(project = name == "draft", replay = name == "replay")
                    }
                    if (name == "stop") {
                        var checkpoint: File? = null
                        await(1800, { stream.status }) {
                            checkpoint = video.listFiles().orEmpty().firstOrNull {
                                it.extension == "parts" && it !in existing && it.readText() == "1 22"
                            }
                            stream.active && checkpoint == null
                        }
                        val saved = checkNotNull(checkpoint) { stream.status }
                        runOnMainSync { stream.cancel() }
                        await(120, { stream.status }, { stream.active })
                        check(stream.preview == before && saved.readText() == "1 22")
                        report("Stopped with 22 frames saved")
                        return
                    }
                    await(1800, { name + " · " + stream.status + "\n" + stream.metrics }, { stream.active })
                    check(stream.preview != null && stream.preview != before) { stream.status + " " + stream.warning }
                    report(stream.details + "\n" + stream.comparison)
                    if (mode == "parts" && options.getString("reuse") == "check")
                        check("Prompt check equal" in stream.metrics) { "Prompt cache was missed or differed" }
                    if (name == "portrait720") check("720 × 1280 · 240 frames" in stream.details)
                    if (name == "shortTail") check("60 frames" in stream.details)
                    if (portrait) BackendProcess.opTotals.lines().forEach { report(it) }
                    if (name == "draft") {
                        check(stream.canDecode) { "Missing AV latent" }
                        runOnMainSync {
                            val original = stream.draft
                            stream.draft = original.copy(scene = "Changed prompt")
                            check(!stream.canDecode) { "Stale draft enabled" }
                            stream.draft = original
                        }
                    }
                    else {
                        val out = File(targetContext.cacheDir, "check-$name.mp4")
                        stream.preview!!.copyTo(out, overwrite = true)
                        report("Test clip " + out.name + " " + out.length())
                    }
                }
                when (mode) {
                    "verify", "link" -> Unit
                    "draft" -> {
                        render("draft")
                        val power = checkNotNull(targetContext.getSystemService(android.os.PowerManager::class.java))
                        await(600, { "Waiting for cooler replay · thermal " + power.currentThermalStatus }) {
                            power.currentThermalStatus >= 2 || (BatteryHeat.celsius(targetContext) ?: 99.0) > 38.0
                        }
                        render("replay")
                        check(stream.metrics.contains("skipped prompt encoding")) { "Conditioner bypass was not observed." }
                    }
                    "reverse" -> { render("auto"); Thread.sleep(60000); render("serial") }
                    "pair" -> { render("serial"); Thread.sleep(60000); render("auto") }
                    else -> render(mode)
                }
            }
            finish(0, Bundle().apply { putString("stream", "StreamCore check passed\n") })
        } catch (error: Throwable) {
            report(error.stackTraceToString().take(1400))
            BackendProcess.newestLaunch().takeLast(12).forEach { report(it.take(220)) }
            finish(1, Bundle().apply { putString("stream", "StreamCore check failed\n") })
        }
    }
}

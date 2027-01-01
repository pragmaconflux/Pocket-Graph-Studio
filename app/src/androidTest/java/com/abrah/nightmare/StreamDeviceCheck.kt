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
                    val (first,last) = WanVideoNode.encodeClip(raw,out,canvasLoop=false,scaleTo=StreamDraft().portrait720().scale,crisp=crisp)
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

    /** Exercise the public quick-edit path after a successful full generation. */
    private fun checkQuickEdit(stream: StreamCore, next: StreamScale) {
        val original = checkNotNull(stream.preview)
        val hashes = checkNotNull(stream.comparisonHashes)
        check(stream.canReuseScene && !stream.sceneNeedsUpdate && !stream.projected)
        val power = checkNotNull(targetContext.getSystemService(android.os.PowerManager::class.java))
        val useFrames = options.getString("keepFrames") == "true"
        if (useFrames) check(stream.hasFrames && stream.canUseFrames) { "Decoded tracks were not retained" }
        // A warm phone can need more than ten minutes after a full render.
        // Record this test-only pause separately from the timed quick edit.
        val coolingStarted = SystemClock.elapsedRealtime()
        await(1800, { "Waiting for cooler edit" }) {
            power.currentThermalStatus >= 2 || (BatteryHeat.celsius(targetContext) ?: 99.0) > 36.0
        }
        report("Cooling before resize " + (SystemClock.elapsedRealtime() - coolingStarted) + " ms")
        val battery = checkNotNull(targetContext.getSystemService(android.os.BatteryManager::class.java))
        check(battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) >= 25)
        val menu = checkNotNull(stream.sceneResizeBase).resizeChoices()
        val choice = menu.single { it.target == next.target }
        check(choice == next)
        report("Quick resize verified " + menu.size + " output sizes for " + choice.source)
        runOnMainSync {
            val current = stream.draft
            stream.draft = current.copy(scene = "Another scene")
            check(!stream.canReuseScene && stream.sceneResizeBase == null)
            stream.draft = current.scaled(choice.keepingProcessing(current.scale))
            check(stream.sceneNeedsUpdate && stream.canReuseScene)
            if (useFrames) check(stream.canUseFrames) { "Selected size cannot reuse the retained frames" }
            stream.render(reuseScene = true)
        }
        await(1200, { "Quick edit · " + stream.status }, { stream.active })
        val edited = checkNotNull(stream.preview)
        check(edited != original && edited.isFile && !stream.projected && !stream.sceneNeedsUpdate)
        check("0 diffusion steps" in stream.metrics)
        if (useFrames) {
            check("Saved frames used, skipped prompt encoding and decoding" in stream.metrics)
            check("Video decode" !in stream.metrics && "Audio decode" !in stream.metrics)
        } else check("Latent replay · skipped prompt encoding" in stream.metrics)
        check("Video 10000 ms · sound 10000 ms" in stream.details)
        check(next.width.toString() + " × " + next.height + " · 240 frames" in stream.details)
        check(hashes == stream.comparisonHashes) { "Quick edit changed raw audio or video" }
        report("Quick edit output " + next.target + " from " + next.source + ", identical raw tracks")
        report(stream.metrics)
        report(stream.details)
        val copy = File(targetContext.cacheDir, "check-edit-" + next.width + "x" + next.height + ".mp4")
        edited.copyTo(copy, overwrite = true)
        report("Edited clip " + copy.name + " " + copy.length())
        runOnMainSync { stream.discardScene() }
        await(60, { "Quick edit cleanup · " + stream.status }, { stream.active })
        check(!stream.hasScene && !stream.keepFrames && edited.isFile)
        check(!File(targetContext.cacheDir,"streamcore-last-scene").exists())
    }

    /** Use Studio's normal preview-only cold, warm, changed-prompt sequence. */
    private fun checkMoss(activity: StudioActivity, profile: MossSamplingProfile?) {
        val power = checkNotNull(targetContext.getSystemService(android.os.PowerManager::class.java))
        check(power.currentThermalStatus < 2 && (BatteryHeat.celsius(targetContext) ?: 99.0) < 38.0) {
            "Let the phone cool before benchmarking MOSS."
        }
        val edge = (options.getString("edge") ?: "1024").toInt()
        require(edge == 512 || edge == 1024)
        val resize = options.getString("resize")
        if (resize != null) {
            require(resize in listOf("control", "reuse") && edge == 1024 && profile == null &&
                options.getString("projection") != "true")
            report("MOSS size change test $resize")
        }
        val alternate = options.getString("alternate")
        if (alternate != null) {
            require(alternate in listOf("control", "reuse") && resize == null && edge == 512 &&
                profile == null && options.getString("projection") != "true")
            report("MOSS alternate test $alternate")
        }
        val guidance = options.getString("guidance")
        if (guidance != null) {
            require(guidance in listOf("control", "reuse") && resize == null && alternate == null &&
                edge == 512 && profile == null && options.getString("projection") != "true")
            report("MOSS guidance test $guidance")
        }
        val label = when {
            guidance != null -> "guidance-$guidance"
            alternate != null -> "alternate-$alternate"
            resize != null -> "resize-$resize"
            else -> edge.toString()
        }
        val expected = if (edge == 1024 || alternate != null || guidance != null) 3 else 2
        fun expectedEdge(i: Int) = if (resize != null && i != 1) 512 else edge
        val images = mutableListOf<android.graphics.Bitmap>()
        lateinit var studio: StudioEngine
        lateinit var start: kotlinx.coroutines.Job
        var previous: android.graphics.Bitmap? = null
        runOnMainSync {
            studio = ViewModelProvider(activity)[StudioEngine::class.java]
            check(!studio.busy && !studio.releasing && !studio.importing)
            previous = studio.preview
            studio.samplingProfile = profile
            studio.benchmarkFixedSizeText = resize == "control"
            studio.benchmarkAdjacentTextOnly = alternate == "control"
            studio.benchmarkFixedGuidanceText = guidance == "control"
            start = studio.benchmarkEngine(edge, resize != null, alternate != null, guidance != null)
        }
        // Keep only the new benchmark frames. Hashing and PNG writes take
        // place after the final run, outside every timed generation.
        fun observePreview() {
            val frame = studio.preview ?: return
            if (frame !== previous && frame !== images.lastOrNull()) images.add(frame)
        }
        await(1800, { "MOSS · " + studio.status }, {
            observePreview()
            start.isActive || studio.busy
        })
        observePreview()
        report(studio.trialReport)
        profile?.lines()?.forEach { report(it) }
        if (options.getString("projection") == "true" &&
            studio.trialReport.lines().count { it.startsWith("Run ") && "reused text projection in " in it } != expected)
            report("MOSS projection unavailable or partial, exclude from paired timing")
        report("MOSS end temperature " + BatteryHeat.celsius(targetContext) +
            " C, thermal " + power.currentThermalStatus)
        val image = checkNotNull(studio.preview)
        check(image !== previous && studio.status.startsWith("Preview") &&
            "Run $expected" in studio.trialReport &&
            image.width == expectedEdge(expected - 1) && image.height == expectedEdge(expected - 1)) {
            "Image run failed · " + studio.status + " " + studio.notice.orEmpty()
        }
        check(images.size == expected) { "Captured " + images.size + " out of $expected MOSS results" }
        val hashes = images.mapIndexed { i, frame ->
            check(!frame.isRecycled && frame.width == expectedEdge(i) && frame.height == expectedEdge(i))
            val hash = ImageStore.hashPixels(frame)
            if (i < images.lastIndex) {
                val sample = File(targetContext.cacheDir, "check-moss-$label-run" + (i + 1) + ".png")
                sample.outputStream().buffered().use {
                    check(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                report("MOSS image " + sample.name + " · " + hash)
            }
            hash
        }
        val file = File(targetContext.cacheDir, "check-moss-$label.png")
        val fileMs = kotlin.system.measureTimeMillis {
            file.writeBytes(ImageStore.encodePng(image))
        }
        lateinit var fromFile: android.graphics.Bitmap
        val readMs = kotlin.system.measureTimeMillis {
            fromFile = checkNotNull(android.graphics.BitmapFactory.decodeFile(file.path))
        }
        try {
            check(fromFile.sameAs(image)) { "PNG differs from the preview" }
            val copies = LongArray(5) {
                lateinit var copy: android.graphics.Bitmap
                val elapsed = kotlin.system.measureNanoTime {
                    copy = checkNotNull(com.abrah.nightmare.api.copyStudioFrame(image))
                }
                try { check(fromFile.sameAs(copy)) { "Direct copy differs from PNG" } }
                finally { copy.recycle() }
                elapsed
            }
            report("MOSS PNG write $fileMs ms · read $readMs ms · median copy " +
                (copies.sorted()[2] / 1000000.0) + " ms · identical pixels")
            report("MOSS image " + file.name + " · " + hashes.last())
            check(hashes.distinct().size == expected) { "MOSS returned the same pixels for different inputs" }
        } finally { fromFile.recycle() }
    }

    // Exercise Android's real codec without touching an interrupted workflow or a gallery image.
    /** Compare two different finishing edits to the same fresh render. No gallery writes. */
    private fun checkSubtractFinishing(activity: StudioActivity) {
        check(options.getString("permission") == "confirmed")
        check(StudioBaseImageCache.supportsFace(DeviceProbe.caps().arch, android.os.Build.MODEL))
        check(!StudioHistory.enabled(targetContext)) { "Use this fixture with prompt history off." }
        val power = checkNotNull(targetContext.getSystemService(android.os.PowerManager::class.java))
        check(power.currentThermalStatus < 2 && (BatteryHeat.celsius(targetContext) ?: 99.0) < 38.0)
        lateinit var studio: StudioEngine
        runOnMainSync {
            studio = ViewModelProvider(activity)[StudioEngine::class.java]
            check(!studio.busy && !studio.releasing && !studio.importing)
            studio.trimCache()
        }
        val original = studio.graph
        val withDetail = options.getString("sharedDetail") == "true"
        var start = StudioGraph.starter(PocketComfy.Plan(
            "A brass lantern on a wooden table, a blue cloth, soft window light", 896, 1152, 170593567))
        if (withDetail) {
            val sheet = PromptSheet().set("s1.age", "35 years old").set("s1.gender", "man")
                .set("s1.face", "brown eyes, a short beard and a gentle smile")
                .set("s1.upper", "plain blue short-sleeved T-shirt").set("s1.lower", "tan knee-length shorts")
                .set("s1.hands", "both hands open with relaxed, separated fingers, palms facing the camera")
                .set("s1.feet", "barefoot, both feet flat on the floor with toes visible")
                .set("scene", "Full-body studio photograph of Subject 1 standing alone, facing the camera, arms slightly away from his sides, feet shoulder-width apart. Frame his entire body from the top of his head to the tips of both feet, with a small margin above his head and floor visible below his toes. Neutral seamless gray backdrop, soft even lighting, sharp focus.")
            val pos = start.index.getValue(start.samplerNode().ins.getValue("positive"))
            val clip = start.index.getValue(pos.ins.getValue("clip"))
            start = start.replace(pos.copy(kind = StudioType.ADVANCED,
                params = StudioType.ADVANCED.defaults + ("builder" to sheet.json())))
                .replace(clip.copy(params = mapOf("encoder" to StudioFiles.ENCODER_NAME)))
        }
        val sampler = start.samplerNode()
        val negative = start.index.getValue(sampler.ins.getValue("negative"))
        val exclusions = if (withDetail) "cropped head, cropped feet, hidden hands, extra fingers, fused fingers, extra limbs, shoes, socks, blur"
            else "blur, low contrast, distorted shapes"
        val base = start.replace(negative.copy(params = mapOf("text" to exclusions)))
            .replace(sampler.copy(params = sampler.params + ("cfg" to "1"))).addSubtraction()
        val sink = checkNotNull(base.saveNode())
        fun render(label: String, scale: Int, sharpen: String, reuse: Boolean): android.graphics.Bitmap {
            val loader = StudioNode(17, StudioType.SUPER, 0f, 0f, mapOf("upscaler" to "Neural"))
            val up = StudioNode(18, StudioType.UPSCALE, 0f, 0f,
                StudioType.UPSCALE.defaults + ("scale" to scale.toString()),
                mapOf("image" to sink.ins.getValue("images"), "upscale_model" to loader.id))
            val stages = mutableListOf(loader, up)
            if (withDetail) stages.add(StudioNode(20, StudioType.DETAIL, 0f, 0f,
                params = StudioType.DETAIL.defaults + mapOf("detect" to DETAIL_ALL, "tile" to "512", "target" to "All"),
                ins = mapOf("image" to up.id, "settings" to sampler.id)))
            val sharp = StudioNode(19, StudioType.SHARP, 0f, 0f,
                StudioType.SHARP.defaults + ("sharpen" to sharpen), mapOf("image" to stages.last().id))
            val graph = StudioGraph(base.nodes.filterNot { it.id == sink.id } + stages + listOf(sharp,
                StudioNode(sink.id, StudioType.PREVIEW, 0f, 0f, ins = mapOf("images" to sharp.id))))
            check(graph.compile().let { it.cfg == 1.0 && it.steps == 4 && it.subtraction == 0.15 })
            check(graph.pipeline().stages.first().node.value("filter") == "Neural")
            if (withDetail) {
                val detail = graph.pipeline().stages.single { it.node.kind == StudioType.DETAIL }
                check(detail.settings == graph.compile().copy(subtraction = 0.0))
                check(detail.detailSheet != null && graph.compile().parts["encoder"] == StudioFiles.ENCODER_NAME)
            }
            val previous = studio.preview
            val began = SystemClock.elapsedRealtime()
            runOnMainSync {
                check(studio.graph == original && !studio.busy)
                studio.submit(listOf(graph))
                check(studio.busy) { studio.notice ?: "Preview not submitted" }
            }
            await(480, { studio.status }, { studio.busy })
            val elapsed = SystemClock.elapsedRealtime() - began
            val result = checkNotNull(studio.preview)
            check(previous !== result && studio.graph == original && studio.status.startsWith("Preview"))
            check(result.width == 896 * scale && result.height == 1152 * scale)
            report("Subtract $label ${elapsed}ms " + studio.measurements.joinToString(" / "))
            check(studio.measurements.first().contains("cached") == reuse)
            return result
        }
        try {
            val fresh = render("fresh", 3, "0.35", false)
            if (withDetail) {
                val changed = render("sharpen20", 3, "0.20", true)
                check(!fresh.sameAs(changed))
                check(fresh.sameAs(render("sharpen35", 3, "0.35", true))) { "Full-body edit changed pixels" }
                report("Full-body detail preview matched the fresh 2688x3456 image pixel for pixel")
                return
            }
            render("scale2", 2, "0.35", true)
            check(fresh.sameAs(render("scale3", 3, "0.35", true))) { "Scale edit changed pixels" }
            val changed = render("sharpen20", 3, "0.20", true)
            check(!fresh.sameAs(changed)) { "The sharpening edit had no effect" }
            check(fresh.sameAs(render("sharpen35", 3, "0.35", true))) { "Sharpen edit changed pixels" }
            report("Both edited previews match the fresh 2688x3456 image pixel for pixel")
        } finally {
            runOnMainSync { if (studio.busy) studio.stop() else studio.trimCache() }
        }
    }

    private fun checkFaceCheckpoint() {
        check(StudioBaseImageCache.supportsFace(DeviceProbe.caps().arch, android.os.Build.MODEL))
        val dir = java.nio.file.Files.createTempDirectory(targetContext.noBackupFilesDir.toPath(), "face-test-").toFile()
        val isolated = object : android.content.ContextWrapper(targetContext) {
            override fun getNoBackupFilesDir() = dir
        }
        val recovery = StudioRecovery(isolated)
        val graph = StudioGraph(listOf(StudioNode(1, StudioType.NOTE, 0f, 0f)))
        val area = DetailArea("Face", 250f, 300f, 190f, 237f, 0.88f)
        val cursor = CropCursor(listOf(DetailPick(area, true, 1)), listOf(area), 0)
        val pixels = IntArray(640 * 640) { 0xff000000.toInt() or ((it * 7663) and 0xffffff) }
        val image = android.graphics.Bitmap.createBitmap(pixels, 640, 640, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            for (fast in listOf(false, true)) {
                recovery.save(graph, 1, cursor, image, fast)
                java.io.DataInputStream(File(dir, "studio-recovery.bin").inputStream().buffered()).use { input ->
                    RecoveryHeader.read(input)
                    if (fast) {
                        check(input.readInt() == 0x52494646) { "Expected RIFF" }
                        var remaining = Integer.reverseBytes(input.readInt()) - 4
                        check(input.readInt() == 0x57454250) { "Expected WebP" }
                        // Extended WebP can include a VP8X header and ICC profile before VP8L.
                        var lossless = false
                        while (remaining >= 8) {
                            val tag = input.readInt()
                            val size = Integer.reverseBytes(input.readInt())
                            check(size in 0..(remaining - 8))
                            if (tag == 0x5650384c) {
                                lossless = size > 0 && input.readUnsignedByte() == 0x2f
                                break
                            }
                            check(tag != 0x56503820) { "Lossy VP8 payload" }
                            val padded = size + (size and 1)
                            check(input.skipBytes(padded) == padded)
                            remaining -= 8 + padded
                        }
                        check(lossless) { "No lossless WebP payload" }
                    } else check(input.readInt() == 0x89504e47.toInt()) { "Expected PNG" }
                }
                val restored = recovery.read(true)
                val decoded = checkNotNull(restored.bitmap)
                try {
                    check(restored.graph == graph && restored.stage == 1 && restored.crops == cursor)
                    val actual = IntArray(pixels.size)
                    decoded.getPixels(actual, 0, 640, 0, 0, 640, 640)
                    check(actual.contentEquals(pixels))
                    report((if (fast) "Lossless WebP" else "PNG") + " restored exact face pixels and crop cursor")
                } finally { decoded.recycle() }
            }
        } finally {
            image.recycle()
            recovery.clear()
            check(dir.delete())
        }
    }

    override fun onStart() {
        try {
            val mode = options.getString("mode") ?: "setup"
            if (mode == "faceCheckpoint") {
                check(targetContext.packageName == "app.pocketgraph.studio.v75test")
                checkFaceCheckpoint()
                finish(0, Bundle().apply { putString("stream", "Face checkpoint check passed\n") })
                return
            }
            check(mode in listOf("moss", "resizeCheck", "sizeSupport", "sizeSweep", "scaleExport", "continuity", "portraitExport", "portrait720", "shortTail", "portrait", "duration", "setup", "verify", "serial", "auto", "draft", "parts", "pair", "reverse", "link", "stop", "recovery"))
            val activity = startActivitySync(Intent(targetContext, StudioActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as StudioActivity
            lateinit var setup: PocketSetup
            runOnMainSync { setup = ViewModelProvider(activity)[PocketSetup::class.java] }
            await(180, { setup.status }, { setup.busy })
            check(setup.supported) { setup.status }
            report("Studio ready, arch " + setup.runtimeArch + ", MOSS " + setup.ready)
            if (mode == "moss") {
                check(setup.ready) { "MOSS weights unavailable" }
                check(options.getString("permission") == "confirmed")
                if (options.getString("subtractFinishing") == "true") {
                    checkSubtractFinishing(activity)
                    finish(0, Bundle().apply { putString("stream", "Negative Subtract check passed\n") })
                    return
                }
                options.getString("expectedArch")?.let { value ->
                    val expected = requireNotNull(value.toIntOrNull()?.takeIf { it > 0 }) {
                        "expectedArch must be a positive Hexagon architecture number"
                    }
                    check(setup.runtimeArch == expected) {
                        "MOSS test requires Hexagon v$expected, found v${setup.runtimeArch}"
                    }
                }
                val projection = (options.getString("projection") ?: "false").toBooleanStrict()
                val prior = BackendProcess.diagnosticEnv
                try {
                    val trace = (options.getString("profile") ?: "false").toBooleanStrict()
                    if (projection) report("MOSS projection reuse requested")
                    if (trace) report("MOSS operation profile requested")
                    BackendProcess.diagnosticEnv = buildMap {
                        putAll(prior)
                        if (projection) put("PG_MOSS_PROJECTION", "1")
                        if (trace) put(OpTotals.PROFILE, "1")
                    }
                    checkMoss(activity, if (trace) MossSamplingProfile() else null)
                } finally {
                    BackendProcess.diagnosticEnv = prior
                    runOnMainSync {
                        ViewModelProvider(activity)[StudioEngine::class.java].apply {
                            samplingProfile = null
                            benchmarkFixedSizeText = false
                            benchmarkAdjacentTextOnly = false
                        }
                    }
                }
            } else if (mode == "resizeCheck") {
                StreamScaleCheck(targetContext, ::report).resizeCheck()
            } else if (mode == "sizeSweep") {
                val start = requireNotNull(options.getString("start")).toInt()
                val count = requireNotNull(options.getString("count")).toInt()
                StreamScaleCheck(targetContext, ::report).sweep(start, count)
            } else if (mode == "sizeSupport") {
                StreamScaleCheck(targetContext, ::report).checkSupport()
            } else if (mode == "scaleExport") {
                val quality = StreamScale.Quality.valueOf((options.getString("quality") ?: "balanced").uppercase())
                StreamScaleCheck(targetContext, ::report).run(quality, options.getString("size"))
            } else if (mode == "portraitExport") {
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
                val continuity = mode == "continuity"
                val firstOnly = continuity && options.getString("firstOnly") == "true"
                val scalePlan = options.getString("quality")?.let { quality ->
                    check(continuity && !firstOnly) { "Use full continuity mode for scaled tests" }
                    StreamScale.plan((options.getString("outputWidth") ?: "544").toInt(),
                        (options.getString("outputHeight") ?: "960").toInt(),
                        StreamScale.Quality.valueOf(quality.uppercase()))
                }
                // Keep the exact sampled audio and video for decoder comparisons only.
                // Never touch the user's draft, import paths, or silently resample on a miss.
                val capture = (options.getString("captureLatents") ?: "false").toBooleanStrict()
                val replayHash = options.getString("replayHash")
                val release = (options.getString("releaseLatents") ?: "false").toBooleanStrict()
                check(!release || replayHash != null)
                check(!capture || replayHash == null)
                val fixture = if (capture || replayHash != null) {
                    val grid = requireNotNull(scalePlan) { "Decoder checks require a single scaled shot" }
                    val file = File(targetContext.cacheDir, "check-h3-42-" + grid.sourceWidth + "x" + grid.sourceHeight + ".av")
                    if (capture) {
                        check(!file.exists() && !File(file.path + ".part").exists()) {
                            "A decoder fixture already exists. Finish the comparison first."
                        }
                    } else {
                        check(StreamLatents.matches(file, replayHash)) { "Decoder fixture missing or changed" }
                        report("Decoder replay, no new sampling · SHA256 $replayHash")
                    }
                    file
                } else null
                val fitTiles = (options.getString("fitTiles") ?: "false").toBooleanStrict()
                if (fitTiles) {
                    check(requireNotNull(scalePlan).canFitTiles) {
                        "No fitted H3 decoder tiles for this source"
                    }
                    report("Fitted decoder tiles requested")
                }
                val editTarget = options.getString("editSize")?.let { size ->
                    val current = requireNotNull(scalePlan)
                    check(continuity && fixture == null && !stream.hasScene)
                    val (w, h) = size.split('x').also { require(it.size == 2) }.map { it.toInt() }
                    StreamScale.plan(w, h, current.quality).also {
                        require(it.source == current.source && it.target != current.target)
                    }
                }
                val keepFrames = (options.getString("keepFrames") ?: "false").toBooleanStrict()
                require(!keepFrames || editTarget != null)
                if (keepFrames) report("Retained frame resize requested")
                val inspect = (options.getString("audioProbe") ?: "false").toBooleanStrict()
                val pcm = java.util.concurrent.atomic.AtomicReference<Pair<AudioBandProbe, Long>?>()
                val pcmError = java.util.concurrent.atomic.AtomicBoolean()
                if (inspect) {
                    require(continuity && scalePlan != null && editTarget == null)
                    report("Decoder PCM check requested")
                }
                val refine = (options.getString("refineText") ?: "false").toBooleanStrict()
                if (refine) {
                    check(continuity && scalePlan != null && fixture == null && editTarget == null)
                    report("H3 text refiner reuse requested")
                }
                val directValues = (options.getString("directValues") ?: "false").toBooleanStrict()
                if (directValues) {
                    check(continuity && scalePlan != null && fixture == null && editTarget == null)
                    report("H3 direct value cast requested")
                }
                val rowMerge = (options.getString("rowMerge") ?: "false").toBooleanStrict()
                if (rowMerge) {
                    check(continuity && scalePlan != null && editTarget == null)
                    report("H3 row merge requested")
                }
                val halfRope = (options.getString("halfRope") ?: "false").toBooleanStrict()
                if (halfRope) {
                    check(continuity && scalePlan != null && fixture == null && editTarget == null)
                    report("H3 split-half rotations requested")
                }
                val fusedModulation = (options.getString("fusedModulation") ?: "false").toBooleanStrict()
                if (fusedModulation) {
                    check(continuity && scalePlan != null && fixture == null)
                    report("Fused H3 modulation requested")
                }
                val finalConv = (options.getString("finalConv") ?: "false").toBooleanStrict()
                if (finalConv) {
                    require(continuity && scalePlan != null && editTarget == null &&
                        options.getString("preciseAudio") == "true" && options.getString("splitAudio") != "true")
                    report("Full precision sound output requested")
                }
                val splitAudio = (options.getString("splitAudio") ?: "false").toBooleanStrict()
                check(!splitAudio || (continuity && options.getString("preciseAudio") == "true"))
                BackendProcess.diagnosticEnv = buildMap {
                    if (fixture != null) put(if (capture) "PG_AV_WRITE" else "PG_AV_READ", fixture.absolutePath)
                    if (finalConv) put("PG_H3_CONV_F32", "1")
                    if (splitAudio) put("PG_H3_SPLIT_ACT", "1")
                    if (refine) put("PG_H3_REFINE", "1")
                    if (directValues) put("PG_H3_DIRECT_V", "1")
                    if (rowMerge) put("PG_H3_ROW_MERGE", "1")
                    if (halfRope) put("PG_H3_HALF_ROPE", "1")
                    if (fusedModulation) put("PG_H3_FUSED_MOD", "1")
                    if ((portrait || continuity) && options.getString("profile") == "true") put(OpTotals.PROFILE, "1")
                    if (mode == "parts" && options.getString("reuse") == "check") put("PG_CHECK_REPEAT_TEXT", "1")
                    if (mode == "parts" && options.getString("reuse") == "off") put("PG_NO_REPEAT_TEXT", "1")
                }
                fun render(name: String) {
                    val before = stream.preview
                    val video = File(targetContext.cacheDir, "video")
                    val existing = video.listFiles().orEmpty().filter { it.extension == "parts" }.toSet()
                    runOnMainSync {
                        if (name == "continuity") {
                            val reduced = (options.getString("reducedCopies") ?: "false").toBooleanStrict()
                            val precise = (options.getString("preciseAudio") ?: "false").toBooleanStrict()
                            val test = StreamDraft(width = 544, height = 960, seed = "42",
                                scene = "A woman in a red jacket walks briskly toward the camera on a city sidewalk. She smiles as she speaks and starts jogging.",
                                camera = "Steady backward tracking shot.", voice = "Warm adult female voice.",
                                dialogue = "Okay, I know I'm late, but you're never going to believe what just happened to me. Seriously, I couldn't make this stuff up!",
                                sound = "Quiet footsteps and distant traffic.", ending = "a smile",
                                steadyHands = true, preciseAudio = precise, packedGate = reduced, compare = true)
                            if (scalePlan != null) {
                                stream.keepScene = editTarget != null
                                stream.keepFrames = keepFrames
                                stream.draft = test.scaled(scalePlan.withFittedTiles(fitTiles))
                                check(243 in stream.draft.lengths())
                                report("Single pass " + scalePlan.quality + " source " + scalePlan.source +
                                    " output " + scalePlan.target + ", reduced copies $reduced, precise audio $precise")
                            } else {
                                check(56 in test.lengths())
                                val full = test.copy(frames = 56, parts = 5, tail = 22, trimTo = 240)
                                stream.draft = if (firstOnly) test.copy(frames = 56, scene = full.prompt()) else full
                                check(stream.draft.prompt() == full.prompt())
                                report("544 x 960 continuity test, first only $firstOnly, reduced copies $reduced, precise audio $precise")
                            }
                        } else if (name == "portrait720") {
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
                    val reportName = if (replayHash == null) name else "replay"
                    await(if (name == "continuity") 10800 else 1800, { reportName + " · " + stream.status + "\n" + stream.metrics }, { stream.active })
                    check(stream.preview != null && stream.preview != before) { stream.status + " " + stream.warning }
                    report(stream.details + "\n" + stream.comparison)
                    if (mode == "parts" && options.getString("reuse") == "check")
                        check("Prompt check equal" in stream.metrics) { "Prompt cache was missed or differed" }
                    if (name == "continuity") {
                        if (fixture != null) {
                            val digest = requireNotNull(StreamLatents.fingerprint(fixture)) { "No usable decoder fixture" }
                            if (capture) {
                                check("Latent replay" !in stream.metrics && "No native step counters" !in stream.metrics)
                                report("Captured sample SHA256 $digest, " + fixture.length() + " bytes")
                            } else {
                                check(replayHash == digest && "skipped prompt encoding" in stream.metrics &&
                                    "0 diffusion steps" in stream.metrics) { "Expected a decoder-only pass" }
                            }
                        }
                        val expected = if (firstOnly) 56 else 240
                        val w = scalePlan?.width ?: 544
                        val h = scalePlan?.height ?: 960
                        check("$w × $h · $expected frames" in stream.details)
                        val hashes = checkNotNull(stream.comparisonHashes) { "Missing raw track comparison" }
                        report("Raw video SHA256 " + hashes.first + "\nRaw audio SHA256 " + hashes.second)
                        if (inspect) {
                            check(!pcmError.get()) { "Invalid or duplicate PCM probe" }
                            val (probe, elapsed) = checkNotNull(pcm.get()) { "Missing decoder PCM measurements" }
                            check(hashes.second == probe.sha256) { "Different audio input" }
                            report(probe.summary() + " checked in " + elapsed + " ms")
                        }
                        if (stream.draft.preciseAudio) {
                            check("High precision audio filters selected" in stream.metrics)
                            check(("Tiled audio activation selected" in stream.metrics) == !splitAudio)
                        }
                        if (stream.draft.packedGate) check("Reduced copies selected" in stream.metrics)
                        if (refine && "H3 text refiner staged 1 reused 3 bypassed 0" !in stream.metrics)
                            report("Refiner reuse unavailable or partial, exclude from paired timing")
                        if (finalConv && "Full precision sound output selected" !in stream.metrics)
                            report("Full precision sound output unavailable or partial, exclude from paired timing")
                        if (directValues && "H3 direct value cast selected" !in stream.metrics)
                            report("Direct value cast unavailable, exclude from paired timing")
                        if (rowMerge && "H3 row merge selected" !in stream.metrics)
                            report("Row merge unavailable, exclude from paired timing")
                        if (halfRope && "H3 split-half rotations selected" !in stream.metrics)
                            report("Split-half rotations unavailable, exclude from paired timing")
                        if (fusedModulation && ("Fused H3 modulation selected" !in stream.metrics ||
                            "Fused H3 residual selected" !in stream.metrics))
                            report("Fused operations unavailable or partial, exclude from paired timing")
                        if (fitTiles && "Fitted decoder tiles " !in stream.metrics)
                            report("Fitted decoder tiles unavailable, exclude this sample from the tile comparison")
                    }
                    if (name == "portrait720") check("720 × 1280 · 240 frames" in stream.details)
                    if (name == "shortTail") check("60 frames" in stream.details)
                    if (portrait || continuity) BackendProcess.opTotals.lines().forEach { report(it) }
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
                        val suffix = if (name == "continuity") buildString {
                            if (firstOnly) append("-first")
                            if (scalePlan != null) append("-" + scalePlan.width + "x" + scalePlan.height +
                                "-" + scalePlan.quality.name.lowercase())
                            if (stream.draft.packedGate) append("-packed")
                            if (stream.draft.preciseAudio) append("-precise")
                            if (splitAudio) append("-split")
                            if (finalConv) append("-conv")
                            if (fusedModulation) append("-mod")
                            if (halfRope) append("-half")
                            if (refine) append("-refine")
                            if (directValues) append("-direct")
                            if (rowMerge) append("-rows")
                            if (fitTiles) append("-fit")
                            if (editTarget != null) append("-scene")
                            if (capture) append("-capture")
                            if (replayHash != null) append("-replay")
                        } else ""
                        val out = File(targetContext.cacheDir, "check-$name$suffix.mp4")
                        stream.preview!!.copyTo(out, overwrite = true)
                        report("Test clip " + out.name + " " + out.length())
                        if (editTarget != null) checkQuickEdit(stream, editTarget)
                        if (release && fixture != null) {
                            check(StreamLatents.matches(fixture, replayHash) && fixture.delete())
                            report("Released decoder fixture")
                        }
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
                    else -> if (!inspect) render(mode) else {
                        check(StreamSession.inspectPcm == null)
                        try {
                            StreamSession.inspectPcm = { input ->
                                val start = SystemClock.elapsedRealtime()
                                try {
                                    val result = AudioBandProbe(input)
                                    if (!pcm.compareAndSet(null, result to (SystemClock.elapsedRealtime() - start)))
                                        pcmError.set(true)
                                } catch (_: Exception) {
                                    pcmError.set(true)
                                }
                            }
                            render(mode)
                        } finally {
                            StreamSession.inspectPcm = null
                        }
                    }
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

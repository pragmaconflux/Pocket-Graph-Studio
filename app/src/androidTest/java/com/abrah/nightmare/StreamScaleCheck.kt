package com.abrah.nightmare

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import com.abrah.nightmare.npu.AudioMux
import com.abrah.nightmare.npu.PortraitResize
import com.abrah.nightmare.npu.StreamCheckpoint
import com.abrah.nightmare.npu.VideoWriter
import com.abrah.nightmare.npu.WanVideoNode
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking

/** Exercise the complete scaled export on the actual codecs without running inference. */
internal class StreamScaleCheck(private val context: Context, private val report: (String) -> Unit) {
    private val power = checkNotNull(context.getSystemService(PowerManager::class.java))

    /** Time the two complete RGB24 -> Bitmap paths, excluding test data,
     * warmup and comparison. Alternate order and compare every output pixel. */
    fun resizeCheck() {
        val cases = listOf(
            intArrayOf(288,512,720,1280), intArrayOf(256,448,544,960),
            intArrayOf(288,512,768,1344), intArrayOf(512,288,1280,720),
            intArrayOf(352,416,928,1088), intArrayOf(672,192,1344,384),
            intArrayOf(384,384,640,640), intArrayOf(17,11,45,31),
            intArrayOf(1,1,3,5), intArrayOf(5,7,5,7)
        )
        val rng = java.util.Random(799L)
        for ((sw, sh, w, h) in cases) {
            check(power.currentThermalStatus < 2 && (BatteryHeat.celsius(context) ?: 99.0) < 38.0)
            val original = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            val actual = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            val src = ByteArray(sw*sh*3)
            val pixels = IntArray(sw*sh)
            val expected = IntArray(w*h)
            val result = IntArray(w*h)
            val old = LongArray(12)
            val direct = LongArray(old.size)
            try {
                PortraitResize(sw, sh, true, w, h).use { resize ->
                    check(!resize.scaleInto(ByteArray(0), actual))
                    fun reference(): Long {
                        val start = System.nanoTime()
                        WanVideoNode.unpackRgb(src, 0, pixels, pixels.size)
                        original.setPixels(resize.scale(pixels), 0, w, 0, 0, w, h)
                        return System.nanoTime() - start
                    }
                    fun trial(): Long {
                        val start = System.nanoTime()
                        check(resize.scaleInto(src, actual)) { "Native resize unavailable" }
                        return System.nanoTime() - start
                    }
                    for (i in -4 until old.size) {
                        when (i) {
                            -4 -> src.fill(0)
                            -3 -> src.fill(-1)
                            -2 -> for (j in src.indices) src[j] = (j / 3 + 61*(j%3)).toByte()
                            -1 -> for (j in src.indices) src[j] = if (j%2 == 0) 0 else -1
                            else -> rng.nextBytes(src)
                        }
                        val index = maxOf(i, 0)
                        if ((i and 3) == 0 || (i and 3) == 3) {
                            old[index] = reference()
                            direct[index] = trial()
                        } else {
                            direct[index] = trial()
                            old[index] = reference()
                        }
                        original.getPixels(expected, 0, w, 0, 0, w, h)
                        actual.getPixels(result, 0, w, 0, 0, w, h)
                        check(expected.contentEquals(result)) {
                            "Resize mismatch " + w + "x" + h + " frame " + i + " pixel " +
                                expected.indices.first { expected[it] != result[it] }
                        }
                    }
                }
            } finally {
                original.recycle()
                actual.recycle()
            }
            report("Resize " + sw + "x" + sh + " -> " + w + "x" + h +
                " exact 16 frames, 12 timed, Kotlin ns " + old.joinToString(",") +
                " direct ns " + direct.joinToString(","))
        }
    }

    /** Four real AVC frames at each requested output. Does not run the
     * model, mux audio, time a full export or modify the user's gallery. */
    fun sweep(start: Int, count: Int) {
        val sizes = StreamScale.outputSizes().toList()
        require(start in sizes.indices && count in 1..256 && start + count <= sizes.size)
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val begin = SystemClock.elapsedRealtime()
        for (i in start until start + count) {
            check(SystemClock.elapsedRealtime() - begin < 180_000L) { "Codec sweep time limit at $i" }
            check(power.currentThermalStatus < 2 && (BatteryHeat.celsius(context) ?: 99.0) < 38.0) {
                "Cool down before size $i"
            }
            val state = checkNotNull(context.registerReceiver(null, filter))
            val plug = state.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val status = state.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val level = state.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = state.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            check(plug == BatteryManager.BATTERY_PLUGGED_USB && scale > 0 &&
                level in 0..scale && 100L*level >= 28L*scale &&
                (status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL)) {
                "Recharge before size $i (power $plug, status $status, level $level/$scale)"
            }
            val (w, h) = sizes[i]
            val plan = StreamScale.plan(w, h, StreamScale.Quality.DETAIL)
            check(context.cacheDir.usableSpace > 64L * 1024 * 1024)
            val dir = Files.createTempDirectory(context.cacheDir.toPath(), "avc-sweep-").toFile()
            val then = SystemClock.elapsedRealtime()
            try {
                checkFrames(File(dir, "sample.mp4"), plan)
            } finally {
                dir.deleteRecursively()
            }
            report("AVC frames $i of " + sizes.size + " source " + plan.sourceWidth + "x" +
                plan.sourceHeight + " output " + w + "x" + h + " verified 4 in " +
                (SystemClock.elapsedRealtime() - then) + " ms")
        }
    }

    private fun checkFrames(file: File, plan: StreamScale) {
        val (w, h) = plan.target
        val (sw, sh) = plan.source
        val pixels = IntArray(sw * sh)
        val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val resize = if (plan.source == plan.target) null else
                PortraitResize(sw, sh, parallel = true, width = w, height = h)
            try {
                VideoWriter.encode(4, w, h, 24, file, log = report) { i ->
                    if (i == 0 || i == 2) {
                        for (y in 0 until sh) for (x in 0 until sw) {
                            pixels[y*sw+x] = Color.rgb(if ((x < sw/2) != (i == 2)) 208 else 48,
                                if (y < sh/2) 192 else 48, 96)
                        }
                        frame.setPixels(resize?.scale(pixels) ?: pixels, 0, w, 0, 0, w, h)
                    }
                    frame
                }
            } finally { resize?.close() }
        } finally { frame.recycle() }
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.path)
            check(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT) == "4")
            for (i in listOf(0, 3)) {
                val decoded = requireNotNull(reader.getFrameAtIndex(i))
                try { verify(decoded, plan, i == 3) } finally { decoded.recycle() }
            }
        } finally { reader.release() }
    }

    /** Query the same default encoder and surface settings as VideoWriter.
     * This is an advertised capability check. No frame is encoded here. */
    fun checkSupport() {
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        val encoder = MediaCodec.createEncoderByType(mime)
        val info = try { encoder.codecInfo } finally { encoder.release() }
        val caps = info.getCapabilitiesForType(mime)
        val sizes = StreamScale.outputSizes()
        var supported = 0
        for ((width, height) in sizes) {
            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, VideoWriter.bitRate(width, height, 24))
                setInteger(MediaFormat.KEY_FRAME_RATE, 24)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            if (caps.isFormatSupported(format)) supported++
            else report("AVC unconfirmed " + width + "x" + height)
        }
        report("AVC declared " + supported + " of " + sizes.size + " at 24 fps")
    }

    fun run(quality: StreamScale.Quality, only: String?) {
        val sizes = StreamPicture.sizes + listOf(StreamScale.PORTRAIT, StreamScale.LANDSCAPE,
            384 to 1344, 1344 to 384, 768 to 1344, 1344 to 768)
        val selection = sizes.distinct().filter { (w, h) -> only == null || only == "${w}x$h" }
        require(selection.isNotEmpty())
        for ((w, h) in selection) {
            val start = SystemClock.elapsedRealtime()
            while (power.currentThermalStatus >= 2 || (BatteryHeat.celsius(context) ?: 99.0) >= 38.0) {
                check(SystemClock.elapsedRealtime() - start < 300_000L) { "Export test paused for heat" }
                Thread.sleep(3000)
            }
            val plan = StreamScale.plan(w, h, quality)
            val request = StreamDraft().scaled(plan)
            check(context.cacheDir.usableSpace > request.diskBytes)
            val dir = Files.createTempDirectory(context.cacheDir.toPath(), "scale-test-").toFile()
            try {
                export(dir, plan, request)
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    private fun export(dir: File, plan: StreamScale, request: StreamDraft) {
        val raw = File(dir, "fixture.nmv")
        val encoded = File(dir, "fixture.mp4")
        val staged = File(dir, "trimmed.mp4")
        val pcm = File(dir, "fixture.pcm")
        val fmt = File(dir, "fixture.fmt")
        val (sw, sh) = plan.source
        val (w, h) = plan.target
        // Four colored quadrants. Swap left and right halfway through the film.
        val rgb = ByteArray(sw * sh * 3)
        raw.outputStream().buffered().use { out ->
            out.write(WanVideoNode.nmvHeader(sw, sh, 243, 24))
            for (flip in listOf(false, true)) {
                var i = 0
                for (y in 0 until sh) for (x in 0 until sw) {
                    rgb[i++] = if ((x < sw / 2) != flip) 208.toByte() else 48
                    rgb[i++] = if (y < sh / 2) 192.toByte() else 48
                    rgb[i++] = 96
                }
                repeat(if (flip) 123 else 120) { out.write(rgb) }
            }
        }
        val samples = request.totalFrames * 32000 / 24
        pcm.writeBytes(ByteArray(samples * 8))
        StreamCheckpoint.publish(fmt, "32000 2 $samples")
        val begin = SystemClock.elapsedRealtime()
        var direct = false
        val (first, last) = WanVideoNode.encodeClip(raw, encoded, canvasLoop = false, scaleTo = plan, crisp = true,
            log = { if (it == "Sharper resize direct RGB") direct = true })
        val encodedAt = SystemClock.elapsedRealtime()
        try {
            check(direct == (plan.source != plan.target)) { "Unexpected resize path for " + plan.target }
            if (direct) report("Sharper resize direct RGB " + w + "x" + h)
            verify(first, plan, false)
            verify(last, plan, true)
        } finally {
            first.recycle()
            last.recycle()
        }
        check(AudioMux.muxParts(encoded, pcm, fmt, { false }) {})
        val clip = Value.Video(encoded.path, request.totalFrames, w, h, "scaled fixture")
        val tracks = runBlocking { StreamStorage.stage(clip, request, staged) {} }
        val end = SystemClock.elapsedRealtime()
        check(!encoded.exists() && staged.length() > 0)
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(staged.path)
            for (index in listOf(0, 239)) {
                val frame = requireNotNull(reader.getFrameAtIndex(index))
                try { verify(frame, plan, index == 239) } finally { frame.recycle() }
            }
        } finally { reader.release() }
        report("Synthetic export ${plan.quality} source $sw x $sh output $w x $h 240 frames, " +
            "resize and encode " + (encodedAt - begin) + " ms, with audio and trim " +
            (end - begin) + " ms, " + staged.length() + " bytes, " + tracks)
    }

    private fun verify(frame: Bitmap, plan: StreamScale, flip: Boolean) {
        check(frame.width == plan.width && frame.height == plan.height)
        for (x in listOf(1, 3)) for (y in listOf(1, 3)) {
            val pixel = frame.getPixel(x * frame.width / 4, y * frame.height / 4)
            val red = if ((x == 1) != flip) 208 else 48
            val green = if (y == 1) 192 else 48
            check(kotlin.math.abs(Color.red(pixel) - red) <= 36 &&
                kotlin.math.abs(Color.green(pixel) - green) <= 36 &&
                kotlin.math.abs(Color.blue(pixel) - 96) <= 36) {
                "Unexpected color " + Integer.toHexString(pixel) + " in $plan at $x,$y flip=$flip"
            }
        }
    }
}

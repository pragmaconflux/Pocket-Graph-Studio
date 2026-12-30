package com.abrah.nightmare

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** Probe headers only. The workflow still owns the full decode and crop. */
internal object StreamPicture {
    const val MAX_HEADER = 2 * 1024 * 1024

    internal class Prefix(private val input: InputStream) : InputStream() {
        var left = MAX_HEADER
            private set

        override fun read(): Int {
            if (left == 0) return -1
            return input.read().also { if (it >= 0) left-- }
        }

        override fun read(bytes: ByteArray, offset: Int, count: Int): Int {
            if (count == 0) return 0
            if (left == 0) return -1
            return input.read(bytes, offset, minOf(count, left)).also { if (it > 0) left -= it }
        }
    }

    val sizes = listOf(384 to 384, 672 to 384, 384 to 672, 832 to 480, 480 to 832, 640 to 640, 960 to 544, 544 to 960, 1152 to 640, 640 to 1152)

    fun suggest(srcW: Int, srcH: Int, draft: StreamDraft,
                allowed: (StreamDraft) -> Boolean): Pair<Int, Int>? {
        if (draft.input != ClipInput.FIRST || srcW <= 0 || srcH <= 0) return null
        fun retained(w: Int, h: Int): Float {
            val crop = com.abrah.nightmare.npu.WanVideoNode.centredFrame(srcW, srcH, w, h)
            return crop[2] * crop[3]
        }
        val current = retained(draft.width, draft.height)
        if (current >= 0.98f) return null
        val choices = sizes.filter { (w, h) ->
            retained(w, h) > current + 0.02f && allowed(draft.copy(width = w, height = h))
        }
        val best = choices.maxOfOrNull { (w, h) -> retained(w, h) } ?: return null
        return choices.filter { (w, h) -> retained(w, h) >= best - 0.02f }
            .minByOrNull { (w, h) -> kotlin.math.abs(w * h - draft.width * draft.height) }
    }

    data class Preview(val bitmap: Bitmap, val width: Int, val height: Int)

    internal fun previewSize(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val divisor = maxOf(width, height, 384)
        fun side(n: Int) = maxOf(1, ((384L * n + divisor / 2) / divisor).toInt())
        return side(width) to side(height)
    }

    /** ImageDecoder applies EXIF orientation. A preview is optional and never written to disk. */
    fun thumbnail(source: () -> ImageDecoder.Source): Preview? = try {
        var w = 0
        var h = 0
        val bitmap = ImageDecoder.decodeBitmap(source()) { decoder, info, _ ->
            w = info.size.width
            h = info.size.height
            val (smallW, smallH) = previewSize(w, h)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(smallW, smallH)
        }
        Preview(bitmap, w, h)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private class OversizedHeader : IOException()

    data class Info(val width: Int, val height: Int, val prefixHash: String)

    // Detect common in-place edits without hashing the entire document or keeping a photo copy.
    private const val PROBE = 64 * 1024
    private class Changed : IOException()
    private class Unreadable : IOException()

    fun checkInput(draft: StreamDraft, expected: Info? = null, open: (Uri) -> InputStream?): Info? {
        if (draft.input == ClipInput.TEXT) return null
        val uri = Uri.parse(draft.picture)
        require(uri.scheme == "content" && !uri.authority.isNullOrBlank()) {
            "Choose a picture from local storage again."
        }
        try {
            val source = try {
                open(uri) ?: throw FileNotFoundException()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: IllegalStateException) {
                throw FileNotFoundException()
            }
            return source.use {
                val header = Prefix(it)
                val buffered = header.buffered(PROBE)
                buffered.mark(PROBE)
                val probe = ByteArray(PROBE)
                var total = 0
                while (total < probe.size) {
                    val read = buffered.read(probe, total, probe.size - total)
                    if (read < 0) break
                    if (read == 0) throw IOException()
                    total += read
                }
                buffered.reset()
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(buffered, null, options)
                if (options.outWidth <= 0 || options.outHeight <= 0) {
                    if (header.left == 0) throw OversizedHeader()
                    throw Unreadable()
                }
                val info = Info(options.outWidth, options.outHeight, PocketPack.digest(probe.inputStream(0, total)))
                if (expected != null && expected != info) throw Changed()
                info
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Changed) {
            error("The picture changed. Review the selected image before generating again.")
        } catch (_: Unreadable) {
            error("Unreadable picture. Choose a supported image such as PNG or JPEG.")
        } catch (_: SecurityException) {
            error("Picture access expired. Select the picture again to restore access.")
        } catch (_: FileNotFoundException) {
            error("Picture unavailable. Select the file again or choose another image.")
        } catch (_: OversizedHeader) {
            error("Image header is too large. Try exporting a PNG or JPEG.")
        } catch (_: IllegalArgumentException) {
            error("Picture unavailable. Select the file again or choose another image.")
        } catch (_: IOException) {
            error("Could not read the picture. Choose a local image and try again.")
        } catch (_: RuntimeException) {
            error("Picture provider unavailable. Select a local image and try again.")
        }
    }
}

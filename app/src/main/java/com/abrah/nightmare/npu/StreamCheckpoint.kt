package com.abrah.nightmare.npu

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A marker commits a prefix. Additional bytes may belong to an interrupted append. */
internal class StreamCheckpoint(val raw: File, val marker: File, val audio: File, val format: File) {
    companion object {
        // StreamCore reports committed parts directly. Only canvas nodes consume growing MP4s.
        fun needsPreview(streamCore: Boolean, part: Int, parts: Int, total: Int) =
            !streamCore && part < parts - 1 && total >= 2

        fun validatePart(input: java.io.RandomAccessFile, expectedHeader: ByteArray, payloadBytes: Long) {
            require(expectedHeader.size == 20 && payloadBytes > 0)
            check(input.length() - expectedHeader.size == payloadBytes) {
                "Video part has an unexpected length. Retry with the same settings."
            }
            input.seek(0)
            val actual = ByteArray(expectedHeader.size)
            input.readFully(actual)
            check(actual.contentEquals(expectedHeader)) {
                "Video part format changed. Retry with the same settings."
            }
        }

        // Later parts start on the previous part's last frame. Copy the rest in order.
        suspend fun appendFrames(input: RandomAccessFile, output: RandomAccessFile, buffer: ByteArray,
                                 held: Int, count: Int, transform: (ByteArray) -> Unit): Int {
            val context = currentCoroutineContext()
            val skip = if (held == 0) 0 else 1
            require(held >= 0 && count > skip && buffer.isNotEmpty())
            input.seek(20L + skip.toLong() * buffer.size)
            output.seek(20L + held.toLong() * buffer.size)
            repeat(count - skip) {
                context.ensureActive()
                input.readFully(buffer)
                transform(buffer)
                context.ensureActive()
                output.write(buffer)
            }
            return held + count - skip
        }

        fun syncVideo(all: java.io.RandomAccessFile, header: ByteArray) {
            require(header.size == 20)
            all.seek(0)
            all.write(header)
            all.fd.sync()
        }

        // Commit a small record only after all its bytes have reached the file.
        // Same-directory rename leaves the previous record intact if the writer fails.
        fun replace(file: File, write: (FileOutputStream) -> Unit) {
            val stage = File.createTempFile(".checkpoint-", ".tmp", file.absoluteFile.parentFile)
            try {
                FileOutputStream(stage).use {
                    write(it)
                    it.fd.sync()
                }
                Files.move(stage.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING)
            } finally {
                stage.delete()
            }
        }

        fun publish(file: File, text: String) = replace(file) { it.write(text.toByteArray()) }
    }

    private fun absent(file: File) =
        Files.notExists(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)

    // Validate before reset as well as before opening a writer. An invalid slot
    // must never be treated as a missing checkpoint that can be overwritten.
    fun checkLocations(vararg temporary: File) {
        val root = raw.absoluteFile.parentFile
        val slots = listOf(raw, marker, audio, format) + temporary
        check(root != null && Files.isDirectory(root.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
            slots.map { it.absoluteFile }.distinct().size == slots.size &&
            slots.all { file ->
                file.absoluteFile.parentFile == root && (absent(file) ||
                    Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            }) { "Video cache unavailable. Check the temporary files before retrying." }
    }

    fun fresh() = listOf(raw, marker, audio, format).all(::absent)

    // Only this attempt's unpublished scratch belongs to us. Once a marker exists,
    // recovery owns the entire prefix even when a later part fails.
    suspend fun writeVideo(cleanNew: Boolean, write: suspend (RandomAccessFile) -> Unit) {
        checkLocations()
        val scratch = cleanNew && fresh()
        try {
            RandomAccessFile(raw, "rw").use { write(it) }
        } finally {
            if (scratch && absent(marker)) {
                for (file in listOf(raw, audio, format)) {
                    if (Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) file.delete()
                }
            }
        }
    }

    // Only release the source after the caller has staged a validated MP4.
    fun release() {
        marker.delete()
        val time = File(marker.path + ".time")
        if (Files.isRegularFile(time.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) time.delete()
        raw.delete()
        audio.delete()
        format.delete()
    }

    private fun smallText(file: File): String? =
        if (!file.isFile || file.length() !in 1L..96L) null else file.readText().trim()

    fun resume(parts: Int, frames: Int, width: Int, height: Int, fps: Int, sound: Boolean, lastFrames: Int = frames): Pair<Int, Int>? {
        if (parts !in 2..WanParts.MAX || lastFrames !in 2..frames || width <= 0 || height <= 0 || fps <= 0) return null
        val result = WanFun.resumeFrom(smallText(marker), parts + 1) ?: return null
        val (done, total) = result
        val finalCount = if (done == parts) lastFrames else frames
        if (total.toLong() != finalCount + (done - 1L) * (frames - 1L)) return null
        if (!raw.isFile || (raw.length() - 20L) / total / 3 / width < height) return null
        if (done == parts && raw.length() != 20L + total.toLong() * width * height * 3) return null
        if (!sound) return result
        val fields = smallText(format)?.split(' ') ?: return null
        if (fields.size != 3 || !audio.isFile) return null
        val rate = fields[0].toIntOrNull()?.takeIf { it in 1..384000 } ?: return null
        val channels = fields[1].toIntOrNull()?.takeIf { it in 1..8 } ?: return null
        val samples = fields[2].toLongOrNull() ?: return null
        if (samples !in 1..(audio.length() / (4L * channels))) return null
        val target = (total.toLong() * rate + fps / 2) / fps
        if (done == parts) {
            if (audio.length() != samples * channels * 4L || samples != target) return null
            return result
        }
        // Older checkpoints can contain decoder padding. A completed audio append
        // may also be one part ahead of a marker after a process interruption.
        val nextCount = if (done + 1 == parts) lastFrames else frames
        val next = ((total.toLong() + nextCount - 1L) * rate + fps / 2) / fps
        if (kotlin.math.abs(samples - target) > rate * 150L / 1000 && samples != next) return null
        return result
    }
}

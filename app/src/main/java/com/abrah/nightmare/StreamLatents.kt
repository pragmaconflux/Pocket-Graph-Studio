package com.abrah.nightmare

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Little-endian streamcore::Layout in tools/shared/streamcore.hpp, then float32 data.
 * The native decoder also matches the entire layout to the requested tensor. */
internal object StreamLatents {
    private const val HEADER = 12 * 8L
    private const val MAX_COUNT = (64L shl 20) / 4

    fun file(cache: File) = File(cache, "streamcore-h3.av")

    // Only the exclusive render owner may write or clean this single pending tensor.
    private fun pending(cache: File) = File(cache, "streamcore-h3-next.av")

    fun clearPending(cache: File) {
        val next = pending(cache)
        for (candidate in listOf(next, File(next.path + ".part"))) {
            if (Files.isRegularFile(candidate.toPath(), NOFOLLOW_LINKS)) candidate.delete()
        }
    }

    fun prepare(cache: File): File {
        clearPending(cache)
        val next = pending(cache)
        check(Files.notExists(next.toPath(), NOFOLLOW_LINKS) &&
            Files.notExists(File(next.path + ".part").toPath(), NOFOLLOW_LINKS)) {
            "Unable to prepare the motion draft cache."
        }
        return next
    }

    fun promote(cache: File): String? {
        val next = pending(cache)
        val hash = fingerprint(next) ?: return null
        Files.move(next.toPath(), file(cache).toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        return hash
    }

    fun matches(file: File, expected: String?) = expected != null && fingerprint(file) == expected

    fun fingerprint(file: File): String? {
        try {
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) return null
            val bytes = file.length()
            if (bytes !in HEADER + 4..HEADER + MAX_COUNT * 4) return null
            DataInputStream(file.inputStream().buffered()).use { input ->
                input.mark(16)
                val magic = java.lang.Long.reverseBytes(input.readLong())
                val count = java.lang.Long.reverseBytes(input.readLong())
                if (magic != 0x5047534341563031L || count !in 1..MAX_COUNT ||
                    HEADER + count * 4 != bytes) return null
                input.reset()
                return PocketPack.digest(input).takeIf { file.length() == bytes }
            }
        } catch (_: IOException) {
            return null // The OS can reclaim the cache at any point, including after staging.
        } catch (_: SecurityException) {
            return null
        }
    }
}

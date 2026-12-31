package com.abrah.nightmare

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

internal object StreamPreviews {
    private val firstUse = System.currentTimeMillis()
    private const val DAY = 86_400_000L
    private val generated = Regex("streamcore-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\\.mp4")

    private val temporary = Regex("""streamcore-work-(?:(?:video|retry)-[0-9]{1,20}\.mp4|mux-[0-9]{1,20}\.audio)""")

    data class Stamp(val bytes: Long, val key: Any?, val created: java.nio.file.attribute.FileTime,
                     val modified: java.nio.file.attribute.FileTime)

    fun stamp(file: File, expected: Long): Stamp? = try {
        val attr = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        if (expected > 0L && attr.isRegularFile && attr.size() == expected && file.canRead())
            Stamp(expected, attr.fileKey(), attr.creationTime(), attr.lastModifiedTime())
        else null
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    fun isPreview(name: String) = generated.matches(name)

    fun destination(cache: File) = File(cache, "streamcore-" + UUID.randomUUID() + ".mp4")

    // Only prior sessions. The player or export picker may still own this session's clips.
    fun prune(cache: File, current: File?, previous: File?, now: Long = System.currentTimeMillis()): Int {
        val cutoff = minOf(firstUse, now - DAY)
        var removed = 0
        try {
            if (!Files.isDirectory(cache.toPath(), NOFOLLOW_LINKS)) return 0
            val kept = StreamRecovery.keptPreview(cache)
            Files.newDirectoryStream(cache.toPath(), "streamcore-*").use { entries ->
                for (path in entries) {
                    if (removed >= 16) break
                    val name = path.fileName.toString()
                    if ((!generated.matches(name) && !temporary.matches(name)) ||
                        path.toFile() == current || path.toFile() == previous || path.toFile() == kept) continue
                    try {
                        val info = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                        val modified = info.lastModifiedTime().toMillis()
                        if (info.isRegularFile && modified in 1 until cutoff && Files.deleteIfExists(path)) removed++
                    } catch (_: IOException) { /* Cache eviction can race enumeration. */ }
                }
            }
        } catch (_: IOException) {
        } catch (_: java.nio.file.DirectoryIteratorException) {
        } catch (_: SecurityException) {
            // Housekeeping must never prevent a render.
        }
        return removed
    }
}

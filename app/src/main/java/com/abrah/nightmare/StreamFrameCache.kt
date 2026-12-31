package com.abrah.nightmare

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/** Optional decoded tracks for a single retained scene. Only the disposable
 * NMV and NMA files from a finished encode are moved here. No file copies.
 * Slot changes are serialized by StreamSceneCache under the render lock. */
internal class StreamFrameCache(private val root: File) {
    data class Tracks(val video: File, val audio: File)
    data class Record(val fingerprints: Pair<String, String>, val bytes: Long,
                      val fitted: Boolean, val precise: Boolean) {
        fun compatible(d: StreamDraft) =
            d.scale?.fitTiles == fitted && d.preciseAudio == precise
    }

    private val incoming = Tracks(File(root, "incoming.nmv"), File(root, "incoming.nma"))
    private val saved = Tracks(File(root, "decoded.nmv"), File(root, "decoded.nma"))
    private var next: Record? = null

    private fun regular(f: File) = Files.isRegularFile(f.toPath(), NOFOLLOW_LINKS)
    private fun available() = Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)

    private fun remove(pair: Tracks) {
        if (!available()) return
        for (f in listOf(pair.video, pair.audio)) if (regular(f)) f.delete()
    }

    private fun move(from: Tracks, to: Tracks): Boolean {
        if (!available() || Files.exists(to.video.toPath(), NOFOLLOW_LINKS) ||
            Files.exists(to.audio.toPath(), NOFOLLOW_LINKS)) return false
        if (!from.video.renameTo(to.video)) return false
        if (from.audio.renameTo(to.audio)) return true
        to.video.delete()
        return false
    }

    fun discardPending() {
        next = null
        remove(incoming)
    }

    fun clearSaved() = remove(saved)

    fun stage(raw: File, pcm: File, d: StreamDraft, hashes: Pair<String, String>) {
        if (!available() || next != null || !StreamSceneCache.eligible(d)) return
        val scratch = File(root.parentFile, "video")
        if (!Files.isDirectory(scratch.toPath(), NOFOLLOW_LINKS) ||
            raw.parentFile != scratch || pcm.parentFile != scratch ||
            !raw.name.startsWith("wan_") || raw.extension != "nmv" || raw == pcm ||
            !regular(raw) || !regular(pcm) || raw.length() != videoBytes(d) ||
            pcm.length() !in 21L..MAX_AUDIO_BYTES || root.usableSpace < d.diskBytes) return
        val record = Record(hashes, raw.length() + pcm.length(), d.scale?.fitTiles == true, d.preciseAudio)
        if (move(Tracks(raw, pcm), incoming)) next = record
    }

    // Called only after the replacement latent has been committed.
    fun publish(): Record? {
        clearSaved()
        val record = next ?: return null
        next = null
        if (move(incoming, saved)) return record
        remove(incoming)
        return null
    }

    /** A missing, stale or corrupted optional track falls back to normal
     * decoding of the verified sample. Never encode a different scene. */
    fun read(record: Record, d: StreamDraft): Tracks? {
        if (!record.compatible(d) || !StreamSceneCache.eligible(d) || !available()) return null
        val v = saved.video
        val a = saved.audio
        return try {
            if (!regular(v) || !regular(a) || v.length() != videoBytes(d) ||
                a.length() !in 21L..MAX_AUDIO_BYTES || v.length()+a.length() != record.bytes) return null
            val bytes = ByteArray(128*1024)
            fun matches(file: File, expected: String): Boolean {
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input ->
                    while (true) {
                        val n = input.read(bytes)
                        if (n < 0) break
                        digest.update(bytes,0,n)
                    }
                }
                return digest.digest().joinToString("") { "%02x".format(it) } == expected
            }
            saved.takeIf { matches(a, record.fingerprints.second) && matches(v, record.fingerprints.first) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    companion object {
        // 12 seconds of 32 kHz stereo floats, plus NMA1 header.
        private const val MAX_AUDIO_BYTES = 20L + 12L * 32000 * 2 * 4
        private fun videoBytes(d: StreamDraft) = 20L + 3L*d.width*d.height*d.frames
        fun maxMiB(d: StreamDraft) = (videoBytes(d) + MAX_AUDIO_BYTES + (1L shl 20) - 1) shr 20
    }
}

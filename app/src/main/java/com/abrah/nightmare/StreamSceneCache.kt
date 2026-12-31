package com.abrah.nightmare

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/**
 * One optional FastH3 sample for full-quality exports during this session.
 * Prompt and seed matching stays in memory. Separate from motion drafts,
 * interrupted renders, saved MP4s and the private device test fixtures.
 */
internal class StreamSceneCache(cache: File) {
    private val root = File(cache, "streamcore-last-scene")
    private val file = StreamLatents.file(root)
    private val token = Any()
    private val frames = StreamFrameCache(root)

    data class Scene(val draft: StreamDraft, val hash: String,
                     val decoded: StreamFrameCache.Record? = null) {
        fun canUseFrames(other: StreamDraft) = accepts(other) && decoded?.compatible(other) == true

        // A different output may have selected a different source grid.
        // Offer a way back only if changing size alone restores eligibility.
        fun resizeBase(other: StreamDraft): StreamScale? {
            if (!eligible(other)) return null
            val saved = draft.scale ?: return null
            return saved.takeIf { accepts(other.scaled(it)) }
        }

        fun accepts(other: StreamDraft): Boolean {
            if (!eligible(other) || !eligible(draft) || draft.seedNumber == 0 || draft.seedNumber == null)
                return false
            // These settings affect export or decoding only. The source width,
            // height, seed, prompts and all sampling controls must still match.
            return other.copy(scale = draft.scale, clearSpeech = draft.clearSpeech,
                crispPicture = draft.crispPicture, preciseAudio = draft.preciseAudio) == draft
        }
    }

    companion object {
        // No references to a ViewModel, draft or prompt. Generation is already
        // exclusive. A destroyed screen's cleanup can overlap a later screen.
        private val owners = mutableMapOf<File, Any>()
        private val writers = mutableMapOf<File, Any>()

        fun eligible(draft: StreamDraft): Boolean {
            val plan = draft.scale ?: return false
            return draft.input == ClipInput.TEXT && !draft.refWeights && draft.continuation.isBlank() &&
                draft.frames == 243 && draft.parts == 1 && draft.trimTo == 240 && draft.tail == null &&
                draft.width == plan.sourceWidth && draft.height == plan.sourceHeight
        }
    }

    private fun available() = Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)

    fun prepare(): File = synchronized(owners) {
        check(writers[root] == null || writers[root] === token) { "Another scene is being saved." }
        check(available() || root.mkdir()) { "Could not reserve space for quick edits." }
        frames.discardPending()
        StreamLatents.prepare(root).also { writers[root] = token }
    }

    fun keepFrames(video: File, audio: File, draft: StreamDraft, hashes: Pair<String, String>) {
        synchronized(owners) {
            if (writers[root] !== token) return
            try {
                frames.stage(video, audio, draft, hashes)
            } catch (_: SecurityException) {
                // The MP4 is already encoded. The sample alone is sufficient.
            }
        }
    }

    // Call only after validating the underlying latent with read().
    fun decoded(scene: Scene, draft: StreamDraft): StreamFrameCache.Tracks? {
        if (!scene.canUseFrames(draft) || synchronized(owners) { owners[root] !== token }) return null
        return frames.read(checkNotNull(scene.decoded), draft)
    }

    // A missing or unwritable optional cache should not prevent generation.
    fun tryPrepare(): File? = try {
        prepare()
    } catch (_: IllegalStateException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IOException) {
        null
    }

    // A failed optional cache write must not discard a finished movie.
    fun publish(draft: StreamDraft): Scene? = synchronized(owners) {
        if (writers[root] !== token || !available() || !eligible(draft) || (draft.seedNumber ?: 0) <= 0)
            return null
        try {
            StreamLatents.promote(root)?.let {
                writers.remove(root)
                owners[root] = token
                Scene(draft, it, frames.publish())
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    fun read(scene: Scene, draft: StreamDraft): File? =
        file.takeIf {
            scene.accepts(draft) && synchronized(owners) { owners[root] === token } &&
                available() && StreamLatents.matches(it, scene.hash)
        }

    fun discardPending() {
        synchronized(owners) {
            if (writers[root] !== token) return
            writers.remove(root)
            frames.discardPending()
            if (available()) StreamLatents.clearPending(root)
        }
    }

    // A process death loses the in-memory recipe. Only reclaim its private
    // files under the render lock. User media and motion drafts live elsewhere.
    fun pruneAbandoned() {
        synchronized(owners) {
            if (root in owners || root in writers || !available()) return
            StreamLatents.clearPending(root)
            frames.discardPending()
            removeSample()
        }
    }

    private fun removeSample() {
        frames.clearSaved()
        if (Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) file.delete()
        if (root !in writers) root.delete() // Only succeeds for an empty directory.
    }

    fun clear() {
        synchronized(owners) {
            discardPending()
            if (owners[root] !== token) return
            owners.remove(root)
            if (available()) removeSample()
        }
    }
}

package com.abrah.nightmare

import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.StreamCheckpoint
import com.abrah.nightmare.npu.WanParts
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes

/** Private, disposable recipes. The engine still computes its own key before using any frames. */
internal object StreamRecovery {
    data class Saved(val draft: StreamDraft, val done: Int, val key: String,
                     val completion: String?, val bytes: Long, val stamps: List<String>)
    private val validKey = Regex("[0-9a-f]{16}")
    private const val LIMIT = 256 * 1024
    private fun record(cache: File) = File(cache, "stream-resume.json")
    private val archiveName = Regex("stream-resume-([0-9a-f]{16})[.]json")
    private fun archived(cache: File, key: String): File {
        require(validKey.matches(key))
        return File(cache, "stream-resume-$key.json")
    }

    private fun encode(d: StreamDraft) = JSONObject().apply {
        put("version", 1)
        put("seed", d.seed)
        put("scene", d.scene)
        put("camera", d.camera)
        put("lighting", d.lighting)
        put("ending", d.ending)
        put("voice", d.voice)
        put("secondVoice", d.secondVoice)
        put("dialogue", d.dialogue)
        put("reply", d.reply)
        put("sound", d.sound)
        if (d.packedGate) put("packedGate", true)
        if (d.preciseAudio) put("preciseAudio", true)
        if (d.clearSpeech) put("clearSpeech", true)
        if (d.steadyHands) put("steadyHands", true)
        if (d.canSplitSpeech && d.autoSpeech) put("splitSpeech", true)
        if (!d.canSplitSpeech && !d.autoSpeech) put("splitSpeech", false)
        if (d.studioMic) put("studioMic", true)
        put("parts", d.parts)
        put("continuation", d.continuation)
        put("lockColour", d.lockColour)
        put("width", d.width)
        put("height", d.height)
        put("frames", d.frames)
        d.tail?.let { put("tail", it) }
        d.trimTo?.let { put("trimTo", it) }
        put("refWeights", d.refWeights)
        put("serial", d.serial)
        put("compare", d.compare)
        put("live", d.live)
    }

    private fun decode(json: JSONObject): StreamDraft {
        val draft = StreamDraft(
            seed = json.getString("seed"), scene = json.getString("scene"),
            camera = json.getString("camera"), lighting = json.getString("lighting"),
            ending = json.getString("ending"), voice = json.getString("voice"),
            secondVoice = json.getString("secondVoice"), dialogue = json.getString("dialogue"),
            reply = json.getString("reply"), sound = json.getString("sound"),
            packedGate = json.optBoolean("packedGate", false),
            preciseAudio = json.optBoolean("preciseAudio", false),
            clearSpeech = json.optBoolean("clearSpeech", false),
            steadyHands = json.optBoolean("steadyHands", false),
            studioMic = json.optBoolean("studioMic", false),
            parts = json.getInt("parts"), continuation = json.getString("continuation"),
            lockColour = json.getBoolean("lockColour"), width = json.getInt("width"),
            height = json.getInt("height"), frames = json.getInt("frames"),
            tail = if (json.has("tail")) json.getInt("tail") else null,
            trimTo = if (json.has("trimTo")) json.getInt("trimTo") else null,
            refWeights = json.getBoolean("refWeights"), serial = json.getBoolean("serial"),
            compare = json.getBoolean("compare"), live = json.getBoolean("live"))
        require(draft.seed.toInt() > 0 && draft.scene.isNotBlank() && draft.frames in H3Node.LENGTHS)
        require(draft.tail == null || (draft.parts > 1 && draft.tail in H3Node.LENGTHS && draft.tail < draft.frames))
        require(draft.trimTo == null || draft.trimTo in 22 until draft.totalFrames)
        require(draft.width in 1..4096 && draft.height in 1..4096)
        // Old multipart scripts repeated the first line. Keep their exact prompts and cache keys.
        return draft.copy(autoSpeech = json.optBoolean("splitSpeech", !draft.canSplitSpeech))
    }

    private fun tracks(cache: File, key: String): StreamCheckpoint {
        require(validKey.matches(key))
        fun part(ext: String) = File(cache, "video/wan_" + key + ext)
        return StreamCheckpoint(part(".nmv"), part(".parts"), part(".audio"), part(".audio.fmt"))
    }

    private fun stamp(info: BasicFileAttributes) =
        listOf(info.fileKey(), info.creationTime(), info.lastModifiedTime(), info.size()).joinToString("|")

    // This is a private cache identity check, not a digest of gigabytes of raw media.
    private fun identity(cache: File, key: String, d: StreamDraft): String? = runCatching {
        val t = tracks(cache, key)
        require(Files.isDirectory(t.raw.parentFile!!.toPath(), NOFOLLOW_LINKS))
        val body = encode(d).put("key", key).put("build", BuildConfig.VERSION_CODE)
        listOf(t.raw, t.marker, t.audio, t.format).forEach { file ->
            val info = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            require(info.isRegularFile)
            body.put(file.name, stamp(info))
        }
        require(t.resume(d.parts, d.frames, d.width, d.height, 24, true, d.tail ?: d.frames)?.first == d.parts)
        java.io.RandomAccessFile(t.raw, "r").use {
            StreamCheckpoint.validatePart(it, com.abrah.nightmare.npu.WanVideoNode.nmvHeader(
                d.width, d.height, d.totalFrames, 24), 3L * d.width * d.height * d.totalFrames)
        }
        body.put("format", t.format.readText())
        PocketPack.digest(body.toString().byteInputStream())
    }.getOrNull()

    private fun sources(t: StreamCheckpoint) = listOf(t.raw, t.audio, t.marker, t.format)

    // Bind each metadata stamp to its recipe and fixed slot. No paths come from JSON.
    private fun witness(settings: Settings, index: Int, stamp: String): String {
        val body = encode(settings.draft).put("key", settings.key).put("slot", index).put("stamp", stamp)
        return PocketPack.digest(body.toString().byteInputStream())
    }

    data class Leftovers(val settings: Settings, val bytes: Long, val slots: Map<Int, String>)

    private fun leftovers(cache: File, record: JSONObject, selected: Settings): Leftovers? = runCatching {
        val proof = record.getJSONArray("files")
        val job = tracks(cache, selected.key)
        val files = sources(job)
        require(proof.length() == files.size && Files.isDirectory(job.raw.parentFile!!.toPath(), NOFOLLOW_LINKS))
        val slots = mutableMapOf<Int, String>()
        var bytes = 0L
        files.forEachIndexed { index, file ->
            val path = file.toPath()
            if (!Files.notExists(path, NOFOLLOW_LINKS)) {
                val info = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                require(info.isRegularFile)
                val id = witness(selected, index, stamp(info))
                require(proof.getString(index) == id)
                slots[index] = id
                bytes = Math.addExact(bytes, info.size())
            }
        }
        // A four-file set with damaged contents may still be recoverable manually.
        require(slots.isNotEmpty() && slots.size < files.size)
        Leftovers(selected, bytes, slots)
    }.getOrNull()

    /** User-confirmed removal only. The caller holds the same exclusive lock as rendering. */
    fun discard(cache: File, saved: Saved) {
        check(findByKey(cache, saved.key) == saved) { "Saved parts changed. Review the video again." }
        val job = tracks(cache, saved.key)
        job.release()
        check(sources(job).all { Files.notExists(it.toPath(), NOFOLLOW_LINKS) }) {
            "Some temporary files could not be removed."
        }
        forget(cache, saved.key)
    }

    fun completedTracks(cache: File, saved: Saved): StreamCheckpoint? {
        if (saved.completion == null || saved.done != saved.draft.parts || findByKey(cache, saved.key) != saved) return null
        return tracks(cache, saved.key)
    }

    fun remember(cache: File, key: String, d: StreamDraft, complete: Boolean = false) {
        if (!validKey.matches(key) || d.input != ClipInput.TEXT || d.parts !in 2..WanParts.MAX ||
            (d.seed.toIntOrNull() ?: 0) <= 0) return
        val record = encode(d).put("key", key).apply {
            if (complete) identity(cache, key, d)?.let { put("completion", it) }
        }
        // Only a validated checkpoint can authorize future cleanup after partial eviction.
        val saved = restore(cache, record)
        if (saved != null) {
            val proof = org.json.JSONArray()
            val selected = Settings(key, d)
            saved.stamps.forEachIndexed { index, value -> proof.put(witness(selected, index, value)) }
            record.put("files", proof)
        }
        if (record.toString().toByteArray().size > LIMIT) record.remove("files")
        val json = record.toString()
        if (json.toByteArray().size > LIMIT) return
        // Called under the run lock. Preserve the previous prompt before replacing the shortcut.
        // Only the small recipe is archived. All four media files stay at their original paths.
        val previous = runCatching { read(cache) }.getOrNull()
        if (previous != null && previous.optString("key") != key) {
            val prior = settings(previous)?.key ?: restore(cache, previous)?.key
            if (prior != null) StreamCheckpoint.publish(archived(cache, prior), previous.toString())
        }
        StreamCheckpoint.publish(record(cache), json)
        val old = archived(cache, key)
        if (Files.isRegularFile(old.toPath(), NOFOLLOW_LINKS)) old.delete()
    }

    private fun read(cache: File): JSONObject? = readRecord(record(cache))

    private fun readRecord(file: File): JSONObject? {
        if (!java.nio.file.Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return null
        if (file.length() !in 1L..LIMIT.toLong()) return null
        return JSONObject(file.readText()).takeIf { it.optInt("version") == 1 }
    }

    data class Motion(val draft: StreamDraft, val hash: String, val preview: File, val bytes: Long)
    private fun motionRecord(cache: File) = File(cache, "stream-motion.json")

    fun keepMotion(cache: File, motion: Motion) {
        val d = motion.draft
        require(d.canProject && d.scene.isNotBlank() && d.seed.toInt() > 0)
        require(motion.preview.parentFile == cache && StreamPreviews.isPreview(motion.preview.name))
        require(motion.bytes > 0 && StreamLatents.matches(StreamLatents.file(cache), motion.hash)) {
            "Cached draft missing or changed. Generate another draft."
        }
        val body = encode(d).put("build", BuildConfig.VERSION_CODE).put("hash", motion.hash)
            .put("preview", motion.preview.name).put("bytes", motion.bytes).toString()
        val record = JSONObject().put("version", 1).put("body", body)
            .put("checksum", PocketPack.digest(body.byteInputStream())).toString()
        require(record.toByteArray().size <= LIMIT) { "Draft settings are too large to keep." }
        StreamCheckpoint.publish(motionRecord(cache), record)
    }

    // Cleanup only needs the bounded recipe. Always validate the tensor before restore.
    fun keptPreview(cache: File): File? = motionMetadata(cache)?.preview

    fun findMotion(cache: File): Motion? = motionMetadata(cache)?.takeIf {
        StreamLatents.matches(StreamLatents.file(cache), it.hash)
    }

    private fun motionMetadata(cache: File): Motion? = try {
        readRecord(motionRecord(cache))?.let { record ->
            val body = record.getString("body")
            require(record.getString("checksum") == PocketPack.digest(body.byteInputStream()))
            val json = JSONObject(body)
            require(json.getInt("build") == BuildConfig.VERSION_CODE)
            val d = decode(json)
            val name = json.getString("preview")
            val bytes = json.getLong("bytes")
            require(d.canProject && StreamPreviews.isPreview(name) && bytes > 0)
            val preview = File(cache, name)
            require(!java.nio.file.Files.isSymbolicLink(preview.toPath()))
            val hash = json.getString("hash")
            Motion(d, hash, preview, bytes)
        }
    } catch (_: Exception) { null }

    fun hasMotionRecord(cache: File) = java.nio.file.Files.isRegularFile(
        motionRecord(cache).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)

    fun forgetMotion(cache: File): Boolean {
        val file = motionRecord(cache)
        return !file.exists() || (hasMotionRecord(cache) && file.delete())
    }

    fun forget(cache: File, key: String) {
        if (!validKey.matches(key)) return
        val old = archived(cache, key)
        if (runCatching { readRecord(old)?.optString("key") }.getOrNull() == key) old.delete()
        if (runCatching { read(cache)?.optString("key") }.getOrNull() == key) record(cache).delete()
    }

    private fun findByKey(cache: File, key: String): Saved? {
        if (!validKey.matches(key)) return null
        val primary = runCatching { read(cache) }.getOrNull()
        if (primary?.optString("key") == key) return restore(cache, primary)
        return fromArchive(cache, key)
    }

    private fun fromArchive(cache: File, key: String): Saved? = runCatching {
        val json = readRecord(archived(cache, key)) ?: return null
        if (json.optString("key") == key) restore(cache, json) else null
    }.getOrNull()

    data class Settings(val key: String, val draft: StreamDraft)
    data class Inventory(val jobs: List<Saved> = emptyList(), val missing: List<Settings> = emptyList(),
                         val remnants: Map<String, Leftovers> = emptyMap())

    private fun settings(record: JSONObject): Settings? {
        val key = record.optString("key")
        if (!validKey.matches(key)) return null
        val draft = runCatching { decode(record) }.getOrNull() ?: return null
        if (draft.parts !in 2..WanParts.MAX || !validVideoSize(draft.width, draft.height)) return null
        return Settings(key, draft)
    }

    // The launch check usually hits the primary shortcut. Only enumerate archives on a miss.
    private fun records(cache: File): Sequence<JSONObject> = sequence {
        val primary = runCatching { read(cache) }.getOrNull()
        if (primary != null) yield(primary)
        val records = cache.listFiles { f -> archiveName.matches(f.name) && Files.isRegularFile(f.toPath(), NOFOLLOW_LINKS) }
        records.orEmpty().sortedWith(compareByDescending<File> { it.lastModified() }.thenBy { it.name }).forEach { file ->
            val key = archiveName.matchEntire(file.name)!!.groupValues[1]
            if (key != primary?.optString("key")) {
                val json = runCatching { readRecord(file) }.getOrNull()
                if (json?.optString("key") == key) yield(json)
            }
        }
    }

    fun inventory(cache: File): Inventory {
        val jobs = mutableListOf<Saved>()
        val missing = mutableListOf<Settings>()
        val remnants = mutableMapOf<String, Leftovers>()
        for (record in records(cache)) {
            val saved = restore(cache, record)
            if (saved != null) jobs.add(saved)
            else settings(record)?.let { selected ->
                missing.add(selected)
                if (record.has("files")) leftovers(cache, record, selected)?.let { remnants[selected.key] = it }
            }
        }
        return Inventory(jobs, missing, remnants)
    }

    private fun missingRecord(cache: File, selected: Settings): Pair<File, JSONObject> {
        check(validKey.matches(selected.key)) { "Invalid saved video." }
        val primary = runCatching { read(cache) }.getOrNull()
        val file = if (primary?.optString("key") == selected.key) record(cache) else archived(cache, selected.key)
        val json = checkNotNull(readRecord(file)) { "Saved settings unavailable." }
        check(settings(json) == selected &&
            restore(cache, json) == null) { "Saved parts changed. Review them again." }
        return file to json
    }

    fun forgetMissing(cache: File, selected: Settings) {
        val (file, _) = missingRecord(cache, selected)
        check(file.delete()) { "Could not remove the saved settings." }
    }

    /** Explicit confirmation only, under the run lock. Keep the recipe for a new render. */
    fun clearLeftovers(cache: File, selected: Leftovers) {
        val (_, json) = missingRecord(cache, selected.settings)
        val verified = leftovers(cache, json, selected.settings)
        check(verified != null && verified == selected) { "Temporary files changed. Review them again." }
        val files = sources(tracks(cache, verified.settings.key))
        for ((index, id) in verified.slots) {
            val path = files[index].toPath()
            val info = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            check(info.isRegularFile && witness(verified.settings, index, stamp(info)) == id) {
                "Temporary files changed. Review them again."
            }
            check(Files.deleteIfExists(path)) { "Could not clear the temporary files." }
        }
    }

    fun findAll(cache: File): List<Saved> = inventory(cache).jobs

    fun find(cache: File, expected: StreamDraft? = null): Saved? =
        records(cache).firstNotNullOfOrNull { restore(cache, it, expected) }

    private fun restore(cache: File, record: JSONObject, expected: StreamDraft? = null): Saved? = try {
        record.let { json ->
            val key = json.getString("key")
            require(validKey.matches(key))
            val draft = decode(json)
            if (expected != null && expected != draft) return@let null
            val checkpoint = tracks(cache, key)
            require(Files.isDirectory(checkpoint.raw.parentFile!!.toPath(), NOFOLLOW_LINKS))
            var bytes = 0L
            val stamps = sources(checkpoint).map { file ->
                val info = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                require(info.isRegularFile)
                bytes = Math.addExact(bytes, info.size())
                stamp(info)
            }
            checkpoint.resume(draft.parts, draft.frames, draft.width, draft.height, 24, true, draft.tail ?: draft.frames)?.let {
                val proof = if (it.first == draft.parts && json.has("completion"))
                    identity(cache, key, draft)?.takeIf { hash -> hash == json.optString("completion") }
                    else null
                Saved(draft, it.first, key, proof, bytes, stamps)
            }
        }
    } catch (_: Exception) { null }
}

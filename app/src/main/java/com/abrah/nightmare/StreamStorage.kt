package com.abrah.nightmare

import android.content.Context
import android.media.MediaCodec
import android.media.MediaMuxer
import android.media.MediaExtractor
import java.nio.ByteBuffer
import android.media.MediaFormat
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object StreamStorage {
    // FastH3 only. Reference uses a different dit.gguf under the same filename.
    private val fastHashes = mapOf(
        "audio_vae.safetensors" to "8e505d95dd1561d47abd43d4238fd40d9bb1ae9e147ed0a4cba778d76ae4db48",
        "clipproj.safetensors" to "0184e5c8d666a131962506d21949c2d8a8c6f33445b7b5e347e9a7e0a5baa819",
        "dit.gguf" to "4cbaece051c8783490f7f97e79c528ccb3dcbf92ed901a3fac33deeee44018a8",
        "llm.gguf" to "e3cd49fa176a75aa91c01dc1922aec7cbb69d83e6e7b0c954aca3758ad32d094",
        "vae.gguf" to "6df6782b09181d2b24c49c136573804d43ba261cb8cc475237fa8294f51f9075",
    )
    private val extra = mapOf(
        "dit.gguf" to "4bee24cc671e96d542631315269d579eaa3c3d152f363975a6745b625f7889f3",
        "llm_vision.gguf" to "5d5e698305f6e092c682d3e8e8deb1db88915e69a7dd66c0279e7ce810bfee48",
        "ref2v_turbo4.safetensors" to "5b9ab5ade15d0775676d01a907268a69a1468dc6033b3b0d3ded5502f3ebb84c",
    )
    private fun reference(spec: ModelSpec) = spec.id == ModelCatalog.MINIMAX_H3_REF.id
    internal fun parts(spec: ModelSpec, addon: Boolean = false): List<StreamPack.Part> {
        require(PocketVideoPolicy.allowsVideoModel(spec.id) && (!addon || reference(spec)))
        val pins = if (reference(spec)) fastHashes + extra else fastHashes
        return spec.files.filter { !addon || it.name in extra }.map {
            StreamPack.Part(it.name, it.url.substringAfterLast('/'), it.bytes, pins.getValue(it.name))
        }
    }

    private fun donorReady(app: Context) =
        !app.getSharedPreferences("streamcore", 0).getBoolean("failed-" + ModelCatalog.MINIMAX_H3.id, false) &&
            ready(app, ModelCatalog.MINIMAX_H3)

    private fun usesDonor(app: Context, spec: ModelSpec) = reference(spec) &&
        spec.files.filter { it.name !in extra }.none { File(spec.ownDir(app), it.name).exists() }

    fun canAdopt(app: Context, spec: ModelSpec): Boolean {
        val addon = usesDonor(app, spec)
        return (!addon || donorReady(app)) && parts(spec, addon).all {
            File(spec.ownDir(app), it.name).let { f -> f.isFile && f.length() == it.bytes }
        }
    }

    fun ready(app: Context, spec: ModelSpec): Boolean {
        val addon = usesDonor(app, spec)
        if (SharedH3.directory(spec.id) != null) return SharedH3.available(app) && spec.installed(app)
        return (!addon || donorReady(app)) && StreamPack.ready(spec.ownDir(app), parts(spec, addon)) &&
            spec.dir(app) == spec.ownDir(app) && spec.installed(app)
    }

    suspend fun importOrVerify(app: Context, spec: ModelSpec, tree: Uri?, status: (String) -> Unit): String {
        if (!reference(spec)) {
            val selected = tree ?: SharedH3.tree(app)
            if (selected != null) {
                SharedH3.bind(app, selected, if (tree == null) SharedH3.Access.VERIFY else SharedH3.Access.PICK, status)
                check(ready(app, spec)) { "Cannot open verified H3 files." }
                return "FastH3 verified · shared folder · read only"
            }
        }
        val context = currentCoroutineContext()
        var parts = parts(spec, tree == null && usesDonor(app, spec))
        val dir = spec.ownDir(app)
        var total = parts.sumOf { it.bytes }
        var previous = -1L
        val progress = StreamPack.Progress { name, bytes ->
            context.ensureActive()
            val percent = bytes * 1000L / total
            if (percent != previous) {
                previous = percent
                status(name + " · " + String.format(Locale.ROOT, "%.1f%%", percent / 10.0))
            }
        }
        if (tree == null) {
            if (usesDonor(app, spec)) {
                check(donorReady(app)) { "Verify the FastH3 pack first." }
                val donor = ModelCatalog.MINIMAX_H3
                val shared = SharedH3.tree(app)
                if (shared != null) SharedH3.bind(app, shared, SharedH3.Access.VERIFY, status)
                else StreamPack.verify(donor.ownDir(app), parts(donor)) { name, _ ->
                    context.ensureActive()
                    status("Checking FastH3 · " + name)
                }
            }
            StreamPack.adopt(dir, parts, progress)
            ModelCatalog.refreshInstalled(app)
            check(ready(app, spec)) { "Pack verified but unavailable to the engine." }
            return "All files match the built-in hashes."
        }
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val wanted = parts.flatMap { listOf(it.name, it.original) }.toSet() + StreamPack.SUMS
        val files = mutableMapOf<String, Uri>()
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE)
        val resolver = app.contentResolver
        checkNotNull(resolver.query(children, columns, null, null, null)) { "Cannot open this folder." }.use { cur ->
            while (cur.moveToNext()) {
                context.ensureActive()
                val name = cur.getString(1) ?: continue
                if (name !in wanted) continue
                check(name !in files) { "Duplicate file " + name }
                val part = parts.find { name == it.name || name == it.original }
                if (part != null && !cur.isNull(2)) {
                    check(cur.getLong(2) == part.bytes) { name + " needs exactly " + part.bytes + " bytes." }
                }
                files[name] = DocumentsContract.buildDocumentUriUsingTree(tree, cur.getString(0))
            }
        }
        if (reference(spec) && parts.filter { it.name !in extra }.none { it.name in files || it.original in files }) {
            check(donorReady(app)) { "Install and verify FastH3 before importing only the three Reference files." }
            parts = parts(spec, true)
            total = parts.sumOf { it.bytes }
        }
        StreamPack.install(dir, parts, files.keys, { name ->
            checkNotNull(resolver.openInputStream(files.getValue(name))) { "Cannot read " + name }
        }, progress)
        ModelCatalog.refreshInstalled(app)
        check(ready(app, spec)) { "Imported files failed the engine's model check." }
        return "Installed. All imported files match the built-in hashes."
    }

    suspend fun stage(clip: Value.Video, request: StreamDraft, destination: File,
                      release: () -> Unit): String {
        currentCoroutineContext().ensureActive()
        check(clip.frames == request.totalFrames && clip.w == request.outputWidth && clip.h == request.outputHeight) {
            "Output dimensions or frame count changed. Export stopped."
        }
        val context = currentCoroutineContext()
        val source = File(clip.path)
        val frames = request.trimTo ?: return stageChecked(source, destination, release) {
            inspect(clip) { context.ensureActive() }
        }
        require(frames in 22 until clip.frames)
        val original = checkNotNull(StreamPreviews.stamp(source, source.length()))
        inspect(clip) { context.ensureActive() }
        checkSource(source, original)
        val temp = File.createTempFile("streamcore-work-video-", ".mp4", destination.parentFile)
        try {
            trim(source, temp, frames) { context.ensureActive() }
            return stageChecked(temp, destination, {
                source.delete()
                release()
            }) {
                val result = inspect(clip.copy(path = temp.path, frames = frames)) { context.ensureActive() }
                checkSource(source, original)
                result
            }
        } finally {
            temp.delete()
        }
    }

    // Only called after inspect has checked both tracks and strictly ordered 24 fps timestamps.
    // Copy compressed samples without re-encoding. Keep the original until the new clip passes inspection.
    internal fun trim(source: File, output: File, frames: Int, active: () -> Unit) {
        val reader = MediaExtractor()
        try {
            reader.setDataSource(source.path)
            val writer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                var video = -1
                val tracks = IntArray(reader.trackCount) { index ->
                    val format = reader.getTrackFormat(index)
                    if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) video = index
                    reader.selectTrack(index)
                    writer.addTrack(format)
                }
                writer.start()
                val info = MediaCodec.BufferInfo()
                var buffer = ByteBuffer.allocateDirect(256 * 1024)
                val endUs = frames * 1_000_000L / 24
                var seen = 0
                while (reader.sampleTrackIndex >= 0) {
                    active()
                    val index = reader.sampleTrackIndex
                    val time = reader.sampleTime
                    if (if (index == video) seen++ < frames else time < endUs) {
                        val size = Math.toIntExact(reader.sampleSize)
                        if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect(size)
                        buffer.clear()
                        check(reader.readSampleData(buffer, 0) == size)
                        val sync = reader.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        info.set(0, size, time, if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        writer.writeSampleData(tracks[index], buffer, info)
                    }
                    if (!reader.advance()) break
                }
                info.set(0, 0, endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                tracks.forEach { writer.writeSampleData(it, buffer, info) }
                writer.stop()
            } finally { writer.release() }
        } finally { reader.release() }
    }

    internal suspend fun stageChecked(source: File, destination: File, release: () -> Unit,
                                      inspect: () -> String): String {
        val context = currentCoroutineContext()
        context.ensureActive()
        val original = checkNotNull(StreamPreviews.stamp(source, source.length())) { "Missing MP4 output." }
        val tracks = inspect()
        context.ensureActive()
        checkSource(source, original)
        check(java.nio.file.Files.notExists(destination.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
            source.renameTo(destination)) { "Cannot stage this clip." }
        release()
        return tracks
    }

    fun inspect(clip: Value.Video, checkActive: () -> Unit = {}): String {
        val extractor = MediaExtractor()
        var video = 0L
        var sound = 0L
        var videoIndex = -1
        var soundIndex = -1
        var rate = 0
        var videoMime = ""
        var audioMime = ""
        val offset: Long
        try {
            extractor.setDataSource(clip.path)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                val duration = format.getLong(MediaFormat.KEY_DURATION, 0L)
                if (mime.startsWith("video/")) {
                    check(videoIndex < 0) { "Unexpected additional video track." }
                    check(format.getInteger(MediaFormat.KEY_WIDTH) == clip.w &&
                        format.getInteger(MediaFormat.KEY_HEIGHT) == clip.h) { "Encoded video dimensions changed." }
                    videoMime = mime
                    videoIndex = index
                    video = duration
                }
                if (mime.startsWith("audio/")) {
                    check(soundIndex < 0) { "Unexpected additional audio track." }
                    rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0)
                    audioMime = mime
                    soundIndex = index
                    sound = duration
                }
            }
            check(videoIndex >= 0 && soundIndex >= 0) { "Missing video or sound. Export stopped." }
            StreamPolicy.Timeline.codecs(videoMime, audioMime)
            extractor.selectTrack(videoIndex)
            extractor.selectTrack(soundIndex)
            val timeline = StreamPolicy.Timeline(clip.frames, rate)
            while (extractor.sampleTrackIndex >= 0) {
                checkActive()
                check(extractor.sampleSize > 0) { "Empty MP4 sample." }
                when (extractor.sampleTrackIndex) {
                    videoIndex -> timeline.video(extractor.sampleTime,
                        extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    soundIndex -> timeline.audio(extractor.sampleTime)
                }
                if (!extractor.advance()) break
            }
            offset = timeline.finish(video, sound)
        } finally { extractor.release() }
        return "Video " + video / 1000 + " ms · sound " + sound / 1000 + " ms" +
            String.format(Locale.ROOT, " · audio offset %+.2f ms", offset / 1000.0)
    }

    const val MOVIES = "Movies/PocketGraphStudio"

    internal suspend fun <T> pendingExport(create: () -> T, write: suspend (T) -> Unit,
                                          publish: (T) -> Boolean, remove: (T) -> Unit): T {
        currentCoroutineContext().ensureActive()
        val row = create()
        try {
            write(row)
            currentCoroutineContext().ensureActive()
            check(publish(row)) { "Gallery could not publish this MP4." }
            return row
        } catch (failure: Throwable) {
            try { remove(row) } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    private fun checkSource(preview: File, original: StreamPreviews.Stamp) {
        check(StreamPreviews.stamp(preview, original.bytes) == original) {
            "Preview changed. Generate the clip again."
        }
    }

    suspend fun saveToMovies(app: Context, preview: File, original: StreamPreviews.Stamp,
                             progress: (StreamProgress.Display) -> Unit = {}): Uri {
        val resolver = app.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, "PocketGraph-" + System.currentTimeMillis() + ".mp4")
            put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, MOVIES)
            put(android.provider.MediaStore.Video.Media.IS_PENDING, 1)
        }
        return pendingExport(create = {
            checkSource(preview, original)
            checkNotNull(resolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)) {
                "Unable to create a movie."
            }
        }, write = { save(app, preview, it, original.bytes, source = original, progress = progress) }, publish = { uri ->
            checkSource(preview, original)
            progress(StreamProgress.Display("Publishing to Movies…"))
            val ready = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Video.Media.IS_PENDING, 0)
            }
            resolver.update(uri, ready, null, null) == 1
        }, remove = { resolver.delete(it, null, null) })
    }

    suspend fun writeReport(data: String, attempt: StreamExportAttempt, open: () -> java.io.OutputStream?) {
        val context = currentCoroutineContext()
        context.ensureActive()
        checkNotNull(open()).use { output ->
            attempt.opened()
            context.ensureActive()
            output.write(data.toByteArray(Charsets.UTF_8))
        }
        attempt.completed()
    }

    suspend fun save(app: Context, preview: File, uri: Uri, expected: Long,
                     onOpen: () -> Unit = {}, source: StreamPreviews.Stamp? = StreamPreviews.stamp(preview, expected),
                     progress: (StreamProgress.Display) -> Unit = {}) {
        val context = currentCoroutineContext()
        context.ensureActive()
        check(source != null && source.bytes == expected) { "Preview unavailable." }
        checkSource(preview, source)
        preview.inputStream().use { input ->
            checkSource(preview, source)
            context.ensureActive()
            checkNotNull(app.contentResolver.openOutputStream(uri, "wt")) { "Cannot write the MP4." }.use { out ->
                onOpen()
                var copied = 0L
                var last = -1
                val buf = ByteArray(256 * 1024)
                while (true) {
                    context.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    check(n <= expected - copied) { "Preview changed during export." }
                    out.write(buf, 0, n)
                    copied += n
                    context.ensureActive()
                    if (copied < expected) {
                        val update = StreamProgress.copying(copied, expected)
                        val percent = checkNotNull(update.progress).step
                        if (percent != last) {
                            progress(update)
                            last = percent
                        }
                    }
                }
                check(copied == expected) { "MP4 copy was incomplete." }
                checkSource(preview, source)
                context.ensureActive()
                progress(StreamProgress.copying(copied, expected))
            }
        }
        checkSource(preview, source)
    }
}

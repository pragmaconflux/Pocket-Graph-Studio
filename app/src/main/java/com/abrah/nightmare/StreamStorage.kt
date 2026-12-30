package com.abrah.nightmare

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal object StreamStorage {
    private fun parts(spec: ModelSpec) = spec.files.map {
        StreamPack.Part(it.name, it.url.substringAfterLast('/'), it.bytes)
    }

    fun ready(app: Context, spec: ModelSpec) =
        StreamPack.ready(spec.ownDir(app), parts(spec)) && spec.dir(app) == spec.ownDir(app) && spec.installed(app)

    suspend fun importOrVerify(app: Context, spec: ModelSpec, tree: Uri?, status: (String) -> Unit): String {
        val context = currentCoroutineContext()
        val parts = parts(spec)
        val dir = spec.ownDir(app)
        val total = parts.sumOf { it.bytes }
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
            StreamPack.verify(dir, parts, progress)
            return "All SHA-256 hashes match the installed receipt."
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
        val checked = StreamPack.install(dir, parts, files.keys, { name ->
            checkNotNull(resolver.openInputStream(files.getValue(name))) { "Cannot read " + name }
        }, progress)
        ModelCatalog.refreshInstalled(app)
        check(ready(app, spec)) { "Imported files failed the engine's model check." }
        return if (checked) "Installed. SHA-256 matched the supplied manifest."
        else "Installed. Sizes checked and local hashes recorded. Source authenticity is unverified."
    }

    fun inspect(clip: Value.Video): String {
        val extractor = MediaExtractor()
        var video = 0L
        var sound = 0L
        try {
            extractor.setDataSource(clip.path)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                val duration = format.getLong(MediaFormat.KEY_DURATION, 0L)
                if (mime.startsWith("video/")) video = duration
                if (mime.startsWith("audio/")) sound = duration
            }
        } finally { extractor.release() }
        StreamPolicy.checkTracks(video, sound, clip.frames, 24)
        return "Video " + video / 1000 + " ms · sound " + sound / 1000 + " ms"
    }

    suspend fun save(app: Context, preview: File, uri: Uri) {
        val context = currentCoroutineContext()
        preview.inputStream().use { input ->
            checkNotNull(app.contentResolver.openOutputStream(uri, "wt")) { "Cannot write the MP4." }.use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    context.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
        }
    }
}

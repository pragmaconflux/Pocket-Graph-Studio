package com.abrah.nightmare

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/** Only a verified, complete file can appear under a name the engine recognizes. */
internal object PocketPack {
    const val OFFLINE = true
    const val MODEL = "moss_image"
    private const val RUNTIME = "pocket-runtime"
    private val spec get() = checkNotNull(ModelCatalog.byId(MODEL))
    private data class Part(val name: String, val length: Long, val hash: String)

    private fun parts(ctx: Context, video: Boolean = false): List<Part> {
        val a = JSONObject(ctx.assets.open(if(video) "pocket-wan.json" else "pocket-moss.json").bufferedReader().use { it.readText() }).getJSONArray("files")
        return List(a.length()) { i ->
            val o = a.getJSONObject(i)
            Part(o.getString("local"), o.getLong("bytes"), o.getString("sha256"))
        }
    }

    private fun stamp(ctx: Context) = File(ctx.filesDir, "pocket-moss-ready")
    fun videoReady(ctx: Context) = File(ctx.filesDir,"pocket-wan-ready").isFile &&
        parts(ctx,true).all { File(ModelCatalog.WAN22.ownDir(ctx),it.name).length()==it.length } && ModelCatalog.WAN22.installed(ctx)
    fun ready(ctx: Context) = stamp(ctx).isFile && parts(ctx).all {
        File(spec.ownDir(ctx), it.name).length() == it.length
    } && spec.installed(ctx)

    /** Stage the matching Qualcomm trio and DSP kernel from the signed APK, including on cold starts. */
    fun ensureLibraries(ctx: Context, dir: File, arch: Int) {
        val kernel = PocketRuntime.skel(arch)
        for (name in PocketRuntime.libraries(arch) + kernel) {
            val dsp = name == kernel
            val asset = if (dsp) "${BackendProcess.DIT_ASSETS}/$name" else "$RUNTIME/$name"
            val hash = if (dsp) DitEngine.SKELS.getValue(name) else QnnPack.FILES.getValue(name).second
            val file = File(dir, name)
            if (!file.isFile || file.inputStream().use { digest(it) } != hash) {
                val temp = File(dir, name + ".install")
                try {
                    ctx.assets.open(asset).use { src ->
                        temp.outputStream().use { dst -> src.copyTo(dst) }
                    }
                    check(temp.inputStream().use { digest(it) } == hash) { "Invalid runtime file $name" }
                    temp.setReadable(true, false)
                    temp.setExecutable(true, false)
                    check(temp.renameTo(file)) { "Cannot install $name" }
                } finally { temp.delete() }
            }
        }
    }

    fun runtime(ctx: Context): Int {
        val caps = DeviceProbe.caps()
        check(caps.arch in PocketRuntime.arches && (caps.measured || caps.soc in DeviceProbe.SOC_TO_ARCH)) {
            "This build requires Hexagon v75 or v81. Detected ${caps.soc.ifBlank { "unknown chip" }}."
        }
        BackendProcess.prepareRuntime(ctx)
        if (!DitEngine.isInstalled(ctx)) {
            val zip = File(ctx.cacheDir, "pocket-engine.zip")
            try {
                ctx.assets.open("$RUNTIME/engine.zip").use { input -> zip.outputStream().use { input.copyTo(it) } }
                DitEngine.installFrom(ctx, zip)
            } finally { zip.delete() }
        }
        DitEngine.refresh(ctx)
        return caps.arch
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun digest(input: InputStream): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(b)
            if (n < 0) break
            sha.update(b, 0, n)
        }
        return sha.digest().hex()
    }

    suspend fun install(ctx: Context, tree: Uri, video: Boolean = false, progress: (String, Float) -> Unit) {
        val resolver = ctx.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val sources = mutableMapOf<String, Uri>()
        resolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) sources[c.getString(0)] = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(1))
        } ?: error("Cannot read that folder")
        val spec = if(video) ModelCatalog.WAN22 else this.spec
        val files = parts(ctx,video)
        val missing = files.filterNot { it.name in sources }
        require(missing.isEmpty()) { "Choose the correct model folder. Missing " + missing.joinToString { it.name } }
        val dir = spec.ownDir(ctx).apply { mkdirs() }
        // A killed process may have left a multi-GB temporary copy unaccounted for.
        for (part in files) File(dir, part.name + ".install").delete()
        val total = files.sumOf { it.length }
        val need = files.sumOf { if (File(dir, it.name).length() == it.length) 0L else it.length }
        check(dir.usableSpace > need + 256_000_000L) { "Free at least " + (need / 1_000_000 + 257) + " MB for the private copy." }
        var done = 0L
        val buffer = ByteArray(1024 * 1024)
        for (part in files) {
            val dest = File(dir, part.name)
            progress("Checking " + part.name, done.toFloat() / total)
            if (dest.length() == part.length && dest.inputStream().use { digest(it) } == part.hash) {
                done += part.length
                continue
            }
            check(dir.usableSpace > part.length + 256_000_000L) { "Free more storage to copy " + part.name }
            val temp = File(dir, part.name + ".install")
            try {
                val md = MessageDigest.getInstance("SHA-256")
                var count = 0L
                resolver.openInputStream(sources.getValue(part.name))?.use { input ->
                    temp.outputStream().use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            check(count <= part.length) { "Unexpected size for " + part.name }
                            md.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                            if (count % (8 * 1024 * 1024) < n) progress("Importing " + part.name, (done + count).toFloat() / total)
                        }
                    }
                } ?: error("Cannot open " + part.name)
                check(count == part.length && md.digest().hex() == part.hash) { "Verification failed for " + part.name }
                check(temp.renameTo(dest)) { "Cannot install " + part.name }
                done += count
            } finally { temp.delete() }
        }
        check(spec.installed(ctx)) { "Model rejected by the native catalog" }
        if(video) File(ctx.filesDir,"pocket-wan-ready").writeText(spec.id)
        else { stamp(ctx).writeText(MODEL); SelectedModel.set(ctx, MODEL) }
        ModelCatalog.refreshInstalled(ctx)
    }
}

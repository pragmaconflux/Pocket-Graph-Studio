package com.abrah.nightmare

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** FastH3 uses five read-only documents. Store only handle links and verified metadata. */
internal object SharedH3 {
    private val names = arrayOf("dit.gguf", "llm.gguf", "vae.gguf", "audio_vae.safetensors", "clipproj.safetensors")
    private data class Link(val session: LabShared.Session, val tree: Uri, val documents: List<Uri>)
    @Volatile private var active: Link? = null
    private fun prefs(c: Context) = c.getSharedPreferences("studio_shared_h3", 0)
    fun tree(c: Context) = prefs(c).getString("tree", null)?.let(Uri::parse)
    fun directory(id: String) = if (id == "minimax_h3_fast") active?.session?.dir else null
    fun valid() = active?.session?.let { runCatching { it.check() }.isSuccess } == true
    @JvmStatic fun forLaunch(id: String?) = if (id == "minimax_h3_fast" || id == ModelCatalog.MINIMAX_H3_REF.id)
        active?.session else null

    internal const val ACCESS = "Android no longer grants access to FastH3. Select the folder again and tap Allow."
    internal const val CHANGED = "The shared FastH3 files changed. Select the complete folder to verify them again."
    @Volatile private var restoreError: String? = null

    private fun hasRead(c: Context, uri: Uri) =
        c.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    fun available(c: Context): Boolean {
        val saved = tree(c) ?: return false
        val link = active ?: return false
        val session = link.session
        return try {
            if (link.tree != saved || !hasRead(c, saved)) return false
            session.check()
            checkDocuments(session.stamps.toList()) { i ->
                c.contentResolver.openFileDescriptor(link.documents[i], "r")?.use { session.snapshot(i, it).key() }
            }
            active === link
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    // A rename can leave the old descriptor readable and linked. Resolve each document afresh.
    internal fun checkDocuments(expected: List<String>, read: (Int) -> String?) {
        try {
            for (i in expected.indices) {
                if (read(i) != expected[i]) throw StudioFileCheck.Failure(CHANGED)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: SecurityException) {
            throw StudioFileCheck.Failure(ACCESS)
        } catch (_: Exception) {
            throw StudioFileCheck.Failure(CHANGED)
        }
    }

    fun recovery(c: Context): String? {
        val saved = tree(c) ?: return null
        if (!runCatching { hasRead(c, saved) }.getOrDefault(false)) return ACCESS
        return restoreError ?: CHANGED
    }

    fun pickerStart(c: Context): Uri {
        val saved = tree(c)
        if (saved != null && saved.scheme == "content" && Docs.isTreeUri(saved)) {
            return Docs.buildDocumentUriUsingTree(saved, Docs.getTreeDocumentId(saved))
        }
        return Docs.buildDocumentUri("com.android.externalstorage.documents", "primary:PSG/H3")
    }

    enum class Access { RESTORE, VERIFY, PICK }

    suspend fun reopen(c: Context) {
        if (available(c)) return
        val uri = tree(c) ?: return
        try {
            bind(c, uri, Access.RESTORE) {}
        }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: StudioFileCheck.Failure) { restoreError = e.message ?: CHANGED }
        catch (_: Exception) { restoreError = CHANGED }
    }

    suspend fun bind(c: Context, tree: Uri, access: Access, status: (String) -> Unit) {
        try {
            if (access != Access.PICK && !hasRead(c, tree)) throw StudioFileCheck.Failure(ACCESS)
            open(c, tree, access, status)
        } catch (_: SecurityException) {
            throw StudioFileCheck.Failure(ACCESS)
        } catch (_: java.io.FileNotFoundException) {
            throw StudioFileCheck.Failure("FastH3 folder or file missing. Select its current location.")
        }
    }

    private suspend fun open(c: Context, tree: Uri, access: Access, status: (String) -> Unit) {
        val job = currentCoroutineContext()
        require(tree.scheme == "content" && Docs.isTreeUri(tree)) { "Choose a local model folder." }
        val resolver = c.contentResolver
        val spec = ModelCatalog.MINIMAX_H3
        val parts = StreamStorage.parts(spec)
        val children = Docs.buildChildDocumentsUriUsingTree(tree, Docs.getTreeDocumentId(tree))
        val selection = StreamDocuments(parts)
        resolver.query(children, arrayOf(Docs.Document.COLUMN_DISPLAY_NAME, Docs.Document.COLUMN_DOCUMENT_ID),
            null, null, null)?.use { rows ->
            while (rows.moveToNext()) {
                job.ensureActive()
                selection.add(rows.getString(0), rows.getString(1))
            }
        } ?: throw StudioFileCheck.Failure("Cannot open the FastH3 folder. Select the local folder again.")
        val docs = selection.complete().mapValues { Docs.buildDocumentUriUsingTree(tree, it.value) }
        val prefs = prefs(c)
        val nextSlot = 1 - prefs.getInt("slot", 0)
        val next = LabShared.Session(c, File(c.noBackupFilesDir, "studio-shared/h3-" + nextSlot), names)
        val update = prefs.edit().putString("tree", tree.toString()).putInt("slot", nextSlot)
        try {
            names.forEachIndexed { i, name ->
                job.ensureActive()
                val uri = docs.getValue(name)
                val part = parts.single { it.name == name }
                val handle = resolver.openFileDescriptor(uri, "r")
                    ?: throw StudioFileCheck.Failure("Cannot read " + name + ". Select the local folder again.")
                next.files[i] = handle
                val start = next.snapshot(i)
                val prefix = uri.toString() + "|" + part.sha256 + "|"
                if (start.size != part.bytes) throw StudioFileCheck.Failure("Wrong file size for " + name)
                val stamp = if (access == Access.RESTORE && prefs.getString(name, null) == prefix + start.key()) start
                    else StudioFileCheck.verify(name, part.bytes, part.sha256, start, {
                        Os.lseek(handle.fileDescriptor, 0, OsConstants.SEEK_SET)
                        StudioVerifier.verify(c, handle, part.bytes) { bytes ->
                            job.ensureActive()
                            status("Checking " + name + " · " + bytes * 100 / part.bytes + "%")
                        }
                    }, { next.snapshot(i) })
                Os.lseek(handle.fileDescriptor, 0, OsConstants.SEEK_SET)
                next.stamps[i] = stamp.key()
                update.putString(name, prefix + stamp.key())
                val link = next.file(i)
                if (Files.isSymbolicLink(link.toPath())) Files.delete(link.toPath())
                Os.symlink("/proc/self/fd/" + handle.fd, link.path)
            }
            next.check()
            job.ensureActive()
            if (access == Access.PICK && !hasRead(c, tree))
                resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!hasRead(c, tree)) throw StudioFileCheck.Failure(ACCESS)
            check(update.commit()) { "Unable to remember H3 folder." }
            val old = active
            active = Link(next, tree, names.map { docs.getValue(it) })
            restoreError = null
            old?.session?.close()
            ModelCatalog.refreshInstalled(c)
        } finally {
            if (active?.session !== next) next.close()
        }
    }
}

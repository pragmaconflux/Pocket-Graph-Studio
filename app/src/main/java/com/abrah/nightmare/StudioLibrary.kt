package com.abrah.nightmare

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** A named snapshot is independent of the auto-saved working copy. */
internal class StudioLibrary(private val dir: File) {
    private fun file(name: String): File {
        require(name.length in 1..64 && name == name.trim() && name.any { it.isLetterOrDigit() } &&
            name.none { it in "/\\" || it.isISOControl() }) { "Use 1–64 characters including a letter or number, without slashes." }
        return File(dir, "$name.json")
    }

    // Keep old non-image saves private and intact across upgrades.
    private fun legacyClip(file: File) = runCatching {
        java.io.RandomAccessFile(file,"r").use { input ->
            val bytes = ByteArray(minOf(512L,input.length()).toInt())
            input.seek(input.length()-bytes.size)
            input.readFully(bytes)
            String(bytes, Charsets.UTF_8).contains("\"workflow\":\"wan-i2v\"")
        }
    }.getOrDefault(false)

    fun names(): List<String> = dir.listFiles().orEmpty().filter { it.isFile && it.extension == "json" && !legacyClip(it) }
        .sortedByDescending { it.lastModified() }.map { it.nameWithoutExtension }

    @Synchronized fun save(name: String, graph: StudioGraph, overwrite: Boolean) {
        val target = file(name)
        require(!target.exists() || (overwrite && !legacyClip(target))) { "This name is already in use." }
        val json = graph.json()
        require(json.length <= 4194304) { "This workflow exceeds 4 MB." }
        check(dir.isDirectory || dir.mkdirs()) { "Could not create workflow folder." }
        val temp = File.createTempFile("save", ".tmp", dir)
        try {
            temp.outputStream().use { it.write(json.toByteArray()); it.fd.sync() }
            Files.move(temp.toPath(),target.toPath(),ATOMIC_MOVE,REPLACE_EXISTING)
        } finally { temp.delete() }
    }
    @Synchronized fun rename(name:String,to:String) {
        val dest=file(to)
        require(!dest.exists()) { "Name already in use." }
        Files.move(file(name).toPath(),dest.toPath())
    }
    @Synchronized fun delete(name:String) { Files.delete(file(name).toPath()) }
    fun open(name: String): StudioGraph {
        val f=file(name)
        return StudioGraph.read(f.readText()).also { f.setLastModified(System.currentTimeMillis()) }
    }
}

package com.abrah.nightmare

/** Resolve provider aliases before opening any of the multi-gigabyte files. */
internal class StreamDocuments(private val parts: List<StreamPack.Part>) {
    private val ids = mutableMapOf<String, String>()

    fun add(label: String?, id: String?) {
        val part = parts.singleOrNull { label == it.name || label == it.original } ?: return
        val name = part.name
        if (id.isNullOrBlank()) throw StudioFileCheck.Failure(
            "Cannot open " + name + ". Select a local folder with readable files.")
        val prior = ids[name]
        if (prior == id) return
        if (prior != null) throw StudioFileCheck.Failure(
            "Multiple files match " + name + ". Choose a folder with one copy of each FastH3 file.")
        if (id in ids.values) throw StudioFileCheck.Failure(
            "The folder returned the same document for two FastH3 files. Select the local folder again.")
        ids[name] = id
    }

    fun complete(): Map<String, String> {
        parts.firstOrNull { it.name !in ids }?.let {
            throw StudioFileCheck.Failure("Missing " + it.name + ". Select the complete FastH3 folder.")
        }
        return ids.toMap()
    }
}

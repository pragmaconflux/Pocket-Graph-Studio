package com.abrah.nightmare

/** The two offline targets share weights and memory policy, but never DSP binaries. */
internal object PocketRuntime {
    val arches = setOf(75, 81)

    // Galaxy variants can report an -AC suffix or an extra description after the part number.
    fun normalizeSoc(raw: String): String {
        val soc = raw.trim().uppercase()
        val part = soc.substringBefore(' ').substringBefore('-')
        return when (part) {
            "SM8650", "SM8650P", "SM8850", "SM8850P" -> part
            else -> soc
        }
    }

    fun skel(arch: Int): String {
        require(arch in arches) { "This build includes Hexagon v75 and v81. Detected v$arch." }
        return "libggml-htp-v$arch.so"
    }

    fun libraries(arch: Int): List<String> {
        require(arch in arches) { "No offline runtime for Hexagon v$arch" }
        val base = "libQnnHtpV$arch"
        return listOf("libQnnHtp.so", "libQnnSystem.so", "$base.so", "${base}Stub.so", "${base}Skel.so")
    }
}

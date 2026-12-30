package com.abrah.nightmare

import org.junit.Assert.*
import org.junit.Test

class StreamDocumentsTest {
    private val files = StreamDocuments(listOf(
        StreamPack.Part("dit.gguf", "fast.gguf", 100),
        StreamPack.Part("vae.gguf", "vae.gguf", 5)
    ))

    @Test fun repeatedRowsAndAliasesMayIdentifyOneFile() {
        files.add(null, null)
        files.add("notes", "folder:1")
        files.add("dit.gguf", "folder:1")
        files.add("fast.gguf", "folder:1")
        files.add("vae.gguf", "folder:2")
        files.add("vae.gguf", "folder:2")
        assertEquals(mapOf("dit.gguf" to "folder:1", "vae.gguf" to "folder:2"), files.complete())
    }

    @Test fun distinctFilesForOnePartAreAmbiguous() {
        files.add("fast.gguf", "a")
        val error = assertThrows(StudioFileCheck.Failure::class.java) { files.add("dit.gguf", "b") }
        assertTrue(error.message!!.contains("Multiple files match dit.gguf"))
    }

    @Test fun cannotReuseOneDocumentForDifferentParts() {
        files.add("fast.gguf", "shared")
        assertThrows(StudioFileCheck.Failure::class.java) { files.add("vae.gguf", "shared") }
    }

    @Test fun missingAndUnreadableFilesHaveSpecificErrors() {
        for (id in listOf(null, "  ", "")) {
            assertThrows(StudioFileCheck.Failure::class.java) { files.add("fast.gguf", id) }
        }
        files.add("fast.gguf", "a")
        val error = assertThrows(StudioFileCheck.Failure::class.java) { files.complete() }
        assertTrue(error.message!!.contains("Missing vae.gguf"))
    }
}

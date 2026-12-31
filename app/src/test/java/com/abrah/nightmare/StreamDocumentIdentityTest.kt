package com.abrah.nightmare

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StreamDocumentIdentityTest {
    private val stamps = List(5) { "1:$it:2000:123:123" }

    @Test fun checksAllDocumentsAndStopsOnReplacement() {
        var calls = 0
        SharedH3.checkDocuments(stamps) { calls++; stamps[it] }
        assertEquals(5, calls)
        calls = 0
        val changed = assertThrows(StudioFileCheck.Failure::class.java) {
            SharedH3.checkDocuments(stamps) { calls++; if (it == 1) stamps[0] else stamps[it] }
        }
        assertEquals(2, calls)
        assertEquals(SharedH3.CHANGED, changed.message)
    }

    @Test fun providerFailuresArePrivateAndCancellationPropagates() {
        fun failure(read: (Int) -> String?) = assertThrows(StudioFileCheck.Failure::class.java) {
            SharedH3.checkDocuments(stamps, read)
        }.message
        assertEquals(SharedH3.CHANGED, failure { null })
        assertEquals(SharedH3.CHANGED, failure { throw java.io.IOException("private URI") })
        assertEquals(SharedH3.ACCESS, failure { throw SecurityException("private URI") })
        assertThrows(CancellationException::class.java) {
            SharedH3.checkDocuments(stamps) { throw CancellationException() }
        }
    }
}

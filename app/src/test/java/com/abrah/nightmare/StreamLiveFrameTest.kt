package com.abrah.nightmare

import android.graphics.Bitmap
import android.util.Base64
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamLiveFrameTest {
    private fun image(): String {
        val bytes = ByteArrayOutputStream()
        val source = Bitmap.createBitmap(769, 64, Bitmap.Config.ARGB_8888)
        check(source.compress(Bitmap.CompressFormat.JPEG, 90, bytes))
        source.recycle()
        return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
    }

    @Test fun staleFramesNeverReachThePlayer() {
        val data = image()
        for (stopAt in 1..3) {
            var calls = 0
            StreamLiveFrame.deliver(data, { ++calls < stopAt }) { fail("Stale preview") }
            assertEquals(stopAt, calls)
        }
    }

    @Test fun damagedFramesDoNotPreventTheNextValidPreview() {
        for (data in listOf("", "A", "YWJj", "A".repeat(2_000_001))) {
            StreamLiveFrame.deliver(data, { true }) { fail("Invalid preview") }
        }
        var sent = 0
        StreamLiveFrame.deliver(image(), { true }) {
            assertTrue(it.width in 1..384 && it.height in 1..384)
            sent++
            it.recycle()
        }
        assertEquals(1, sent)
    }
}

package com.abrah.nightmare

import android.graphics.Bitmap
import com.abrah.nightmare.npu.WanVideoNode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamPictureTest {
    @Test fun workingBitmapAndRetryPostersCanBeReleasedWithoutChangingTheLoop() {
        val frame = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888)
        frame.eraseColor(android.graphics.Color.RED)
        val thumb = ClipStore.thumb(frame)
        val endpoints = WanVideoNode.Endpoints()
        endpoints.capture(0, 1, frame)
        val old = listOf(endpoints.poster!!, endpoints.last!!)
        frame.eraseColor(android.graphics.Color.BLUE)
        endpoints.capture(0, 2, frame)
        assertTrue(old.all { it.isRecycled })
        val cancelled = endpoints.poster!!
        endpoints.close()
        assertTrue(cancelled.isRecycled)
        val pair = WanVideoNode.Endpoints().use {
            it.capture(0, 2, frame)
            frame.eraseColor(android.graphics.Color.GREEN)
            it.capture(1, 2, frame)
            it.take()
        }
        frame.recycle()
        assertEquals(android.graphics.Color.RED, thumb.getPixel(0, 0))
        assertEquals(android.graphics.Color.BLUE, pair.first.getPixel(0, 0))
        assertEquals(android.graphics.Color.GREEN, pair.second.getPixel(0, 0))
        listOf(thumb, pair.first, pair.second).forEach { it.recycle() }
    }

    private val first = StreamDraft(input = ClipInput.FIRST, picture = "content://media/external/images/media/1")

    @Test fun checksGalleryAndDocumentImagesWithoutReadingTextInputs() {
        val bytes = ByteArrayOutputStream()
        val image = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        image.recycle()
        var reads = 0
        val ref = first.copy(input = ClipInput.REFERENCE, picture = "content://documents/document/2")
        for (draft in listOf(first, ref, StreamDraft())) {
            val info = StreamPicture.checkInput(draft) { reads++; ByteArrayInputStream(bytes.toByteArray()) }
            assertEquals(if (draft.input == ClipInput.TEXT) null else StreamPicture.Info(16, 16, PocketPack.digest(bytes.toByteArray().inputStream())), info)
        }
        assertEquals(2, reads)
    }

    @Test fun detectsSameSizePictureReplacementAndKeepsTheProbeBounded() {
        fun picture(colour: Int): ByteArray {
            val image = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            image.eraseColor(colour)
            val out = ByteArrayOutputStream()
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out))
            image.recycle()
            return out.toByteArray() + ByteArray(StreamPicture.MAX_HEADER + 1)
        }
        val red = picture(android.graphics.Color.RED)
        val blue = picture(android.graphics.Color.BLUE)
        val source = red.inputStream()
        val chosen = requireNotNull(StreamPicture.checkInput(first) { source })
        assertTrue(source.available() >= red.size - StreamPicture.MAX_HEADER)
        assertEquals(chosen, StreamPicture.checkInput(first, chosen) { red.inputStream() })
        val failure = assertThrows(IllegalStateException::class.java) {
            StreamPicture.checkInput(first, chosen) { blue.inputStream() }
        }
        assertTrue(failure.message!!.contains("changed"))
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            StreamPicture.checkInput(first, chosen) { throw kotlinx.coroutines.CancellationException() }
        }
    }

    @Test fun boundsThumbnailAndDecodesRealPng() {
        assertEquals(384 to 216, StreamPicture.previewSize(1920, 1080))
        assertEquals(216 to 384, StreamPicture.previewSize(1080, 1920))
        assertEquals(1 to 384, StreamPicture.previewSize(1, Int.MAX_VALUE))
        assertEquals(24 to 32, StreamPicture.previewSize(24, 32))
        assertNull(StreamPicture.thumbnail { throw SecurityException("document gone") })
        val bytes = ByteArrayOutputStream()
        val original = Bitmap.createBitmap(512, 768, Bitmap.Config.ARGB_8888)
        original.eraseColor(android.graphics.Color.BLUE)
        assertTrue(original.compress(Bitmap.CompressFormat.PNG, 100, bytes))
        original.recycle()
        val actual = requireNotNull(StreamPicture.thumbnail {
            android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes.toByteArray()))
        })
        assertEquals(512 to 768, actual.width to actual.height)
        assertEquals(256 to 384, actual.bitmap.width to actual.bitmap.height)
        assertEquals(android.graphics.Color.BLUE, actual.bitmap.getPixel(1, 1))
        actual.bitmap.recycle()
    }

    @Test fun packedUploadPreservesEveryColourAndAlphaAcrossRows() {
        val w = 257
        val h = 3
        val data = ByteArray(w * h * 3) { it.toByte() }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val scratch = IntArray(w * h)
        com.abrah.nightmare.npu.WanVideoNode.uploadRgb(data, scratch, bitmap)
        for (i in scratch.indices) {
            val expected = android.graphics.Color.rgb(3*i and 255, (3*i+1) and 255, (3*i+2) and 255)
            assertEquals(expected, bitmap.getPixel(i % w, i / w))
        }
        assertThrows(IllegalArgumentException::class.java) {
            com.abrah.nightmare.npu.WanVideoNode.uploadRgb(data.copyOf(10), scratch, bitmap)
        }
        bitmap.recycle()
    }

    @Test fun boundedScratchMatchesSingleUploadIncludingPartialFinalStrip() {
        val wan = com.abrah.nightmare.npu.WanVideoNode
        val w = 1152
        val h = 641
        assertEquals(384 * 384, wan.uploadCapacity(384, 384))
        val small = IntArray(wan.uploadCapacity(w, h))
        assertTrue(small.size <= 160 * 1024 && h % (small.size / w) != 0)
        val data = kotlin.random.Random(123).nextBytes(w * h * 3)
        val a = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            wan.uploadRgb(data, IntArray(w * h), a)
            wan.uploadRgb(data, small, b)
            assertTrue(a.sameAs(b))
            assertThrows(IllegalArgumentException::class.java) { wan.uploadRgb(data, IntArray(w - 1), b) }
        } finally {
            a.recycle()
            b.recycle()
        }
    }

    @Test fun midpointScratchDoesNotChangeUploadedFramesOrRewinds() {
        val raw = java.io.File.createTempFile("midpoint", ".nmv")
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        try {
            raw.writeBytes(ByteArray(20) + ByteArray(12) { 30 } + ByteArray(12) { 90 })
            java.io.RandomAccessFile(raw, "r").use { input ->
                input.seek(20)
                val reader = WanVideoNode.FrameReader(input, WanVideoNode.FrameHeader(2, 2, 2, 24))
                val rgb = ByteArray(12)
                val pixels = IntArray(4)
                repeat(2) {
                    reader.read(0, rgb)
                    WanVideoNode.uploadRgb(rgb, pixels, bitmap)
                    rgb.fill(60)
                    assertEquals(30, bitmap.getPixel(0, 0) and 255)
                    WanVideoNode.uploadRgb(rgb, pixels, bitmap)
                    reader.read(1, rgb)
                    assertEquals(60, bitmap.getPixel(0, 0) and 255)
                    WanVideoNode.uploadRgb(rgb, pixels, bitmap)
                    assertEquals(90, bitmap.getPixel(0, 0) and 255)
                }
            }
        } finally {
            bitmap.recycle()
            raw.delete()
        }
    }

    @Test fun sequentialStripsDoNotReadIntoTheNextFrame() {
        val wan = com.abrah.nightmare.npu.WanVideoNode
        val w = 832
        val h = 481
        val raw = java.io.File.createTempFile("strips-", ".nmv")
        val a = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val frames = List(2) { kotlin.random.Random(it).nextBytes(w * h * 3) }
            raw.outputStream().use { out ->
                out.write(wan.nmvHeader(w, h, 2, 24))
                frames.forEach { out.write(it) }
            }
            java.io.RandomAccessFile(raw, "r").use { file ->
                val header = wan.readFrameHeader(file)
                val reader = com.abrah.nightmare.npu.WanVideoNode.FrameReader(file, header)
                val hash = com.abrah.nightmare.npu.WanVideoNode.FrameDigest(header)
                val expected = raw.inputStream().use { PocketPack.digest(it) }
                val pixels = IntArray(wan.uploadCapacity(w, h))
                val rgb = ByteArray(3 * pixels.size)
                assertTrue(rgb.size <= 480 * 1024)
                for (i in listOf(0, 1, 0, 1)) {
                    wan.uploadRgb(frames[i], pixels, a)
                    reader.upload(i, rgb, pixels, b, hash)
                    if (i == 1) assertEquals(expected, hash.finish())
                    assertEquals(20L + (i + 1L) * frames[i].size, file.filePointer)
                    assertTrue(a.sameAs(b))
                }
            }
        } finally {
            raw.delete()
            a.recycle()
            b.recycle()
        }
    }

    @Test fun mapsProviderFailuresWithoutLeakingPaths() {
        fun reason(open: () -> java.io.InputStream?): String =
            runCatching { StreamPicture.checkInput(first) { open() } }.exceptionOrNull()!!.message!!
        assertTrue(reason { throw SecurityException("secret") }.contains("expired"))
        assertFalse(reason { throw UnsupportedOperationException("secret") }.contains("secret"))
        assertTrue(reason { null }.contains("unavailable"))
        assertTrue(reason { throw IllegalStateException("secret") }.contains("unavailable"))
        assertFalse(reason { throw IllegalArgumentException("secret") }.contains("secret"))
        assertFalse(reason { throw IOException("secret") }.contains("secret"))
        assertTrue(reason { ByteArrayInputStream("not an image".toByteArray()) }.contains("Unreadable"))
        assertTrue(runCatching {
            StreamPicture.checkInput(first.copy(picture = "https://invalid.example/")) { fail(); null }
        }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun headerReadHasAnAbsoluteLimitIncludingSkippedBytes() {
        val input = ByteArrayInputStream(ByteArray(StreamPicture.MAX_HEADER + 10))
        val prefix = StreamPicture.Prefix(input)
        assertEquals(0, prefix.read())
        assertEquals(StreamPicture.MAX_HEADER - 1L, prefix.skip(Long.MAX_VALUE))
        assertEquals(-1, prefix.read(ByteArray(1)))
        assertEquals(10, input.available())
    }
}

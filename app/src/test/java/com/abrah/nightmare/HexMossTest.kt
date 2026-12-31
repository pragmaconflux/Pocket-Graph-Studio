package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** ⭐ GitHub #211 and #209: MOSS on the 8 Gen 1 route, its 4-pixel grid and its step previews ([MossGrid], [MossPreview]). */
@RunWith(RobolectricTestRunner::class)
class HexMossTest {

    @Test fun compactScratchMatchesOriginalGridFilter() {
        // Captured before scratch reuse, including lines shorter than the kernel.
        val hashes = mapOf(1 to -141249681, 7 to -1842066117, 31 to 867333923, 65 to 417618296,
            256 to 1439391428, 1024 to -1631233509, 1408 to 1324054480)
        for ((width, expected) in hashes) {
            val height = if (width < 256) width + 4 else width
            val rng = java.util.Random(23)
            val data = FloatArray(width * height) { rng.nextFloat() * 255f }
            MossGrid.clean(data, width, height)
            org.junit.Assert.assertEquals("width=$width", expected, data.contentHashCode())
        }
    }

    private val w = 256
    private val h = 320

    /** A soft picture: a ramp, a slow wave and a hard edge. */
    private fun picture() = FloatArray(w * h) { i ->
        val x = i % w
        val y = i / w
        90f + 60f * x / w + 20f * cos(2 * PI * y / 90).toFloat() + (if (x > 170) 25f else 0f)
    }

    private fun off(a: FloatArray, b: FloatArray, keep: (Int) -> Boolean): Double {
        var s = 0.0
        var n = 0
        for (i in a.indices) if (keep(i)) { s += (a[i] - b[i]).toDouble().let { it * it }; n++ }
        return sqrt(s / n)
    }

    @Test
    fun theFourPixelGridGoesAndThePictureStays() {
        val clean = picture()
        val grid = FloatArray(w * h) { i -> clean[i] + 5f * cos(PI * (i % w) / 2).toFloat() + 5f * cos(PI * (i / w) / 2 + 0.8).toFloat() }
        // ⚠ Away from the borders and the edge, where the average is over the grid alone.
        val inside = { i: Int -> i % w in 40..130 && i / w in 40..h - 40 }
        assertTrue(off(grid, clean, inside) > 4.5)
        val a = grid.copyOf()
        MossGrid.clean(a, w, h)
        assertTrue("left ${off(a, clean, inside)}", off(a, clean, inside) < 0.6)
        // ⭐ A picture without the grid comes back as it was, its hard edge too.
        val b = clean.copyOf()
        MossGrid.clean(b, w, h)
        assertTrue("changed ${off(b, clean) { true }}", off(b, clean) { true } < 0.6)
    }

    /** ⚠ Detail of another period is not a grid of 4. */
    @Test
    fun otherDetailStays() {
        val a = FloatArray(w * h) { i -> 120f + 20f * cos(2 * PI * (i % w) / 5.3).toFloat() }
        val b = a.copyOf()
        MossGrid.clean(b, w, h)
        assertTrue(off(a, b) { it % w in 40..w - 40 } < 1.0)
    }

    @Test
    fun onlyThatRoutesPicturesTakeIt() {
        assertTrue(MossGrid.appliesTo(Family.MOSS, hexAnima = true))
        assertFalse("our own NPU route", MossGrid.appliesTo(Family.MOSS, hexAnima = false))
        assertFalse("Anima there has no such grid", MossGrid.appliesTo(Family.ANIMA_DIT, hexAnima = true))
    }

    private val map: MossPreview.Map by lazy {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        MossPreview.parse(ctx.assets.open("hexanima/preview_moss.map").use { it.readBytes() })
    }

    private fun estimate(h: Int, w: Int, c: Int, step: Int, v: Float = 0f): ByteArray =
        ByteBuffer.allocate(16 + 4 * c * h * w).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(h); putInt(w); putInt(c); putInt(step)
            repeat(c * h * w) { putFloat(v) }
        }.array()

    @Test
    fun theRunnersEstimateBecomesAPicture() {
        assertEquals(32, map.channels)
        assertEquals(2, map.block)
        val (px, width) = MossPreview.pixels(map, estimate(96, 64, 32, 0))!!
        assertEquals("512x768 at a quarter", 128, width)
        assertEquals(128 * 192, px.size)
        // An empty latent is the map's own bias: one mid grey-ish colour, never black.
        assertTrue(px.all { (it ushr 24) == 255 && abs((it and 255) - (px[0] and 255)) <= 40 && (it and 255) in 40..215 })
    }

    /** ⚠ Half a file, or another model's, is no preview and never a crash. */
    @Test
    fun aFileThatIsNotOursIsSkipped() {
        assertNull(MossPreview.pixels(map, ByteArray(8)))
        assertNull(MossPreview.pixels(map, estimate(96, 64, 16, 0)))
        assertNull(MossPreview.pixels(map, estimate(96, 64, 32, 0).copyOf(5000)))
    }

    @Test fun previewMatchesOriginalPixels() {
        for ((w, hash) in mapOf(1 to 412381769, 7 to 674067665, 64 to -35535003, 89 to -127915208, 128 to 2140949682)) {
            val data = estimate(w+3, w, 32, 1)
            val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            b.position(16)
            val rng = java.util.Random(37)
            while (b.hasRemaining()) b.putFloat(rng.nextFloat()*2f-1f)
            assertEquals(hash, checkNotNull(MossPreview.pixels(map, data)).first.contentHashCode())
        }
    }

    @Test fun previewSkipsStaleAndIncompleteFiles() {
        val f = File.createTempFile("moss-preview", ".raw")
        try {
            val valid = estimate(9, 11, 32, 4)
            for (size in listOf(0, 15, 16, valid.size-1, valid.size+1)) {
                f.writeBytes(valid.copyOf(size))
                assertNull(MossPreview.readNew(f, map, 3))
            }
            f.writeBytes(valid)
            assertNull(MossPreview.readNew(f, map, 4))
            assertArrayEquals(valid, MossPreview.readNew(f, map, 3))
        } finally { f.delete() }
    }

    @Test
    fun eachStepShowsOnceAndNeverTheLastPictures() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        MossPreview.load(ctx)
        val f = File(ctx.cacheDir, "preview.raw")
        MossPreview.file = f
        try {
            f.writeBytes(estimate(16, 16, 32, 7))
            MossPreview.begin()
            assertNull("the last picture's estimate is gone", MossPreview.frame())
            f.writeBytes(estimate(16, 16, 32, 0))
            assertNotNull(MossPreview.frame())
            assertNull("the same step again", MossPreview.frame())
            f.writeBytes(estimate(16, 16, 32, 1))
            assertNotNull(MossPreview.frame())
        } finally {
            MossPreview.file = null
            f.delete()
        }
    }
}

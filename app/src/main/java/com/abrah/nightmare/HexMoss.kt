package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐ GitHub #211: the 4-pixel grid MOSS leaves on the 8 Gen 1 route ([HexAnima.mossEnv]), taken out of the finished picture.
 * A port of HexAnima's `DeGrid.java` (ayanoby, MIT, commit 11bf83c0, their 1.4.0).
 *
 * The lines have a period of exactly 4 px, across and down, and come with the latent, not from the decoder. For each axis: the
 * high frequencies, shifted so that period becomes a constant, averaged over a long window (what stays is the grid's own
 * strength there), shifted back and subtracted. Nothing else has so narrow a spectrum, so detail and smooth areas stay.
 *
 * ⭐ Measured 2026-12-22 (the period-4 peak over its neighbours, down / across; 1 = no grid): the reporter's picture 3.47 / 2.94,
 * filtered 1.53 / 1.47. Our own NPU route's MOSS pictures are 1.04 to 1.56 with a strength of 0.1 of 255, so only that route's
 * pictures take it ([appliesTo]).
 */
object MossGrid {
    private const val ALONG = 64
    private const val ACROSS = 31
    private const val HIGH_PASS = 8
    private const val CAP = 14f
    private val COS = floatArrayOf(1f, 0f, -1f, 0f)
    private val SIN = floatArrayOf(0f, 1f, 0f, -1f)

    fun appliesTo(family: Family, hexAnima: Boolean = BackendProcess.launchedHexAnima): Boolean = hexAnima && family == Family.MOSS

    /** ⚠ Blocking, about a second at 1024x1024: three channels on three threads. */
    fun clean(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val ch = Array(3) { c -> FloatArray(w * h) { ((px[it] shr (16 - 8 * c)) and 255).toFloat() } }
        ch.map { a -> Thread { clean(a, w, h) }.apply { start() } }.forEach { it.join() }
        for (i in px.indices) px[i] = (0xFF shl 24) or (byte(ch[0][i]) shl 16) or (byte(ch[1][i]) shl 8) or byte(ch[2][i])
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun byte(v: Float): Int = Math.round(v).coerceIn(0, 255)

    /** ⚠ Pure: one channel, 0..255, in place. */
    internal fun clean(a: FloatArray, w: Int, h: Int) {
        val n = w * h
        // The first pass uses q as scratch and p as the high-pass baseline.
        // Once the residual is known, both buffers hold the grid components.
        val p = FloatArray(n)
        val q = FloatArray(n)
        val line = FloatArray(maxOf(w, h * BAND))
        val sums = DoubleArray(BAND)
        val level = FloatArray(n)
        // ⚠ The correction fades out beside pure black and pure white, where the picture is clipped and holds no grid.
        box(a, q, w, h, HIGH_PASS, true, line, sums)
        box(q, level, w, h, HIGH_PASS, false, line, sums)
        for (down in booleanArrayOf(true, false)) {
            // The vertical average in q is still intact on the first iteration.
            if (!down) box(a, q, w, h, HIGH_PASS, false, line, sums)
            box(q, p, w, h, HIGH_PASS, down, line, sums)
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val k = (if (down) y else x) and 3
                val v = a[i] - p[i]
                p[i] = v * COS[k]
                q[i] = v * SIN[k]
            }
            for (z in arrayOf(p, q)) {
                box(z, z, w, h, ALONG, down, line, sums)
                box(z, z, w, h, ACROSS, !down, line, sums)
            }
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val k = (if (down) y else x) and 3
                val grid = (2f * (p[i] * COS[k] + q[i] * SIN[k])).coerceIn(-CAP, CAP)
                a[i] -= grid * minOf((level[i] - 3f) / 10f, (252f - level[i]) / 10f).coerceIn(0f, 1f)
            }
        }
    }

    private const val BAND = 32

    /** Preserve the running-sum order and float subtraction of the original filter.
     * Vertical passes visit adjacent columns together to avoid striding through a
     * full frame for every column. Snapshot only the band being overwritten. */
    private fun box(src: FloatArray, dst: FloatArray, w: Int, h: Int, n: Int, down: Boolean,
                    scratch: FloatArray, sums: DoubleArray) {
        val r = n / 2
        if (!down) {
            for (y in 0 until h) {
                val base = y * w
                src.copyInto(scratch, 0, base, base + w)
                var sum = 0.0
                for (k in -r until n-r) sum += scratch[k.coerceIn(0, w-1)]
                for (i in 0 until w) {
                    dst[base+i] = (sum/n).toFloat()
                    sum += scratch[minOf(w-1, i-r+n)] - scratch[maxOf(0, i-r)]
                }
            }
            return
        }
        for (x in 0 until w step BAND) {
            val count = minOf(BAND, w-x)
            val inPlace = src === dst
            val input = if (inPlace) scratch else src
            val stride = if (inPlace) BAND else w
            val start = if (inPlace) 0 else x
            if (inPlace) for (y in 0 until h) {
                val base = y*w+x
                src.copyInto(scratch, y*BAND, base, base+count)
            }
            sums.fill(0.0)
            for (k in -r until n-r) {
                val row = start + k.coerceIn(0, h-1)*stride
                for (j in 0 until count) sums[j] += input[row+j].toDouble()
            }
            for (y in 0 until h) {
                val add = start + minOf(h-1, y-r+n)*stride
                val drop = start + maxOf(0, y-r)*stride
                val out = y*w+x
                for (j in 0 until count) {
                    dst[out+j] = (sums[j]/n).toFloat()
                    sums[j] += (input[add+j] - input[drop+j]).toDouble()
                }
            }
        }
    }
}

/**
 * ⭐ GitHub #209: the picture forming on the same route. `mossrun` writes its estimate of the finished latent after every step
 * (`MOSS_PREVIEW`: int32 height, width, channels, step, then fp32 channels x height x width), and HexAnima's fitted linear map
 * (`assets/hexanima/preview_moss.map`, their `Preview.java`, ayanoby, MIT) turns each latent pixel into 2x2 pixels: no decoder
 * runs, a few milliseconds. ⚠ Engine `dit/191` passes the path on; an older one clears it, and then there is no file and no preview.
 */
object MossPreview {
    internal class Map(val channels: Int, val block: Int, val blurs: Int, val weights: FloatArray, val bias: FloatArray)

    /** Where the running launch writes ([HexAnima.mossEnv]); null off the route. */
    @Volatile
    internal var file: File? = null

    @Volatile
    private var map: Map? = null
    private var seen = 0

    fun load(context: Context) {
        if (map == null) map = runCatching { context.assets.open("hexanima/preview_moss.map").use { parse(it.readBytes()) } }.getOrNull()
    }

    /** ⚠ Before each picture: the last one's estimate must not show as this one's first step. */
    fun begin() {
        file?.delete()
        seen = -1
    }

    /** This step's JPEG, or null when nothing new was written. */
    fun frame(): ByteArray? {
        val f = file?.takeIf { it.isFile } ?: return null
        val m = map ?: return null
        val bytes = runCatching { readNew(f, m, seen) }.getOrNull() ?: return null
        val step = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
        val (px, w) = pixels(m, bytes) ?: return null
        seen = step
        val bmp = Bitmap.createBitmap(px, w, px.size / w, Bitmap.Config.ARGB_8888)
        return java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it); bmp.recycle() }.toByteArray()
    }

    // Polling often sees the same step. Validate size and identity on the same
    // open file before allocating a full buffer. A short write can be retried.
    internal fun readNew(file: File, m: Map, previous: Int): ByteArray? =
        java.io.RandomAccessFile(file, "r").use { input ->
            val header = ByteArray(16)
            if (input.length() < header.size) return null
            input.readFully(header)
            val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val h = b.int
            val w = b.int
            val c = b.int
            if (b.int == previous || h !in 1..1024 || w !in 1..1024 || c != m.channels) return null
            val length = 16L + 4L*c*h*w
            if (input.length() != length || length > Int.MAX_VALUE) return null
            val data = header.copyOf(length.toInt())
            input.readFully(data, 16, data.size - 16)
            input.seek(0)
            input.readFully(header)
            if (input.length() != length || header.indices.any { header[it] != data[it] }) null else data
        }

    internal fun parse(all: ByteArray): Map {
        val b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN)
        val c = b.int
        val block = b.int
        val blurs = b.int
        val k = 3 * block * block
        return Map(c, block, blurs, FloatArray(c * k) { b.float }, FloatArray(k) { b.float })
    }

    /** ⚠ Pure: the file's picture and its width; null when the header and the length disagree (another model, half a file). */
    internal fun pixels(m: Map, bytes: ByteArray): Pair<IntArray, Int>? {
        if (bytes.size < 16) return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val h = b.int
        val w = b.int
        val c = b.int
        b.int
        if (c != m.channels || h !in 1..1024 || w !in 1..1024 || bytes.size.toLong() != 16L + 4L * c * h * w) return null
        val n = h * w
        val z = b.asFloatBuffer()
        val k = 3 * m.block * m.block
        val outW = w * m.block
        val px = IntArray(outW * h * m.block)
        val acc = FloatArray(k)
        for (t in 0 until n) {
            m.bias.copyInto(acc)
            for (ch in 0 until c) {
                val v = z[ch * n + t]
                for (j in 0 until k) acc[j] += v * m.weights[ch * k + j]
            }
            for (py in 0 until m.block) for (bx in 0 until m.block) {
                val j = (py * m.block + bx) * 3
                px[(t / w * m.block + py) * outW + t % w * m.block + bx] =
                    (0xFF shl 24) or (byte(acc[j]) shl 16) or (byte(acc[j + 1]) shl 8) or byte(acc[j + 2])
            }
        }
        // The fit's own 2x2 blocks would show as a grid: [1 2 1] passes hide them.
        if (m.blurs > 0) {
            val tmp = IntArray(px.size)
            repeat(m.blurs) { blur(px, outW, h * m.block, tmp) }
        }
        return px to outW
    }

    private fun byte(v: Float): Int = Math.round((v + 1f) * 127.5f).coerceIn(0, 255)

    private fun blur(px: IntArray, w: Int, h: Int, tmp: IntArray) {
        for (y in 0 until h) for (x in 0 until w) {
            tmp[y * w + x] = mix(px[y * w + maxOf(x - 1, 0)], px[y * w + x], px[y * w + minOf(x + 1, w - 1)])
        }
        for (y in 0 until h) for (x in 0 until w) {
            px[y * w + x] = mix(tmp[maxOf(y - 1, 0) * w + x], tmp[y * w + x], tmp[minOf(y + 1, h - 1) * w + x])
        }
    }

    private fun mix(a: Int, b: Int, c: Int): Int {
        fun one(shift: Int) = (((a shr shift) and 255) + 2 * ((b shr shift) and 255) + ((c shr shift) and 255) + 2) shr 2
        return (0xFF shl 24) or (one(16) shl 16) or (one(8) shl 8) or one(0)
    }
}

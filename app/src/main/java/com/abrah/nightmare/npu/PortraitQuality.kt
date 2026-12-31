package com.abrah.nightmare.npu

import kotlin.math.*
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Separable Catmull-Rom resize. Reuse the row buffers across all frames.
 * Clamp each channel to its two neighbours to avoid bright/dark outlines. */
internal class PortraitResize(val w: Int = 288, val h: Int = 512, parallel: Boolean = false,
                              val width: Int = w * 5 / 2, val height: Int = h * 5 / 2) : AutoCloseable {
    init { require(w > 0 && h > 0 && width >= w && height >= h) }
    // The native writer needs just the axis tables. Create the large
    // fallback buffers and executor only when the Kotlin path is used.
    private val pool = lazy(LazyThreadSafetyMode.NONE) {
        if (parallel) Executors.newFixedThreadPool(3) else null
    }
    private var closed = false

    override fun close() {
        closed = true
        if (pool.isInitialized()) pool.value?.shutdown()
    }

    private class Axis(size: Int, target: Int, zoom: Double) {
        val taps = IntArray(target * 8)
        init {
            repeat(target) { i ->
                val pos = if (zoom == target.toDouble() / size) (i + 0.5) * size / target - 0.5
                    else (i + 0.5 - target * 0.5) / zoom + size * 0.5 - 0.5
                val base = floor(pos).toInt()
                val t = pos - base
                val j = i * 8
                for (k in 0..3) taps[j + k] = (base + k - 1).coerceIn(0, size - 1)
                taps[j+4] = (-128 * t * (1-t) * (1-t)).roundToInt()
                taps[j+5] = (256 * (1 - 2.5*t*t + 1.5*t*t*t)).roundToInt()
                taps[j+7] = (-128 * t*t * (1-t)).roundToInt()
                taps[j+6] = 256 - taps[j+4] - taps[j+5] - taps[j+7]
            }
        }
    }
    // Use one magnification for both axes. Center crop only the extra edge.
    private val zoom = max(width.toDouble() / w, height.toDouble() / h)
    private val x = Axis(w, width, zoom).taps
    private val y = Axis(h, height, zoom).taps
    private val bands by lazy(LazyThreadSafetyMode.NONE) { Array(if (parallel) 4 else 1) { Band() } }
    val output by lazy(LazyThreadSafetyMode.NONE) { IntArray(width * height) }

    private fun channel(a: Int, b: Int, c: Int, d: Int, wa: Int, wb: Int, wc: Int, wd: Int): Int {
        val l = b and 255
        val r = c and 255
        val v = ((a and 255)*wa + l*wb + r*wc + (d and 255)*wd + 128) shr 8
        // Same inclusive bounds as coerceIn. Min/max avoids range checks
        // and conditional branches on each changing channel in both passes.
        return max(min(l, r), min(v, max(l, r)))
    }

    private fun mix(a: Int, b: Int, c: Int, d: Int, t: IntArray, j: Int): Int {
        val wa = t[j+4]
        val wb = t[j+5]
        val wc = t[j+6]
        val wd = t[j+7]
        return (255 shl 24) or
            (channel(a ushr 16,b ushr 16,c ushr 16,d ushr 16,wa,wb,wc,wd) shl 16) or
            (channel(a ushr 8,b ushr 8,c ushr 8,d ushr 8,wa,wb,wc,wd) shl 8) or
            channel(a,b,c,d,wa,wb,wc,wd)
    }

    fun scaleInto(rgb: ByteArray, bitmap: android.graphics.Bitmap): Boolean =
        !closed && bitmap.width == width && bitmap.height == height &&
            com.abrah.nightmare.StudioPixels.resize(bitmap, rgb, w, h, x, y)

    fun scale(src: IntArray): IntArray {
        require(src.size == w*h)
        check(!closed)
        val workers = pool.value
        val writers = bands
        val dest = output
        if (workers == null) {
            writers[0].run(src, dest, 0, height)
        } else {
            val tasks = (0..2).map { i ->
                workers.submit(Callable { writers[i].run(src, dest, height*i/4, height*(i+1)/4) })
            }
            writers[3].run(src, dest, height*3/4, height)
            tasks.forEach { it.get() }
        }
        return dest
    }

    // Each worker needs at most four adjacent source rows. Keep them local
    // and emit output immediately without a frame-wide horizontal pass.
    private inner class Band {
        private val rows = IntArray(width*4)
        private val cached = IntArray(4)

        private fun row(src: IntArray, r: Int): Int {
            val slot = r and 3
            val offset = slot*width
            if (cached[slot] != r) {
                val base = r*w
                for (i in 0 until width) {
                    val j = i*8
                    rows[offset+i] = mix(src[base+x[j]], src[base+x[j+1]], src[base+x[j+2]], src[base+x[j+3]], x, j)
                }
                cached[slot] = r
            }
            return offset
        }

        fun run(src: IntArray, dest: IntArray, start: Int, end: Int) {
            cached.fill(-1)
            for (r in start until end) {
                val j = r*8
                val a = row(src, y[j])
                val b = row(src, y[j+1])
                val c = row(src, y[j+2])
                val d = row(src, y[j+3])
                for (i in 0 until width) {
                    dest[r*width+i] = mix(rows[a+i], rows[b+i], rows[c+i], rows[d+i], y, j)
                }
            }
        }
    }
}

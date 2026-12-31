package com.abrah.nightmare.api

import android.graphics.Bitmap

/**
 * A Studio preview or post-processing pass needs its own pixels even if the
 * graph cache keeps the original. Only opaque standard RGB has a lossless
 * shortcut here. Translucent pixels can round differently through PNG.
 */
internal fun copyStudioFrame(source: Bitmap): Bitmap? {
    if (source.isRecycled || source.config != Bitmap.Config.ARGB_8888 ||
        source.colorSpace?.isSrgb != true) return null
    if (source.hasAlpha()) {
        // Some decoders flag all RGBA files as transparent, even with solid alpha.
        val width = source.width
        val rows = minOf(16, source.height)
        val block = IntArray(width * rows)
        for (top in 0 until source.height step rows) {
            val count = minOf(rows, source.height - top)
            source.getPixels(block, 0, width, 0, top, width, count)
            for (i in 0 until count * width) if (block[i] ushr 24 != 255) return null
        }
    }
    return source.copy(Bitmap.Config.ARGB_8888, false)
}

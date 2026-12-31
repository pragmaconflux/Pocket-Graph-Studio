package com.abrah.nightmare

internal object StreamLiveFrame {
    fun deliver(encoded: String, active: () -> Boolean, send: (android.graphics.Bitmap) -> Unit) {
        if (encoded.isEmpty() || encoded.length > 2_000_000 || !active()) return
        try {
            val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
            val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (!active() || options.outWidth !in 1..4096 || options.outHeight !in 1..4096) return
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (maxOf(options.outWidth, options.outHeight) > 384 * options.inSampleSize)
                options.inSampleSize *= 2
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { frame ->
                if (active()) send(frame) else frame.recycle()
            }
        } catch (_: IllegalArgumentException) { /* An invalid preview must not break a render. */ }
    }
}

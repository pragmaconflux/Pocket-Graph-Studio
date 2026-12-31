package com.abrah.nightmare

import android.graphics.Bitmap
import java.nio.FloatBuffer

internal object StudioPixels{
    private val available by lazy{runCatching{System.loadLibrary("pocketpixels")}.isSuccess}
    private external fun copy(bitmap:Bitmap,buffer:FloatBuffer,output:Boolean):Boolean
    private external fun resizeRgb(bitmap: Bitmap, rgb: ByteArray, w: Int, h: Int, x: IntArray, y: IntArray): Boolean
    fun resize(bitmap: Bitmap, rgb: ByteArray, w: Int, h: Int, x: IntArray, y: IntArray): Boolean {
        if (!available || !bitmap.isMutable || bitmap.config != Bitmap.Config.ARGB_8888) return false
        return try {
            resizeRgb(bitmap, rgb, w, h, x, y)
        } catch (_: UnsatisfiedLinkError) {
            false // Packages built with an older, copy-only library.
        }
    }

    fun transfer(b:Bitmap,buffer:FloatBuffer,output:Boolean):Boolean =
        available && buffer.isDirect && b.config==Bitmap.Config.ARGB_8888 && copy(b,buffer,output)
}


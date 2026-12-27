package com.abrah.nightmare

import android.graphics.Bitmap
import java.nio.FloatBuffer

internal object StudioPixels{
    private val available by lazy{runCatching{System.loadLibrary("pocketpixels")}.isSuccess}
    private external fun copy(bitmap:Bitmap,buffer:FloatBuffer,output:Boolean):Boolean
    fun transfer(b:Bitmap,buffer:FloatBuffer,output:Boolean):Boolean =
        available && buffer.isDirect && b.config==Bitmap.Config.ARGB_8888 && copy(b,buffer,output)
}


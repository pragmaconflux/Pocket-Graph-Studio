package com.abrah.nightmare.api

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import com.abrah.nightmare.ImageStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioFrameTest {
    @Test fun opaqueFramesMatchPngAndAreIsolatedFromTheCache() {
        for (alphaFlag in listOf(true, false)) {
            val original = Bitmap.createBitmap(529, 513, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(529*513) { (it * 374761393) or 0xff000000.toInt() }
            original.setPixels(pixels, 0, 529, 0, 0, 529, 513)
            original.setHasAlpha(alphaFlag)
            val png = ImageStore.encodePng(original)
            val legacy = BitmapFactory.decodeByteArray(png, 0, png.size)
            val frame = checkNotNull(copyStudioFrame(original))
            assertFalse(frame.isMutable)
            assertNotSame(frame, original)
            assertTrue(frame.sameAs(legacy))
            original.eraseColor(0)
            assertTrue(frame.sameAs(legacy))
            frame.recycle()
            assertFalse(original.isRecycled)
        }
    }

    @Test fun unusualInputsKeepTheFilePath() {
        val a = Bitmap.createBitmap(17, 33, Bitmap.Config.ARGB_8888)
        a.eraseColor(0xff324456.toInt())
        a.setPixel(16, 32, 0xfe334455.toInt())
        assertNull(copyStudioFrame(a))
        a.recycle()
        assertNull(copyStudioFrame(a))
        assertNull(copyStudioFrame(Bitmap.createBitmap(17, 33, Bitmap.Config.RGB_565)))
        val wide = Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888,false,ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
        assertNull(copyStudioFrame(wide))
    }
}

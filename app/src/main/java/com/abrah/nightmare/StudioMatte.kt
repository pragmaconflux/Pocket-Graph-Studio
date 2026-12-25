package com.abrah.nightmare

import android.content.Context
import android.graphics.*
import ai.onnxruntime.OnnxTensor
import java.nio.FloatBuffer
import kotlin.math.roundToInt

internal object StudioMatte {
    private fun matte(c:Context,src:Bitmap,threshold:Float,softness:Float):Bitmap{
        val b=Bitmap.createScaledBitmap(src,320,320,true)
        val count=320*320
        val rgb=IntArray(count)
        b.getPixels(rgb,0,320,0,0,320,320)
        if(b!==src)b.recycle()
        val max=rgb.maxOf{maxOf(Color.red(it),Color.green(it),Color.blue(it))}.coerceAtLeast(1).toFloat()
        val features=FloatArray(3*count)
        for(i in rgb.indices){
            features[i]=(Color.red(rgb[i])/max-.485f)/.229f
            features[i+count]=(Color.green(rgb[i])/max-.456f)/.224f
            features[i+2*count]=(Color.blue(rgb[i])/max-.406f)/.225f
        }
        val mask=FloatArray(count)
        StudioVision.session(c,"u2netp"){env,model->
            OnnxTensor.createTensor(env,FloatBuffer.wrap(features),longArrayOf(1,3,320,320)).use{t->
                model.run(mapOf("input.1" to t),setOf("1959")).use{r->(r[0] as OnnxTensor).floatBuffer.get(mask)}
            }
        }
        val lo=mask.min();val range=mask.max()-lo
        require(range.isFinite() && range>.005f){"No clear foreground. Try a photo with a distinct subject."}
        for(i in mask.indices){
            val f=(((mask[i]-lo)/range-threshold)/maxOf(.01f,softness)+.5f).coerceIn(0f,1f)
            rgb[i]=Color.argb((255*f*f*(3-2*f)).roundToInt(),255,255,255)
        }
        return Bitmap.createBitmap(rgb,320,320,Bitmap.Config.ARGB_8888)
    }
    fun apply(c:Context,src:Bitmap,n:StudioNode,stop:()->Boolean):Bitmap{
        val mask=matte(c,src,n.value("edge").toFloat(),n.value("softness").toFloat())
        check(!stop()){"cancelled"}
        val result=if(src.isMutable)src else src.copy(Bitmap.Config.ARGB_8888,true)
        result.setHasAlpha(true)
        val canvas=Canvas(result)
        val paint=Paint(Paint.FILTER_BITMAP_FLAG)
        val w=src.width;val h=src.height
        paint.xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        canvas.drawBitmap(mask,null,Rect(0,0,w,h),paint)
        mask.recycle()
        if(n.kind==StudioType.BACKDROP){
            if("photo" in n.params){
                val bg=readPhoto(c,n)
                try{
                    val scale=maxOf(w.toFloat()/bg.width,h.toFloat()/bg.height)
                    val dx=(w-bg.width*scale)/2;val dy=(h-bg.height*scale)/2
                    paint.xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_OVER)
                    canvas.drawBitmap(bg,null,RectF(dx,dy,w-dx,h-dy),paint)
                }finally{bg.recycle()}
            }else canvas.drawColor(Color.parseColor(n.value("fillColor")),PorterDuff.Mode.DST_OVER)
        }
        return result
    }
    fun blend(source:Bitmap,edited:Bitmap,opacity:Float):Bitmap{
        if(opacity<=0f||source===edited)return edited
        val dest=if(edited.isMutable)edited else edited.copy(Bitmap.Config.ARGB_8888,true)
        Canvas(dest).drawBitmap(source,null,Rect(0,0,dest.width,dest.height),Paint(Paint.FILTER_BITMAP_FLAG).apply{alpha=(255*opacity).roundToInt().coerceIn(0,255)})
        return dest
    }
}

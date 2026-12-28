package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.util.Locale

// Mask coordinates always refer to the uncropped source. The native bridge takes RGB.
internal fun prepareReference(src:Bitmap,p:Map<String,String>):Bitmap{
    val (left,top,right,bottom)=cropBounds(p.getValue("crop"))
    val x=src.width*left/100
    val y=src.height*top/100
    val w=(src.width*right/100-x).coerceAtLeast(1)
    val h=(src.height*bottom/100-y).coerceAtLeast(1)
    val out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    val c=Canvas(out)
    c.drawColor(0xff808080.toInt())
    val paint=Paint()
    val strokes=p.getValue("isolate")
    if(strokes.isEmpty())c.drawBitmap(src,-x.toFloat(),-y.toFloat(),paint)
    else {
        val mask=strokeMask(strokes,src.width,src.height)
        try{
            val layer=c.saveLayer(0f,0f,w.toFloat(),h.toFloat(),null)
            c.drawBitmap(src,-x.toFloat(),-y.toFloat(),paint)
            paint.xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            c.drawBitmap(mask,-x.toFloat(),-y.toFloat(),paint)
            c.restoreToCount(layer)
        }finally{mask.recycle()}
    }
    return out
}

@Composable internal fun ReferenceEditor(vm:StudioEngine,node:StudioNode,p:Map<String,String>,
                                       busy:(Boolean)->Unit,change:(Map<String,String>)->Unit){
    val id=p.getValue("photo")
    val wired=vm.graph.nodes.any{node.id in it.ins.values}
    val target=remember(vm.graph){runCatching{
        vm.graph.pipeline().takeIf { it.load==null && it.sampler!=0 && !StudioNative.classic(it.first.parts["model"]) }?.sampler
    }.getOrNull()}
    Note(when{
        wired -> "Saved connection · this image follows the existing workflow."
        p["auto"]!="on" -> "Older unconnected reference. Choose a photo again to use automatic guidance."
        target==null -> "Waiting for a valid MOSS text-to-image pass. Photo edits are unaffected."
        else -> "Guides KSampler #$target on the first text-to-image pass. No wiring needed."
    })
    PhotoPicker(id,busy=busy,extra={
        if(id.isNotBlank())Tool("Clear image"){change(p+("photo" to ""))}
    }){next->change(StudioType.REFERENCE.defaults+mapOf("photo" to next,"auto" to if(wired)"off" else "on",
        "influence" to p.getValue("influence")))}
    Level("Strength",p.getValue("influence")){
        Slider(p.getValue("influence").toFloat(),{x->change(p+("influence" to "%.2f".format(Locale.US,x)))},
            it,valueRange=0f..1.5f)
    }
    Note("Zero skips the reference. A photo can influence the whole picture.")
}

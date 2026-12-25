package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ReferenceEditor(vm:StudioEngine,p:Map<String,String>,change:(Map<String,String>)->Unit){
    val id=p.getValue("photo")
    val locked=p["locked"]=="on"
    val c=LocalContext.current
    val image by produceState<Bitmap?>(null,id){
        value=null
        if(id.isNotBlank())value=withContext(Dispatchers.IO){
            runCatching{BitmapFactory.decodeFile(imageFile(c,id).path,BitmapFactory.Options().apply{inSampleSize=2})}.getOrNull()
        }
    }
    val source=image
    val preview by produceState<Bitmap?>(null,source,p["crop"],p["isolate"]){
        value=null
        if(source!=null){
            delay(140)
            value=withContext(Dispatchers.Default){runCatching{prepareReference(source,p)}.getOrNull()}
        }
    }
    fun set(k:String,v:String)=change(p+(k to v))
    fun choose(next:String)=change(p+mapOf("photo" to next,"crop" to "0,0,100,100","isolate" to ""))
    if(id.isNotBlank()){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("Lock reference settings",Modifier.weight(1f))
            Switch(checked=locked,onCheckedChange={set("locked",if(it)"on" else "off")})
        }
        preview?.let{Image(it.asImageBitmap(),"Prepared reference",Modifier.fillMaxWidth().heightIn(max=206.dp))}
            ?:Text("If the preview stays blank, choose the photo again.",fontSize=12.sp)
    }
    if(!locked){
        PhotoPicker(id,preview=false,change=::choose)
        if(id.isNotBlank())TextButton(onClick={choose("")}){Text("Clear image")}
        Text("Reference strength  ·  ${p["influence"]}")
        Slider(p.getValue("influence").toFloat(),{set("influence","%.2f".format(Locale.US,it))},valueRange=0f..1.5f)
        Text("Zero skips this image. A reference can affect the whole result.",fontSize=13.sp)
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("Ask to preserve details",Modifier.weight(1f))
            Switch(p["preserveRef"]=="on",{set("preserveRef",if(it)"on" else "off")})
        }
        Text("Adds a prompt hint through Advanced Prompt. Identity may vary.",fontSize=12.sp)
        if(source!=null)key(id){
            var crop by remember{mutableStateOf(false)}
            var mask by remember{mutableStateOf(false)}
            Row{
                OutlinedButton(onClick={crop=!crop}){Text(if(crop)"Hide crop" else "Crop")}
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick={mask=!mask}){Text(if(mask)"Hide mask" else "Mask")}
            }
            if(crop){
                val a=cropBounds(p.getValue("crop"))
                for(i in 0..1){
                    Text((if(i==0)"Left / right" else "Top / bottom")+"   ${a[i]}% – ${a[i+2]}%",fontSize=13.sp)
                    RangeSlider(value=a[i].toFloat()..a[i+2].toFloat(),onValueChange={r->
                        val v=a.toMutableList()
                        v[i]=r.start.toInt()
                        v[i+2]=r.endInclusive.toInt()
                        if(v[i+2]-v[i]>=5)set("crop",v.joinToString(","))
                    },valueRange=0f..100f)
                }
                TextButton(onClick={set("crop","0,0,100,100")}){Text("Reset crop")}
            }
            if(mask){
                Text("Paint what to keep on the original. Gray hides the rest. Check the cropped preview above.",fontSize=13.sp)
                PaintMask(vm,p.getValue("isolate"),source){set("isolate",it)}
            }
        }
    }
    Text("This workflow remembers a local image. On another device, choose it again.",fontSize=12.sp)
}

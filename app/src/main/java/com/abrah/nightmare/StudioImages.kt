package com.abrah.nightmare

import android.content.Context
import android.graphics.*
import android.net.Uri
import java.io.File
import java.security.MessageDigest

internal fun imageFile(c:Context,key:String):File {
    require(key.matches(Regex("[0-9a-f]{64}"))) { "Select a local image." }
    return File(c.filesDir,"studio/photos/$key.png")
}
internal fun importPhoto(c:Context,uri:Uri):String {
    val b=ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,uri)){ dec,info,_ ->
        dec.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        val ratio=minOf(1.0,2048.0/maxOf(info.size.width,info.size.height))
        dec.setTargetSize(maxOf(1,(info.size.width*ratio).toInt()),maxOf(1,(info.size.height*ratio).toInt()))
    }
    return storePhoto(c,b)
}

// Local working copies share the same storage and size limits as imported photos.
internal fun storePhoto(c:Context,source:Bitmap):String {
    val ratio=minOf(1.0,2048.0/maxOf(source.width,source.height))
    val b=if(ratio==1.0)source else Bitmap.createScaledBitmap(source,maxOf(1,(source.width*ratio).toInt()),maxOf(1,(source.height*ratio).toInt()),true)
    val data=try{LabEdit.png(b)}finally{if(b!==source)b.recycle()}
    val key=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
    val f=imageFile(c,key)
    f.parentFile!!.mkdirs()
    if(!f.exists()) {
        val tmp=File.createTempFile("photo",".tmp",f.parentFile)
        try { tmp.writeBytes(data);check(tmp.renameTo(f)) } finally {tmp.delete()}
    }
    return key
}
// Read only the local working copy's header. Imported photos have already been
// rotated and downscaled. A batch can share these bounds across all its seeds.
internal fun StudioPipeline.sourceSize(c:Context,known:MutableMap<String,Pair<Int,Int>> = mutableMapOf()):Pair<Int,Int>{
    val photo=load?.value("photo") ?: return first.width to first.height
    return known.getOrPut(photo){
        val info=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(imageFile(c,photo).path,info)
        require(info.outWidth>0 && info.outHeight>0){"Choose a local image again in Load Image."}
        info.outWidth to info.outHeight
    }
}

internal fun readPhoto(c:Context,n:StudioNode)=BitmapFactory.decodeFile(imageFile(c,n.value("photo")).path)
    ?:error("Choose this image again in Load Image. Workflow files do not contain photos.")

internal fun strokeMask(value:String,w:Int,h:Int):Bitmap {
    val mask=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(mask)
    val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Color.WHITE;strokeCap=Paint.Cap.ROUND}
    for(stroke in value.split(';').filter { it.isNotBlank() }) {
        paint.xfermode=if(stroke.startsWith("-"))PorterDuffXfermode(PorterDuff.Mode.CLEAR) else null
        val body=stroke.removePrefix("-")
        val data=body.removePrefix("R").removePrefix("O").split(',').map{it.toInt().also { n-> require(n in 0..10000) }}
        require(data.size>=3 && data.size%2==1)
        paint.strokeWidth=maxOf(1f,data[0]*minOf(w,h)/10000f)
        var x=data[1]*w/10000f;var y=data[2]*h/10000f
        if(body.startsWith("R")||body.startsWith("O")){
            if(data.size==5){
                val r=android.graphics.RectF(x,y,data[3]*w/10000f,data[4]*h/10000f)
                r.sort()
                if(body.startsWith("R"))canvas.drawRect(r,paint) else canvas.drawOval(r,paint)
            }
            continue
        }
        canvas.drawCircle(x,y,paint.strokeWidth/2,paint)
        for(j in 3 until data.size step 2){
            val xx=data[j]*w/10000f;val yy=data[j+1]*h/10000f
            canvas.drawLine(x,y,xx,yy,paint)
            x=xx;y=yy
        }
    }
    return mask
}

internal fun applyImageStep(c:Context,step:ImageStep,input:Bitmap,report:(String)->Unit,stop:()->Boolean,pause:(()->Unit)?,
                            choose:(Bitmap,List<DetailPick>,List<Int>)->List<DetailPick>,progress:CropProgress?,draft:(Bitmap,Int)->Unit):Bitmap {
    val node=step.node
    if(node.kind in listOf(StudioType.CUTOUT,StudioType.BACKDROP)){
        report("Separating foreground")
        return StudioMatte.apply(c,input,node,stop)
    }
    if(node.kind==StudioType.POSE)return StudioVision.pose(c,input,node.value("threshold").toFloat(),stop)
    var source=input
    val factor=node.params["scale"]?.toDouble() ?: 1.0
    if(factor!=1.0){
        val w=(factor*input.width).toInt();val h=(factor*input.height).toInt()
        node.checkOutputSize(w,h,true)
        val mix=node.params["blend"]?.toFloat()?:1f
        val neural=node.params["filter"] in listOf("Real-ESRGAN","Neural","Photo 2x","Anime 2x")
        var nextCheck=0L
        val progress:(String)->Unit={label->
            if(pause!=null && android.os.SystemClock.elapsedRealtime()>=nextCheck){
                pause()
                nextCheck=android.os.SystemClock.elapsedRealtime()+1000
            }
            report(label)
        }
        val scaling=android.os.SystemClock.elapsedRealtime()
        source=when(if(neural && mix==0f)"Smooth" else node.params["filter"]){
            "Real-ESRGAN","Photo 2x","Anime 2x"->StudioVision.superRes(c,input,w,h,progress,stop,draft,
                when(node.params["filter"]){"Photo 2x"->"photo2";"Anime 2x"->"anime2";else->"realesr"},node.params["device"]?:"Auto")
            "Neural"->StudioNeural.upscale(c,input,w,h,progress,stop,node.params["device"]?:"Auto",draft=draft)
            else->Bitmap.createScaledBitmap(input,w,h,node.params["filter"]!="Pixel")
        }
        if(neural && mix>0f)StudioMetrics.current?.elapsed("SR_TOTAL",scaling)
        if(neural && mix>0f && mix<1f)source=StudioMatte.blend(input,source,1f-mix)
    }
    val sharp=node.params["sharpen"]?.toFloat()?:0f
    if(sharp>0f)source=StudioVision.sharpen(source,sharp,node.params["radius"]?.toInt()?:1,stop)
    if(node.kind==StudioType.SHARP)return source
    if(node.kind==StudioType.UPSCALE)return source
    val p=checkNotNull(step.settings)
    var mode=0
    val mask=when(node.kind) {
        StudioType.EXTEND -> {
            fun pad(name:String)=node.border(name)
            val x=pad("Left");val y=pad("Top")
            val w=x+source.width+pad("Right");val h=y+source.height+pad("Bottom")
            node.checkOutputSize(w,h,false)
            require(w>source.width || h>source.height){"Choose a smaller border or a valid side."}
            val old=source
            source=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            val fill=if(node.params["fill"]=="Edge")Shader.TileMode.CLAMP else Shader.TileMode.MIRROR
            val shader=BitmapShader(old,fill,fill)
            shader.setLocalMatrix(Matrix().apply{setTranslate(x.toFloat(),y.toFloat())})
            Canvas(source).drawPaint(Paint().also{it.shader=shader})
            Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
                val pad=(node.params["overlap"]?.toFloat()?:8f).coerceAtMost(minOf(old.width,old.height)/3f)
                Canvas(this).drawRect(x+(if(x>0)pad else 0f),y+(if(y>0)pad else 0f),x+old.width-(if(pad("Right")>0)pad else 0f),y+old.height-(if(pad("Bottom")>0)pad else 0f),Paint().apply { xfermode=PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
            }
        }
        StudioType.PAINT -> strokeMask(node.value("mask"),source.width,source.height).also {
            if(node.params["invert"]=="on"){
                Canvas(it).drawColor(Color.WHITE,PorterDuff.Mode.SRC_OUT)
            }
            // The worker verifies the mask while computing its extent.
        }
        StudioType.DETAIL -> return refineDetails(c,step,input,report,stop,choose,progress)
        else -> Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888)
    }
    val worker=LabEdit(source,p,{report(it)},{stop()})
    if(pause!=null)worker.beforeTile=Runnable{pause()}
    worker.requireMask=node.kind==StudioType.PAINT
    LabRuntime.editSpeed=p.speed
    try {
        val edited=worker.process(mask,p.positive,mode,node.params["tile"]?.toInt()?:768,node.params["feather"]?.toInt()?:6,node.value("denoise").toDouble())
        return StudioMatte.blend(input,edited,node.params["preserve"]?.toFloat()?:0f)
    } finally {
        LabRuntime.editSpeed=Double.NaN
        mask.recycle()
        if(source!==input)source.recycle()
    }
}
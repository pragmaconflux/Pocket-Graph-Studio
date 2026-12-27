package com.abrah.nightmare

import android.content.Context
import android.graphics.*
import android.net.Uri
import java.io.*
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.security.MessageDigest
import ai.onnxruntime.*
import org.json.JSONObject

internal object StudioVision {
    fun <T> session(c:Context,name:String,block:(OrtEnvironment,OrtSession)->T):T {
        val env=OrtEnvironment.getEnvironment()
        return OrtSession.SessionOptions().use{opts->
            opts.setIntraOpNumThreads(EngineTuning.threads(c))
            opts.setInterOpNumThreads(1)
            c.assets.open(if(name=="photo2" || name=="anime2") "studio94/$name.onnx" else if(name=="u2netp") "studio70/u2netp.onnx" else "studio60/$name.onnx").use{env.createSession(it.readBytes(),opts)}.use{block(env,it)}
        }
    }

    // Direct 2x photo/art or native 4x Real-ESRGAN. Overlap protects tile joins and keeps scratch memory bounded.
    fun superRes(c:Context,src:Bitmap,w:Int,h:Int,report:(String)->Unit,stop:()->Boolean,draft:(Bitmap,Int)->Unit,
                 name:String="realesr",gpuTest:Boolean=false):Bitmap=
        session(c,name){env,model->
            val zoom=if(name=="realesr")4 else 2
            val label=when(name){"photo2"->"Photo 2×";"anime2"->"Anime 2×";else->"Real-ESRGAN"}
            val dest=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            val out=Canvas(dest)
            val n=minOf(EngineTuning.read(c).tile,if(StudioStats.read(c).mb>=3500)224 else 160,if(zoom==2)160 else 224)
            val pad=if(zoom==2)7 else 34
            val stride=n-2*pad;val side=n*zoom
            StudioMetrics.current?.signals?.add("$label tile $n · core $stride")
            var gpu:StudioGpu?=null
            fun direct(count:Int)=java.nio.ByteBuffer.allocateDirect(count*4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
            val inBuffer=direct(3*n*n)
            val outBuffer=direct(3*side*side)
            val buf=FloatArray(n*n*3)
            val rgb=IntArray(side*side)
            val tile=Bitmap.createBitmap(n,n,Bitmap.Config.ARGB_8888)
            val patch=Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888)
            val sample=Canvas(tile)
            val shader=BitmapShader(src,Shader.TileMode.MIRROR,Shader.TileMode.MIRROR)
            val mirror=Paint().apply{this.shader=shader}
            val smooth=Paint(Paint.FILTER_BITMAP_FLAG)
            val total=((src.width+stride-1)/stride)*((src.height+stride-1)/stride)
            var idx=0
            try{
                if(gpuTest){
                    val worker=StudioGpu()
                    try{worker.open(c,name,n);gpu=worker}
                    catch(e:Exception){worker.close();StudioMetrics.current?.signals?.add("$label GPU unavailable · CPU fallback")}
                }
                OnnxTensor.createTensor(env,inBuffer,longArrayOf(1,3,n.toLong(),n.toLong())).use{t->
                OnnxTensor.createTensor(env,outBuffer,longArrayOf(1,3,side.toLong(),side.toLong())).use{target->
                val feed=mapOf("input" to t)
                val output=mapOf("output" to target)
                for(y in 0 until src.height step stride)for(x in 0 until src.width step stride){
                    check(!stop()){"cancelled"}
                    val device=if(gpu!=null)"GPU test" else "CPU"
                    report("$label · $device · ${++idx} / $total")
                    shader.setLocalMatrix(Matrix().apply{setTranslate(pad-x.toFloat(),pad-y.toFloat())})
                    if(src.hasAlpha())tile.eraseColor(Color.TRANSPARENT)
                    sample.drawPaint(mirror)
                    val directInput=gpu==null && !src.hasAlpha() && StudioPixels.transfer(tile,inBuffer,false)
                    if(!directInput){
                    tile.getPixels(rgb,0,n,0,0,n,n)
                    for(i in 0 until n*n){
                        val p=rgb[i]
                        buf[i]=Color.red(p)/255f;buf[n*n+i]=Color.green(p)/255f;buf[2*n*n+i]=Color.blue(p)/255f
                    }
                    inBuffer.rewind();inBuffer.put(buf);inBuffer.rewind()
                    }
                    var cpuReady=false
                    val worker=gpu
                    if(worker!=null)try{
                        val values=worker.runRgb(buf,stop)
                        if(idx==1){
                            model.run(feed,output).close()
                            cpuReady=true
                            check(gpuMatches(values,outBuffer))
                            StudioMetrics.current?.signals?.add("$label GPU · first tile matched CPU")
                        }
                        outBuffer.rewind();outBuffer.put(values);outBuffer.rewind()
                    }catch(e:Exception){
                        worker.close();gpu=null
                        check(!stop()){"cancelled"}
                        StudioMetrics.current?.signals?.add("$label GPU check failed · CPU fallback")
                    }
                    if(gpu==null && !cpuReady)model.run(feed,output).close()
                    if(!StudioPixels.transfer(patch,outBuffer,true)){
                        fun channel(j:Int)=(255*outBuffer.get(j)+0.5f).toInt().coerceIn(0,255)
                        for(i in rgb.indices)rgb[i]=Color.rgb(channel(i),channel(i+rgb.size),channel(i+rgb.size*2))
                        patch.setPixels(rgb,0,side,0,0,side,side)
                    }
                    val right=minOf(x+stride,src.width);val bottom=minOf(y+stride,src.height)
                    out.drawBitmap(patch,Rect(pad*zoom,pad*zoom,(pad+right-x)*zoom,(pad+bottom-y)*zoom),
                        Rect(x*w/src.width,y*h/src.height,right*w/src.width,bottom*h/src.height),smooth)
                    if(right==src.width)draft(dest,bottom*h/src.height)
                }
                }}
                if(src.hasAlpha()){
                    smooth.xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                    out.drawBitmap(src,null,Rect(0,0,w,h),smooth)
                }
                dest
            }catch(t:Throwable){dest.recycle();throw t}finally{gpu?.close();tile.recycle();patch.recycle()}
        }

    fun sharpen(src:Bitmap,amount:Float,radius:Int,stop:()->Boolean):Bitmap{
        if(amount<=0f)return src
        val w=src.width;val h=src.height
        val dest=if(src.isMutable)src else src.copy(Bitmap.Config.ARGB_8888,true)
        val rows=Array(2*radius+1){IntArray(w)}
        fun read(y:Int){src.getPixels(rows[y%rows.size],0,w,0,y,w,1)}
        for(i in 0 until minOf(h,radius))read(i)
        val result=IntArray(w)
        for(y in 0 until h){
            if(y%64==0)check(!stop()){"cancelled"}
            if(y+radius<h)read(y+radius)
            val line=rows[y%rows.size];val a=rows[maxOf(0,y-radius)%rows.size];val b=rows[minOf(h-1,y+radius)%rows.size]
            for(x in 0 until w){
                val l=line[maxOf(x-radius,0)];val r=line[minOf(x+radius,w-1)]
                fun sharp(shift:Int):Int{
                    val center=(line[x] ushr shift) and 255
                    val blur=(((l ushr shift) and 255)+((r ushr shift) and 255)+((a[x] ushr shift) and 255)+((b[x] ushr shift) and 255))*0.25f
                    return (center+amount*(center-blur).coerceIn(-32f,32f)+.5f).toInt().coerceIn(0,255)
                }
                result[x]=Color.argb(Color.alpha(line[x]),sharp(16),sharp(8),sharp(0))
            }
            dest.setPixels(result,0,w,0,y,w,1)
        }
        return dest
    }

    fun bodyPoints(c:Context,src:Bitmap):List<DetailPoint> = session(c,"movenet"){env,model->
        val scale=192f/maxOf(src.width,src.height)
        val ox=(192-src.width*scale)/2;val oy=(192-src.height*scale)/2
        val sample=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888)
        Canvas(sample).drawBitmap(src,null,RectF(ox,oy,192-ox,192-oy),Paint(Paint.FILTER_BITMAP_FLAG))
        val pixels=IntArray(192*192)
        sample.getPixels(pixels,0,192,0,0,192,192);sample.recycle()
        val data=IntArray(pixels.size*3){i->(pixels[i/3] ushr ((2-i%3)*8)) and 255}
        val scores=FloatArray(51)
        OnnxTensor.createTensor(env,IntBuffer.wrap(data),longArrayOf(1,192,192,3)).use{t->
            model.run(mapOf("input" to t)).use{r->(r[0] as OnnxTensor).floatBuffer.get(scores)}
        }
        (0..16).map{i->DetailPoint((scores[3*i+1]*192-ox)/scale,(scores[3*i]*192-oy)/scale,scores[3*i+2])}
    }
    fun pose(c:Context,src:Bitmap,threshold:Float):Bitmap {
        val points=bodyPoints(c,src).map{if(it.score<threshold)null else PointF(it.x,it.y)}
        require(points.count{it!=null}>=4){"No clear body pose. Choose one visible person or lower the threshold."}
        val neck=points[5]?.let{l->points[6]?.let{r->PointF((l.x+r.x)/2,(l.y+r.y)/2)}}
        val joints=listOf(points[0],neck)+listOf(6,8,10,5,7,9,12,14,16,11,13,15,2,1,4,3).map{points[it]}
        val limbs=listOf(1 to 2,1 to 5,2 to 3,3 to 4,5 to 6,6 to 7,1 to 8,8 to 9,9 to 10,1 to 11,11 to 12,12 to 13,1 to 0,0 to 14,14 to 16,0 to 15,15 to 17)
        val out=Bitmap.createBitmap(src.width,src.height,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(out);canvas.drawColor(Color.BLACK)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND;strokeWidth=maxOf(3f,minOf(src.width,src.height)/90f)}
        limbs.forEachIndexed{i,(a,b)->
            val p=joints[a];val q=joints[b]
            paint.color=Color.HSVToColor(floatArrayOf(i*20f,1f,.62f))
            if(p!=null && q!=null)canvas.drawLine(p.x,p.y,q.x,q.y,paint)
        }
        joints.forEachIndexed{i,p->if(p!=null){
            paint.color=Color.HSVToColor(floatArrayOf(i*20f,1f,1f));canvas.drawCircle(p.x,p.y,paint.strokeWidth*.64f,paint)
        }}
        return out
    }
    fun reference(c:Context,n:StudioNode):Bitmap{
        val b=readPhoto(c,n)
        if(n.kind==StudioType.REFERENCE)return try{prepareReference(b,n.params)}finally{b.recycle()}
        val t=n.params["threshold"]?.toFloat()?:return b
        return try{pose(c,b,t)}finally{b.recycle()}
    }
    fun controlFile(c:Context,id:String):File{
        require(id.matches(Regex("[a-f0-9]{64}")))
        return File(c.filesDir,"studio/control/$id.safetensors")
    }
    fun importControl(c:Context,uri:Uri):String{
        val root=File(c.filesDir,"studio/control").apply{mkdirs()}
        val tmp=File.createTempFile("control-", ".partial",root)
        try{
            val md=MessageDigest.getInstance("SHA-256")
            var size=0L
            checkNotNull(c.contentResolver.openInputStream(uri)).use{stream->tmp.outputStream().use{out->
                val buffer=ByteArray(1024*1024)
                while(true){
                    val n=stream.read(buffer)
                    if(n<0)break
                    size+=n;require(size<=2_000_000_000L){"Choose an SD 1.5 ControlNet under 2 GB."}
                    md.update(buffer,0,n);out.write(buffer,0,n)
                }
            }}
            DataInputStream(tmp.inputStream()).use{input->
                val length=java.lang.Long.reverseBytes(input.readLong())
                require(length in 64..4_194_304){"Choose a ControlNet .safetensors file."}
                val header=JSONObject(String(ByteArray(length.toInt()).also{input.readFully(it)},Charsets.UTF_8))
                val keys=header.keys().asSequence().filter{it!="__metadata__"}.toList()
                require(keys.any{it.contains("input_hint_block.")} && keys.any{it.contains("zero_convs.")} &&
                    keys.any{it.endsWith("attn2.to_k.weight") && header.getJSONObject(it).getJSONArray("shape").optInt(1)==768}){
                    "Use an original-format SD 1.5 ControlNet with 768-wide context."
                }
                val ranges=keys.map{header.getJSONObject(it).getJSONArray("data_offsets")}.sortedBy{it.getLong(0)}
                var end=0L
                for(r in ranges){require(end==r.getLong(0) && r.getLong(1)>end);end=r.getLong(1)}
                require(size==8+length+end){"Incomplete ControlNet file."}
            }
            val id=md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
            val dest=controlFile(c,id)
            if(!dest.exists())check(tmp.renameTo(dest))
            return id
        }finally{tmp.delete()}
    }
}

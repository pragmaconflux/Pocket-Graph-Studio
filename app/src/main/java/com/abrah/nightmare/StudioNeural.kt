package com.abrah.nightmare

import ai.onnxruntime.*
import android.content.Context
import android.graphics.*
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import kotlin.math.*

internal object StudioNeural {
    private fun <T> run(c:Context,name:String,block:(OrtEnvironment,OrtSession)->T):T {
        val env=OrtEnvironment.getEnvironment()
        return OrtSession.SessionOptions().use { opts->
            opts.setIntraOpNumThreads(EngineTuning.threads(c))
            opts.setInterOpNumThreads(1)
            val model=c.assets.open("studio54/$name.onnx").use{it.readBytes()}
            env.createSession(model,opts).use { block(env,it) }
        }
    }

    // Reconstruct Y from a 3x sub-pixel CNN. Discard a 12px border from every tile.
    fun upscale(c:Context,src:Bitmap,w:Int,h:Int,report:(String)->Unit,stop:()->Boolean,device:String,forceCpu:Boolean=false,draft:(Bitmap,Int)->Unit):Bitmap{
        val dest=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(dest)
        val filter=Paint(Paint.FILTER_BITMAP_FLAG)
        val data=FloatArray(224*224)
        val pixels=IntArray(224*224)
        val rgb=IntArray(672*672)
        val tile=Bitmap.createBitmap(224,224,Bitmap.Config.ARGB_8888)
        val full=Bitmap.createBitmap(672,672,Bitmap.Config.ARGB_8888)
        val inCanvas=Canvas(tile)
        val outCanvas=Canvas(full)
        val shader=BitmapShader(src,Shader.TileMode.MIRROR,Shader.TileMode.MIRROR)
        val mirrored=Paint().apply{this.shader=shader}
        val count=((src.width+199)/200)*((src.height+199)/200)
        fun clip(f:Float)=f.roundToInt().coerceIn(0,255)
        var step=0
        val transform=Matrix()
        val outputRect=Rect(0,0,672,672)
        val core=Rect()
        val scaled=Rect()
        try{
            ImageExecution(c,ImageNetwork("sr",224),count,device,stop,forceCpu).use{work->
                for(y in 0 until src.height step 200)for(x in 0 until src.width step 200){
                    check(!stop()){"cancelled"}
                    report("Neural ${work.device} tile ${++step} / $count")
                    transform.setTranslate(12f-x,12f-y)
                    shader.setLocalMatrix(transform)
                    if(src.hasAlpha()){tile.eraseColor(Color.TRANSPARENT);full.eraseColor(Color.TRANSPARENT)}
                    inCanvas.drawPaint(mirrored)
                    tile.getPixels(pixels,0,224,0,0,224,224)
                    for(i in pixels.indices){
                        val p=pixels[i]
                        data[i]=(.299f*Color.red(p)+.587f*Color.green(p)+.114f*Color.blue(p))/255f
                    }
                    outCanvas.drawBitmap(tile,null,outputRect,filter)
                    val right=min(x+200,src.width);val bottom=min(y+200,src.height)
                    core.set(36,36,36+3*(right-x),36+3*(bottom-y))
                    scaled.set(x*w/src.width,y*h/src.height,right*w/src.width,bottom*h/src.height)
                    // The border is discarded. Retain a two-pixel halo for bilinear filtering.
                    val start=34*672+34
                    val cols=core.width()+4
                    val rows=core.height()+4
                    full.getPixels(rgb,start,672,34,34,cols,rows)
                    val modelStart=android.os.SystemClock.elapsedRealtime()
                    work.input.clear();work.input.put(data);work.run(report)
                    fun applyLuma(values:FloatBuffer){
                        for(row in 0 until rows)for(i in start+row*672 until start+row*672+cols){
                            val p=rgb[i];val r=Color.red(p);val g=Color.green(p);val b=Color.blue(p)
                            val d=255f*values.get(i)-(.299f*r+.587f*g+.114f*b)
                            rgb[i]=Color.argb(Color.alpha(p),clip(r+d),clip(g+d),clip(b+d))
                        }
                    }
                    StudioMetrics.current?.apply{srTiles++;elapsed("SR_MODEL",modelStart)}
                    applyLuma(work.output)
                    full.setPixels(rgb,start,672,34,34,cols,rows)
                    canvas.drawBitmap(full,core,scaled,filter)
                    if(right==src.width)draft(dest,bottom*h/src.height)
                }
            }
            return dest
        }catch(t:Throwable){dest.recycle();throw t}
        finally{tile.recycle();full.recycle()}
    }

    private fun words(text:String,vocab:Map<String,Int>):LongArray {
        val ids=mutableListOf(101L)
        val clean=Normalizer.normalize(text.lowercase(),Normalizer.Form.NFD).replace(Regex("\\p{M}+"),"")
        for(m in Regex("[\\p{L}\\p{N}]+|[^\\s]").findAll(clean)){
            val token=m.value
            var i=0
            val parts=mutableListOf<Long>()
            while(i<token.length){
                var j=min(token.length,i+100)
                while(j>i){
                    val v=vocab[(if(i>0)"##" else "")+token.substring(i,j)]
                    if(v!=null){parts.add(v.toLong());break}
                    --j
                }
                if(j==i){parts.clear();parts.add(100L);break}
                i=j
                if(parts.size>126)break
            }
            ids.addAll(parts)
            if(ids.size>=127)break
        }
        return (ids.take(127)+102L).toLongArray()
    }
    // Semantic retrieval. Show candidates before editing any user text.
    fun suggest(c:Context,text:String):List<String> = run(c,"mini"){env,session->
        fun lines(name:String)=c.assets.open("studio54/$name.txt").bufferedReader().use{it.readLines()}
        val ids=words(text,lines("vocab").withIndex().associate{it.value to it.index})
        val n=ids.size
        val vec=FloatArray(384)
        fun input(a:LongArray)=OnnxTensor.createTensor(env,LongBuffer.wrap(a),longArrayOf(1,n.toLong()))
        input(ids).use{x->input(LongArray(n){1}).use{m->input(LongArray(n)).use{t->
            session.run(mapOf("input_ids" to x,"attention_mask" to m,"token_type_ids" to t)).use{out->
                val f=(out[0] as OnnxTensor).floatBuffer
                repeat(n){for(j in vec.indices) vec[j]+=f.get()}
            }
        }}}
        java.io.DataInputStream(c.assets.open("studio54/vectors.bin").buffered()).use{stream->
            lines("phrases").map{phrase->
                var sum=0f
                for(j in vec.indices)sum+=vec[j]*stream.readFloat()
                phrase to sum
            }.sortedByDescending{it.second}.map{it.first}.filterNot{text.contains(it,true)}.take(3)
        }
    }
}

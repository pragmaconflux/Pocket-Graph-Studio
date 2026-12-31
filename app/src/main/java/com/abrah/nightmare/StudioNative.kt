package com.abrah.nightmare

import android.content.Context
import android.graphics.*
import java.io.*
import java.util.concurrent.TimeUnit
import org.json.JSONObject

internal object StudioNative {
    @Volatile var kQuant=false
    val quants=mapOf(
        "MOSS-Image-SFT-Q4_K_M.gguf" to (3702092096L to "c6dda89c18c0c0897d09ed01a515ee31415c4baea02bb9c2dedbfca66eec50b6"),
        "MOSS-Image-SFT-Q5_K_M.gguf" to (4114968896L to "25d97c360a9dcf79928fd764678a399fdf4c74d386f01aa6d9a77ed8db9eb599")
    )
    fun classic(name:String?)=name?.endsWith(".safetensors",true)==true
    fun family(file:File):String {
        require(file.length() in 50_000_000L..7_500_000_000L){"Choose a complete SD 1.x, SD 2.x or SDXL checkpoint."}
        val json=DataInputStream(file.inputStream()).use{src->
            val len=java.lang.Long.reverseBytes(src.readLong())
            require(len in 128..16_777_216){"Invalid checkpoint header."}
            val h=JSONObject(String(ByteArray(len.toInt()).also{src.readFully(it)},Charsets.UTF_8))
            val ranges=h.keys().asSequence().filter{it!="__metadata__"}.map{k->
                val v=h.getJSONObject(k);val offsets=v.getJSONArray("data_offsets")
                val start=offsets.getLong(0);val end=offsets.getLong(1)
                require(start>=0 && end>=start && end<=file.length()-8-len)
                start to end
            }.sortedBy{it.first}.toList()
            require(ranges.isNotEmpty() && ranges.first().first==0L && ranges.last().second+len+8==file.length() &&
                ranges.zipWithNext().all{it.first.second==it.second.first}){"Incomplete checkpoint."}
            h
        }
        val keys=json.keys().asSequence().toList()
        fun has(prefix:String)=keys.any{it.startsWith(prefix)}
        val shape=json.optJSONObject("model.diffusion_model.input_blocks.0.0.weight")?.optJSONArray("shape")
        require(shape?.optInt(1)==4 && has("first_stage_model.decoder.") && has("model.diffusion_model.output_blocks.")){
            "Choose a complete text-to-image checkpoint with a VAE. Inpaint checkpoints need a different loader."
        }
        val middle=has("model.diffusion_model.middle_block.1.")
        if(has("conditioner.embedders.0.") && has("conditioner.embedders.1."))return when{
            middle->"SDXL"
            has("model.diffusion_model.output_blocks.3.1.transformer_blocks.1")->"SSD-1B"
            else->"Segmind Vega"
        }
        if(has("cond_stage_model.model.transformer.resblocks.") && has("cond_stage_model.model.token_embedding.weight"))return if(middle)"SD 2.x" else "SD 2 compact"
        require(has("cond_stage_model.transformer.text_model.")){"A complete SD 1.x, SD 2.x or SDXL checkpoint with CLIP is required."}
        return if(middle)"SD 1.x" else if(has("model.diffusion_model.output_blocks.7.1"))"SD 1 tiny" else "SDXS 512"
    }
    private fun dir(c:Context)=File(c.cacheDir,"studio-native").apply{mkdirs()}
    private fun tool(c:Context,vararg args:String):ProcessBuilder {
        val lib=File(c.applicationInfo.nativeLibraryDir,"liblabmoss.so")
        return ProcessBuilder(lib.path,"--studio-tool",DitEngine.file(c).absolutePath,*args)
            .redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
    }
    private val recentCounts by lazy{android.util.LruCache<Pair<String,String>,Int>(8)}
    @Synchronized fun count(c:Context,text:String):Int {
        val tok=LabShared.active?.tokenizer ?: File(ModelCatalog.byId(PocketPack.MODEL)!!.ownDir(c),"tokenizer.json")
        require(tok.isFile)
        val key=Pair(tok.absolutePath+":"+tok.lastModified(),text)
        recentCounts.get(key)?.let{return it}
        val child=tool(c,"count",tok.absolutePath).start()
        try{
            child.outputStream.use{it.write(text.toByteArray())}
            check(child.waitFor(25,TimeUnit.SECONDS) && child.exitValue()==0)
            return child.inputStream.bufferedReader().useLines{it.first{line->line.startsWith("PG_COUNT ")}.substringAfter(" ").toInt()}.also{recentCounts.put(key,it)}
        }finally{if(child.isAlive)child.destroyForcibly()}
    }
    private fun rgb(bytes:ByteArray,w:Int,h:Int):Bitmap{
        require(w in 1..1024 && h in 1..1024 && bytes.size==w*h*3)
        fun channel(i:Int)=bytes[i].toInt() and 255
        val colors=IntArray(w*h){i->Color.rgb(channel(i*3),channel(i*3+1),channel(i*3+2))}
        return Bitmap.createBitmap(colors,w,h,Bitmap.Config.ARGB_8888)
    }
    fun classicImage(c:Context,file:File,p:StudioPlan,guide:StudioNode?,stop:()->Boolean):Bitmap {
        val output=File.createTempFile("classic-", ".rgb",dir(c))
        val rgbGuide=File(dir(c),"control.rgb")
        try{
        val extra=if(guide==null)emptyArray<String>() else {
            require(family(file)=="SD 1.x"){"ControlNet needs SD 1.5."}
            val weights=StudioVision.controlFile(c,guide.value("control"))
            require(weights.isFile){"Reimport the ControlNet in Apply ControlNet."}
            writeRgb(StudioVision.reference(c,guide,stop),p.width,p.height,rgbGuide)
            arrayOf(weights.path,rgbGuide.path,guide.value("influence"))
        }
        val child=tool(c,"classic",file.path,p.width.toString(),p.height.toString(),p.steps.toString(),
            p.cfg.toString(),p.seed.toString(),output.path,*extra).redirectOutput(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
        try{
            child.outputStream.use{it.write((p.positive+"\u0000"+p.negative+"\u0000").toByteArray())}
            while(!child.waitFor(200,TimeUnit.MILLISECONDS))check(!stop()){"cancelled"}
            check(child.exitValue()==0){"CPU checkpoint render failed (${child.exitValue()}). Verify the full checkpoint and try 512 px."}
            return rgb(output.readBytes(),p.width,p.height)
        }finally{if(child.isAlive)child.destroyForcibly()}
        }finally{output.delete();rgbGuide.delete()}
    }
    private data class GuideSource(val kind:StudioType,val params:Map<String,String>,val size:Long,val modified:Long)
    private data class PreparedGuide(val source:GuideSource,val width:Int,val height:Int,val file:File){
        fun intact()=file.length()==width.toLong()*height*3
        fun line()="$width $height "+(source.params["influence"]?:"1")
    }
    // Only the immediately preceding ordered set can be reused. These RGB files
    // live in Studio's private staging area and are deleted when the queue drains.
    private var prepared=emptyList<PreparedGuide>()
    fun clear(c:Context,keepGuides:Boolean=false){
        StudioMetrics.current?.nativePreview=false
        val root=dir(c)
        for(name in listOf("curve","curve-ack","complete","plan","plan.tmp","preview.tmp","preview.rgb","reading.rgb"))File(root,name).delete()
        if(!keepGuides){
            prepared=emptyList()
            for(name in listOf("reference.rgb","reference1.rgb","reference2.rgb"))File(root,name).delete()
        }
    }
    fun confirm(c:Context){
        if(File(dir(c),"curve").exists())check(File(dir(c),"curve-ack").isFile){
            "Native CFG taper was not confirmed. Use Fixed guidance on this route."
        }
        val plan=File(dir(c),"plan").readLines().first().split(' ')
        if(plan[4]=="0" && plan[2]=="0" && plan[0].toDouble()==0.0)return
        val result=File(dir(c),"complete")
        val ack=if(result.exists())result.readText().split(" ") else emptyList()
        check(ack.size==3 && ack[0]==plan[4] && ack[1]==plan[2] &&
            kotlin.math.abs(ack[2].toDouble()-plan[0].toDouble())<0.00001){
            "Native settings were not confirmed. Unload models, then retry."
        }
    }
    fun nextPreview(c:Context):Bitmap?{
        val f=File(dir(c),"reading.rgb")
        if(!File(dir(c),"preview.rgb").renameTo(f))return null
        return try{f.inputStream().buffered().use{src->
            val header=StringBuilder()
            while(header.length<24){val ch=src.read();if(ch<0||ch==10)break;header.append(ch.toChar())}
            val (w,h)=header.toString().split(" ").map{it.toInt()}
            rgb(src.readBytes(),w,h)
        }}finally{f.delete()}
    }
    private fun writeRgb(b:Bitmap,w:Int,h:Int,file:File){
        val image=Bitmap.createScaledBitmap(b,w,h,true)
        try{
            val stripe=IntArray(w)
            val row=ByteArray(w*3)
            file.outputStream().buffered().use{out->
                for(y in 0 until h){
                    image.getPixels(stripe,0,w,0,y,w,1)
                    var index=0
                    for(pixel in stripe){
                        row[index++]=(pixel ushr 16).toByte()
                        row[index++]=(pixel ushr 8).toByte()
                        row[index++]=pixel.toByte()
                    }
                    out.write(row)
                }
            }
        }finally{if(image!==b)image.recycle();b.recycle()}
    }
    fun prepare(c:Context,p:StudioPlan,guides:List<StudioNode>,passes:List<Pair<Int,Double>>,live:Boolean,compact:Boolean,textId:String?=null,stop:()->Boolean){
        val sources=guides.map{node->
            val file=imageFile(c,node.value("photo"))
            require(file.isFile && file.length()>0){"Select the reference photo again."}
            GuideSource(node.kind,node.params.toMap(),file.length(),file.lastModified())
        }
        val reuse=sources.isNotEmpty() && sources==prepared.map{it.source} && prepared.all{it.intact()}
        clear(c,reuse)
        if(p.taper)File(dir(c),"curve").writeText("1")
        if(reuse)StudioMetrics.current?.signals?.add("Reference pixels reused")
        else prepared=guides.mapIndexed{i,n->
            val b=StudioVision.reference(c,n,stop)
            val scale=minOf(1.0,(if(guides.size==1)768.0 else 512.0)/maxOf(b.width,b.height))
            val w=maxOf(16,(b.width*scale/16).toInt()*16)
            val h=maxOf(16,(b.height*scale/16).toInt()*16)
            val file=File(dir(c),if(i==0)"reference.rgb" else "reference$i.rgb")
            writeRgb(b,w,h,file)
            PreparedGuide(sources[i],w,h,file)
        }
        val refs=prepared.map{it.line()}
        val rgbPreview=live && !Prefs.contentFilter
        StudioMetrics.current?.nativePreview=rgbPreview
        val first=refs.firstOrNull()?.substringBeforeLast(" ")?:"0 0"
        val temp=File(dir(c),"plan.tmp")
        temp.writeText(buildString{
            appendLine("${p.rescale} ${if(rgbPreview)1 else 0} $first ${passes.size}")
            passes.forEach{appendLine("${it.first} ${it.second}")}
            appendLine("${if(compact)1 else 0} ${refs.size}")
            refs.forEach{appendLine(it)}
            if(textId!=null)appendLine("queue-text $textId")
        })
        check(temp.renameTo(File(dir(c),"plan"))){"Cannot stage native settings."}
    }
}

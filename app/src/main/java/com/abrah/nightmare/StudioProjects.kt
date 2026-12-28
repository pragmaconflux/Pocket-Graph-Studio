package com.abrah.nightmare

import java.io.File
import kotlin.random.Random

/** Standalone subgraphs store only internal edges. Never borrow IDs from another workflow. */
internal fun StudioGraph.extractGroup(ids:Set<Int>):StudioGraph {
    require(ids.isNotEmpty() && ids.all{it in index}){"Select nodes first."}
    return StudioGraph(nodes.filter{it.id in ids}.map{n->n.copy(ins=n.ins.filterValues{it in ids})})
}

internal fun StudioGraph.insertGroup(fragment:StudioGraph,label:String):StudioGraph {
    require(fragment.nodes.isNotEmpty() && nodes.size+fragment.nodes.size<=64){"A workflow can hold 64 nodes."}
    val start=(index.keys.maxOrNull()?:0)+1
    val ids=fragment.nodes.mapIndexed{i,n->n.id to start+i}.toMap()
    val dx=(nodes.maxOfOrNull{it.x+it.width}?:-90f)+90-fragment.nodes.minOf{it.x}
    val dy=-fragment.nodes.minOf{it.y}
    val name=generateSequence(1){it+1}.map{if(it==1)label.take(40) else label.take(35)+" "+it}
        .first{candidate->nodes.none{it.group==candidate}}
    val added=fragment.nodes.map{n->
        val x=n.x+dx;val y=n.y+dy
        require(x in -50000f..50000f && y in -50000f..50000f && ids.getValue(n.id)<=999999){"Arrange the canvas to make room."}
        n.copy(id=ids.getValue(n.id),x=x,y=y,pinned=false,group=name,ins=n.ins.mapValues{ids.getValue(it.value)})
    }
    return StudioGraph(nodes+added)
}

// Keep the standard CLIPTextEncode wire format. Never replace a sampler's
// positive or negative connection just because the user added a new prompt.
internal fun StudioGraph.connectPromptEncoder():StudioGraph{
    val prompt=nodes.last()
    val encoder=nodes.singleOrNull{it.kind==StudioType.CLIP && !it.bypassed} ?: return this
    return if(prompt.kind==StudioType.TEXT && "clip" !in prompt.ins)connect(encoder.id,prompt.id,"clip") else this
}

internal enum class StudioTemplate(val label:String,val hint:String) {
    TEXT("Text to image","Advanced Prompt · 512 px"),
    NORMAL("Normal Prompt","Plain positive and negative text · 512 px"),
    PHOTO("Image to image","Pick a photo and adjust denoise"),
    PAINT("Selective regeneration","Paint over what should change"),
    EXTEND("Extend canvas","Choose a side and describe the new area"),
    SHARP("Upscale a photo","2× enlargement without diffusion"),
    REFERENCE("Guided generation","Add a local reference without wiring"),
    VARIANTS("Four variations","Randomized seeds · one workflow");

    fun create(photo:String=""):StudioGraph {
        val base=StudioGraph.starter()
        if(this==TEXT)return base
        if(this==NORMAL)return StudioGraph.starter(PocketComfy.Plan(
            "A red fox in a snowy pine forest at dawn, warm sunlight, photograph",512,512,170593567))
        if(this==REFERENCE)return base.add(StudioType.REFERENCE,-336f,28f)
        if(this==VARIANTS){
            val n=base.samplerNode()
            return base.replace(n.copy(params=n.params+mapOf("seed" to "0","after" to "randomize","batch" to "4")))
        }
        val decoder=base.nodes.single{it.kind==StudioType.DECODE}
        val simple=base.nodes.filterNot{it.kind in listOf(StudioType.NOTE,StudioType.DETAIL)}
            .map{n->when(n.kind){
                StudioType.SAVE->n.copy(ins=mapOf("images" to decoder.id),width=340f,extra=160f)
                StudioType.ADVANCED->n.copy(params=n.params+("builder" to PromptSheet.read("").set("scene","Natural light, realistic detail").json()))
                StudioType.SAMPLE->n.copy(params=n.params+("rescale" to "0"))
                StudioType.TEXT->n.copy(params=mapOf("text" to "blurry, text, watermark"))
                else->n
            }}
        val g=StudioGraph(simple.map{it.copy(pinned=false)})
        if(this==PHOTO){
            val loaded=g.toPhoto()
            val src=loaded.nodes.single{it.kind==StudioType.PHOTO}
            return loaded.replace(src.copy(params=mapOf("photo" to photo))).arrangeByDepth()
        }
        val kind=when(this){PAINT->StudioType.PAINT;EXTEND->StudioType.EXTEND;else->StudioType.UPSCALE}
        val src=StudioNode(g.index.keys.max()+1,StudioType.PHOTO,0f,0f,params=mapOf("photo" to photo))
        val links=if(this==SHARP)mapOf("image" to src.id) else mapOf("image" to src.id,"settings" to g.samplerNode().id)
        val op=StudioNode(src.id+1,kind,0f,0f,ins=links)
        val save=g.saveNode()!!.copy(ins=mapOf("images" to op.id))
        val settings=if(this==SHARP)emptyList() else g.nodes.filter{it.kind !in sinks}
        return StudioGraph(settings+listOf(src,op,save)).arrangeByDepth()
    }
}

internal fun StudioGraph.variations(count:Int,increment:Boolean):List<StudioGraph>{
    require(count in 1..16)
    val root=pipeline().sampler
    val sample=index[root]?:error("This workflow needs a sampler.")
    val start=sample.value("seed").toInt().takeIf{it>0}?:Random.nextInt(1,Int.MAX_VALUE)
    return List(count){i->
        val value=if(increment)((start.toLong()-1+i)%Int.MAX_VALUE+1).toInt() else Random.nextInt(1,Int.MAX_VALUE)
        replace(sample.copy(params=sample.params+mapOf("seed" to value.toString(),"batch" to "1","after" to "fixed")))
            .batch().first.single()
    }
}

/** Working pixel buffers only. Native model and driver memory is measured separately. */
internal data class PixelEstimate(val width:Int,val height:Int,val mib:Long)
internal fun StudioNode.border(edge:String):Int{
    val side=value("side")
    return if(side=="All" || side.contains(edge,true) ||
        (side=="Horizontal" && edge in listOf("Left","Right")) ||
        (side=="Vertical" && edge in listOf("Top","Bottom")))value("pixels").toInt() else 0
}

internal fun StudioNode.checkOutputSize(w:Int,h:Int,scaled:Boolean){
    require(w>0 && h>0 && w.toLong()*h<=9_437_184 && (!scaled || maxOf(w,h)<=6144)){
        "Stage #$id ($title) at $w × $h exceeds the image limit. Reduce the size, border or scale."
    }
}

// Validate the entire expanded batch before mutating the queue or the canvas.
// A recovery cursor supplies its own working image, even after removing the source.
internal fun preflight(jobs:List<StudioGraph>,resume:StudioGraph?,bounds:(StudioPipeline)->Pair<Int,Int>):List<Pair<Int,Int>?> =
    jobs.mapIndexed{index,job->
        if(job===resume)null else try{
            val pipe=job.pipeline()
            val size=bounds(pipe)
            pipe.estimate(size.first,size.second)
            size
        }catch(e:IllegalArgumentException){
            throw IllegalArgumentException("Job ${index+1} · ${e.message}",e)
        }
    }

internal fun StudioPipeline.estimate(w:Int,h:Int):PixelEstimate{
    var width=w
    var height=h
    require(width>0 && height>0){"Choose a local image again in Load Image."}
    var peak=width.toLong()*height*12
    var comparisons=0L
    val post=stages.drop(continuations.size)
    val edge=when{post.size<=3->640;post.size<=16->384;else->192}
    for(step in post){
        val n=step.node
        val area=width.toLong()*height
        val factor=n.params["scale"]?.toDoubleOrNull()?:1.0
        width=(width*factor).toInt()
        height=(height*factor).toInt()
        if(n.kind==StudioType.EXTEND){
            width+=n.border("Left")+n.border("Right")
            height+=n.border("Top")+n.border("Bottom")
        }
        val next=width.toLong()*height
        n.checkOutputSize(width,height,factor!=1.0)
        comparisons+=minOf(area,edge*edge.toLong())*4
        peak=maxOf(peak,area*4+next*12+comparisons)
    }
    return PixelEstimate(width,height,(peak+1048575)/1048576)
}

internal fun StudioPipeline.memoryKey()="run-pss-"+listOf(first.parts, first.width,first.height,
    first.cfg>1,first.adapters.size,load?.params?.get("photo"),guides.size,
    stages.map{it.node.kind to it.node.params.filterKeys{k->k in setOf("scale","tile","filter","pixels","side","device")}}).hashCode()

// Append the same prompt suffix across a seed series, leaving the canvas untouched.
internal fun StudioGraph.withPromptSuffix(suffix:String):StudioGraph{
    if(suffix.isBlank())return this
    val graph=unroute()
    var current=graph.index[pipeline().sampler]
    repeat(64){
        val n=current?:error("Connect an active positive prompt.")
        if(n.kind in listOf(StudioType.TEXT,StudioType.ADVANCED)){
            val original=index.getValue(n.id)
            val key=if(n.kind==StudioType.TEXT)"text" else "builder"
            val sheet=n.sheet
            val text=if(key=="text")n.value(key) else requireNotNull(sheet).get("scene")
            val next=listOf(text.trim(),suffix.trim()).filter{it.isNotBlank()}.joinToString(", ")
            val raw=if(key=="text")next else requireNotNull(sheet).set("scene",next).set("off:scene","").json()
            require(raw.length<=131072){"Shorten the prompt."}
            StudioGraph.validateField(key,raw)
            return replace(original.copy(params=original.params+(key to raw)))
        }
        current=graph.index[n.ins["positive"]]
    }
    error("Check the positive prompt connections.")
}

internal class StudioVersions(private val root:File){
    private fun folder(name:String)=File(root,java.util.UUID.nameUUIDFromBytes(name.toByteArray()).toString())
    fun entries(name:String)=folder(name).listFiles().orEmpty().filter{it.extension=="json"}.sortedByDescending{it.name}
    @Synchronized fun remember(name:String,g:StudioGraph){
        val dir=folder(name)
        val last=entries(name).firstOrNull()
        val json=g.json()
        if(last?.readText()==json)return
        check(dir.isDirectory||dir.mkdirs())
        val tmp=File.createTempFile("draft",".tmp",dir)
        try{
            tmp.writeText(json)
            val time=maxOf(System.currentTimeMillis(),(last?.nameWithoutExtension?.toLongOrNull()?:0)+1)
            check(tmp.renameTo(File(dir,"$time.json")))
            entries(name).drop(12).forEach{it.delete()}
        }finally{tmp.delete()}
    }
}

// Only the canvas sees collapsed headers. All wires and positions remain in the workflow.
internal fun StudioGraph.visibleNodes(folded:Set<String>):List<StudioNode>{
    if(folded.isEmpty())return nodes
    val seen=mutableSetOf<String>()
    return nodes.mapNotNull{n->when{
        n.group !in folded->n
        seen.add(n.group)->n.copy(collapsed=true,pinned=true)
        else->null
    }}
}

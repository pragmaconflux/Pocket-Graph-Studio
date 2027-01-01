package com.abrah.nightmare

import kotlin.random.Random

internal val edits=setOf(StudioType.REFINE,StudioType.PAINT,StudioType.DETAIL,StudioType.EXTEND)
internal val fragments=setOf(StudioType.SUBJECT,StudioType.SCENE,StudioType.LIGHT,StudioType.CAMERA)
internal val sinks=setOf(StudioType.SAVE,StudioType.PREVIEW)
internal fun expandChoices(text:String,seed:Int):String {
    if(!text.contains('{')) return text
    val rng=Random(seed)
    return Regex("""\{([^{}|\n]+(?:\|[^{}|\n]+)+)\}""").replace(text){ it.groupValues[1].split('|').random(rng).trim() }
}
internal data class ImageStep(val node:StudioNode,val settings:StudioPlan?,val detailSheet:PromptSheet?=null)
internal val referencePorts=listOf("reference","reference_2","reference_3")
internal data class StudioPipeline(val first:StudioPlan,val load:StudioNode?,val stages:List<ImageStep>,val save:Boolean,val sampler:Int,val reference:StudioNode?=null,val continuations:List<Pair<Int,Double>> = emptyList(),val guides:List<StudioNode> = emptyList())
// Only local image tools with a photo source can run without the MOSS pack.
internal val StudioPipeline.needsDiffusion:Boolean
    get()=load==null || sampler!=0 || stages.any{it.settings!=null}

// Bypass is evaluated on a transient graph. Never change the stored wires,
// descriptions, reference assignments or image settings to skip an operation.
private fun StudioType.passPort():String? = when(this){
    StudioType.LAYOUT,StudioType.REGION,StudioType.SUBTRACT,
    StudioType.SUBJECT,StudioType.SCENE,StudioType.LIGHT,StudioType.CAMERA -> "positive"
    StudioType.CUTOUT,StudioType.BACKDROP,StudioType.POSE,StudioType.GUIDE,
    StudioType.CONTROL,StudioType.UPSCALE,StudioType.SHARP,StudioType.REFINE,
    StudioType.PAINT,StudioType.EXTEND,StudioType.DETAIL -> "image"
    else -> null
}
internal fun StudioType.supportsSkip() =
    passPort()!=null || this==StudioType.REFERENCE || this==StudioType.TEXT || this==StudioType.ADVANCED

internal fun StudioGraph.canBypass(n:StudioNode):Boolean{
    if(n.bypassed || n.kind==StudioType.LORA)return true
    if(!n.kind.supportsSkip())return false
    if(n.kind!=StudioType.TEXT && n.kind!=StudioType.ADVANCED)return true
    // A positive prompt is mandatory. Only offer the shortcut on negative-only sources.
    val routed=unroute()
    val ports=routed.nodes.flatMap{it.ins.filterValues{source->source==n.id}.keys}
    return ports.isNotEmpty() && ports.all{it=="negative"}
}
internal fun StudioGraph.toggleBypass(id:Int):StudioGraph{
    val n=index.getValue(id)
    require(canBypass(n)) {
        if(n.kind==StudioType.SUPER)"Bypass Upscale Image to skip upscaling."
        else "This node needs to stay active. Bypass an optional node instead."
    }
    return replace(if(n.kind==StudioType.LORA)n.toggleLora() else n.copy(skipped=!n.skipped))
}

internal fun StudioGraph.unroute():StudioGraph {
    fun StudioNode.forwardPort()=when{
        kind.name.startsWith("ROUTE_")->"in"
        skipped->kind.passPort()
        else->null
    }
    if(nodes.none { it.skipped || it.kind.name.startsWith("ROUTE_") })return this
    fun upstream(id:Int):Int? {
        var n=index[id]?:return null
        repeat(65) {
            val port=n.forwardPort()?:return n.id
            n=index[n.ins[port]]?:return null
        }
        error("Reroute or bypass loop")
    }
    return StudioGraph(nodes.filter{it.forwardPort()==null}.map { n->
        n.copy(ins=n.ins.mapNotNull { (k,id)-> upstream(id)?.let { k to it } }.toMap())
    })
}

private fun StudioGraph.output():StudioNode {
    val outputs=nodes.filter { it.kind in sinks }
    require(outputs.count { it.kind==StudioType.SAVE }<=1 && outputs.count { it.kind==StudioType.PREVIEW }<=1 && outputs.isNotEmpty()) { "Use one Save Image or Preview Image output." }
    if(outputs.size==2) require(outputs.first().ins["images"]==outputs.last().ins["images"]) { "Connect Preview and Save to the same final image or remove one." }
    return outputs.firstOrNull { it.kind==StudioType.SAVE } ?: outputs.first()
}
internal fun StudioGraph.mainSampler():StudioNode {
    val g=unroute()
    var n=g.output()
    var fallback:StudioNode?=null
    repeat(65) {
        if (n.kind==StudioType.SAMPLE) return index.getValue(n.id)
        if(n.kind in edits) fallback=g.index[n.ins["settings"]]
        val next=g.index[n.ins["images"] ?: n.ins["image"] ?: n.ins["samples"]]
        if(next==null) return index[fallback?.id] ?: nodes.firstOrNull { it.kind==StudioType.SAMPLE } ?: error("Add a KSampler.")
        n=next
    }
    error("Check the sampler wiring.")
}
internal fun StudioGraph.pipeline():StudioPipeline = executionPlan
internal fun StudioGraph.buildPipeline(
    allowSharedDetail: () -> Boolean = {
        StudioBaseImageCache.supportsFace(DeviceProbe.caps().arch, android.os.Build.MODEL)
    }
):StudioPipeline {
    val resolvedGraph=unroute()
    val g=if(resolvedGraph.nodes.none{it.skipped})resolvedGraph else StudioGraph(resolvedGraph.nodes.map{n->
        when{
            !n.skipped -> n
            n.kind==StudioType.TEXT || n.kind==StudioType.ADVANCED -> {
                require(resolvedGraph.nodes.none{it.ins["positive"]==n.id}){
                    "Enable the positive prompt on #"+n.id+" before generating."
                }
                n.copy(kind=StudioType.TEXT,params=mapOf("text" to ""),ins=n.ins-referencePorts,skipped=false)
            }
            else -> n
        }
    })
    val output=g.output()
    val extra=ArrayList<ImageStep>()
    var photo:StudioNode?=null
    var first:StudioPlan?=null
    val guides=mutableListOf<StudioNode>()
    val continuations=mutableListOf<Pair<Int,Double>>()
    var main=0
    val scoped=mutableMapOf<Int,List<StudioNode>>()
    fun source(n:StudioNode,key:String)=g.index[n.ins[key]] ?: error("Connect ${n.title} → $key.")
    val decoders=g.nodes.filter { it.kind==StudioType.DECODE }
    fun plan(n:StudioNode,d:StudioNode?):StudioPlan {
        require(n.kind==StudioType.SAMPLE) { "Connect a KSampler for the pass settings." }
        val decoder=d ?: decoders.firstOrNull() ?: error("Add a VAE Decode node and connect its VAE.")
        val save=StudioNode(-1,StudioType.SAVE,0f,0f,params=mapOf("prefix" to (output.params["prefix"]?:"Preview")),ins=mapOf("images" to decoder.id))
        val latent=StudioNode(-2,StudioType.LATENT,0f,0f)
        val prepared=if(g.index[n.ins["latent_image"]]?.kind==StudioType.LATENT)n else n.copy(ins=n.ins+("latent_image" to latent.id))
        val all=g.nodes.filter { it.kind !in sinks && it.kind!=StudioType.NOTE }.map { node ->
            when(node.id){decoder.id->node.copy(ins=node.ins+("samples" to n.id)); n.id->prepared; else->node}
        }+listOf(save,latent)
        val connected=mutableSetOf<Int>()
        fun upstream(at:StudioNode){
            if(connected.add(at.id) && at.kind!=StudioType.TEXT)
                listOf("positive","negative").forEach{port->g.index[at.ins[port]]?.let{upstream(it)}}
        }
        upstream(n)
        val resolved=all.filter{it.id in connected && it.kind==StudioType.ADVANCED}.associate { a->
            val result=g.resolveAdvanced(a)
            if(result.images.isNotEmpty()){
                var pos=g.index[n.ins["positive"]]
                repeat(64){if(pos?.kind!=StudioType.ADVANCED)pos=g.index[pos?.ins?.get("positive")]}
                require(pos?.id==a.id){"Connect visual references to the positive Advanced Prompt only."}
                require(g.index[n.ins["latent_image"]]?.kind in listOf(StudioType.LATENT,StudioType.SAMPLE)){"Use references on the first text sampler."}
                scoped[n.id]=result.images
            }
            a.id to a.copy(kind=StudioType.TEXT,params=mapOf("text" to result.text),ins=a.ins-referencePorts)
        }
        val compiled=StudioGraph(all.map { original ->
            val node=resolved[original.id]?:original
            if(node.id !in connected || node.kind !in fragments) node else {
                var part=node
                val words=mutableListOf<String>()
                while(part.kind in fragments) {
                    require(words.size<65){"Check prompt section wiring."}
                    words.add(part.value("phrase").trim())
                    val previous=source(part,"positive")
                    part=resolved[previous.id]?:previous
                }
                require(part.kind==StudioType.TEXT) { "Connect prompt sections after a Normal Prompt node." }
                val phrase=(listOf(part.value("text"))+words.reversed()).filter { it.isNotEmpty() }.joinToString(", ")
                require(phrase.length<=StudioPrompt.CHARACTERS) { "Combined prompt exceeds 65,536 characters. Shorten your prompt sections." }
                node.copy(kind=StudioType.TEXT,ins=part.ins,params=mapOf("text" to phrase))
            }
        })
        val plan=compiled.withRegions().compileCore()
        val grouped=all.filter{it.id in connected && it.kind==StudioType.ADVANCED && it.sheet?.get("columns")=="1"}
        if(grouped.isEmpty())return plan
        val advanced=grouped.singleOrNull()?:error("Use one Advanced Prompt to assign subject regions.")
        var positive=g.index[n.ins["positive"]]
        repeat(64){if(positive?.id!=advanced.id)positive=g.index[positive?.ins?.get("positive")]}
        require(positive?.id==advanced.id && !StudioNative.classic(plan.parts["model"]) && plan.layout.isBlank() &&
            MossLayout.parse(plan.positive)==null){"Subject columns require a MOSS positive prompt without another layout."}
        return plan.copy(layout=requireNotNull(advanced.sheet).subjectColumns())
    }
    fun add(n:StudioNode,p:StudioPlan?) {
        n.params.forEach { (key,v)->StudioGraph.validateField(key,v) }
        n.params["scale"]?.let {require(it in listOf("1","1.5","2","3","4"))}
        if(n.kind==StudioType.UPSCALE || n.kind==StudioType.REFINE){
            require(n.value("filter") in listOf("Neural","Smooth","Pixel","Real-ESRGAN","Photo 2x","Anime 2x")){"Choose a supported upscale filter."}
            if(n.value("filter")=="Real-ESRGAN")require(n.value("scale")!="1"){"Choose a Real-ESRGAN scale above 1."}
            if(n.value("filter") in listOf("Photo 2x","Anime 2x"))require(n.value("scale")=="2"){"Set Scale to 2 for the direct 2× models."}
            if(n.value("filter")=="Neural")require(n.value("scale") in listOf("1.5","2","3")){"Neural scaling supports 1.5×, 2× or 3×."}
        }
        n.params["tile"]?.let {require(it in listOf("512","768","1024"))}
        if(n.kind==StudioType.PAINT)require(n.value("mask").isNotBlank()){"Open Inpaint and paint a mask first."}
        if(n.kind==StudioType.EXTEND)require(n.value("pixels").toIntOrNull() in 32..512){"Outpaint by 32–512 pixels."}
        if(p!=null) {
            require(p.subtraction==0.0) { "Bypass Negative Subtract for image refinement. Use CFG above 1 for a negative prompt." }
            require(p.layout.isBlank()) { "Layout applies to the first text pass only. Use plain prompts for refinement." }
            if(first==null) first=p
            require(p.parts==first!!.parts) { "Share the same model, VAE and text encoder across passes." }
        }
        val sheet=if(n.kind==StudioType.DETAIL){
            require(n.value("detect") in detailModes){"Select a valid detail mode."}
            require(n.value("target") in listOf("All","Leftmost","Rightmost","Largest","Highest confidence")){"Choose a detail target."}
            g.detailSheet(source(n,"settings"))
        }else null
        extra.add(ImageStep(n,p,sheet))
    }
    val seen=mutableSetOf<Int>()
    fun walk(n:StudioNode,d:StudioNode?=null) {
        require(seen.add(n.id)) { "Circular image chain." }
        when(n.kind) {
            StudioType.PHOTO -> {
                require(n.value("photo").matches(Regex("[0-9a-f]{64}"))) { "Choose a local photo in Load Image." }
                photo=n
            }
            StudioType.DECODE -> walk(source(n,"samples"),n)
            StudioType.SAMPLE -> {
                if(main==0)main=n.id
                val p=plan(n,d)
                val input=source(n,"latent_image")
                when(input.kind) {
                    StudioType.LATENT -> {
                        main=n.id
                        first=p
                        guides.addAll(scoped[n.id].orEmpty())
                        for(port in referencePorts){
                            var src=g.index[n.ins[port]]?:continue
                            if(src.kind==StudioType.REFERENCE && src.bypassed)continue
                            val options=mutableMapOf<String,String>()
                            if(src.kind==StudioType.GUIDE || src.kind==StudioType.CONTROL){
                                options.putAll(src.params)
                                StudioGraph.validateField("influence",src.value("influence"))
                                if(src.value("influence").toDouble()==0.0)continue
                                if(src.kind==StudioType.CONTROL)require(src.value("control").matches(Regex("[0-9a-f]{64}"))){"Choose a local ControlNet file."}
                                src=source(src,"image")
                            }
                            if(src.kind==StudioType.POSE){
                                StudioGraph.validateField("threshold",src.value("threshold"))
                                options["threshold"]=src.value("threshold")
                                src=source(src,"image")
                            }
                            if(src.kind==StudioType.REFERENCE){
                                if(src.bypassed)continue
                                validateReference(src.params)
                                require(options.isEmpty()){"Set strength directly on Image Reference."}
                                if(src.value("photo").isBlank() || src.value("influence").toDouble()==0.0)continue
                            }
                            require(src.kind in listOf(StudioType.REFERENCE,StudioType.PHOTO) && src.value("photo").matches(Regex("[0-9a-f]{64}"))){"Connect a selected Load Image to $port."}
                            guides.add(src.copy(params=src.params+options))
                        }
                        // Only the root text sampler reached from the output gets automatic guidance.
                        if (!StudioNative.classic(p.parts["model"])) {
                            for (ref in nodes.filter { it.standalone && !it.bypassed && it.value("photo").isNotBlank() }) {
                                validateReference(ref.params)
                                if (ref.value("influence").toDouble() > 0 && nodes.none { ref.id in it.ins.values })
                                    guides.add(ref)
                            }
                        }
                    }
                    StudioType.ENCODE -> { walk(source(input,"pixels")); add(input,p) }
                    StudioType.SAMPLE -> {
                        walk(input,d)
                        val a=checkNotNull(first)
                        require(photo==null && extra.size==continuations.size && continuations.size<7){"Use up to eight chained KSamplers after Empty Latent. For photo passes use Image to Image."}
                        require(scoped[n.id].orEmpty()==scoped[main].orEmpty()){"Use the same reference inputs on chained samplers."}
                        require(p.copy(width=a.width,height=a.height,seed=a.seed)==a && referencePorts.none{it in n.ins}){
                            "Direct latent passes share the first prompt, CFG, steps, adapters and schedule. Change seed or continuation denoise. Use Image to Image for other settings."
                        }
                        require((n.params["batch"]?:"1")=="1"){"Set batch on the first KSampler only."}
                        val strength=n.params["continuation"]?.toDouble()?:0.45
                        continuations.add(p.seed to strength)
                        extra.add(ImageStep(n,p))
                    }
                    else -> error("Use Empty Latent, Image to Image or a previous KSampler.")
                }
            }
            StudioType.CUTOUT,StudioType.BACKDROP->{
                walk(source(n,"image"))
                val bg=g.index[n.ins["background"]]
                if(bg!=null)require(bg.kind==StudioType.PHOTO && bg.value("photo").matches(Regex("[0-9a-f]{64}"))){"Use a selected Load Image as the background."}
                add(if(bg==null)n else n.copy(params=n.params+("photo" to bg.value("photo"))),null)
            }
            StudioType.UPSCALE,StudioType.SHARP,StudioType.POSE -> {
                walk(source(n,"image"))
                val loader=g.index[n.ins["upscale_model"]]
                add(if(loader!=null)n.copy(params=n.params+("filter" to loader.value("upscaler"))) else n,null)
            }
            in edits -> {
                walk(source(n,"image"))
                val settings=source(n,"settings")
                if(main==0)main=settings.id
                val pass=plan(settings,null)
                // Negative Subtract runs in the base sampler's isolated process.
                // A detail crop sharing that sampler uses the ordinary image-edit engine.
                // Keep rejecting subtraction explicitly wired to a separate edit sampler.
                val sharedDetail = n.kind == StudioType.DETAIL && pass.subtraction > 0.0 &&
                    photo == null && settings.id == main && first?.subtraction == pass.subtraction &&
                    allowSharedDetail()
                add(n, if(first == null) pass else pass.copy(
                    layout="", rescale=0.0, taper=false,
                    subtraction=if(sharedDetail) 0.0 else pass.subtraction
                ))
            }
            else -> error("Connect a supported image path to the output.")
        }
    }
    walk(source(output,"images"))
    val p=first ?: StudioPlan("Photo","",512,512,42,8,1.0,"euler",0.0,emptyList(),output.params["prefix"]?:"Preview")
    StudioGraph.validateField("prefix",p.prefix)
    require(g.nodes.none{it.kind==StudioType.SAMPLE && it.ins.keys.any{port->port in referencePorts} && g.index[it.ins["latent_image"]]?.kind!=StudioType.LATENT}){"Reference requires the first text sampler."}
    require(guides.size<=3){"MOSS accepts three images total. Bypass or clear an Image Reference."}
    if(StudioNative.classic(p.parts["model"]))require(photo==null && guides.size<=1 && guides.all{"control" in it.params} && extra.all{it.settings==null}){
        "Use one Apply ControlNet with an SD 1.5 checkpoint or remove the reference."
    }else require(guides.none{"control" in it.params}){"Use the MOSS pose LoRA and reference input for MOSS. Apply ControlNet requires SD 1.5."}
    if(p.adapters.any{it.first=="moss_image_sft_pose_control_lora.safetensors"})require(guides.size==1 && p.speed==0.0 && p.parts["model"]!=StudioFiles.BASE_NAME){
        "MOSS pose requires one skeleton reference, SFT and the speed adapter off."
    }
    require(!p.taper || photo==null){"Use Fixed guidance on image edits."}
    require(extra.none{it.node.kind!=StudioType.SAMPLE && (it.settings?.rescale?:0.0)>0}){"Use zero CFG rescale on image edits."}
    return StudioPipeline(p,photo,extra,output.kind==StudioType.SAVE,main,guides.firstOrNull(),continuations,guides)
}

// Add the pass to existing phone drafts without rewriting prompts, seeds or pinned positions.
internal fun StudioGraph.withDetailer():StudioGraph {
    require(pipeline().stages.none{it.node.kind==StudioType.DETAIL}){
        "This workflow already has an active detailer. Edit it or bypass it first."
    }
    val sink=output()
    val last=index.getValue(sink.ins.getValue("images"))
    val before=if(last.kind==StudioType.UPSCALE)last else sink
    val input=before.ins.getValue(if(before===sink)"images" else "image")
    val settings=mainSampler().id
    val right=nodes.maxOf{it.x+it.width}+64f
    val x=if(right<=50000f)right else before.x
    val y=if(right<=50000f)before.y else nodes.maxOf{it.y+it.height}+48f
    require(y<=50000f){"Make space for the detailer first."}
    val graph=add(StudioType.DETAIL,x,y)
    val n=graph.nodes.last()
    val detail=n.copy(width=320f,params=n.params+mapOf("detect" to DETAIL_ALL,"target" to "All",
        "tile" to "512","denoise" to "0.30"),ins=mapOf("image" to input,"settings" to settings))
    return StudioGraph(graph.nodes.map {
        when{
            it.id==n.id -> detail
            before===sink && it.kind in sinks -> it.copy(ins=it.ins+("images" to n.id))
            it.id==before.id -> it.copy(ins=it.ins+("image" to n.id))
            else -> it
        }
    }).also{it.pipeline()}
}

// Add a connected image operation before both final sinks.
internal fun StudioGraph.insertImage(t:StudioType):StudioGraph {
    val dest=output()
    val prev=index[dest.ins["images"]]?:error("Connect a final image first.")
    val next=add(t,dest.x,dest.y)
    val n=next.nodes.last()
    val links=mutableMapOf("image" to prev.id)
    if(t in edits) links["settings"]=samplerNode().id
    return next.copy(nodes=next.nodes.map {
        when { it.id==n.id->it.copy(ins=links)
            it.kind in sinks->it.at(it.x,it.y+n.height+52f).copy(ins=mapOf("images" to n.id))
            else->it }
    })
}
internal fun StudioGraph.toPhoto():StudioGraph {
    val sampler=samplerNode()
    val old=index[sampler.ins["latent_image"]] ?: error("Connect the latent input first.")
    require(old.kind==StudioType.LATENT){"Choose a sampler with an empty latent input."}
    val prepared=replace(sampler.copy(params=sampler.params+mapOf("rescale" to "0","guidance" to "Fixed")))
    val g=prepared.add(StudioType.PHOTO,old.x,old.y)
    val photo=g.nodes.last()
    val next=g.add(StudioType.ENCODE,photo.x,photo.y+photo.height+48)
    return next.replace(old.at(old.x-340,old.y)).connect(photo.id,next.nodes.last().id,"pixels")
        .connect(next.nodes.last().id,sampler.id,"latent_image")
}
internal fun StudioGraph.nextSampler():StudioGraph {
    val decoder=nodes.firstOrNull { it.kind==StudioType.DECODE && it.ins["samples"]==samplerNode().id } ?:error("Connect KSampler to VAE Decode.")
    val old=samplerNode()
    val g=add(StudioType.SAMPLE,decoder.x+350,decoder.y)
    val next=g.nodes.last()
    return g.replace(next.copy(params=old.params+("batch" to "1"),ins=(old.ins-referencePorts)+("latent_image" to old.id))).connect(next.id,decoder.id,"samples")
}

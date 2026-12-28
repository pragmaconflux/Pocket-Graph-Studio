package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject

/** Each supported desktop node has one output at slot zero, or is a sink. */
internal enum class StudioType(
    val desktop: String, val title: String, val output: String,
    val inputs: List<Pair<String, String>> = emptyList(),
    val defaults: Map<String, String> = emptyMap()
) {
    MODEL("UNETLoader", "Load Diffusion Model", "MODEL", defaults = mapOf("model" to "MOSS SFT · Q4_0")),
    CLIP("CLIPLoader", "Load Text Encoder", "CLIP", defaults = mapOf("encoder" to "Qwen3.5 9B · Q4_0")),
    VAE("VAELoader", "Load VAE", "VAE", defaults = mapOf("vae" to "MOSS VAE")),
    LORA("LoraLoaderModelOnly", "Load LoRA", "MODEL", listOf("model" to "MODEL"),
        mapOf("lora" to PocketComfy.SPEED, "strength" to "1.0","enabled" to "on","trigger" to "")),
    ADVANCED("StudioAdvancedPrompt","Advanced Prompt","CONDITIONING",
        listOf("clip" to "CLIP","reference" to "IMAGE","reference_2" to "IMAGE","reference_3" to "IMAGE"),
        mapOf("builder" to "","target0" to "s1","target1" to "s1.face","target2" to "s1.clothes")),
    REFERENCE("StudioImageReference","Image Reference","IMAGE", defaults=mapOf(
        "photo" to "","influence" to "1","crop" to "0,0,100,100","isolate" to "","locked" to "off","preserveRef" to "off","auto" to "on")),
    TEXT("CLIPTextEncode", "CLIP Text Encode", "CONDITIONING", listOf("clip" to "CLIP"), mapOf("text" to "")),
    LAYOUT("StudioMossLayout", "MOSS Layout Prompt", "CONDITIONING",
        listOf("positive" to "CONDITIONING"), mapOf("layout" to "")),
    SUBTRACT("NegativeEmbeddingSubtraction", "Negative Subtract", "CONDITIONING",
        listOf("positive" to "CONDITIONING", "negative" to "CONDITIONING"), mapOf("amount" to "0.15")),
    LATENT("EmptyFlux2LatentImage", "Empty Latent Image", "LATENT",
        defaults = mapOf("width" to "512", "height" to "512")),
    SAMPLE("KSampler", "KSampler", "LATENT", listOf("model" to "MODEL", "positive" to "CONDITIONING",
        "negative" to "CONDITIONING", "latent_image" to "LATENT","reference" to "IMAGE","reference_2" to "IMAGE","reference_3" to "IMAGE"),
        linkedMapOf("seed" to "42", "steps" to "4", "cfg" to "1.25", "sampler" to "euler", "scheduler" to "normal",
            "after" to "fixed", "batch" to "1","rescale" to "0","continuation" to "0.45","guidance" to "Fixed")),
    DECODE("VAEDecode", "VAE Decode", "IMAGE", listOf("samples" to "LATENT", "vae" to "VAE")),
    PHOTO("StudioLoadImage","Load Image","IMAGE",defaults=mapOf("photo" to "")),
    ENCODE("StudioImageEncode","Image to Image","LATENT",listOf("pixels" to "IMAGE"),mapOf("denoise" to "0.45","preserve" to "0")),
    REGION("StudioRegion","Regional Prompt","CONDITIONING",listOf("positive" to "CONDITIONING"),mapOf("phrase" to "","placement" to "Left","x" to "0","y" to "0","regionWidth" to "50","regionHeight" to "100")),
    CUTOUT("StudioCutout","Remove Background","IMAGE",listOf("image" to "IMAGE"),mapOf("edge" to "0.5","softness" to "0.35")),
    BACKDROP("StudioBackdrop","Replace Background","IMAGE",listOf("image" to "IMAGE","background" to "IMAGE"),mapOf("edge" to "0.5","softness" to "0.35","fillColor" to "#FFFFFF")),
    SUPER("StudioSuperResolution","Load Upscale Model","UPSCALE_MODEL",defaults=mapOf("upscaler" to "Real-ESRGAN")),
    POSE("StudioOpenPose","OpenPose · Body","IMAGE",listOf("image" to "IMAGE"),mapOf("threshold" to "0.30")),
    GUIDE("StudioReference","Reference Strength","IMAGE",listOf("image" to "IMAGE"),mapOf("influence" to "1")),
    CONTROL("StudioControlNet","Apply ControlNet · SD 1.5","IMAGE",listOf("image" to "IMAGE"),mapOf("control" to "","influence" to "1")),
    UPSCALE("StudioUpscale","Upscale Image","IMAGE",listOf("image" to "IMAGE","upscale_model" to "UPSCALE_MODEL"),mapOf("scale" to "2","filter" to "Smooth","sharpen" to "0","blend" to "1","device" to "CPU","keepOriginal" to "off")),
    SHARP("StudioSharpen","Sharpen Detail","IMAGE",listOf("image" to "IMAGE"),mapOf("sharpen" to "0.35","radius" to "1")),
    REFINE("StudioHires","High-res Refine","IMAGE",listOf("image" to "IMAGE","settings" to "LATENT"),mapOf("scale" to "1.5","denoise" to "0.28","tile" to "768","filter" to "Smooth","sharpen" to "0","blend" to "1","device" to "CPU","keepOriginal" to "off")),
    PAINT("StudioPaint","Inpaint","IMAGE",listOf("image" to "IMAGE","settings" to "LATENT"),mapOf("mask" to "","denoise" to "0.65","tile" to "768","feather" to "6","invert" to "off")),
    EXTEND("StudioExtend","Outpaint","IMAGE",listOf("image" to "IMAGE","settings" to "LATENT"),mapOf("side" to "All","pixels" to "128","denoise" to "0.85","tile" to "768","feather" to "8","overlap" to "16","fill" to "Mirror")),
    DETAIL("StudioDetail","Face / Hand / Foot Detail","IMAGE",listOf("image" to "IMAGE","settings" to "LATENT"),mapOf("detect" to "Face","denoise" to "0.32","tile" to "768","target" to "Largest","confidence" to "0.30","padding" to "0.12","feather" to "6","hands" to "0.25","feet" to "0.25","pick" to "off")),
    PREVIEW("PreviewImage","Preview Image","",listOf("images" to "IMAGE")),
    SUBJECT("StudioSubject","Subject","CONDITIONING",listOf("positive" to "CONDITIONING"),mapOf("phrase" to "")),
    SCENE("StudioEnvironment","Environment","CONDITIONING",listOf("positive" to "CONDITIONING"),mapOf("phrase" to "")),
    LIGHT("StudioLighting","Lighting","CONDITIONING",listOf("positive" to "CONDITIONING"),mapOf("phrase" to "")),
    CAMERA("StudioCamera","Camera","CONDITIONING",listOf("positive" to "CONDITIONING"),mapOf("phrase" to "")),
    ROUTE_MODEL("StudioRouteMODEL","Reroute · model","MODEL",listOf("in" to "MODEL")),
    ROUTE_CLIP("StudioRouteCLIP","Reroute · clip","CLIP",listOf("in" to "CLIP")),
    ROUTE_VAE("StudioRouteVAE","Reroute · vae","VAE",listOf("in" to "VAE")),
    ROUTE_CONDITIONING("StudioRouteCONDITIONING","Reroute · conditioning","CONDITIONING",listOf("in" to "CONDITIONING")),
    ROUTE_LATENT("StudioRouteLATENT","Reroute · latent","LATENT",listOf("in" to "LATENT")),
    ROUTE_IMAGE("StudioRouteIMAGE","Reroute · image","IMAGE",listOf("in" to "IMAGE")),
    SAVE("SaveImage", "Save Image", "", listOf("images" to "IMAGE"), mapOf("prefix" to "Studio")),
    /** Words on the canvas. It has no sockets and never affects a picture. */
    NOTE("Note","Notes","",defaults=mapOf("note" to ""))
}

internal data class StudioNode @JvmOverloads constructor(
    val id: Int, val kind: StudioType, val x: Float, val y: Float,
    val params: Map<String, String> = kind.defaults, val ins: Map<String, Int> = emptyMap(),
    val width: Float = 260f, val extra: Float = 0f, val collapsed: Boolean = false, val group:String="", val tint:Int=0, val pinned:Boolean=false,
    val skipped:Boolean=false
) {
    // Preserve the Java graph tools' original copy signature.
    @JvmName("copy") @JvmOverloads
    fun copyKeepingPin(id:Int,kind:StudioType,x:Float,y:Float,params:Map<String,String>,ins:Map<String,Int>,
                       width:Float,extra:Float,collapsed:Boolean,group:String,tint:Int,pinned:Boolean=this.pinned)=
        copy(id,kind,x,y,params,ins,width,extra,collapsed,group,tint,pinned,skipped)
    fun at(px:Float,py:Float)=if(pinned)this else copy(x=px,y=py)
    // File ports keep their original indexes even when absent on the canvas.
    val visibleInputs = when (kind) {
        StudioType.ADVANCED -> kind.inputs.take(1)
        StudioType.SAMPLE -> kind.inputs.take(4)
        else -> kind.inputs
    }
    val standalone get() = kind == StudioType.REFERENCE && params["auto"] == "on"
    val socketOutput get() = if (standalone) "" else kind.output
    val sheet by lazy { if(kind==StudioType.ADVANCED)runCatching{PromptSheet.read(value("builder"))}.getOrNull() else null }
    val refLabels by lazy { sheet?.targets().orEmpty() }
    val bypassed get() = if(kind==StudioType.LORA) params["enabled"]=="off" else skipped
    fun toggleLora() = copy(params=params+("enabled" to if (bypassed) "on" else "off"))
    val title get() = if (bypassed) kind.title+" · Off" else if (kind == StudioType.TEXT) "Text Encode" else kind.title
    val height get() = if (collapsed) 36f else extra + when (kind) {
        StudioType.ADVANCED -> 54f + 27f * visibleInputs.size + 68f
        StudioType.TEXT,StudioType.NOTE -> 172f
        StudioType.REFERENCE -> 248f
        StudioType.SAVE,StudioType.PREVIEW -> 265f
        else -> 54f + 27f * maxOf(visibleInputs.size, if (kind.output.isEmpty()) 0 else 1) + 34f * shown.size
    }
    // Most LoRAs need no trigger words, so the card only grows when some are set.
    val shown get() = if(kind==StudioType.LORA && params["trigger"].isNullOrBlank()) params-"trigger" else params
    fun value(name: String) = params.getValue(name)
    val fieldTop get() = if(kind==StudioType.NOTE)45f else 45f + 27f * maxOf(1, visibleInputs.size)
    fun fieldAt(yInCard: Float): String? {
        if (collapsed) return null
        val offset = yInCard - fieldTop
        if (offset < 0 || yInCard >= height - 6) return null
        if (kind == StudioType.TEXT) return "text"
        if (kind == StudioType.NOTE) return "note"
        return shown.keys.elementAtOrNull((offset / 34).toInt())?.takeUnless { it in listOf("model","encoder","vae") }
    }
}

internal data class StudioPlan @JvmOverloads constructor(
    val positive: String, val negative: String, val width: Int, val height: Int, val seed: Int,
    val steps: Int, val cfg: Double, val scheduler: String, val speed: Double,
    val adapters: List<Pair<String, Double>>, val prefix: String, val subtraction: Double = 0.0, val layout: String = "",
    val parts: Map<String,String> = emptyMap(), val rescale:Double = 0.0, val taper:Boolean = false
)

internal data class StudioGraph(val nodes: List<StudioNode>) {
    // Graph edits create new immutable snapshots, so validation and queueing can share this plan.
    val executionPlan by lazy { buildPipeline() }
    val index = nodes.associateBy { it.id }
    /** Image Reference names, taken from the Advanced Prompt fields they feed, so they follow the connection. */
    private val imageNames by lazy {
        val uses=mutableMapOf<Int,MutableList<String>>()
        for(n in nodes.filter{it.kind==StudioType.ADVANCED})for((i,port) in referencePorts.withIndex()){
            val label=n.refLabels[n.params["target$i"]]?:continue
            var src=index[n.ins[port]]
            val seen=mutableSetOf<Int>()
            while(src?.kind==StudioType.ROUTE_IMAGE && seen.add(src.id))src=index[src.ins["in"]]
            if(src?.kind!=StudioType.REFERENCE)continue
            val field=label.substringAfter(" · ")
            val owner=label.substringBefore(" · ",field)
            val several=n.sheet?.ids.orEmpty().size>1
            uses.getOrPut(src.id){mutableListOf()}.add(field+" reference"+if(several && owner!=field)" · $owner" else "")
        }
        uses.mapValues{it.value.distinct().joinToString(" + ")}
    }
    fun name(n:StudioNode)=imageNames[n.id]?.let{if(n.bypassed)"$it · Off" else it}?:n.title
    fun replace(node: StudioNode) = copy(nodes = nodes.map { if (it.id == node.id) node else it })
    fun saveNode() = nodes.firstOrNull { it.kind == StudioType.SAVE }
    /** The title given to saved images. */
    fun title() = saveNode()?.value("prefix").orEmpty()
    fun titled(title: String) = saveNode()?.let { replace(it.copy(params = it.params + ("prefix" to title))) } ?: this
    fun pin(ids:Set<Int>,locked:Boolean)=copy(nodes=nodes.map{if(it.id in ids)it.copy(pinned=locked) else it})
    // Auto-insertions and Arrange must not cover a pinned card.
    private fun clearPins(n:StudioNode):StudioNode{
        if(n.pinned)return n
        var y=n.y
        for(other in nodes.filter{it.pinned}.sortedBy{it.y}){
            if(other.x<n.x+n.width+16 && other.x+other.width+16>n.x && other.y<y+n.height+16 && other.y+other.height+16>y)
                y=other.y+other.height+38f
        }
        require(y<=50000f){"Make room by unlocking or moving a node."}
        return if(y==n.y)n else n.copy(y=y)
    }
    fun arrangeByDepth(): StudioGraph {
        // Lay out each dependency depth in its own column, keeping pinned cards as obstacles.
        val depths=mutableMapOf<Int,Int>()
        fun depth(node:StudioNode):Int {
            depths[node.id]?.let{return it}
            depths[node.id]=0
            val level=node.ins.values.mapNotNull{index[it]}.maxOfOrNull{depth(it)+1}?:0
            depths[node.id]=level
            return level
        }
        val placed=mutableMapOf<Int,StudioNode>()
        var x=0f
        for(column in nodes.groupBy{depth(it)}.toSortedMap().values){
            var y=0f
            for(n in column.sortedWith(compareBy({it.group},{it.y},{it.id}))){
                if(n.pinned)continue
                val next=clearPins(n.at(x,y))
                require(next.x<=50000f && next.y<=50000f){"Unlock or resize nodes before arranging."}
                placed[n.id]=next
                y=next.y+next.height+68f+if(n.group.isNotBlank())32f else 0f
            }
            x+=column.maxOf{it.width}+96f
        }
        return StudioGraph(nodes.map{placed[it.id]?:it})
    }
    // Historical layout is also used by the desktop fixture generators and migration checks.
    fun arrange(): StudioGraph {
        val left = listOf(StudioType.CLIP, StudioType.MODEL, StudioType.LORA, StudioType.LATENT, StudioType.VAE)
        val right = listOf(StudioType.ADVANCED, StudioType.TEXT, StudioType.LAYOUT, StudioType.SUBTRACT, StudioType.SAMPLE, StudioType.DECODE, StudioType.SAVE)
        val positions = mutableMapOf<Int, StudioNode>()
        fun stack(kinds: List<StudioType>, x: Float) {
            var y = 0f
            for (kind in kinds) for (node in nodes.filter { it.kind == kind }) {
                if (kind == StudioType.VAE) y = maxOf(y, 815f)
                if (kind == StudioType.SAMPLE) y += 16f
                val placed=clearPins(node.at(x,y))
                positions[node.id]=placed
                if(!node.pinned){
                    val formerPorts=if(node.collapsed)0 else node.kind.inputs.size-node.visibleInputs.size
                    y=placed.y+node.height+48f+formerPorts*27f
                }
            }
        }
        stack(left,0f)
        stack(StudioType.entries.filter { it !in left && it !in right }, (nodes.maxOfOrNull { it.width } ?: 260f)*2+210f)
        stack(right,102f + (nodes.filter { it.kind in left }.maxOfOrNull { it.width } ?: 260f))
        return copy(nodes=nodes.map { positions.getValue(it.id) })
    }
    // The 0.3.0 template can be upgraded without moving a user's hand-placed nodes.
    fun upgradeLayout(): StudioGraph {
        val old = starterPositions(PocketComfy.Plan("")).index
        val layout=arrange()
        // 0.3.1 had no batch and seed-mode rows. Its lower cards sit 68 units higher.
        fun matches(legacy:Boolean) = nodes.size==old.size && nodes.all {
            val before=old[it.id]
            val expected=if(legacy) before else layout.index[it.id]
            val delta=if(!legacy && it.kind in listOf(StudioType.DECODE, StudioType.SAVE)) 68f else 0f
            before?.kind==it.kind && expected!=null && expected.x==it.x && expected.y-delta==it.y
        }
        return if(matches(true) || matches(false)) layout else this
    }
    fun duplicate(id:Int): StudioGraph {
        val src = index.getValue(id)
        val added = add(src.kind,src.x,src.y)
        return added.replace(src.copy(id=added.nodes.last().id,pinned=false,x=(src.x+36).coerceAtMost(49999f),y=(src.y+55).coerceAtMost(49999f)))
    }
    fun samplerNode(): StudioNode {
        return mainSampler()
    }
    // Resolve all seeds at submission. A saved PNG records a single reproducible job.
    fun batch(): Pair<List<StudioGraph>,StudioGraph> {
        val pipe = pipeline()
        if (pipe.sampler == 0) return listOf(this) to this
        val count = index.getValue(pipe.sampler).value("batch").toInt().also { require(it in 1..5) }
        // Each connected pass has its own seed policy. Shared settings advance only once.
        val active = linkedSetOf(pipe.sampler)
        for (step in pipe.stages) {
            if (step.node.kind == StudioType.SAMPLE) active.add(step.node.id)
            else if (step.settings != null) step.node.ins["settings"]?.let { active.add(it) }
        }
        var next = this
        val jobs = List(count) {
            var snapshot = next
            for (id in active) {
                val sampler = next.index.getValue(id)
                val seed = sampler.value("seed").toInt()
                val actual = if (seed == 0) kotlin.random.Random.nextInt(1, Int.MAX_VALUE) else seed
                val following = when (sampler.value("after")) {
                    "fixed" -> seed
                    "increment" -> if (actual == Int.MAX_VALUE) 1 else actual + 1
                    "decrement" -> if (actual == 1) Int.MAX_VALUE else actual - 1
                    "randomize" -> {
                        val pick = kotlin.random.Random.nextInt(1, Int.MAX_VALUE)
                        if (pick >= actual) pick + 1 else pick
                    }
                    else -> error("Unknown seed mode.")
                }
                snapshot = snapshot.replace(sampler.copy(params = sampler.params +
                    mapOf("seed" to "$actual", "batch" to "1", "after" to "fixed")))
                next = next.replace(sampler.copy(params = sampler.params + ("seed" to "$following")))
            }
            snapshot
        }
        return jobs to next
    }
    fun remove(id: Int) = copy(nodes = nodes.filterNot { it.id == id }.map { n ->
        val removed=index[id]
        if(removed!=null && (removed.kind in edits || removed.kind in setOf(StudioType.UPSCALE,StudioType.SHARP,StudioType.POSE,StudioType.GUIDE,StudioType.CONTROL) || removed.kind.name.startsWith("ROUTE_") || removed.kind in fragments)) {
            val upstream=removed.ins["image"]?:removed.ins["in"]?:removed.ins["positive"]
            if(upstream!=null)return@map n.copy(ins=n.ins.mapValues { if(it.value==id)upstream else it.value })
        }
        val previous=removed?.takeIf { it.kind==StudioType.LORA }?.ins?.get("model")
        if(previous!=null && n.ins["model"]==id) return@map n.copy(ins=n.ins+("model" to previous))
        val bypass = index[id]?.takeIf { it.kind == StudioType.SUBTRACT || it.kind == StudioType.LAYOUT }?.ins?.get("positive")
        if (bypass != null && (n.kind == StudioType.SAMPLE || n.kind == StudioType.SUBTRACT) && n.ins["positive"] == id)
            n.copy(ins = n.ins.filterValues { it != id } + ("positive" to bypass))
        else n.copy(ins = n.ins.filterValues { it != id })
    })

    // Insert into an existing image graph without resetting a hand-placed layout.
    fun addLayout(): StudioGraph {
        val sampler = runCatching { samplerNode() }.getOrNull() ?: error("Connect KSampler to Save Image first.")
        val target = index[sampler.ins["positive"]]?.takeIf { it.kind == StudioType.SUBTRACT } ?: sampler
        val source = target.ins["positive"]?.takeIf { index[it]?.kind in listOf(StudioType.TEXT,StudioType.ADVANCED) }
            ?: error("Connect one positive Text Encode before adding a layout.")
        val shifted = copy(nodes=nodes.map { n ->
            if(n.x+n.width>target.x && n.x<target.x+260 && n.y>=target.y) n.at(n.x,n.y+166f) else n
        })
        val g = shifted.add(StudioType.LAYOUT,target.x,target.y)
        val id = g.nodes.last().id
        return g.connect(source,id,"positive").connect(id,target.id,"positive")
    }

    fun addSubtraction(): StudioGraph {
        val sampler = runCatching { samplerNode() }.getOrNull()?.takeIf { it.kind == StudioType.SAMPLE }
            ?: error("Connect KSampler, VAE Decode and Save Image first.")
        fun textId(key: String) = sampler.ins[key]?.takeIf { index[it]?.kind in listOf(StudioType.TEXT,StudioType.ADVANCED) || (key=="positive" && index[it]?.kind==StudioType.LAYOUT) }
            ?: error("Connect a Text Encode node directly to KSampler’s $key input first.")
        val pos = textId("positive")
        val neg = textId("negative")
        val shifted = copy(nodes=nodes.map { n ->
            if (n.y >= sampler.y && n.x < sampler.x+260 && n.x+n.width > sampler.x)
                n.at(n.x,n.y+198f) else n
        })
        val added = shifted.add(StudioType.SUBTRACT, sampler.x, sampler.y)
        val id = added.nodes.last().id
        return added.connect(pos,id,"positive").connect(neg,id,"negative").connect(id,sampler.id,"positive")
    }
    // Insert before the active sampler. A cancelled picker leaves the original path intact.
    fun insertLora(x:Float,y:Float):StudioGraph {
        val sampler=runCatching { samplerNode() }.getOrNull()
        if(sampler==null) return add(StudioType.LORA,x,y)
        val source=index[sampler.ins["model"]] ?: return add(StudioType.LORA,x,y)
        val top=source.y+source.height+48f
        val shifted=copy(nodes=nodes.map {
            if(it.y>=top-12f && it.x+it.width>source.x && it.x<source.x+260f)
                it.at(it.x,it.y+235f) else it
        })
        val added=shifted.add(StudioType.LORA,source.x,top)
        val n=added.nodes.last().toggleLora()
        return added.replace(n).connect(source.id,n.id,"model").connect(n.id,sampler.id,"model")
    }
    fun add(type: StudioType, x: Float, y: Float): StudioGraph {
        require(nodes.size < 64) { "This editor supports up to 64 nodes." }
        val node = StudioNode((index.keys.maxOrNull() ?: 0) + 1, type, x, y)
        return copy(nodes = nodes + clearPins(node))
    }
    fun connect(source: Int, target: Int, input: String): StudioGraph {
        val from = index.getValue(source)
        val dest = index.getValue(target)
        val type = dest.kind.inputs.toMap()[input] ?: error("Unknown input")
        require(from.kind.output == type) { "This socket needs $type." }
        val visited = mutableSetOf<Int>()
        fun visit(id: Int) {
            require(id != target) { "A node cannot feed back into itself." }
            if (visited.add(id)) index.getValue(id).ins.values.forEach(::visit)
        }
        visit(source)
        val graph = if (from.standalone) replace(from.copy(params = from.params + ("auto" to "off"))) else this
        return graph.replace(dest.copy(ins = dest.ins + (input to source)))
    }

    // Walk the connected graph, so disconnected loaders or adapters have no effect.
    fun compile():StudioPlan = pipeline().first
    internal fun compileCore(): StudioPlan {
        val save = nodes.singleOrNull { it.kind == StudioType.SAVE }
            ?: error("Keep exactly one Save Image node on the canvas.")
        fun parent(n: StudioNode, key: String, vararg kinds: StudioType): StudioNode {
            val p = index[n.ins[key]] ?: error("Connect ${n.title} → $key.")
            require(p.kind in kinds) { "Unsupported source for ${n.title} → $key." }
            return p
        }
        val decoder = parent(save, "images", StudioType.DECODE)
        val parts = mutableMapOf<String,String>()
        fun select(node:StudioNode,key:String) {
            val name=node.value(key)
            if(name!=node.kind.defaults[key]) {
                require(validPart(key,name)) { "Invalid $key file selection." }
                parts[key]=name
            }
        }
        select(parent(decoder, "vae", StudioType.VAE),"vae")
        var encoder:String?=null
        val sampler = parent(decoder, "samples", StudioType.SAMPLE)
        val size = parent(sampler, "latent_image", StudioType.LATENT)
        val mix = parent(sampler,"positive",StudioType.TEXT,StudioType.SUBTRACT,StudioType.LAYOUT)
            .takeIf { it.kind == StudioType.SUBTRACT }
        if (mix != null) require(mix.ins["negative"] == sampler.ins["negative"]) {
            "Connect the same negative Text Encode to Negative Subtract and KSampler."
        }
        val layoutNode=parent(mix ?: sampler,"positive",StudioType.TEXT,StudioType.LAYOUT)
            .takeIf { it.kind==StudioType.LAYOUT }
        fun prompt(key: String): String {
            val owner = if (key=="positive") layoutNode ?: mix ?: sampler else mix ?: sampler
            val node = parent(owner, key, StudioType.TEXT)
            val clip=parent(node, "clip", StudioType.CLIP)
            require(encoder==null || encoder==clip.value("encoder")) { "Use the same encoder for both prompts." }
            encoder=clip.value("encoder")
            select(clip,"encoder")
            return node.value("text").also{validateField("text",it)}
        }
        var model = parent(sampler, "model", StudioType.LORA, StudioType.MODEL)
        val adapters = mutableListOf<Pair<String, Double>>()
        val triggers = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var speed = 0.0
        while (model.kind == StudioType.LORA) {
            if (model.bypassed) {
                model = parent(model,"model",StudioType.LORA,StudioType.MODEL)
                continue
            }
            val name = model.value("lora")
            require(validAdapter(name)) { "Choose a local .safetensors adapter." }
            val weight = model.value("strength").toDoubleOrNull()?.takeIf { it in -2.0..2.0 }
                ?: error("LoRA strength must be between -2 and 2.")
            require(weight == 0.0 || seen.add(name)) { "This LoRA is already active. Choose another file or turn one copy off." }
            if (name == PocketComfy.SPEED && weight != 0.0) speed = weight
            else if (weight != 0.0) adapters.add(name to weight)
            if (weight != 0.0) model.params["trigger"]?.takeIf { it.isNotBlank() }?.let {
                validateField("trigger",it)
                triggers.add(it)
            }
            model = parent(model, "model", StudioType.LORA, StudioType.MODEL)
        }
        select(model,"model")
        val isBase=parts["model"]==StudioFiles.BASE_NAME
        require(speed==0.0 || !isBase) { "Bypass the SFT speed LoRA before using MOSS Base." }
        require(isBase || adapters.none{it.first=="MOSS-Base-8step.safetensors"}){"The Base speed LoRA requires MOSS Base. Use the four-step LoRA for SFT."}
        fun edge(key: String) = size.value(key).toIntOrNull()?.takeIf { it in 512..2048 && it % 64 == 0 }
            ?: error("Choose a $key from 512 to 2048 in steps of 64.")
        val algo = sampler.value("sampler")
        val schedule = sampler.value("scheduler")
        require(algo in samplers && schedule in schedules) { "Unsupported sampling settings." }
        val seed = sampler.value("seed").toIntOrNull()?.takeIf { it >= 0 }
            ?: error("Seed must be 0 to 2147483647. Zero randomizes.")
        val steps = sampler.value("steps").toIntOrNull()?.takeIf { it in 1..50 } ?: error("Steps must be 1 to 50.")
        val cfg = sampler.value("cfg").toDoubleOrNull()?.takeIf { it in 1.0..15.0 } ?: error("CFG must be 1 to 15.")
        require(speed==0.0 || steps==4 && algo=="euler" && schedule=="normal") {
            "The SFT speed LoRA needs 4 steps, Euler and normal. Open KSampler and tap Four-step settings or bypass the speed LoRA."
        }
        val rescale=sampler.params["rescale"]?:"0"
        val curve=sampler.params["guidance"]?:"Fixed"
        validateField("guidance",curve)
        if(curve=="Taper")require(cfg>1 && !StudioNative.classic(parts["model"])){"Taper needs MOSS with CFG above 1. Use Fixed at CFG 1."}
        validateField("rescale",rescale)
        validateField("continuation",sampler.params["continuation"]?:"0.45")
        if(StudioNative.classic(parts["model"])){
            require(speed==0.0 && adapters.isEmpty()){"Bypass all MOSS LoRAs for SD checkpoints."}
            require(parts.size==1 && mix==null && layoutNode==null && rescale.toDouble()==0.0){"Use stock loader slots, no layout or subtraction, and zero rescale. The checkpoint supplies CLIP and VAE."}
            require(algo=="euler" && schedule=="normal" && edge("width")<=1024 && edge("height")<=1024){"Use Euler, normal and up to 1024 px for a CPU checkpoint."}
        }
        val written = expandChoices(prompt("positive"),seed)
        require(written.isNotBlank()) { "Enter a positive prompt." }
        val layout=layoutNode?.value("layout").orEmpty()
        val pos = if(triggers.isEmpty()) written else {
            val words=triggers.reversed().map { expandChoices(it,seed) }
            val boxes=MossLayout.read(layout).boxes
            // A layout pasted as text only keeps its own caption, so the words have to go inside it.
            val pasted=if(boxes.isEmpty()) MossLayout.parse(written) else null
            if(pasted==null) withTriggers(written,words,boxes.joinToString("\n") { it.caption })
            else MossLayout.compile(pasted.first,withTriggers(pasted.second,words,pasted.first.boxes.joinToString("\n") { it.caption }),edge("width"),edge("height"))
                // It is read again before rendering, so it has to carry the canvas its boxes were placed on.
                ?.let { it.dropLast(1)+",\"width\":${edge("width")},\"height\":${edge("height")}}" } ?: written
        }
        require(pos.length<=StudioPrompt.CHARACTERS) { "The prompt and LoRA trigger words exceed 65,536 characters. Shorten one of them." }
        val prefix = save.value("prefix")
        require(ImageTitle.valid(prefix)) { ImageTitle.HELP }
        val neg = expandChoices(prompt("negative"),seed)
        val amount = mix?.let {
            val value = it.value("amount")
            validateField("amount",value)
            if (neg.isBlank() || cfg>1.0) 0.0 else value.toDouble()
        } ?: 0.0
        if (layout.isNotBlank()) {
            val parsed=MossLayout.read(layout)
            require(parsed.boxes.size<=64 && MossLayout.compile(parsed,pos,edge("width"),edge("height"))!=null) { "Draw 1–64 boxes or clear the layout." }
        }
        return StudioPlan(pos, neg, edge("width"), edge("height"), seed, steps, cfg,
            algo + if (schedule == "normal") "" else "_$schedule", speed, adapters.reversed(), prefix, amount, layout, parts,rescale.toDouble(),curve=="Taper")
    }

    fun json(): String {
        val list = JSONArray()
        val links = JSONArray()
        val byId = mutableMapOf<Int, JSONObject>()
        fun array(vararg args: Any) = JSONArray().also { a -> args.forEach { a.put(it) } }
        for (n in nodes) {
            val p = n.params
            fun filename(key:String,stock:String) = n.value(key).takeUnless { it==n.kind.defaults[key] } ?: stock
            val widgets = when (n.kind) {
                StudioType.MODEL -> array(filename("model",PocketComfy.UNET), "default")
                StudioType.CLIP -> array(filename("encoder",PocketComfy.CLIP), "moss_image", "default")
                StudioType.VAE -> array(filename("vae",PocketComfy.VAE))
                StudioType.LORA -> array(n.value("lora"), n.value("strength").toDoubleOrNull()?.takeIf { it.isFinite() } ?: 1.0)
                StudioType.LAYOUT -> array(n.value("layout"))
                StudioType.SUBTRACT -> array(n.value("amount"))
                StudioType.TEXT -> array(n.value("text"))
                StudioType.LATENT -> array(p["width"]?.toIntOrNull() ?: 512, p["height"]?.toIntOrNull() ?: 512, 1)
                StudioType.SAMPLE -> array(p["seed"]?.toIntOrNull() ?: 0, p["after"] ?: "fixed",
                    p["steps"]?.toIntOrNull() ?: 4, p["cfg"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 1.0,
                    if (p["sampler"] == "euler_a") "euler_ancestral" else LabGraph.desktop(n.value("sampler")), n.value("scheduler"), 1.0)
                StudioType.DECODE -> array()
                StudioType.SAVE -> array(n.value("prefix"))
                else -> JSONArray(n.kind.defaults.keys.map{n.params[it]?:n.kind.defaults.getValue(it)})
            }
            val outputs = JSONArray()
            val type = n.kind.output
            if (type.isNotEmpty()) outputs.put(JSONObject().put("name", type).put("type", type).put("links", JSONArray()).put("slot_index", 0))
            val o = JSONObject().put("id", n.id).put("type", n.kind.desktop).put("order", list.length()).put("mode", if (n.bypassed) 4 else 0)
                .put("pos", array(n.x * 1.4, n.y * 1.4)).put("size", array((n.width*1.4).toInt(), (n.copy(collapsed=false).height * 1.4).toInt()))
                .put("studioGroup",n.group).put("studioTint",n.tint).put("studioWidth",n.width).put("studioExtra",n.extra).put("studioBatch",p["batch"] ?: "1").put("studioRescale",p["rescale"]?:"0").put("studioContinue",p["continuation"]?:"0.45").put("studioGuidance",p["guidance"]?:"Fixed")
                .put("flags", JSONObject().put("collapsed",n.collapsed).put("pinned",n.pinned)).put("properties", JSONObject().put("Node name for S&R", n.kind.desktop))
                .put("widgets_values", widgets).put("inputs", JSONArray()).put("outputs", outputs)
            if(n.kind==StudioType.LORA) o.put("studioTrigger",p["trigger"].orEmpty())
            list.put(o)
            byId[n.id] = o
        }
        for (n in nodes) for ((slot, port) in n.kind.inputs.withIndex()) {
            val (name, type) = port
            val input = JSONObject().put("name", name).put("type", type).put("link", JSONObject.NULL)
            n.ins[name]?.let { from ->
                val id = links.length() + 1
                links.put(array(id, from, 0, n.id, slot, type))
                byId.getValue(from).getJSONArray("outputs").getJSONObject(0).getJSONArray("links").put(id)
                input.put("link", id)
            }
            byId.getValue(n.id).getJSONArray("inputs").put(input)
        }
        return JSONObject().put("version", 0.4).put("nodes", list).put("links", links)
            .put("last_node_id", index.keys.maxOrNull() ?: 0).put("last_link_id", links.length())
            .put("groups", JSONArray()).put("config", JSONObject()).put("extra", JSONObject().put("pocketStudio", 1)).toString()
    }

    companion object {
        val fourSettings=mapOf("steps" to "4","sampler" to "euler","scheduler" to "normal","cfg" to "1.25")
        val modes = listOf("fixed","increment","decrement","randomize")
        val samplers = LabGraph.samplers(listOf("euler", "euler_a", "heun"))
        val schedules = LabGraph.schedules(listOf("normal", "simple", "karras", "exponential"))
        fun validPart(key:String,name:String):Boolean = name.isNotBlank() && name==name.trim() &&
            !name.startsWith(".") && name.length<=190 && name.none { it=='/' || it=='\\' || it==':' || it.isISOControl() } &&
            when(key) { "model" -> name.endsWith(".gguf",true) || name.endsWith(".safetensors",true); "encoder" -> name.endsWith(".gguf",true); "vae" -> name.endsWith(".safetensors",true); else -> false }
        fun validAdapter(name: String) = name==name.trim() && name.length in 1..190 && name.endsWith(".safetensors", true) &&
            name.none { it in "/\\,@:" || it.isISOControl() }

        fun validateField(k:String,v:String) {
            when(k) {
                "builder" -> PromptSheet.read(v)
                "text","phrase" -> require(v.length<=StudioPrompt.CHARACTERS){StudioPrompt.TOO_LONG}
                "note" -> require(v.length<=StudioPrompt.CHARACTERS){"This note is too long."}
                "trigger" -> require(v.length<=TRIGGER_LIMIT){"Keep trigger words under 1,000 characters."}
                "keepOriginal","pick"->require(v in listOf("on","off"))
                "guidance"->require(v in listOf("Fixed","Taper")){"Choose Fixed or Taper guidance."}
                "device"->require(v in listOf("CPU","GPU test"))
                "placement"->require(v in listOf("Left","Right","Top","Bottom","Center","Custom"))
                "fillColor"->require(Regex("#[a-fA-F0-9]{6}").matches(v)){"Use a color like #14314A."}
                "x","y"->require(v.toIntOrNull() in 0..99){"Use 0–99 percent."}
                "regionWidth","regionHeight"->require(v.toIntOrNull() in 1..100){"Use 1–100 percent."}
                "blend","preserve","edge","softness"->require(v.toDoubleOrNull()?.let{it in 0.0..1.0}==true){"Choose a value from zero to one."}
                "radius" -> require(v in listOf("1","2","3"))
                "influence" -> require(v.toDoubleOrNull()?.let{it in 0.0..1.5}==true){"Reference strength must be 0 to 1.5."}
                "hands","feet","threshold","sharpen","rescale","confidence","padding" -> require(v.toDoubleOrNull()?.let{it in 0.0..1.0}==true){"$k must be 0 to 1."}
                "overlap","feather" -> require(v.toIntOrNull() in 0..128){"Use 0 to 128 pixels."}
                "denoise","continuation" -> require(v.toDoubleOrNull()?.let { it in .01..1.0 }==true) { "Denoise must be 0.01 to 1." }
                "seed" -> require((v.toIntOrNull() ?: -1)>=0) { "Use seed 0 to 2147483647." }
                "steps" -> require((v.toIntOrNull() ?: 0) in 1..50) { "Use 1 to 50 steps." }
                "enabled" -> require(v=="on" || v=="off")
                "cfg" -> require((v.toDoubleOrNull() ?: 0.0) in 1.0..15.0) { "Use CFG 1 to 15." }
                "amount" -> require((v.toDoubleOrNull() ?: -1.0) in 0.0..1.0) { "Use a subtraction amount from 0 to 1." }
                "strength" -> require((v.toDoubleOrNull() ?: 99.0) in -2.0..2.0) { "Use a strength from −2 to 2." }
                "prefix" -> require(ImageTitle.valid(v)) { ImageTitle.HELP }
            }
        }
        fun starter() = StudioDefault.graph
        fun starter(plan: PocketComfy.Plan) =
            starterPositions(plan).arrange()
        private fun starterPositions(plan: PocketComfy.Plan): StudioGraph {
            fun n(id: Int, t: StudioType, x: Int, y: Int, vararg inputs: Int) =
                StudioNode(id, t, x.toFloat(), y.toFloat(), ins = t.inputs.map { it.first }.zip(inputs.toList()).toMap())
            return StudioGraph(listOf(
                n(1, StudioType.MODEL, 0, 0),
                n(2, StudioType.CLIP, 0, 365),
                n(3, StudioType.VAE, 0, 730),
                n(4, StudioType.LORA, 0, 155, 1),
                n(5, StudioType.TEXT, 330, 0, 2).copy(params = mapOf("text" to plan.prompt)),
                n(6, StudioType.TEXT, 330, 198, 2),
                n(7, StudioType.LATENT, 0, 515).copy(params = mapOf("width" to plan.width.toString(), "height" to plan.height.toString())),
                n(8, StudioType.SAMPLE, 330, 405, 4, 5, 6, 7).let { it.copy(params = it.params + ("seed" to plan.seed.toString())) },
                n(9, StudioType.DECODE, 330, 775, 8, 3),
                n(10, StudioType.SAVE, 330, 915, 9)
            ))
        }
        fun read(s: String): StudioGraph {
            require(s.length <= 4_194_304) { "Workflow exceeds 4 MB." }
            val root = JSONObject(s)
            require(root.optJSONObject("extra")?.optString("workflow") != "wan-i2v") { "Studio supports image workflows only." }
            if (root.optJSONObject("extra")?.optInt("pocketStudio") != 1) return StudioDesktop.convert(root,s)
            val list = root.getJSONArray("nodes")
            require(list.length() <= 64)
            val items = List(list.length()) { i ->
                val o = list.getJSONObject(i)
                val type = StudioType.entries.single { it.desktop == o.getString("type") }
                val a = o.getJSONArray("widgets_values")
                fun loader(key:String,stock:String):Map<String,String> {
                    val name=a.getString(0)
                    if(name==stock) return type.defaults
                    require(validPart(key,name)) { "Unknown $key selection. Choose a Studio MOSS file." }
                    return mapOf(key to name)
                }
                val p = when (type) {
                    StudioType.MODEL -> loader("model",PocketComfy.UNET)
                    StudioType.CLIP -> loader("encoder",PocketComfy.CLIP)
                    StudioType.VAE -> loader("vae",PocketComfy.VAE)
                    StudioType.LORA -> mapOf("lora" to a.getString(0), "strength" to a.getDouble(1).toString(),
                        "enabled" to if(o.optInt("mode",0) in listOf(2,4)) "off" else "on",
                        "trigger" to o.optString("studioTrigger","").also { validateField("trigger",it) })
                    StudioType.LAYOUT -> mapOf("layout" to a.getString(0))
                    StudioType.SUBTRACT -> mapOf("amount" to a.getString(0))
                    StudioType.TEXT -> mapOf("text" to a.getString(0))
                    StudioType.SAVE -> mapOf("prefix" to a.getString(0))
                    StudioType.LATENT -> mapOf("width" to a.getInt(0).toString(), "height" to a.getInt(1).toString())
                    StudioType.SAMPLE -> mapOf("seed" to a.getInt(0).toString(), "steps" to a.getInt(2).toString(),
                        "cfg" to a.getDouble(3).toString(), "sampler" to LabGraph.local(a.getString(4)).replace("euler_ancestral", "euler_a"),
                        "scheduler" to a.getString(5), "after" to a.optString(1,"fixed").takeIf { it in modes }.orEmpty().ifEmpty { "fixed" },
                        "batch" to o.optString("studioBatch","1").also { require(it.toIntOrNull() in 1..5) }, "rescale" to o.optString("studioRescale","0"),"continuation" to o.optString("studioContinue","0.45"),"guidance" to o.optString("studioGuidance","Fixed").also{validateField("guidance",it)})
                    else -> type.defaults.keys.mapIndexed { j,key -> key to a.optString(j,if(key=="auto")"off" else type.defaults.getValue(key)).also { require(it.length<=131072) } }.toMap()
                }
                if(type==StudioType.ADVANCED)PromptSheet.read(p.getValue("builder"))
                if(type==StudioType.REFERENCE)validateReference(p)
                val pos = o.getJSONArray("pos")
                fun coord(j: Int) = (pos.getDouble(j) / 1.4).toFloat().also { require(it in -50000f..50000f) }
                StudioNode(o.getInt("id").also { require(it in 1..999999) }, type, coord(0), coord(1), p,
                    width=o.optDouble("studioWidth",260.0).toFloat().also { require(it in 260f..700f) },
                    extra=o.optDouble("studioExtra",0.0).toFloat().also { require(it in 0f..600f) },
                    group=o.optString("studioGroup","").take(40),tint=o.optInt("studioTint",0).coerceIn(0,4),
                    collapsed=o.optJSONObject("flags")?.optBoolean("collapsed")==true,
                    pinned=o.optJSONObject("flags")?.optBoolean("pinned")==true,
                    skipped=o.optInt("mode",0)==4 && type.supportsSkip())
            }
            var graph = StudioGraph(items)
            require(graph.index.size == items.size)
            val links = root.getJSONArray("links")
            require(links.length() <= 256)
            for (i in 0 until links.length()) {
                val l = links.getJSONArray(i)
                val target = graph.index.getValue(l.getInt(3))
                require(l.getInt(2) == 0)
                graph = graph.connect(l.getInt(1), target.id, target.kind.inputs[l.getInt(4)].first)
            }
            // Retain existing prompts, custom adapters and bypass state. Only change
            // samplers downstream of an enabled legacy SFT adapter.
            val old=graph.nodes.filter{it.kind==StudioType.LORA && it.value("lora")=="lora_latest.safetensors"}
            if(old.isEmpty())return graph
            val live=old.filter{!it.bypassed && it.value("strength").toDoubleOrNull()!=0.0}.map{it.id}.toSet()
            fun usesOld(n:StudioNode):Boolean {
                var part=graph.index[n.ins["model"]]
                while(part!=null){
                    if(part.id in live)return true
                    part=graph.index[part.ins["model"]?:part.ins["in"]]
                }
                return false
            }
            return StudioGraph(graph.nodes.map{node->
                when{
                    node in old -> node.copy(params=node.params+mapOf("lora" to PocketComfy.SPEED,"strength" to if(node.value("strength").toDoubleOrNull()==0.0)"0" else "1.0"))
                    node.kind==StudioType.SAMPLE && usesOld(node) -> node.copy(params=node.params+fourSettings)
                    else -> node
                }
            })
        }
    }
}

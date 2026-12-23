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
        mapOf("lora" to PocketComfy.SPEED, "strength" to "1.0")),
    TEXT("CLIPTextEncode", "CLIP Text Encode", "CONDITIONING", listOf("clip" to "CLIP"), mapOf("text" to "")),
    LAYOUT("StudioMossLayout", "MOSS Layout Prompt", "CONDITIONING",
        listOf("positive" to "CONDITIONING"), mapOf("layout" to "")),
    SUBTRACT("NegativeEmbeddingSubtraction", "Negative Subtract", "CONDITIONING",
        listOf("positive" to "CONDITIONING", "negative" to "CONDITIONING"), mapOf("amount" to "0.15")),
    LATENT("EmptyFlux2LatentImage", "Empty Latent Image", "LATENT",
        defaults = mapOf("width" to "512", "height" to "512")),
    SAMPLE("KSampler", "KSampler", "LATENT", listOf("model" to "MODEL", "positive" to "CONDITIONING",
        "negative" to "CONDITIONING", "latent_image" to "LATENT"),
        linkedMapOf("seed" to "42", "steps" to "8", "cfg" to "1", "sampler" to "euler", "scheduler" to "normal",
            "after" to "fixed", "batch" to "1")),
    DECODE("VAEDecode", "VAE Decode", "IMAGE", listOf("samples" to "LATENT", "vae" to "VAE")),
    SAVE("SaveImage", "Save Image", "", listOf("images" to "IMAGE"), mapOf("prefix" to "Studio"))
}

internal data class StudioNode(
    val id: Int, val kind: StudioType, val x: Float, val y: Float,
    val params: Map<String, String> = kind.defaults, val ins: Map<String, Int> = emptyMap(),
    val width: Float = 260f, val extra: Float = 0f, val collapsed: Boolean = false
) {
    val title get() = if (kind == StudioType.TEXT) "Text Encode" else kind.title
    val height get() = if (collapsed) 36f else extra + when (kind) {
        StudioType.TEXT -> 172f
        StudioType.SAVE -> 265f
        else -> 54f + 27f * maxOf(kind.inputs.size, if (kind.output.isEmpty()) 0 else 1) + 34f * params.size
    }
    fun value(name: String) = params.getValue(name)
    val fieldTop get() = 45f + 27f * maxOf(1, kind.inputs.size)
    fun fieldAt(yInCard: Float): String? {
        if (collapsed) return null
        val offset = yInCard - fieldTop
        if (offset < 0 || yInCard >= height - 6) return null
        if (kind == StudioType.TEXT) return "text"
        return params.keys.elementAtOrNull((offset / 34).toInt())?.takeUnless { it in listOf("model","encoder","vae") }
    }
}

internal data class StudioPlan(
    val positive: String, val negative: String, val width: Int, val height: Int, val seed: Int,
    val steps: Int, val cfg: Double, val scheduler: String, val speed: Double,
    val adapters: List<Pair<String, Double>>, val prefix: String, val subtraction: Double = 0.0, val layout: String = ""
)

internal data class StudioGraph(val nodes: List<StudioNode>) {
    val index = nodes.associateBy { it.id }
    fun replace(node: StudioNode) = copy(nodes = nodes.map { if (it.id == node.id) node else it })
    fun arrange(): StudioGraph {
        val left = listOf(StudioType.CLIP, StudioType.MODEL, StudioType.LORA, StudioType.LATENT, StudioType.VAE)
        val right = listOf(StudioType.TEXT, StudioType.LAYOUT, StudioType.SUBTRACT, StudioType.SAMPLE, StudioType.DECODE, StudioType.SAVE)
        val positions = mutableMapOf<Int, StudioNode>()
        fun stack(kinds: List<StudioType>, x: Float) {
            var y = 0f
            for (kind in kinds) for (node in nodes.filter { it.kind == kind }) {
                if (kind == StudioType.VAE) y = maxOf(y, 815f)
                if (kind == StudioType.SAMPLE) y += 16f
                positions[node.id] = node.copy(x=x, y=y)
                y += node.height + 48f
            }
        }
        stack(left,0f)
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
        return added.replace(src.copy(id=added.nodes.last().id,x=(src.x+36).coerceAtMost(49999f),y=(src.y+55).coerceAtMost(49999f)))
    }
    fun samplerNode(): StudioNode {
        val save = nodes.single { it.kind == StudioType.SAVE }
        return index.getValue(index.getValue(save.ins.getValue("images")).ins.getValue("samples"))
    }
    // Resolve all seeds at submission. A saved PNG records a single reproducible job.
    fun batch(): Pair<List<StudioGraph>,StudioGraph> {
        val n = samplerNode()
        val count = n.value("batch").toInt().also { require(it in 1..5) }
        val mode = n.value("after")
        require(mode in modes)
        var seed = n.value("seed").toInt()
        fun random() = kotlin.random.Random.nextInt(1,Int.MAX_VALUE)
        val jobs = List(count) {
            val actual = if(seed==0) random() else seed
            val snapshot = replace(n.copy(params=n.params+mapOf("seed" to "$actual","batch" to "1","after" to "fixed")))
            seed = when(mode) {
                "increment" -> if(actual==Int.MAX_VALUE) 1 else actual+1
                "decrement" -> if(actual<=1) Int.MAX_VALUE else actual-1
                "randomize" -> random()
                else -> seed
            }
            snapshot
        }
        return jobs to replace(n.copy(params=n.params+("seed" to "$seed")))
    }
    fun remove(id: Int) = copy(nodes = nodes.filterNot { it.id == id }.map { n ->
        val bypass = index[id]?.takeIf { it.kind == StudioType.SUBTRACT || it.kind == StudioType.LAYOUT }?.ins?.get("positive")
        if (bypass != null && (n.kind == StudioType.SAMPLE || n.kind == StudioType.SUBTRACT) && n.ins["positive"] == id)
            n.copy(ins = n.ins.filterValues { it != id } + ("positive" to bypass))
        else n.copy(ins = n.ins.filterValues { it != id })
    })

    // Insert into an existing image graph without resetting a hand-placed layout.
    fun addLayout(): StudioGraph {
        val sampler = runCatching { samplerNode() }.getOrNull() ?: error("Connect KSampler to Save Image first.")
        val target = index[sampler.ins["positive"]]?.takeIf { it.kind == StudioType.SUBTRACT } ?: sampler
        val source = target.ins["positive"]?.takeIf { index[it]?.kind == StudioType.TEXT }
            ?: error("Connect one positive Text Encode before adding a layout.")
        val shifted = copy(nodes=nodes.map { n ->
            if(n.x+n.width>target.x && n.x<target.x+260 && n.y>=target.y) n.copy(y=n.y+166f) else n
        })
        val g = shifted.add(StudioType.LAYOUT,target.x,target.y)
        val id = g.nodes.last().id
        return g.connect(source,id,"positive").connect(id,target.id,"positive")
    }

    fun addSubtraction(): StudioGraph {
        val sampler = runCatching { samplerNode() }.getOrNull()?.takeIf { it.kind == StudioType.SAMPLE }
            ?: error("Connect KSampler, VAE Decode and Save Image first.")
        fun textId(key: String) = sampler.ins[key]?.takeIf { index[it]?.kind == StudioType.TEXT || (key=="positive" && index[it]?.kind==StudioType.LAYOUT) }
            ?: error("Connect a Text Encode node directly to KSampler’s $key input first.")
        val pos = textId("positive")
        val neg = textId("negative")
        val shifted = copy(nodes=nodes.map { n ->
            if (n.y >= sampler.y && n.x < sampler.x+260 && n.x+n.width > sampler.x)
                n.copy(y=n.y+198f) else n
        })
        val added = shifted.add(StudioType.SUBTRACT, sampler.x, sampler.y)
        val id = added.nodes.last().id
        return added.connect(pos,id,"positive").connect(neg,id,"negative").connect(id,sampler.id,"positive")
    }
    fun add(type: StudioType, x: Float, y: Float): StudioGraph {
        require(nodes.size < 64) { "This editor supports up to 64 nodes." }
        val node = StudioNode((index.keys.maxOrNull() ?: 0) + 1, type, x, y)
        return copy(nodes = nodes + node)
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
        return replace(dest.copy(ins = dest.ins + (input to source)))
    }

    // Walk the connected graph, so disconnected loaders or adapters have no effect.
    fun compile(): StudioPlan {
        val save = nodes.singleOrNull { it.kind == StudioType.SAVE }
            ?: error("Keep exactly one Save Image node on the canvas.")
        fun parent(n: StudioNode, key: String, vararg kinds: StudioType): StudioNode {
            val p = index[n.ins[key]] ?: error("Connect ${n.title} → $key.")
            require(p.kind in kinds) { "Unsupported source for ${n.title} → $key." }
            return p
        }
        val decoder = parent(save, "images", StudioType.DECODE)
        parent(decoder, "vae", StudioType.VAE)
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
            parent(node, "clip", StudioType.CLIP)
            return node.value("text")
        }
        var model = parent(sampler, "model", StudioType.LORA, StudioType.MODEL)
        val adapters = mutableListOf<Pair<String, Double>>()
        val seen = mutableSetOf<String>()
        var speed = 0.0
        while (model.kind == StudioType.LORA) {
            val name = model.value("lora")
            require(validAdapter(name)) { "Choose a local .safetensors adapter." }
            require(seen.add(name)) { "Use each LoRA only once." }
            val weight = model.value("strength").toDoubleOrNull()?.takeIf { it in -2.0..2.0 }
                ?: error("LoRA strength must be between -2 and 2.")
            if (name == PocketComfy.SPEED) speed = weight
            else if (weight != 0.0) adapters.add(name to weight)
            model = parent(model, "model", StudioType.LORA, StudioType.MODEL)
        }
        fun edge(key: String) = size.value(key).toIntOrNull()?.takeIf { it in 512..2048 && it % 64 == 0 }
            ?: error("Choose a $key from 512 to 2048 in steps of 64.")
        val algo = sampler.value("sampler")
        val schedule = sampler.value("scheduler")
        require(algo in samplers && schedule in schedules) { "Unsupported sampling settings." }
        val seed = sampler.value("seed").toIntOrNull()?.takeIf { it >= 0 }
            ?: error("Seed must be 0 to 2147483647. Zero randomizes.")
        val steps = sampler.value("steps").toIntOrNull()?.takeIf { it in 1..50 } ?: error("Steps must be 1 to 50.")
        val cfg = sampler.value("cfg").toDoubleOrNull()?.takeIf { it in 1.0..15.0 } ?: error("CFG must be 1 to 15.")
        val pos = prompt("positive")
        require(pos.isNotBlank()) { "Enter a positive prompt." }
        val prefix = save.value("prefix")
        require(prefix.matches(Regex("[A-Za-z0-9 _-]{1,48}"))) { "Use letters, numbers, spaces, _ or - for the filename." }
        val neg = prompt("negative")
        val amount = mix?.let {
            val value = it.value("amount")
            validateField("amount",value)
            if (neg.isBlank()) 0.0 else value.toDouble()
        } ?: 0.0
        require(amount == 0.0 || cfg == 1.0) { "Negative Subtract requires CFG 1. Set amount to 0 for standard CFG." }
        val layout=layoutNode?.value("layout").orEmpty()
        if (layout.isNotBlank()) {
            val parsed=MossLayout.read(layout)
            require(parsed.boxes.size<=64 && MossLayout.compile(parsed,pos,edge("width"),edge("height"))!=null) { "Draw 1–64 boxes or clear the layout." }
        }
        return StudioPlan(pos, neg, edge("width"), edge("height"), seed, steps, cfg,
            algo + if (schedule == "normal") "" else "_$schedule", speed, adapters.reversed(), prefix, amount, layout)
    }

    fun json(): String {
        val list = JSONArray()
        val links = JSONArray()
        val byId = mutableMapOf<Int, JSONObject>()
        fun array(vararg args: Any) = JSONArray().also { a -> args.forEach { a.put(it) } }
        for (n in nodes) {
            val p = n.params
            val widgets = when (n.kind) {
                StudioType.MODEL -> array(PocketComfy.UNET, "default")
                StudioType.CLIP -> array(PocketComfy.CLIP, "moss_image", "default")
                StudioType.VAE -> array(PocketComfy.VAE)
                StudioType.LORA -> array(n.value("lora"), n.value("strength").toDoubleOrNull()?.takeIf { it.isFinite() } ?: 1.0)
                StudioType.LAYOUT -> array(n.value("layout"))
                StudioType.SUBTRACT -> array(n.value("amount"))
                StudioType.TEXT -> array(n.value("text"))
                StudioType.LATENT -> array(p["width"]?.toIntOrNull() ?: 512, p["height"]?.toIntOrNull() ?: 512, 1)
                StudioType.SAMPLE -> array(p["seed"]?.toIntOrNull() ?: 0, p["after"] ?: "fixed",
                    p["steps"]?.toIntOrNull() ?: 8, p["cfg"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 1.0,
                    if (p["sampler"] == "euler_a") "euler_ancestral" else LabGraph.desktop(n.value("sampler")), n.value("scheduler"), 1.0)
                StudioType.DECODE -> array()
                StudioType.SAVE -> array(n.value("prefix"))
            }
            val outputs = JSONArray()
            val type = n.kind.output
            if (type.isNotEmpty()) outputs.put(JSONObject().put("name", type).put("type", type).put("links", JSONArray()).put("slot_index", 0))
            val o = JSONObject().put("id", n.id).put("type", n.kind.desktop).put("order", list.length()).put("mode", 0)
                .put("pos", array(n.x * 1.4, n.y * 1.4)).put("size", array((n.width*1.4).toInt(), (n.copy(collapsed=false).height * 1.4).toInt()))
                .put("studioWidth",n.width).put("studioExtra",n.extra).put("studioBatch",p["batch"] ?: "1")
                .put("flags", JSONObject().put("collapsed",n.collapsed)).put("properties", JSONObject().put("Node name for S&R", n.kind.desktop))
                .put("widgets_values", widgets).put("inputs", JSONArray()).put("outputs", outputs)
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
        val modes = listOf("fixed","increment","decrement","randomize")
        val samplers = LabGraph.samplers(listOf("euler", "euler_a", "heun"))
        val schedules = LabGraph.schedules(listOf("normal", "simple", "karras", "exponential"))
        fun validAdapter(name: String) = name.length in 1..190 && name.endsWith(".safetensors", true) &&
            name.none { it in "/\\,@:" || it.isISOControl() }

        fun validateField(k:String,v:String) {
            when(k) {
                "seed" -> require((v.toIntOrNull() ?: -1)>=0) { "Use seed 0 to 2147483647." }
                "steps" -> require((v.toIntOrNull() ?: 0) in 1..50) { "Use 1 to 50 steps." }
                "cfg" -> require((v.toDoubleOrNull() ?: 0.0) in 1.0..15.0) { "Use CFG 1 to 15." }
                "amount" -> require((v.toDoubleOrNull() ?: -1.0) in 0.0..1.0) { "Use a subtraction amount from 0 to 1." }
                "strength" -> require((v.toDoubleOrNull() ?: 99.0) in -2.0..2.0) { "Use a strength from −2 to 2." }
                "prefix" -> require(v.isNotBlank() && v.matches(Regex("[A-Za-z0-9 _-]{1,48}"))) { "Use 1–48 letters, digits, spaces, _ or -." }
            }
        }
        fun starter(plan: PocketComfy.Plan = PocketComfy.Plan("a red fox sitting in a snowy pine forest at dawn, soft light, photograph")) =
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
            if (root.optJSONObject("extra")?.optInt("pocketStudio") != 1) return starter(PocketComfy.read(s))
            val list = root.getJSONArray("nodes")
            require(list.length() <= 64)
            val items = List(list.length()) { i ->
                val o = list.getJSONObject(i)
                val type = StudioType.entries.single { it.desktop == o.getString("type") }
                val a = o.getJSONArray("widgets_values")
                val p = when (type) {
                    StudioType.LORA -> mapOf("lora" to a.getString(0), "strength" to a.getDouble(1).toString())
                    StudioType.LAYOUT -> mapOf("layout" to a.getString(0))
                    StudioType.SUBTRACT -> mapOf("amount" to a.getString(0))
                    StudioType.TEXT -> mapOf("text" to a.getString(0))
                    StudioType.SAVE -> mapOf("prefix" to a.getString(0))
                    StudioType.LATENT -> mapOf("width" to a.getInt(0).toString(), "height" to a.getInt(1).toString())
                    StudioType.SAMPLE -> mapOf("seed" to a.getInt(0).toString(), "steps" to a.getInt(2).toString(),
                        "cfg" to a.getDouble(3).toString(), "sampler" to LabGraph.local(a.getString(4)).replace("euler_ancestral", "euler_a"),
                        "scheduler" to a.getString(5), "after" to a.optString(1,"fixed").takeIf { it in modes }.orEmpty().ifEmpty { "fixed" },
                        "batch" to o.optString("studioBatch","1").also { require(it.toIntOrNull() in 1..5) })
                    else -> type.defaults
                }
                val pos = o.getJSONArray("pos")
                fun coord(j: Int) = (pos.getDouble(j) / 1.4).toFloat().also { require(it in -50000f..50000f) }
                StudioNode(o.getInt("id").also { require(it in 1..999999) }, type, coord(0), coord(1), p,
                    width=o.optDouble("studioWidth",260.0).toFloat().also { require(it in 260f..700f) },
                    extra=o.optDouble("studioExtra",0.0).toFloat().also { require(it in 0f..600f) },
                    collapsed=o.optJSONObject("flags")?.optBoolean("collapsed")==true)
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
            return graph
        }
    }
}

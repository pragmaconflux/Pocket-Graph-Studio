package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject

// Only translate a connected, supported MOSS subset. Desktop code is never loaded.
internal object StudioDesktop{
    fun convert(root:JSONObject,raw:String):StudioGraph{
        val list=root.optJSONArray("nodes")
        val api=root.optJSONObject("prompt")?:root
        val nodes=if(list==null)api.keys().asSequence().mapNotNull{k->api.optJSONObject(k)?.let{k to it}}.toMap()
            else List(list.length()){list.getJSONObject(it)}.associateBy{it.get("id").toString()}
        require(nodes.size<=1024){"Desktop graph exceeds 1024 nodes."}
        fun type(n:JSONObject)=n.optString(if(list==null)"class_type" else "type")
        val samplers=nodes.values.filter{type(it) in listOf("KSampler","KSamplerAdvanced")}
        if(samplers.isEmpty())return StudioGraph.starter(PocketComfy.read(raw))
        val sample=samplers.singleOrNull()?:error("Import one desktop sampler at a time.")
        val advanced=type(sample)=="KSamplerAdvanced"
        val offset=if(advanced)1 else 0
        val links=root.optJSONArray("links")
        val origins=mutableMapOf<String,String>()
        if(links!=null)for(i in 0 until links.length()){
            val l=links.get(i)
            if(l is JSONArray)origins[l[0].toString()]=l[1].toString()
            if(l is JSONObject)origins[l.get("id").toString()]=l.get("origin_id").toString()
        }
        fun direct(n:JSONObject,port:String):JSONObject?{
            val a=n.optJSONArray("inputs")
            if(a==null)return nodes[n.optJSONObject("inputs")?.optJSONArray(port)?.opt(0)?.toString()]
            for(i in 0 until a.length()){
                val item=a.getJSONObject(i)
                if(item.optString("name")==port)return nodes[origins[item.opt("link")?.toString()]]
            }
            return null
        }
        fun parent(n:JSONObject,port:String):JSONObject?{
            var src=direct(n,port)
            val visited=mutableSetOf<JSONObject>()
            while(src!=null && type(src)=="Reroute"){
                require(visited.add(src)){"Circular reroute in desktop workflow."}
                val input=src.optJSONArray("inputs")?.optJSONObject(0)?.optString("name")
                    ?:src.optJSONObject("inputs")?.keys()?.asSequence()?.firstOrNull().orEmpty()
                src=direct(src,input)
            }
            return src
        }
        fun value(n:JSONObject,key:String,index:Int):String?=(n.optJSONObject("inputs")?.opt(key)
            ?:n.optJSONObject("widgets_values")?.opt(key)?:n.optJSONArray("widgets_values")?.opt(index))?.toString()
        fun name(n:JSONObject,key:String)=value(n,key,0).orEmpty().substringAfterLast('/').substringAfterLast('\\')
        fun text(port:String):String{
            val n=parent(sample,port)?:return ""
            if(type(n)=="ConditioningZeroOut" && port=="negative")return ""
            require(type(n)=="CLIPTextEncode"){"Use direct CLIPTextEncode for $port."}
            return value(n,"text",0).orEmpty().also{require(!it.startsWith("[\"") && it.length<=StudioPrompt.CHARACTERS)}
        }
        var model=parent(sample,"model")?:error("Missing diffusion loader.")
        val adapters=mutableListOf<JSONObject>()
        while(type(model) in listOf("LoraLoaderModelOnly","LoraLoader")){
            require(adapters.size<8 && model !in adapters){"Check desktop LoRA wiring."}
            adapters.add(model)
            model=parent(model,"model")?:error("Missing LoRA input.")
        }
        val classic=type(model)=="CheckpointLoaderSimple"
        val file=name(model,if(classic)"ckpt_name" else "unet_name")
        if(classic)require(StudioNative.classic(file) && StudioGraph.validPart("model",file) && adapters.isEmpty()){
            "Use a complete SD checkpoint with no desktop LoRAs."
        }else require(type(model) in listOf("UNETLoader","UnetLoaderGGUF") && file.startsWith("moss_image_sft",true)){"Choose MOSS SFT or a complete SD checkpoint."}
        val latent=parent(sample,"latent_image")?:error("Missing Empty Latent.")
        require(type(latent) in listOf("EmptyFlux2LatentImage","EmptyLatentImage","EmptySD3LatentImage"))
        fun edge(k:String,j:Int)=((requireNotNull(value(latent,k,j)?.toIntOrNull()?.takeIf{it>0}).coerceIn(512,2048)+32)/64)*64
        val seed=value(sample,if(advanced)"noise_seed" else "seed",offset)?.toLongOrNull()?:0L
        val pos=text("positive")
        require(pos.isNotBlank()){"Use a literal positive prompt."}
        var g=StudioGraph.starter(PocketComfy.Plan(pos,edge("width",0),edge("height",1),if(seed<=0)0 else ((seed-1)%Int.MAX_VALUE+1).toInt()))
        fun update(id:Int,p:Map<String,String>){
            val n=g.index.getValue(id)
            g=g.replace(n.copy(params=n.params+p))
        }
        update(6,mapOf("text" to text("negative")))
        val algo=value(sample,"sampler_name",4+offset)?.let{LabGraph.local(it).replace("euler_ancestral","euler_a")}
        val schedule=value(sample,"scheduler",5+offset)
        val cfg=value(sample,"cfg",3+offset)?.toDoubleOrNull()
        val steps=value(sample,"steps",2+offset)?.toIntOrNull()
        if(advanced){
            require(value(sample,"add_noise",0)=="enable" && value(sample,"return_with_leftover_noise",9)=="disable" &&
                value(sample,"start_at_step",7)?.toIntOrNull()==0 && steps!=null &&
                (value(sample,"end_at_step",8)?.toIntOrNull()?:-1)>=steps){
                "Use a complete advanced sampler pass with noise enabled and no leftover noise."
            }
        }
        val legacy=adapters.any{name(it,"lora_name")=="lora_latest.safetensors"}
        if(!legacy && algo in StudioGraph.samplers && schedule in StudioGraph.schedules && steps in 1..50){
            update(8,mapOf("sampler" to algo!!,"scheduler" to schedule!!,"steps" to steps.toString()))
        }
        if(cfg!=null && cfg in 1.0..15.0)update(8,mapOf("cfg" to cfg.toString()))
        if(list!=null)value(sample,"control_after_generate",1+offset)?.takeIf{it in StudioGraph.modes}?.let{update(8,mapOf("after" to it))}
        val settings=g.index.getValue(8)
        val speed=settings.value("steps")=="4" && settings.value("sampler")=="euler" && settings.value("scheduler")=="normal"
        if(!speed || classic || adapters.none{name(it,"lora_name")==PocketComfy.SPEED || name(it,"lora_name")=="lora_latest.safetensors"})update(4,mapOf("enabled" to "off"))
        if(classic){
            require(algo=="euler" && schedule=="normal" && steps in 1..50 && cfg!=null && cfg in 1.0..15.0){"Use Euler, normal, CFG 1–15 and 1–50 steps for SD."}
            update(1,mapOf("model" to file))
        }
        for(n in adapters.asReversed()){
            val adapter=name(n,"lora_name")
            val strength=value(n,"strength_model",1)?.toDoubleOrNull()?.takeIf{it in -2.0..2.0}?:1.0
            val on=n.optInt("mode",0) !in listOf(2,4)
            if(adapter==PocketComfy.SPEED || adapter=="lora_latest.safetensors"){
                update(4,mapOf("strength" to strength.toString(),"enabled" to if(on&&speed)"on" else "off"))
            }else if(StudioGraph.validAdapter(adapter)){
                g=g.insertLora(0f,0f)
                update(g.nodes.last().id,mapOf("lora" to adapter,"strength" to strength.toString(),"enabled" to if(on)"on" else "off"))
            }
        }
        val sink=nodes.values.firstOrNull{type(it)=="SaveImage"}?:nodes.values.firstOrNull{type(it)=="PreviewImage"}
        val output=sink?.let{parent(it,"images")}
        if(output!=null && type(output)=="ImageScaleBy"){
            val decoder=parent(output,"image")
            require(decoder!=null && type(decoder)=="VAEDecode" && parent(decoder,"samples")===sample){"Connect ImageScaleBy after VAE Decode."}
            val scale=value(output,"scale_by",1)?.toDoubleOrNull()
            val factor=listOf("1","1.5","2","3","4").firstOrNull{it.toDouble()==scale}?:error("Choose a supported upscale factor.")
            val filter=if(value(output,"upscale_method",0)=="nearest-exact")"Pixel" else "Smooth"
            g=g.insertImage(StudioType.UPSCALE)
            update(g.nodes.last().id,mapOf("scale" to factor,"filter" to filter))
        }
        if(sink!=null && type(sink)=="PreviewImage"){
            g=g.replace(g.index.getValue(10).copy(kind=StudioType.PREVIEW,params=StudioType.PREVIEW.defaults))
        }
        return g.arrangeByDepth()
    }
}

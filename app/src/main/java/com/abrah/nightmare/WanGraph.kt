package com.abrah.nightmare

import com.abrah.nightmare.StudioType.*

internal data class WanPlan(
    val source:String, val motion:String, val width:Int, val height:Int,
    val seconds:Int, val seed:Int, val prefix:String, val adapters:List<Pair<String,Double>>
)

/** Translate only the wired branch to the phone's bundled Wan TI2V engine. */
internal object WanGraph {
    val left=listOf(WAN_CLIP,PHOTO,WAN_MODEL,WAN_LORA,WAN_VAE)
    val right=listOf(MOTION,I2V,WAN_SAMPLE,WAN_DECODE,VIDEO)
    val sizes=listOf("320x320","320x512","512x320","480x832","832x480")
    fun starter():StudioGraph {
        fun node(id:Int,type:StudioType,vararg parents:Int) =
            StudioNode(id,type,0f,0f,ins=type.inputs.map { it.first }.zip(parents.toList()).toMap())
        return StudioGraph(listOf(
            node(1,WAN_CLIP),node(2,PHOTO),node(3,WAN_MODEL),node(4,WAN_LORA,3),node(5,WAN_VAE),
            node(6,MOTION,1),node(7,I2V,2,5),node(8,WAN_SAMPLE,4,6,7),node(9,WAN_DECODE,8,5),
            node(10,VIDEO,9)
        ),true).arrange()
    }
    fun compile(graph:StudioGraph):WanPlan {
        val save=graph.nodes.singleOrNull { it.kind==VIDEO }
            ?: error("Keep one Save Video node.")
        fun parent(n:StudioNode,key:String,vararg kinds:StudioType):StudioNode {
            val src=graph.index[n.ins[key]] ?: error("Connect ${n.title} → $key.")
            require(src.kind in kinds) { "Wrong source for ${n.title} → $key." }
            return src
        }
        val decode=parent(save,"frames",WAN_DECODE)
        parent(decode,"vae",WAN_VAE)
        val sample=parent(decode,"samples",WAN_SAMPLE)
        val latent=parent(sample,"latent_image",I2V)
        parent(latent,"vae",WAN_VAE)
        val image=parent(latent,"image",PHOTO).value("source")
        require(image=="Latest result" || image.startsWith("content://")) { "Choose a starting image in Load Image." }
        val text=parent(sample,"positive",MOTION)
        parent(text,"clip",WAN_CLIP)
        val motion=text.value("text").trim()
        require(motion.isNotEmpty()) { "Enter a motion prompt." }
        val size=latent.value("size")
        require(size in sizes) { "Choose a supported Wan size." }
        val seconds=latent.value("seconds").toIntOrNull()?.takeIf { it in 1..3 }
            ?: error("Choose 1 to 3 seconds.")
        val seed=sample.value("seed").toIntOrNull()?.takeIf { it>=0 } ?: error("Use seed 0 to 2147483647.")
        val prefix=save.value("prefix")
        StudioGraph.validateField("prefix",prefix)
        val adapters=mutableListOf<Pair<String,Double>>()
        var model=parent(sample,"model",WAN_MODEL,WAN_LORA)
        val visited=mutableSetOf<Int>()
        while(model.kind==WAN_LORA) {
            require(visited.add(model.id)) { "Remove the LoRA loop." }
            val name=model.value("lora")
            if(name!="None") {
                require(StudioGraph.validAdapter(name) && name!=PocketComfy.SPEED && adapters.none { it.first==name }) {
                    "Choose a unique Wan-compatible adapter."
                }
                StudioGraph.validateField("strength",model.value("strength"))
                val strength=model.value("strength").toDouble()
                if(strength!=0.0) adapters.add(name to strength)
            }
            model=parent(model,"model",WAN_MODEL,WAN_LORA)
        }
        return WanPlan(image,motion,size.substringBefore('x').toInt(),size.substringAfter('x').toInt(),
            seconds,seed,prefix,adapters.reversed())
    }
}

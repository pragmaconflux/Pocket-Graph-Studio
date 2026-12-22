package com.abrah.nightmare

import com.abrah.nightmare.canvas.wanVideoWorkflow
import java.io.File

internal object StudioJobs {
    fun recover(draft:File,backup:File) = recoverMode(draft,backup,false)
    fun recoverMode(draft:File,backup:File,video:Boolean) = listOf(draft,backup).firstNotNullOfOrNull { file ->
        runCatching { StudioGraph.readLocal(file.readText()).upgradeLayout().takeIf { it.video==video } }.getOrNull()
    } ?: if(video) WanGraph.starter() else StudioGraph.starter()

    @JvmOverloads fun video(source:String,motion:String,seconds:Int,w:Int,h:Int,seed:Int=42,adapters:List<Pair<String,Double>> = emptyList()):com.abrah.nightmare.canvas.Workflow {
        require(source.isNotBlank() && motion.isNotBlank())
        require(seconds in 1..3 && w in 320..832 && h in 320..832 && w%32==0 && h%32==0)
        val base=wanVideoWorkflow(true)
        val nodes=base.graph.nodes.map { n ->
            val settings=when(n.id) {
                "prompt" -> mapOf("prompt" to motion.trim())
                "image" -> mapOf("uri" to source)
                "video" -> mapOf("seed" to seed.toString(),SdSampler.LORAS to LoraSpec.format(adapters.map { LoraSpec.Entry(it.first,it.second) }),"seconds" to seconds.toString(),
                    "width" to w.toString(),"height" to h.toString())
                else -> emptyMap()
            }
            n.copy(params=n.params+settings)
        }
        return base.copy(graph=base.graph.copy(nodes=nodes))
    }
}

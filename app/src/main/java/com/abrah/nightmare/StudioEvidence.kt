package com.abrah.nightmare

import java.io.File
import java.util.Locale

/**
 * One table row per run, written so it can be pasted into a GitHub page.
 * Only settings named here are recorded. Never add prompts, file names, photos, masks or LoRA names.
 */
internal object StudioEvidence {
    const val LIMIT=300
    private val shown=listOf("scale","detect","target","denoise","hands","feet","tile","filter","device","sharpen","radius","blend",
        "confidence","padding","feather","side","pixels","overlap","fill","invert","edge","softness","threshold","pick","keepOriginal")
    private val columns=listOf("Date (UTC)","App","Phone","Start size","Final size","Steps","CFG","Sampler","Seed","LoRA strengths",
        "Text encoder","Model","Total s","Text s","Diffusion s","Decode s","Image nodes","Peak app MiB","Lowest free MiB",
        "Battery °C","Hottest level","Power","Engine at start","Result")
    val header=line(columns)+"\n"+line(columns.map{"---"})

    private val words=setOf("off","on","CPU","Auto","NPU","GPU","GPU test","Neural","Real-ESRGAN","Photo 2x","Anime 2x","Smooth","Pixel","Mirror","Edge",
        "Largest","Highest confidence","Leftmost","Rightmost","All","Left","Right","Top","Bottom","Horizontal","Vertical",
        "Top left","Top right","Bottom left","Bottom right")+detailModes
    private val number=Regex("-?[0-9]{1,10}([.][0-9]{1,10})?")
    /** Imported workflows can hold any text, so only numbers and the app's own menu choices are written out. */
    private fun plain(v:String)=if(number.matches(v) || v in words)v else "other"
    fun settings(params:Map<String,String>)=shown.mapNotNull{k->
        params[k]?.takeIf{it.isNotEmpty()}?.let{"$k=${plain(it)}"}
    }.joinToString(" ")
    fun node(kind:String,params:Map<String,String>,w:Int,h:Int,outW:Int,outH:Int,ms:Long)=
        listOf(kind,"${w}x$h → ${outW}x$outH",settings(params),"%.1fs".format(Locale.US,ms/1000.0)).filter{it.isNotBlank()}.joinToString(" ")
    fun line(cells:List<String>)=cells.joinToString(" | ","| "," |"){it.replace('|','/').replace('\n',' ').ifBlank{"—"}}
    fun row(cells:List<String>):String {
        require(cells.size==columns.size){"Expected ${columns.size} result columns, got ${cells.size}."}
        return line(cells)
    }
    @Synchronized fun add(file:File,row:String) {
        val old=if(file.isFile)file.readLines().filter{it.isNotBlank()}.takeLast(LIMIT-1) else emptyList()
        file.writeText((old+row).joinToString("\n",postfix="\n"))
    }
    @Synchronized fun table(file:File)=header+"\n"+if(file.isFile)file.readText() else ""
}

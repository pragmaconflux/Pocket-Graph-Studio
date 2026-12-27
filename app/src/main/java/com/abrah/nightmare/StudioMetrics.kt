package com.abrah.nightmare

import android.os.Debug
import android.os.SystemClock
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

internal class StudioMetrics {
    companion object {
        @Volatile var current:StudioMetrics?=null
        private val counts=Regex("""(\d+)\s*/\s*(\d+)\)?\s*(?:LoRA )?(?:tensors|layers|weights).*applied""",RegexOption.IGNORE_CASE)
        private val tokens=Regex("""(?:prompt|text).*?(\d+) tokens\b""",RegexOption.IGNORE_CASE)
        fun native(line:String) {
            val m=current ?:return
            if(line.length>1024)return
            when {
                line.contains("PG_LATENT")->m.signals.add("Native latent continuation")
                line.contains("PG_CFG_FADE")->m.signals.add("Native CFG taper evaluated")
                line.contains("PG_RESCALE")->m.signals.add("CFG rescale evaluated")
                line.contains("te cache: hit",true)->m.signals.add("Text embeddings reused")
                line.contains("PG_SFT4 sigmas=1,0.91,0.717,0.024,0")->m.signals.add("Native SFT 4-step schedule confirmed")
                line.contains("lora",true)->counts.find(line)?.let {
                    val applied=it.groupValues[1].toIntOrNull()?:return
                    val total=it.groupValues[2].toIntOrNull()?:return
                    if(applied in 0..total) m.signals.add("LoRA tensors applied=$applied total=$total skipped=${total-applied}")
                }
                line.contains("tokens",true)->tokens.find(line)?.let{ m.signals.add("Native tokens="+it.groupValues[1]) }
                line.contains("cache hit",true) && (line.contains("text",true)||line.contains("TE cache",true))->m.signals.add("Native text cache hit")
            }
        }
    }
    val signals=CopyOnWriteArraySet<String>()
    @Volatile var nativeHeap=0L
    @Volatile var peak=0
    @Volatile var low=Long.MAX_VALUE
    @Volatile var cached=false
    var times=linkedMapOf<String,Double>()
    /** What each image node did, in the order they ran. */
    val nodes=java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile private var first:StudioStats?=null
    @Volatile private var last:StudioStats?=null
    @Volatile private var hottest:StudioStats?=null
    private var hot=Int.MIN_VALUE
    @Volatile private var charged=false
    fun sample(stats:StudioStats) {
        nativeHeap=maxOf(nativeHeap,Debug.getNativeHeapAllocatedSize()/1048576)
        if(first==null)first=stats
        last=stats
        if(hottest.let{it==null || stats.thermalLevel>it.thermalLevel})hottest=stats
        hot=maxOf(hot,stats.batteryTenths?:Int.MIN_VALUE)
        if(stats.charging==true)charged=true
        low=minOf(low,stats.mb)
        peak=maxOf(peak,(Debug.getPss()/1024).toInt())
    }
    @Synchronized fun time(stage:String,seconds:Double) {times[stage]=(times[stage]?:0.0)+seconds}
    /** A line for the results table. [result] says how the run ended. */
    @Synchronized fun evidence(p:StudioPlan,photo:Boolean,ms:Long,outW:Int,outH:Int,result:String):String {
        fun s(v:Double?)=v?.let{"%.1f".format(Locale.US,it)}.orEmpty()
        fun degrees(v:Int?)=v?.takeIf{it!=Int.MIN_VALUE}?.let{"%.1f".format(Locale.US,it/10.0)}
        val heat=listOfNotNull(degrees(first?.batteryTenths),degrees(last?.batteryTenths)).joinToString(" → ")+
            (degrees(hot)?.let{" (max $it)"}.orEmpty())
        return StudioEvidence.row(listOf(java.time.Instant.now().toString().take(16).replace('T',' '),BuildConfig.VERSION_NAME,
            android.os.Build.MODEL+" · Android "+android.os.Build.VERSION.RELEASE,
            if(photo)"From photo" else "${p.width}x${p.height}",if(outW>0)"${outW}x$outH" else "",
            if(photo)"" else p.steps.toString(),if(photo)"" else p.cfg.toString(),if(photo)"" else p.scheduler,if(photo)"" else p.seed.toString(),
            p.adapters.joinToString(", "){it.second.toString()},encoder(p),model(p),
            s(ms/1000.0),s(times["TEXT"]),s(times["DIT"]),s(times["DECODE"]),nodes.joinToString("; "),
            if(peak>0)peak.toString() else "",if(low!=Long.MAX_VALUE)low.toString() else "",heat,hottest?.thermal.orEmpty(),
            if(charged)"Charging" else last?.power.orEmpty(),first?.engine.orEmpty(),
            result+(if(cached)", base image reused" else "")+(if("Text embeddings reused" in signals || "Native text cache hit" in signals)", text reused" else "")))
    }
    private fun model(p:StudioPlan)=when{StudioNative.classic(p.parts["model"])->"SD CPU";p.parts["model"] in StudioNative.quants->"SFT K";"model" in p.parts->"Base";else->"SFT"}
    private fun encoder(p:StudioPlan)=if("encoder" in p.parts)"Huihui" else "Qwen"
    @Synchronized fun finish(dir:File,p:StudioPlan,ms:Long):String {
        val file=File(dir,"bench.csv")
        val stages=listOf("GENERATION","UPSCALE","REFINE","DETAIL","SHARP","POSE","CUTOUT","BACKDROP","ENCODE")
        val header="unix_ms,model,encoder,width,height,seed,steps,cfg,sampler,loras,elapsed_ms,app_peak_pss_mib,min_system_free_mib,cached,text_s,dit_s,decode_s,"+stages.joinToString(","){it.lowercase()+"_s"}+",app_native_heap_peak_mib"
        val row=listOf(System.currentTimeMillis(),model(p),encoder(p),
            p.width,p.height,p.seed,p.steps,p.cfg,p.scheduler,p.adapters.size,ms,peak,low,cached,times["TEXT"]?:"",times["DIT"]?:"",times["DECODE"]?:"").joinToString(",")+","+stages.joinToString(","){times[it]?.toString().orEmpty()}+","+nativeHeap
        val history=if(file.exists())file.readLines().drop(1).takeLast(199).map{it+",".repeat((header.count{c->c==','}-it.count{c->c==','}).coerceAtLeast(0))} else emptyList()
        file.writeText((listOf(header)+history+row).joinToString("\n",postfix="\n"))
        return "App native heap peak $nativeHeap MiB · sampled peak PSS ${peak} MiB · min system free ${low} MiB · cached=$cached · " + (signals.take(24).joinToString().ifBlank{"No native adapter counters reported"})
    }
}

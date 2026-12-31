package com.abrah.nightmare

import android.os.Debug
import android.os.SystemClock
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

internal class StudioMetrics {
    companion object {
        @Volatile var current:StudioMetrics?=null
        val imageStages=listOf("GENERATION","UPSCALE","REFINE","DETAIL","SHARP","POSE","CUTOUT","BACKDROP","ENCODE","PAINT","EXTEND","LOAD","RESTORE","SAVE")
        // Studio's RGB callback is independent of the backend's JPEG stream.
        fun wantsJpeg(studio:Boolean,monitor:Boolean,rgb:Boolean,enabled:Boolean,filtered:Boolean)=
            enabled && !filtered && (!studio || (monitor && !rgb))
        // These counters may be nested inside the image stages above.
        val subphases=listOf("SETUP","REFERENCES","CHECKPOINT","PICKER","COOLING","TILE_INPUT","TILE_MODEL","TILE_OUTPUT","SR_MODEL","SR_TOTAL","PNG")
        fun migrateCsv(lines:List<String>,header:String):List<String>{
            if(lines.isEmpty())return emptyList()
            val old=lines.first().split(',')
            val positions=header.split(',').map{old.indexOf(it)}
            return lines.drop(1).filter{it.isNotBlank()}.takeLast(199).map{line->
                val cells=line.split(',')
                positions.joinToString(","){i->cells.getOrNull(i).orEmpty()}
            }
        }
        private val counts=Regex("""(\d+)\s*/\s*(\d+)\)?\s*(?:LoRA )?(?:tensors|layers|weights).*applied""",RegexOption.IGNORE_CASE)
        private val tokens=Regex("""(?:prompt|text).*?(\d+) tokens\b""",RegexOption.IGNORE_CASE)
        private val projectionStage=Regex("""PG_MOSS_PROJECTION stage (queued|unsupported|adapter|reference|skip|model|context)\b""")
        fun native(line:String) {
            val m=current ?:return
            if(line.length>1024)return
            when {
                line.contains("PG_MOSS_PROJECTION reused")->m.projectionHits.incrementAndGet()
                line.contains("PG_MOSS_PROJECTION stage ")->projectionStage.find(line)?.let {
                    m.projectionStages.add(it.groupValues[1])
                }
                line.contains("PG_LATENT")->m.signals.add("Native latent continuation")
                line.contains("PG_CFG_FADE")->m.signals.add("Native CFG taper evaluated")
                line.contains("PG_RESCALE")->m.signals.add("CFG rescale evaluated")
                line.contains("te cache: hit",true)->{
                    m.signals.add("Text embeddings reused")
                    if(line.contains("te cache: hit, queued encoder skipped",true))
                        m.queuedTextHits.incrementAndGet()
                }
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
    val queuedTextHits=java.util.concurrent.atomic.AtomicInteger()
    val projectionHits=java.util.concurrent.atomic.AtomicInteger()
    val projectionStages=CopyOnWriteArraySet<String>()
    val signals=CopyOnWriteArraySet<String>()
    val imageDevices=CopyOnWriteArraySet<String>()
    var inputSize:Pair<Int,Int>?=null
    var outputSize:Pair<Int,Int>?=null
    var queueMs=0L
    var pausedMs=0L
    var directFrame=false
    var reusedNodes=0
    var checkpoints=0
    var checkpointBytes=0L
    var editTiles=0
    var skippedTiles=0
    var srTiles=0
    var hasSampler=true
    @Volatile var requestRetention=false
    @Volatile var attemptedRetention=false
    @Volatile var retentionMode="off"
    @Volatile var nativePreview=false
    var previewFrames=0
    var previewBytes=0L
    var shownFrames=0
    var firstPreviewMs:Long?=null
    val textHit get()="Text embeddings reused" in signals || "Native text cache hit" in signals
    fun elapsed(stage:String,start:Long){
        time(stage,(SystemClock.elapsedRealtime()-start)/1000.0)
    }
    fun waitFor(stage:String,ms:Long){
        pausedMs+=ms
        time(stage,ms/1000.0)
    }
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
            if(photo)inputSize?.let{"${it.first}x${it.second}"}?:"From photo" else "${p.width}x${p.height}",if(outW>0)"${outW}x$outH" else "",
            if(photo)"" else p.steps.toString(),if(photo)"" else p.cfg.toString(),if(photo)"" else p.scheduler,if(photo)"" else p.seed.toString(),
            p.adapters.joinToString(", "){it.second.toString()},encoder(p),model(p),
            s(ms/1000.0),s(times["TEXT"]),s(times["DIT"]),s(times["DECODE"]),nodes.joinToString("; "),
            if(peak>0)peak.toString() else "",if(low!=Long.MAX_VALUE)low.toString() else "",heat,hottest?.thermal.orEmpty(),
            if(charged)"Charging" else last?.power.orEmpty(),first?.engine.orEmpty(),
            result+(if(cached)", base image reused" else "")+(if("Text embeddings reused" in signals || "Native text cache hit" in signals)", text reused" else "")))
    }
    private fun model(p:StudioPlan)=when{!hasSampler->"Image tools";StudioNative.classic(p.parts["model"])->"SD CPU";p.parts["model"] in StudioNative.quants->"SFT K";"model" in p.parts->"Base";else->"SFT"}
    private fun encoder(p:StudioPlan)=if(!hasSampler)"" else if("encoder" in p.parts)"Huihui" else "Qwen"
    @Synchronized fun finish(dir:File,p:StudioPlan,ms:Long):String {
        val file=File(dir,"bench.csv")
        val stages=imageStages+subphases
        val base=linkedMapOf<String,Any?>(
            "unix_ms" to System.currentTimeMillis(),"model" to model(p),"encoder" to encoder(p),
            "width" to inputSize?.first,"height" to inputSize?.second,
            "seed" to p.seed.takeIf{hasSampler},"steps" to p.steps.takeIf{hasSampler},"cfg" to p.cfg.takeIf{hasSampler},
            "sampler" to p.scheduler.takeIf{hasSampler},"loras" to p.adapters.size,"elapsed_ms" to ms,
            "app_peak_pss_mib" to peak,"min_system_free_mib" to low,"cached" to cached,
            "text_s" to times["TEXT"],"dit_s" to times["DIT"],"decode_s" to times["DECODE"])
        for(stage in stages)base[stage.lowercase()+"_s"]=times[stage]
        base.putAll(mapOf("app_native_heap_peak_mib" to nativeHeap,"output_width" to outputSize?.first,
            "output_height" to outputSize?.second,"queue_ms" to queueMs,"active_ms" to (ms-pausedMs).coerceAtLeast(0),
            "text_reused" to textHit,"reused_nodes" to reusedNodes,"checkpoints" to checkpoints,
            "checkpoint_bytes" to checkpointBytes,"edit_tiles" to editTiles,"skipped_tiles" to skippedTiles,
            "sr_tiles" to srTiles,"preview_frames" to previewFrames,"preview_bytes" to previewBytes,
            "rgb_frames" to shownFrames,"first_rgb_ms" to firstPreviewMs,
            "retention" to retentionMode,"initial_thermal" to first?.thermal,"peak_thermal" to hottest?.thermal,"charging" to charged))
        val header=base.keys.joinToString(",")
        val row=base.values.joinToString(","){it?.toString().orEmpty()}
        val history=if(file.exists())migrateCsv(file.readLines(),header) else emptyList()
        file.writeText((listOf(header)+history+row).joinToString("\n",postfix="\n"))
        return "App native heap peak $nativeHeap MiB · sampled peak PSS ${peak} MiB · min system free ${low} MiB · cached=$cached · queue=${queueMs}ms · waits=${pausedMs}ms · "+
            "edit=$editTiles skipped=$skippedTiles SR=$srTiles reused=$reusedNodes checkpoints=$checkpoints bytes=$checkpointBytes · "+
            subphases.mapNotNull{k->times[k]?.let{"$k="+("%.3fs".format(Locale.US,it))}}.joinToString(" ")+" · " + (signals.take(24).joinToString().ifBlank{"No native adapter counters reported"})
    }
}

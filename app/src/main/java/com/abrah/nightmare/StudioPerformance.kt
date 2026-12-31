package com.abrah.nightmare

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import ai.onnxruntime.*
import java.nio.FloatBuffer
import kotlin.math.abs

internal fun probeGraphs(firstSeed:Int)=probeSeries(firstSeed,512)
internal fun probeSeries(firstSeed:Int,edge:Int,resize:Boolean=false,alternate:Boolean=false,
                         guidance:Boolean=false):List<StudioGraph>{
    if(guidance) {
        require(!alternate && !resize && edge==512)
        val base=probeSeries(firstSeed,512).first()
        val sampler=base.nodes.single{it.kind==StudioType.SAMPLE}
        return listOf("1.25","1.50","1.75").map{amount->
            base.replace(sampler.copy(params=sampler.params+("cfg" to amount)))
        }
    }
    require(!alternate || (!resize && edge==512))
    require(!resize || edge==1024)
    require(edge==512 || edge==1024)
    return List(if(edge==512 && !alternate)2 else 3){index->
        val prompt=if(index==(if(alternate)1 else 2))"A silver lantern on a wooden table, soft window light" else "A brass lantern on a wooden table, soft window light"
        val size=if(resize && index!=1)512 else edge
        val g=StudioGraph.starter(PocketComfy.Plan(prompt,size,size,if(index==2 && !alternate)firstSeed+1 else firstSeed+index))
        val output=checkNotNull(g.saveNode())
        g.replace(output.copy(kind=StudioType.PREVIEW,params=StudioType.PREVIEW.defaults))
    }
}

internal object StudioCalibration{
    fun run(c:Context,notify:(String)->Unit):String{
        val env=OrtEnvironment.getEnvironment()
        val model=c.assets.open("studio60/realesr.onnx").use{it.readBytes()}
        val free=StudioStats.read(c).mb
        val candidates=if(free<3500)listOf(128,160) else listOf(160,192,224)
        val trials=mutableListOf<String>()
        var best=Double.MAX_VALUE
        var threads=2
        var tile=160
        var gpu="Unavailable"
        for(n in candidates){
            val rgb=FloatArray(n*n*3){i->((i*71%251)/250f)}
            for(t in listOf(2,3,4)){
                check(StudioStats.read(c).thermalLevel<3){"Device is hot. Cool down before calibrating."}
                notify("CPU · $t threads · $n px")
                OrtSession.SessionOptions().use{opt->
                    opt.setIntraOpNumThreads(t);opt.setInterOpNumThreads(1)
                    env.createSession(model,opt).use{session->
                        OnnxTensor.createTensor(env,FloatBuffer.wrap(rgb),longArrayOf(1,3,n.toLong(),n.toLong())).use{a->
                            val feed=mapOf("input" to a)
                            session.run(feed).close()
                            val samples=DoubleArray(3){
                                val start=System.nanoTime()
                                session.run(feed).close()
                                (System.nanoTime()-start)/1e6
                            }
                            val ms=samples.sorted()[1]
                            val cost=ms/((n-68)*(n-68))
                            if(cost<best){best=cost;threads=t;tile=n}
                            trials.add("$t/$n · "+ms.toInt()+" ms")
                            if(t==2 && n==160)session.run(feed).use{result->
                                notify("GPU · comparing RGB pixels")
                                gpu=runCatching{
                                    val net=ImageNetwork("realesr",n)
                                    val input=tensorBytes(net.inputCount)
                                    input.asFloatBuffer().put(rgb)
                                    val output=tensorBytes(net.outputCount).asFloatBuffer()
                                    RemoteImageRunner(c.applicationContext,net,"GPU"){false}.use{g->
                                        val before=System.nanoTime()
                                        g.infer(input,output)
                                        val took=(System.nanoTime()-before)/1_000_000
                                        val ref=(result[0] as OnnxTensor).floatBuffer
                                        check(net.matches(ref,output))
                                        "OpenGL · $took ms · RGB check passed"
                                    }
                                }.getOrDefault("Unavailable or pixel check failed · use CPU")
                            }
                        }
                    }
                }
            }
        }
        // Time a full Neural resize, including pixel processing and session setup.
        // It is the filter used by the 3072 workflow and has a fixed tile size.
        notify("Neural · CPU · 400 → 600 px")
        check(StudioStats.read(c).thermalLevel<3){"Device is hot. Cool down before calibrating."}
        val sample=android.graphics.Bitmap.createBitmap(IntArray(400*400){i->
            android.graphics.Color.rgb(i%256,(i/400)%256,(i*5)%256)
        },400,400,android.graphics.Bitmap.Config.ARGB_8888)
        val neuralMs=try{
            val start=System.nanoTime()
            StudioNeural.upscale(c,sample,600,600,{},{false},"CPU",forceCpu=true){_,_->}.recycle()
            (System.nanoTime()-start)/1_000_000
        }finally{sample.recycle()}
        val p=c.getSharedPreferences("studio",0)
        val size=when{free>=4500->1024;free>=3000->896;else->640}
        val cap=when{free>=4500->96;free>=3000->64;else->32}
        val report="Real-ESRGAN CPU · threads/tile · median of 3\n"+trials.joinToString("   ")+"\nGPU · "+gpu+
            "\nNeural CPU · 400 → 600 px · 4 tiles including setup · $neuralMs ms"+
            "\nFree RAM $free MiB · suggested starting edge $size px, cache ≤ $cap MiB. Fastest CPU per usable pixel · $threads threads, $tile px."
        p.edit().putString("calibration",report).putInt("trialThreads",threads).putInt("trialTile",tile).putInt("trialCap",cap).apply()
        return report
    }
}
internal fun gpuMatches(gpu:FloatArray,ref:FloatBuffer)=gpu.size==ref.capacity() &&
    gpu.indices.all{i->abs(gpu[i]-ref.get(i))<=0.004f}

@Composable internal fun PerformancePanel(vm:StudioEngine){
    val c=LocalContext.current
    val p=remember{c.getSharedPreferences("studio",0)}
    var config by remember{mutableStateOf(EngineTuning.read(c))}
    val idle=!vm.busy && !vm.importing && !vm.releasing
    fun reload(){config=EngineTuning.read(c)}
    Heading("Current workflow")
    RunSummary(vm)
    if(vm.canResume){
        Note("One recovery image is available. Resume uses its saved workflow without changing your canvas. Starting a new multi-stage save replaces this checkpoint.")
        Tools{
            Tool("Resume image",on=true,enabled=idle){vm.resumeSaved()}
            Tool("Discard",enabled=idle){vm.discardRecovery()}
        }
    }
    Note("Changes apply to the next job. Cache limits take effect when MOSS next loads.")
    StudioChoice("Profile",config.profile,listOf("Speed","Balanced","Quality","Custom","Workflow")){
        if(idle){p.edit().putString("tuning",it).apply();reload()}
    }
    if(config.profile=="Custom"){
        @Composable fun choice(label:String,key:String,current:Int,options:List<Int>){
            StudioChoice(label,current.toString(),options.map{it.toString()}){v->
                if(idle){p.edit().putInt(key,v.toInt()).apply();reload()}
            }
        }
        choice("CPU threads","threads",config.threads,listOf(1,2,3,4,5,6))
        choice("RGB tile","tile",config.tile,listOf(128,160,192,224))
        choice("Face limit","face",config.face,listOf(512,640,768))
        choice("Hands & feet","limb",config.limb,listOf(384,512))
        choice("Cache MiB","cap",config.cache,listOf(16,32,64,96,128))
    }else Note(if(config.profile=="Workflow")"Use the detailer's original tile size." else
        "Up to "+config.face+" px faces · "+config.limb+" px hands and feet · "+config.threads+" CPU threads · "+config.tile+" px RGB tiles. Node limits still apply.")
    fun flag(k:String,b:Boolean){p.edit().putBoolean(k,b).apply();reload()}
    Toggle("Save recovery points",config.checkpoints,"Stores the image and prompt privately until saved or discarded. Save Image workflows only.",idle){
        flag("checkpoint",it);if(!it)vm.discardRecovery()
    }
    Toggle("Skip sharp details",config.skip,"Automatic picks only. Noise can look sharp.",idle){flag("skipSharp",it)}
    Toggle("Unload before upscale",config.unload,"Release MOSS when no queued diffusion pass needs it.",idle){flag("freeBeforeUpscale",it)}
    Note("Local CPU tools reduce their thread count under memory or heat pressure. Cached image steps use up to 12 MiB.")
    if(DeviceProbe.caps().arch==81){
        Toggle("Keep MOSS weights · experimental",p.getBoolean("keepMoss81",false),
            "For repeated stock generations up to 1024 px. Requires 8 GiB free at launch. Restarts the engine when changed. Compare both modes with the 1024 benchmark.",idle){
            vm.setRetention(it)
        }
    }
    Toggle("Cooling pauses",config.cool,"Pause at severe heat between jobs, detail crops and tiles. Resume at light heat or after a minute at moderate. Stop cancels the wait.",idle){flag("coolOptional",it)}
    var compare by remember { mutableStateOf(vm.options.getBoolean("compareStages",true)) }
    Toggle("Stage comparisons",compare,"Keep small before images from each stage of the most recent render.",idle){
        compare=it;vm.options.edit().putBoolean("compareStages",it).apply()
        if(!it)vm.stageImages=emptyList()
    }
    if(vm.measurements.isNotEmpty()){
        Heading("Latest node times")
        vm.measurements.forEach { Note(it) }
    }
    Heading("Image processing")
    var processor by remember{mutableStateOf(p.getString("imageProcessor","Auto")?:"Auto")}
    if(idle)StudioChoice("Processor",processor,ImageNetwork.routes){
        processor=it
        p.edit().putString("imageProcessor",it).apply()
    }else Note("Processor · $processor")
    Note("Auto respects node settings and times available processors on first use. It chooses by model, tile size and job length. A fixed processor overrides node settings. Failed checks fall back to CPU.")
    Note("NPU uses Hexagon. GPU uses Adreno on Snapdragon devices. Applies to neural upscaling, face and hand detection, pose and background removal. MOSS has its own engine settings.")
    if(vm.testingImages)Tool("Stop image benchmark"){vm.cancelImageTest()}
    else Tool("Benchmark image processors",enabled=idle){vm.benchmarkImages()}
    Note("Unloads MOSS and tests all eight models locally with generated samples. Run again to retry unavailable processors.")
    if(vm.imageProgress.isNotEmpty())Note(vm.imageProgress)
    val timings=remember(idle,config,vm.testingImages){StudioHardware.summary(c)}
    if(timings.isNotBlank()){
        Note("Estimated ms per tile across 16 tiles, or per detection or mask. Includes startup and the first-tile check. A dash means unavailable or failed verification.")
        Note(timings)
    }
    Heading("CPU and tile tuning")
    Note("Calibration unloads the image engine and times sample tiles. MOSS routing and text cache hits are recorded in Export logs during generation.")
    Tools{
        Tool("Calibrate CPU & GPU",enabled=idle){vm.calibrate()}
        if(p.contains("trialTile"))Tool("Use measured settings",enabled=idle){
            p.edit().putString("tuning","Custom").putInt("tile",p.getInt("trialTile",160))
                .putInt("threads",p.getInt("trialThreads",3)).putInt("cap",p.getInt("trialCap",64)).apply()
            reload()
        }
    }
    Note(vm.calibration)
    Tool("Test MOSS & cache · 2 previews",enabled=idle){vm.probeEngine()}
    Note("Runs the stock four-step model twice at 512 px with the same prompt and different seeds. Uses your active engine route. No gallery files are saved.")
    Tool("Benchmark MOSS · 1024 px",enabled=idle){vm.benchmarkEngine()}
    Note("Restarts MOSS for three fixed previews. Compares a cold start, a new seed and a changed prompt. May take several minutes. No gallery saves.")
    if(vm.trialReport.isNotEmpty())Note(vm.trialReport)
}


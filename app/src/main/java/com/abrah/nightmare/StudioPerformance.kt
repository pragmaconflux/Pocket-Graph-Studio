package com.abrah.nightmare

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import ai.onnxruntime.*
import java.nio.FloatBuffer
import kotlin.math.abs

internal fun probeGraphs(firstSeed:Int)=List(2){index->
    val g=StudioGraph.starter(PocketComfy.Plan("A brass lantern on a wooden table, soft window light",512,512,firstSeed+index))
    val output=checkNotNull(g.saveNode())
    g.replace(output.copy(kind=StudioType.PREVIEW,params=StudioType.PREVIEW.defaults))
}

internal object StudioCalibration{
    fun run(c:Context,notify:(String)->Unit):String{
        val env=OrtEnvironment.getEnvironment()
        val model=c.assets.open("studio60/realesr.onnx").use{it.readBytes()}
        val free=StudioStats.read(c).mb
        val candidates=if(free<2500)listOf(128,160) else listOf(160,192,224)
        val trials=mutableListOf<String>()
        var best=Double.MAX_VALUE
        var threads=2
        var tile=160
        var gpu="Unavailable"
        for(n in candidates){
            val rgb=FloatArray(n*n*3){i->((i*71%251)/250f)}
            for(t in listOf(2,3,4)){
                notify("CPU · $t threads · $n px")
                OrtSession.SessionOptions().use{opt->
                    opt.setIntraOpNumThreads(t);opt.setInterOpNumThreads(1)
                    env.createSession(model,opt).use{session->
                        OnnxTensor.createTensor(env,FloatBuffer.wrap(rgb),longArrayOf(1,3,n.toLong(),n.toLong())).use{a->
                            val feed=mapOf("input" to a)
                            session.run(feed).close()
                            val start=System.nanoTime()
                            session.run(feed).use{result->
                                val ms=(System.nanoTime()-start)/1e6
                                val cost=ms/((n-68)*(n-68))
                                if(cost<best){best=cost;threads=t;tile=n}
                                trials.add("$t/$n · "+ms.toInt()+" ms")
                                if(t==2 && n==160){
                                    notify("GPU · comparing RGB pixels")
                                    gpu=runCatching{
                                        StudioGpu().use{g->
                                            val name=g.open(c,"realesr",n)
                                            val before=System.nanoTime()
                                            val test=g.runRgb(rgb){false}
                                            val took=(System.nanoTime()-before)/1_000_000
                                            val ref=(result[0] as OnnxTensor).floatBuffer
                                            check(gpuMatches(test,ref))
                                            "$name · $took ms · RGB check passed"
                                        }
                                    }.getOrDefault("Unavailable or pixel check failed · use CPU")
                                }
                            }
                        }
                    }
                }
            }
        }
        val p=c.getSharedPreferences("studio",0)
        val size=when{free>=4500->1024;free>=3000->896;else->640}
        val cap=when{free>=4500->96;free>=3000->64;else->32}
        val report="Real-ESRGAN CPU · threads/tile\n"+trials.joinToString("   ")+"\nGPU · "+gpu+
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
    Toggle("Cooling pauses",config.cool,"Wait at severe heat before queued jobs and up to a minute between passes.",idle){flag("coolOptional",it)}
    var compare by remember { mutableStateOf(vm.options.getBoolean("compareStages",true)) }
    Toggle("Stage comparisons",compare,"Keep small before images from each stage of the most recent render.",idle){
        compare=it;vm.options.edit().putBoolean("compareStages",it).apply()
        if(!it)vm.stageImages=emptyList()
    }
    if(vm.measurements.isNotEmpty()){
        Heading("Latest node times")
        vm.measurements.forEach { Note(it) }
    }
    Note("Calibration unloads the image engine and times sample tiles. The NPU route and text cache hits are measured during actual generations in Export logs.")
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
    if(vm.trialReport.isNotEmpty())Note(vm.trialReport)
}


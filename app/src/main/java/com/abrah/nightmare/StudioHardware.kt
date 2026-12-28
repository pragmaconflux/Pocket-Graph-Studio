package com.abrah.nightmare

import android.content.Context
import android.os.Build
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.util.Locale

/** Timing records are local. Changes to the APK, system build, CPU thread count or
 * model shape invalidate the relevant measurements. Never store input pixels. */
internal object StudioHardware{
    val devices=listOf("CPU","NPU","GPU")
    fun tile(c:Context)=minOf(EngineTuning.read(c).tile,if(StudioStats.read(c).mb>=3500)224 else 160)
    fun ready(c:Context)=StudioStats.read(c).let{it.mb>=1600 && it.thermalLevel<3}
    private fun prefs(c:Context)=c.getSharedPreferences("studio-hardware",0)
    fun key(net:ImageNetwork,threads:Int)=
        "${BuildConfig.VERSION_CODE}.${Build.FINGERPRINT.hashCode()}.${net.key}.$threads."
    fun read(c:Context,net:ImageNetwork,threads:Int):List<ImageTiming>{
        val p=prefs(c)
        val prefix=key(net,threads)
        return devices.mapNotNull{d->
            if(!p.contains(prefix+d))null
            else ImageTiming(d,p.getLong(prefix+d,0),p.getLong(prefix+d+".warm",0))
        }
    }
    fun save(c:Context,net:ImageNetwork,threads:Int,times:List<ImageTiming>){
        val prefix=key(net,threads)
        val editor=prefs(c).edit()
        for(t in times)editor.putLong(prefix+t.device,t.coldUs).putLong(prefix+t.device+".warm",t.warmUs)
        editor.apply()
    }
    fun summary(c:Context):String{
        val threads=EngineTuning.threads(c)
        val cap=tile(c)
        return ImageNetwork.ids.mapNotNull{id->
            val net=ImageNetwork.forTile(id,cap)
            val times=read(c,net,threads)
            if(times.isEmpty())return@mapNotNull null
            val count=if(net.zoom>1)16 else 1
            val rows=times.joinToString("   "){
                it.device+" "+if(it.valid)String.format(Locale.US,"%.1f",ImageTiming.estimate(times,it,count,net.zoom>1)/count/1000) else "—"
            }
            "${net.label} · ${net.side} px · ${ImageTiming.fastest(times,count,net.zoom>1)}\n$rows"
        }.joinToString("\n\n")
    }
    fun benchmark(c:Context,stop:()->Boolean,report:(String)->Unit){
        val cap=tile(c)
        for((i,id) in ImageNetwork.ids.withIndex()){
            check(!stop()){"cancelled"}
            check(ready(c)){"Pause until the device cools and has more free RAM."}
            val net=ImageNetwork.forTile(id,cap)
            ImageExecution(c,net,1,"Auto",stop).use{work->
                // Deterministic texture with edges, gradients and channel differences.
                val ints=work.bytes.asIntBuffer()
                for(j in 0 until net.inputCount){
                    val v=(j*7+j/net.side*19+(j/41)*73) and 255
                    if(id=="movenet")ints.put(v)
                    else work.input.put(if(id=="u2netp")(v/255f-.45f)/.225f else v/255f)
                }
                work.measure{device->report("${i+1} / ${ImageNetwork.ids.size} · ${net.label} · $device")}
            }
        }
    }
}

/** Injectable boundary for provider failures, device state and saved timings. */
internal interface ImagePlatform{
    fun ready():Boolean
    fun open(device:String,input:ByteBuffer,out:FloatBuffer):ImageRunner
    fun times():List<ImageTiming>
    fun save(times:List<ImageTiming>)
    fun verified(device:String):Boolean
    fun markVerified(device:String)
    fun log(text:String,result:Boolean)
}

private class AndroidImagePlatform(private val c:Context,private val net:ImageNetwork,
                                   private val stopped:()->Boolean):ImagePlatform{
    private val threads=EngineTuning.threads(c)
    private val prefs=c.getSharedPreferences("studio-hardware",0)
    private val key=StudioHardware.key(net,threads)+"verified."
    override fun ready()=StudioHardware.ready(c)
    override fun times()=StudioHardware.read(c,net,threads)
    override fun save(times:List<ImageTiming>)=StudioHardware.save(c,net,threads,times)
    override fun verified(device:String)=prefs.getBoolean(key+device,false)
    override fun markVerified(device:String){prefs.edit().putBoolean(key+device,true).apply()}
    override fun open(device:String,input:ByteBuffer,out:FloatBuffer):ImageRunner=
        if(device=="CPU")OrtImageRunner(c,net,threads,device,input,out)
        else RemoteImageRunner(c.applicationContext,net,device,stopped)
    override fun log(text:String,result:Boolean){
        val metrics=StudioMetrics.current?:return
        val line="${net.label} · $text"
        metrics.signals.add(line)
        if(result)metrics.imageDevices.add(line)
    }
}

/** One execution per image operation. A failed accelerated tile is retried on
 * the CPU with the original input. Cancellation never starts a retry. */
internal class ImageExecution(private val net:ImageNetwork,private val count:Int,private val pick:String,
    private val stopped:()->Boolean,private val platform:ImagePlatform):Closeable{
    constructor(c:Context,net:ImageNetwork,count:Int,local:String="Auto",stopped:()->Boolean={false},
                forceCpu:Boolean=false):this(net,count,if(forceCpu)"CPU" else ImageNetwork.preference(
        c.getSharedPreferences("studio",0).getString("imageProcessor","Auto").orEmpty(),local),
        stopped,AndroidImagePlatform(c,net,stopped))
    val bytes=tensorBytes(net.inputCount)
    val input=bytes.asFloatBuffer()
    val output=tensorBytes(net.outputCount).asFloatBuffer()
    private var runner:ImageRunner?=null
    private var measured=false
    var device=pick
        private set
    private fun checkStop(){check(!stopped()){"cancelled"}}
    private fun signal(text:String,result:Boolean=false)=platform.log(text,result)
    private fun open(d:String)=platform.open(d,bytes,output)

    fun measure(skipRejected:Boolean=false,report:(String)->Unit){
        val previous=if(skipRejected)platform.times() else emptyList()
        val ref=tensorBytes(net.outputCount).asFloatBuffer()
        val times=mutableListOf<ImageTiming>()
        for(d in StudioHardware.devices){
            checkStop()
            val rejected=previous.firstOrNull{it.device==d && !it.valid}
            if(d!="CPU" && rejected!=null){times.add(rejected);continue}
            check(platform.ready()){"Pause until the device cools and has more free RAM."}
            report(d)
            val start=System.nanoTime()
            try{
                open(d).use{engine->
                    checkStop()
                    engine.infer(bytes,output)
                    val cold=micros(start)
                    if(d=="CPU"){
                        check(net.finite(output))
                        ref.clear();ref.put(output.duplicate());ref.flip()
                    }else check(net.matches(ref,output)){"output mismatch"}
                    val warm=LongArray(3){
                        checkStop()
                        val begin=System.nanoTime()
                        engine.infer(bytes,output)
                        val us=micros(begin)
                        check(net.matches(ref,output)){"output mismatch"}
                        us
                    }
                    times.add(ImageTiming(d,cold,warm.sorted()[1]))
                }
            }catch(e:Throwable){
                checkStop()
                if(d=="CPU" || e is VirtualMachineError)throw e
                signal("$d "+if(e.message=="output mismatch")"output mismatch" else "unavailable")
                times.add(ImageTiming(d,0,0))
            }
        }
        checkStop()
        platform.save(times)
        output.clear();output.put(ref);output.flip()
    }
    private fun micros(start:Long)=((System.nanoTime()-start)/1000).coerceAtLeast(1L)

    @JvmOverloads fun run(progress:((String)->Unit)?=null){
        checkStop()
        val first=runner==null
        var verify=false
        if(first){
            var times=platform.times()
            if(!measured && pick=="Auto" && times.size<StudioHardware.devices.size && platform.ready()){
                try{
                    measure(skipRejected=true){signal("testing $it");progress?.invoke("Testing ${net.label} · $it")}
                    measured=true
                    // The benchmark already ran this exact input on CPU. Do not
                    // restart a model to recompute a single mask, pose or first tile.
                    device=ImageTiming.select(platform.times(),count,pick,net.zoom>1)
                    signal("CPU · initial check",true)
                    return
                }catch(e:IllegalStateException){
                    checkStop()
                    if(platform.ready())throw e
                }
                times=platform.times()
            }
            device=ImageTiming.select(times,count,pick,net.zoom>1)
            if(device!="CPU" && !platform.ready()){
                signal("RAM or thermal limit · CPU fallback",true)
                device="CPU"
            }else if(pick!="Auto" && device!=pick)signal("$pick skipped · CPU fallback",true)
            verify=device!="CPU" && !measured && (net.zoom>1 ||
                (times.none{it.device==device && it.valid} && !platform.verified(device)))
        }
        try{
            val engine=runner?:open(device).also{runner=it}
            checkStop()
            engine.infer(bytes,output)
            if(verify){
                checkStop()
                val ref=tensorBytes(net.outputCount).asFloatBuffer()
                platform.open("CPU",bytes,ref).use{it.infer(bytes,ref)}
                checkStop()
                check(net.matches(ref,output)){"output mismatch"}
                if(net.zoom==1)platform.markVerified(device)
                signal("$device matched CPU")
            }else if(device!="CPU")check(net.finite(output)){"output mismatch"}
            if(first)signal(device,true)
        }catch(t:Throwable){
            checkStop()
            if(device=="CPU" || t is VirtualMachineError)throw t
            close()
            val reason=if(t.message=="output mismatch")"output mismatch" else "unavailable"
            signal("$device $reason · CPU fallback",true)
            platform.save(listOf(ImageTiming(device,0,0)))
            device="CPU"
            checkStop()
            val cpu=open(device)
            runner=cpu
            cpu.infer(bytes,output)
        }
        checkStop()
    }
    override fun close(){val old=runner;runner=null;old?.close()}
}

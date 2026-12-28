package com.abrah.nightmare

import ai.onnxruntime.*
import android.app.Service
import android.content.*
import android.os.*
import android.system.Os
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal interface ImageRunner:Closeable{
    fun infer(input:ByteBuffer,out:FloatBuffer)
}

internal fun tensorBytes(count:Int):ByteBuffer =
    ByteBuffer.allocateDirect(count*4).order(ByteOrder.nativeOrder())

/** Reuse the input and pinned output for the entire stage. */
internal class OrtImageRunner(c:Context,net:ImageNetwork,threads:Int,backend:String,
    private val input:ByteBuffer=tensorBytes(net.inputCount),
    private val output:FloatBuffer=tensorBytes(net.outputCount).asFloatBuffer()):ImageRunner{
    private val env=OrtEnvironment.getEnvironment()
    private val session=OrtSession.SessionOptions().use{opt->
        opt.setIntraOpNumThreads(threads)
        opt.setInterOpNumThreads(1)
        var bytes=c.assets.open(net.asset).use{it.readBytes()}
        if(backend!="CPU"){
            require(backend=="NPU" || backend=="GPU")
            val htp=backend=="NPU"
            val library=if(htp)"libQnnHtp.so" else "libQnnGpu.so"
            val path=File(c.applicationInfo.nativeLibraryDir,library)
            check(path.isFile)
            bytes=StaticUpscaler.fix(net,bytes)
            // No silent CPU partitioning. Incompatible graphs fail this trial.
            opt.addConfigEntry("session.disable_cpu_ep_fallback","1")
            val config=mutableMapOf("backend_path" to path.absolutePath)
            if(htp)config["enable_htp_fp16_precision"]="1"
            opt.addQnn(config)
        }
        env.createSession(bytes,opt)
    }
    private val source:OnnxTensor
    private val target:OnnxTensor
    private val feed:Map<String,OnnxTensor>
    private val results:Map<String,OnnxTensor>
    init{
        try{
            val name=session.inputNames.single()
            require(net.outputName in session.outputNames)
            source=if(net.id=="movenet")OnnxTensor.createTensor(env,input.asIntBuffer(),net.input)
                else OnnxTensor.createTensor(env,input.asFloatBuffer(),net.input)
            try{target=OnnxTensor.createTensor(env,output,net.output)}
            catch(t:Throwable){source.close();throw t}
            feed=mapOf(name to source)
            results=mapOf(net.outputName to target)
        }catch(t:Throwable){session.close();throw t}
    }
    override fun infer(input:ByteBuffer,out:FloatBuffer){
        if(this.input!==input){
            this.input.clear()
            this.input.put(input.duplicate().apply{clear()})
        }
        session.run(feed,results).close()
        out.clear()
        if(out!==output){out.put(output.duplicate().apply{clear()});out.flip()}
    }
    override fun close(){target.close();source.close();session.close()}
}

private class GlImageRunner(c:Context,private val net:ImageNetwork):ImageRunner{
    private val gpu=StudioGpu()
    private val data=FloatArray(net.inputCount)
    init{
        try{gpu.open(c,net.id,net.side)}catch(t:Throwable){gpu.close();throw t}
    }
    override fun infer(input:ByteBuffer,out:FloatBuffer){
        input.asFloatBuffer().get(data)
        val rgb=if(net.id=="sr")gpu.run(data) else gpu.runRgb(data){false}
        require(rgb.size==net.outputCount)
        out.clear();out.put(rgb);out.flip()
    }
    override fun close()=gpu.close()
}

private const val OPEN=1
private const val RUN=2
private const val CLOSE=3
private const val FAILED=4
private const val READY=5
private const val LOST=6

/** One non-exported worker. Driver faults cannot terminate the Studio UI.
 * Messages carry only control data. The pixels stay in one anonymous shared mapping.
 */
class StudioAcceleratorService:Service(){
    private val thread=HandlerThread("Studio image inference")
    private lateinit var worker:Handler
    private var owner=0
    private var runner:ImageRunner?=null
    private var region:ByteBuffer?=null
    private var source:ByteBuffer?=null
    private var result:FloatBuffer?=null

    override fun onCreate(){
        super.onCreate()
        val root=applicationInfo.nativeLibraryDir
        for(key in listOf("DSP_LIBRARY_PATH","ADSP_LIBRARY_PATH")){
            val paths=listOf(root,Os.getenv(key).orEmpty(),"/vendor/lib/rfsa/adsp","/vendor/dsp","/system/lib/rfsa/adsp")
            Os.setenv(key,paths.filter{it.isNotEmpty()}.distinct().joinToString(";"),true)
        }
        thread.start()
        worker=Handler(thread.looper){message->process(message);true}
    }
    override fun onBind(intent:Intent):IBinder=Messenger(worker).binder
    private fun release(){
        runCatching{runner?.close()}
        runner=null;source=null;result=null
        region?.let{SharedMemory.unmap(it)}
        region=null;owner=0
    }
    @Suppress("DEPRECATION")
    private fun process(msg:Message){
        val key=msg.arg1
        try{
            if(msg.what==CLOSE){if(owner==key)release();return}
            if(msg.what==OPEN){
                release()
                owner=key
                val args=msg.data
                val memory=checkNotNull(args.getParcelable<SharedMemory>("memory"))
                memory.use{
                    val net=ImageNetwork(checkNotNull(args.getString("network")),args.getInt("side"))
                    val backend=checkNotNull(args.getString("backend"))
                    require(backend=="NPU" || backend=="GPU")
                    require(it.size==(net.inputCount+net.outputCount)*4)
                    val map=it.mapReadWrite()
                    region=map
                    source=map.duplicate().apply{limit(net.inputCount*4)}.slice().order(ByteOrder.nativeOrder())
                    result=map.duplicate().apply{position(net.inputCount*4)}.slice().order(ByteOrder.nativeOrder()).asFloatBuffer()
                    runner=if(backend=="GPU" && net.zoom>1)GlImageRunner(this,net)
                        else OrtImageRunner(this,net,1,backend)
                }
            }else{
                check(msg.what==RUN && key==owner)
                checkNotNull(runner).infer(checkNotNull(source),checkNotNull(result))
            }
            msg.replyTo.send(Message.obtain(null,msg.what,key,0))
        }catch(t:Throwable){
            if(owner==key)release()
            runCatching{msg.replyTo.send(Message.obtain(null,FAILED,key,0))}
        }
    }
    override fun onDestroy(){
        worker.post{release();thread.quitSafely()}
        super.onDestroy()
    }
}

/** Worker-thread client. No waiting or driver operations on the main looper. */
internal class RemoteImageRunner(private val context:Context,net:ImageNetwork,backend:String,
                                private val stopped:()->Boolean):ImageRunner{
    companion object{private val counter=AtomicInteger()}
    private val key=counter.incrementAndGet()
    private val replies=LinkedBlockingQueue<Int>()
    private val receiver=Messenger(Handler(Looper.getMainLooper()){m->
        if(m.arg1==key)replies.offer(m.what)
        true
    })
    @Volatile private var service:Messenger?=null
    private val connection=object:ServiceConnection{
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            service=Messenger(binder);replies.offer(READY)
        }
        override fun onServiceDisconnected(name:ComponentName){service=null;replies.offer(LOST)}
        override fun onBindingDied(name:ComponentName){service=null;replies.offer(LOST)}
        override fun onNullBinding(name:ComponentName){replies.offer(LOST)}
    }
    private var bound=false
    private var region:ByteBuffer?=null
    private val memory=SharedMemory.create("Studio pixels",(net.inputCount+net.outputCount)*4)
    private val source:ByteBuffer
    private val output:FloatBuffer
    init{
        try{
            check(Looper.myLooper()!=Looper.getMainLooper())
            val map=memory.mapReadWrite()
            region=map
            source=map.duplicate().apply{limit(net.inputCount*4)}.slice().order(ByteOrder.nativeOrder())
            output=map.duplicate().apply{position(net.inputCount*4)}.slice().order(ByteOrder.nativeOrder()).asFloatBuffer()
            bound=context.bindService(Intent(context,StudioAcceleratorService::class.java),connection,Context.BIND_AUTO_CREATE)
            check(bound)
            await(READY,10000L)
            send(OPEN,Bundle().apply{
                putParcelable("memory",memory);putString("network",net.id)
                putInt("side",net.side);putString("backend",backend)
            })
            await(OPEN,45000L)
        }catch(t:Throwable){close();throw t}
    }
    private fun send(action:Int,extra:Bundle?=null){
        checkNotNull(service).send(Message.obtain(null,action,key,0).apply{
            replyTo=receiver
            if(extra!=null)data=extra
        })
    }
    private fun await(expected:Int,timeout:Long){
        val end=SystemClock.elapsedRealtime()+timeout
        while(true){
            check(!stopped()){"cancelled"}
            check(SystemClock.elapsedRealtime()<end){"driver timeout"}
            val result=replies.poll(100,TimeUnit.MILLISECONDS)?:continue
            check(result==expected){if(result==LOST)"driver disconnected" else "provider rejected model"}
            return
        }
    }
    override fun infer(input:ByteBuffer,out:FloatBuffer){
        source.clear();source.put(input.duplicate().apply{clear()})
        send(RUN);await(RUN,20000L)
        out.clear();out.put(output.duplicate().apply{clear()});out.flip()
    }
    override fun close(){
        if(bound){
            runCatching{send(CLOSE)}
            runCatching{context.unbindService(connection)}
            bound=false
        }
        region?.let{SharedMemory.unmap(it)};region=null
        memory.close()
    }
}

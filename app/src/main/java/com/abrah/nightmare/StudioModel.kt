package com.abrah.nightmare

import java.io.ByteArrayOutputStream
import java.nio.FloatBuffer
import kotlin.math.abs

/** Only these bundled models may cross the accelerator service boundary. */
internal data class ImageNetwork(val id:String,val side:Int){
    companion object {
        val ids=listOf("sr","photo2","anime2","realesr","face","hand","movenet","u2netp")
        val routes=listOf("Auto","NPU","GPU","CPU")
        fun forTile(id:String,tile:Int)=ImageNetwork(id,when(id){
            "sr"->224
            "realesr"->tile
            "photo2","anime2"->minOf(tile,160)
            "face","hand"->640
            "u2netp"->320
            "movenet"->192
            else->error("Unknown image network")
        })
        fun preference(global:String,local:String):String{
            val pick=if(global!="Auto")global else local
            return when(pick){"GPU test"->"GPU";in routes->pick;else->"CPU"}
        }
    }
    init{
        require(id in ids)
        require(when(id){
            "realesr"->side in listOf(128,160,192,224)
            "photo2","anime2"->side==128 || side==160
            "sr"->side==224
            "face","hand"->side==640
            "movenet"->side==192
            else->side==320
        })
    }
    val zoom=when(id){"sr"->3;"realesr"->4;"photo2","anime2"->2;else->1}
    val label=when(id){
        "sr"->"Neural";"realesr"->"Real-ESRGAN";"photo2"->"Photo 2×";"anime2"->"Anime 2×"
        "face"->"Face";"hand"->"Hand";"movenet"->"Pose";else->"Background"
    }
    val asset=when(id){
        "face","hand"->"lab/${id}_yolov8n.onnx"
        "sr"->"studio54/sr.onnx"
        "photo2","anime2"->"studio94/$id.onnx"
        "u2netp"->"studio70/u2netp.onnx"
        else->"studio60/$id.onnx"
    }
    val input=when(id){
        "movenet"->longArrayOf(1,192,192,3)
        else->longArrayOf(1,if(id=="sr")1 else 3,side.toLong(),side.toLong())
    }
    val output=when(id){
        "face","hand"->longArrayOf(1,5,8400)
        "movenet"->longArrayOf(1,1,17,3)
        else->longArrayOf(1,if(id=="sr" || id=="u2netp")1 else 3,side.toLong()*zoom,side.toLong()*zoom)
    }
    val inputCount=input.fold(1){n,x->n*x.toInt()}
    val outputCount=output.fold(1){n,x->n*x.toInt()}
    val outputName=when(id){"movenet"->"output_0";"face","hand"->"output0";"u2netp"->"1959";else->"output"}
    val key get()="$id-$side"

    fun finite(result:FloatBuffer):Boolean{
        if(result.limit()!=outputCount)return false
        for(i in 0 until outputCount)if(!result[i].isFinite())return false
        return true
    }

    fun matches(reference:FloatBuffer,actual:FloatBuffer):Boolean{
        if(reference.limit()!=outputCount || actual.limit()!=outputCount)return false
        for(i in 0 until outputCount){
            val a=actual[i];val b=reference[i]
            if(!a.isFinite() || !b.isFinite())return false
            val limit=when(id){
                "face","hand"->if(i<4*8400)1f else .01f
                "movenet","u2netp"->.01f
                "sr"->.002f
                else->.004f
            }
            if(abs(a-b)>limit)return false
        }
        return true
    }
}

/**
 * Rewrite only the public input/output shape metadata of the bundled SR graphs.
 * Photo and Anime have unnamed axes, so symbolic dimension overrides alone
 * cannot fix them. Leave weights, operators and tensor contents byte-for-byte.
 * The older Y model lists its constant weights as optional inputs, too.
 */
internal object StaticUpscaler {
    private fun ByteArrayOutputStream.number(value:Int){
        var n=value
        while(n>=128){write((n and 127) or 128);n=n ushr 7}
        write(n)
    }
    private fun ByteArrayOutputStream.field(tag:Int,bytes:ByteArray){
        number(tag*8+2);number(bytes.size);write(bytes)
    }
    private fun shape(dims:LongArray)=ByteArrayOutputStream().apply{
        dims.forEach{d->field(1,ByteArrayOutputStream().apply{write(8);number(d.toInt())}.toByteArray())}
    }.toByteArray()
    // ONNX ModelProto.graph (7), GraphProto.input/output (11/12),
    // ValueInfoProto.type (2), TypeProto.tensor_type (1), Tensor.shape (2).
    private fun rewrite(src:ByteArray,tag:Int,edit:(Int,ByteArray)->ByteArray?):ByteArray{
        var i=0;var found=0
        fun number():Int{
            var n=0
            for(shift in 0..28 step 7){
                val b=src[i++].toInt() and 255
                n=n or ((b and 127) shl shift)
                if(b<128)return n
            }
            error("Invalid model field")
        }
        val out=ByteArrayOutputStream(src.size+32)
        while(i<src.size){
            val begin=i
            val key=number()
            if(key==tag*8+2){
                val count=number()
                require(count in 0..src.size-i)
                edit(found++,src.copyOfRange(i,i+count))?.let{out.field(tag,it)}
                i+=count
            }else{
                when(key and 7){
                    0->while(src[i++].toInt()<0)Unit
                    1->i+=8
                    2->{val count=number();require(count in 0..src.size-i);i+=count}
                    5->i+=4
                    else->error("Invalid model field")
                }
                out.write(src,begin,i-begin)
            }
        }
        require(found>0)
        return out.toByteArray()
    }
    private fun frozen(value:ByteArray,dims:LongArray)=rewrite(value,2){_,type->
        rewrite(type,1){_,tensor->rewrite(tensor,2){_,_->shape(dims)}}
    }
    fun fix(net:ImageNetwork,model:ByteArray):ByteArray{
        if(net.zoom==1)return model
        return rewrite(model,7){_,graph->
            val inputs=rewrite(graph,11){index,value->
                if(index==0)frozen(value,net.input) else {require(net.id=="sr");null}
            }
            rewrite(inputs,12){index,value->require(index==0);frozen(value,net.output)}
        }
    }
}

/** Cold includes session creation and first inference. Warm includes transport. */
internal data class ImageTiming(val device:String,val coldUs:Long,val warmUs:Long){
    val valid get()=coldUs>0 && warmUs>0
    fun cost(count:Int)=coldUs.toDouble()+warmUs.toDouble()*(count-1).coerceAtLeast(0)
    companion object{
        fun estimate(times:List<ImageTiming>,t:ImageTiming,count:Int,verifyTile:Boolean):Double{
            val check=if(verifyTile && t.device!="CPU")times.firstOrNull{it.device=="CPU"}?.coldUs?:0L else 0L
            return t.cost(count)+check
        }
        fun fastest(times:List<ImageTiming>,count:Int,verifyTile:Boolean)=times.filter{it.valid}
            .minByOrNull{estimate(times,it,count,verifyTile)}?.device?:"CPU"
        @JvmOverloads fun select(times:List<ImageTiming>,count:Int,pick:String,verifyTile:Boolean=false):String=when(pick){
            "Auto"->fastest(times,count,verifyTile)
            "NPU","GPU"->if(times.any{it.device==pick && !it.valid})"CPU" else pick
            else->"CPU"
        }
    }
}

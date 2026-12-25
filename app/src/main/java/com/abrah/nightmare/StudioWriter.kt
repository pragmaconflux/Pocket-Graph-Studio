package com.abrah.nightmare

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import org.json.JSONArray
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal class StudioVocabulary(raw:String){
    private val vocab=JSONArray(raw)
    val pieces=Array(vocab.length()){vocab.getJSONArray(it).getString(0)}
    private val scores=DoubleArray(pieces.size){vocab.getJSONArray(it).getDouble(1)}
    private val ids=pieces.withIndex().associate{it.value to it.index}
    private val longest=pieces.maxOf{it.length}
    fun encode(prompt:String):LongArray{
        require(prompt.length<=4096){"Select a shorter passage to rewrite."}
        val text="▁"+Normalizer.normalize(prompt.trim(),Normalizer.Form.NFKC).replace(Regex("\\s+"),"▁")
        val scoresAt=DoubleArray(text.length+1){Double.NEGATIVE_INFINITY}
        val prev=IntArray(text.length+1)
        val token=IntArray(text.length+1)
        scoresAt[0]=0.0
        for(i in text.indices){
            if(!scoresAt[i].isFinite())continue
            fun offer(end:Int,id:Int,score:Double){
                val sum=scoresAt[i]+score
                if(sum>scoresAt[end]){scoresAt[end]=sum;prev[end]=i;token[end]=id}
            }
            for(j in i+1..minOf(text.length,i+longest)){
                val id=ids[text.substring(i,j)]?:continue
                if(id in 3..31999)offer(j,id,scores[id])
            }
            if(text.substring(i,i+1) !in ids)offer(i+Character.charCount(text.codePointAt(i)),2,-110.0)
        }
        val out=mutableListOf(1L)
        var i=text.length
        while(i>0){
            val id=token[i].toLong()
            if(id!=2L||out.last()!=2L)out.add(id)
            i=prev[i]
        }
        require(out.size<=512){"Select up to 512 rewrite tokens. The rest of your prompt stays unchanged."}
        return out.reversed().toLongArray()
    }
}

internal object StudioWriter{
    private fun ids(env:OrtEnvironment,v:LongArray)=OnnxTensor.createTensor(env,LongBuffer.wrap(v),longArrayOf(1,v.size.toLong()))
    suspend fun suggest(c:Context,text:String):String{
        val job=coroutineContext
        val vocab=StudioVocabulary(c.assets.open("studio60/t5.json").bufferedReader().use{it.readText()})
        val input=vocab.encode(text)
        val mask=LongArray(input.size){1L}
        val features=StudioVision.session(c,"encoder"){env,model->
            ids(env,input).use{x->ids(env,mask).use{m->
                model.run(mapOf("input_ids" to x,"attention_mask" to m)).use{r->
                    FloatArray(input.size*512).also{(r[0] as OnnxTensor).floatBuffer.get(it)}
                }
            }}
        }
        job.ensureActive()
        val output=mutableListOf(0L)
        StudioVision.session(c,"decoder"){env,model->
            OnnxTensor.createTensor(env,FloatBuffer.wrap(features),longArrayOf(1,input.size.toLong(),512)).use{h->
                ids(env,mask).use{m->
                    while(output.size<=72){
                        job.ensureActive()
                        val next=ids(env,output.toLongArray()).use{x->
                            model.run(mapOf("input_ids" to x,"encoder_attention_mask" to m,"encoder_hidden_states" to h),setOf("logits")).use{r->
                                val logits=(r[0] as OnnxTensor).floatBuffer
                                val offset=logits.limit()-32128
                                val repeat=output.toHashSet()
                                val banned=if(output.size>2)output.windowed(3).filter{it.take(2)==output.takeLast(2)}.map{it.last()}.toSet() else emptySet()
                                var best=1
                                var score=logits.get(offset+1)
                                for(id in 3..31999){
                                    var s=logits.get(offset+id)
                                    if(id.toLong() in repeat)s=if(s>0)s/1.2f else s*1.2f
                                    if(s>score && id.toLong() !in banned){best=id;score=s}
                                }
                                best
                            }
                        }
                        if(next==1)break
                        output.add(next.toLong())
                    }
                }
            }
        }
        val decoded=output.drop(1).joinToString(""){vocab.pieces[it.toInt()]}.replace('▁',' ').trim()
        return preserve(text,decoded){StudioNeural.suggest(c,text).firstOrNull()}
    }
    // Protect literal keywords, numbers and emphasis. Never replace a failed rewrite with unrelated text.
    fun preserve(original:String,decoded:String,suggest:()->String?):String{
        val words=Regex("""[\p{L}\p{N}]+""")
        val ignore=setOf("a","an","the","of","in","to","on","and","with","at","is")
        fun keys(s:String)=words.findAll(s.lowercase()).map{it.value}.filterNot{it in ignore}.toSet()
        val required=keys(original)
        if(required.isNotEmpty() && keys(decoded).containsAll(required) &&
            original.none{it in "()[]{}:<>_"} && !decoded.equals(original.trim(),true) &&
            decoded.length<=original.length*3+32 && decoded.lastOrNull() !in listOf(',',':','-'))return decoded
        val detail=suggest()
        return if(detail.isNullOrBlank())original else original.trimEnd().trimEnd('.',',')+", "+detail
    }
}

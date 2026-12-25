package com.abrah.nightmare

import java.io.File
import java.io.RandomAccessFile
import org.json.JSONArray
import org.json.JSONObject

/** The 269 linear projections and 251 VAE tensors in the verified S24 pack. */
internal class StudioWeights(schema:String) {
    private val expected=JSONObject(schema)
    private fun dims(a:JSONArray):List<Int> {
        require(a.length()<=8)
        return List(a.length()) { a.getLong(it).also { n -> require(n in 1..Int.MAX_VALUE.toLong()) }.toInt() }
    }

    private fun tensors(file:File, check:(String,String,List<Int>)->Unit) {
        RandomAccessFile(file,"r").use { input ->
            val length=java.lang.Long.reverseBytes(input.readLong())
            val bytes=input.length()-8-length
            require(length in 2L..16777216L && bytes>0) { "Invalid safetensors header." }
            val header=ByteArray(length.toInt())
            input.readFully(header)
            val json=JSONObject(header.decodeToString())
            val intervals=mutableListOf<Pair<Long,Long>>()
            for(key in json.keys()) {
                if(key=="__metadata__") continue
                val entry=json.getJSONObject(key)
                val type=entry.getString("dtype")
                val width=when(type) {
                    "F32" -> 4L
                    "F16","BF16" -> 2L
                    "I64" -> 8L
                    else -> error("Unsupported tensor type. Choose FP16, BF16 or FP32 weights.")
                }
                val shape=dims(entry.getJSONArray("shape"))
                val offsets=entry.getJSONArray("data_offsets")
                val a=offsets.getLong(0)
                val b=offsets.getLong(1)
                require(a>=0 && b>a && b<=bytes && offsets.length()==2 &&
                    shape.fold(width) { n,d -> Math.multiplyExact(n,d.toLong()) } == b-a) { "Truncated or malformed tensor." }
                intervals.add(a to b)
                check(key,type,shape)
            }
            var end=0L
            for((a,b) in intervals.sortedBy { it.first }) {
                require(a==end) { "Missing or overlapping tensor data." }
                end=b
            }
            require(end==bytes) { "File size does not match the weight header." }
        }
    }

    fun vae(file:File) {
        val ref=expected.getJSONObject("vae")
        var count=0
        tensors(file) { name,type,shape ->
            require(ref.has(name) && dims(ref.getJSONArray(name))==shape &&
                (type=="I64")==(name=="bn.num_batches_tracked")) { "Choose a MOSS VAE with the S24 pack's tensor layout." }
            count++
        }
        require(count==ref.length()) { "Incomplete MOSS VAE." }
    }

    private val ref=expected.getJSONObject("lora")
    private val kohya=ref.keys().asSequence().associateBy { "lora_unet_"+it.replace('.','_') }
    fun lora(file:File):Int {
        val pairs=mutableMapOf<String,MutableMap<String,Int>>()
        tensors(file) { key,type,shape ->
            require(type!="I64")
            val suffix=listOf(".lora_A.weight",".lora_B.weight",".lora_down.weight",".lora_up.weight",".alpha")
                .firstOrNull(key::endsWith) ?: error("Expected a MOSS model-only LoRA with paired weights.")
            val raw=key.removeSuffix(suffix)
            val name=kohya[raw] ?: raw.removePrefix("model.").removePrefix("diffusion_model.")
            require(ref.has(name)) { "Unsupported LoRA target. Choose the MOSS ComfyUI model-only .safetensors file." }
            val expectedShape=dims(ref.getJSONArray(name))
            val ranks=pairs.getOrPut(name) { mutableMapOf() }
            if(suffix==".alpha") {
                require(shape.isEmpty() || shape==listOf(1))
                require(ranks.put("alpha",1)==null)
            } else {
                val down=suffix==".lora_A.weight" || suffix==".lora_down.weight"
                val axis=if(down) 1 else 0
                require(shape.size==2 && shape[axis]==expectedShape[1-axis]) { "LoRA dimensions do not match the MOSS model." }
                require(ranks.put(if(down) "down" else "up",shape[1-axis])==null) { "Duplicate LoRA tensor." }
            }
        }
        require(pairs.isNotEmpty() && pairs.values.all { it["up"]!=null && it["up"]==it["down"] }) {
            "Incomplete LoRA or mismatched ranks."
        }
        return pairs.size
    }
}

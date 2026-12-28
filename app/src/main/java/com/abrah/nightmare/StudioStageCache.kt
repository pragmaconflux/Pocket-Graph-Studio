package com.abrah.nightmare

import android.graphics.Bitmap

/** Reuse deterministic pixel transforms only, with exact input pixels and parameters.
 * Private copies survive the renderer recycling intermediate images.
 */
internal class StudioStageCache {
    private data class Item(val kind:StudioType,val params:Map<String,String>,val input:Bitmap,val output:Bitmap){
        val bytes=input.allocationByteCount.toLong()+output.allocationByteCount
        fun release(){input.recycle();output.recycle()}
    }
    private val recent=ArrayDeque<Item>()
    private val limit=12L*1024*1024

    fun eligible(n:StudioNode)=n.kind==StudioType.SHARP ||
        (n.kind==StudioType.UPSCALE && n.params["filter"] in listOf("Smooth","Pixel"))

    @Synchronized fun clear(){
        recent.forEach{it.release()}
        recent.clear()
    }

    @Synchronized fun find(n:StudioNode,input:Bitmap):Bitmap? {
        if(!eligible(n) || input.config!=Bitmap.Config.ARGB_8888)return null
        val entry=recent.firstOrNull{
            it.kind==n.kind && it.params==n.params && it.input.width==input.width &&
                it.input.height==input.height && it.input.colorSpace==input.colorSpace && it.input.sameAs(input)
        }?:return null
        recent.remove(entry)
        recent.addFirst(entry)
        return try{entry.output.copy(Bitmap.Config.ARGB_8888,false)}
        catch(e:OutOfMemoryError){clear();null}
    }

    @Synchronized fun store(n:StudioNode,input:Bitmap,output:Bitmap){
        // In-place edits have already overwritten the input. Caching it would
        // silently turn a second identical Sharpen into a no-op.
        if(input===output)return
        if(!eligible(n) || input.config!=Bitmap.Config.ARGB_8888 || output.config!=Bitmap.Config.ARGB_8888)return
        val bytes=input.allocationByteCount.toLong()+output.allocationByteCount
        if(bytes>limit)return
        while(recent.size>=4 || recent.sumOf{it.bytes}+bytes>limit)recent.removeLast().release()
        try{
            val a=input.copy(Bitmap.Config.ARGB_8888,false)?:return
            val b=output.copy(Bitmap.Config.ARGB_8888,false)?:run{a.recycle();return}
            recent.addFirst(Item(n.kind,n.params,a,b))
        }catch(e:OutOfMemoryError){clear()}
    }
}

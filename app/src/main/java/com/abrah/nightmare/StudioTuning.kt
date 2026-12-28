package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import kotlin.math.*

internal data class EngineTuning(val profile:String,val threads:Int,val tile:Int,val face:Int,val limb:Int,
                                val cache:Int,val skip:Boolean,val unload:Boolean,val cool:Boolean,val checkpoints:Boolean){
    fun size(kind:String,limit:Int,crop:Int,mb:Long):Int{
        if(profile=="Workflow")return limit
        val target=if(kind=="Face")face else limb
        val ceiling=if(mb<1500)384 else if(mb<2500)512 else 768
        val useful=if(profile=="Balanced" && crop<240)if(kind=="Face")512 else 384 else target
        return minOf(limit,target,useful,ceiling)
    }
    companion object{
        fun read(c:Context):EngineTuning{
            val p=c.getSharedPreferences("studio",0)
            val profile=p.getString("tuning","Balanced")!!
            val values=when(profile){
                "Speed"->listOf(4,224,512,384,64)
                "Quality"->listOf(3,160,768,512,96)
                "Custom"->listOf("threads","tile","face","limb","cap").mapIndexed{i,k->p.getInt(k,listOf(3,192,640,512,96)[i])}
                "Workflow"->listOf(3,224,768,768,128)
                else->listOf(3,192,640,512,96)
            }
            return EngineTuning(profile,values[0],values[1],values[2],values[3],values[4],
                p.getBoolean("skipSharp",false),p.getBoolean("freeBeforeUpscale",true),
                p.getBoolean("coolOptional",false),p.getBoolean("checkpoint",true))
        }
        @JvmStatic fun cacheCap(c:Context,maximum:Int)=min(maximum,read(c).cache)
        fun threads(c:Context):Int{
            val s=StudioStats.read(c)
            return cappedThreads(read(c).threads,java.lang.Runtime.getRuntime().availableProcessors(),s.mb,s.thermalLevel)
        }
        // After a severe reading wait for light heat, or for one stable minute
        // below severe. Never resume at severe just because a timer expired.
        fun needsCooling(thermal:Int,waiting:Boolean,stableMs:Long)=
            thermal>=android.os.PowerManager.THERMAL_STATUS_SEVERE ||
                (waiting && thermal>=android.os.PowerManager.THERMAL_STATUS_MODERATE && stableMs<60_000L)
        fun cappedThreads(requested:Int,cores:Int,free:Long,thermal:Int):Int{
            val cap=when{
                thermal>=android.os.PowerManager.THERMAL_STATUS_SEVERE || free<1600->2
                thermal>=android.os.PowerManager.THERMAL_STATUS_MODERATE || free<2200->3
                else->6
            }
            return minOf(requested,cores,cap).coerceAtLeast(1)
        }
    }
}

// Non-maximum suppression is per part. A hand next to a face must never suppress it.
internal fun distinctAreas(input:List<DetailArea>):List<DetailArea>{
    val out=mutableListOf<DetailArea>()
    for(a in input.sortedByDescending{it.score}){
        if(!a.score.isFinite() || min(a.w,a.h)<12 || max(a.w,a.h)>min(a.w,a.h)*4)continue
        if(out.any{b->
            val dx=min(a.x+a.w/2,b.x+b.w/2)-max(a.x-a.w/2,b.x-b.w/2)
            val dy=min(a.y+a.h/2,b.y+b.h/2)-max(a.y-a.h/2,b.y-b.h/2)
            val intersection=max(0f,dx)*max(0f,dy)
            a.kind==b.kind && (intersection>.8f*min(a.w*a.h,b.w*b.h) ||
                intersection>.46f*(a.w*a.h+b.w*b.h-intersection))
        })continue
        out.add(a)
    }
    return out
}

// Opt-in heuristic only. Noise can also have high local contrast.
internal fun alreadySharp(b:Bitmap,a:DetailArea):Boolean{
    if(min(a.w,a.h)<if(a.kind=="Face")224 else 156)return false
    val side=min(a.w,a.h).toInt().coerceAtMost(256)
    if(side>min(b.width,b.height))return false
    val rgb=IntArray(side*side)
    b.getPixels(rgb,0,side,(a.x-side/2).toInt().coerceIn(0,b.width-side),(a.y-side/2).toInt().coerceIn(0,b.height-side),side,side)
    fun l(i:Int)=((rgb[i] shr 16 and 255)+2*(rgb[i] shr 8 and 255)+(rgb[i] and 255))/4
    var energy=0.0
    for(y in 1 until side-1)for(x in 1 until side-1){
        val i=y*side+x
        val delta=4*l(i)-l(i-1)-l(i+1)-l(i-side)-l(i+side)
        energy+=delta*delta
    }
    return energy/(side-2)/(side-2)>280
}


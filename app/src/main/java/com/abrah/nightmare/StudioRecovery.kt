package com.abrah.nightmare

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.*

// This file contains the private workflow, including prompts. Never export it in logs or cloud backups.
internal data class CropCursor(val jobs:List<DetailPick>,val faces:List<DetailArea>,val next:Int)
internal data class RenderCursor(val graph:StudioGraph,val stage:Int,val crops:CropCursor?,val bitmap:Bitmap?)
// Kept separate from Android storage so resume ordering can be exercised on the host.
internal data class ResumePoint(val graph:StudioGraph,val stage:Int,val crops:CropCursor?)
internal object RecoveryHeader{
    fun write(out:DataOutputStream,graph:StudioGraph,stage:Int,crops:CropCursor?){
        require(stage in 0..256)
        if(crops!=null)require(crops.next in 0..crops.jobs.size && crops.jobs.size<=1024 && crops.faces.size<=1024)
        val bytes=graph.json().toByteArray()
        require(bytes.size in 1..8_388_608)
        out.writeInt(0x50475301)
        out.writeInt(bytes.size);out.write(bytes);out.writeInt(stage)
        out.writeBoolean(crops!=null)
        if(crops!=null){
            fun area(a:DetailArea){
                out.writeUTF(a.kind)
                for(v in listOf(a.x,a.y,a.w,a.h,a.score))out.writeFloat(v)
            }
            out.writeInt(crops.next)
            out.writeInt(crops.jobs.size)
            crops.jobs.forEach{area(it.area);out.writeInt(it.subject)}
            out.writeInt(crops.faces.size)
            crops.faces.forEach(::area)
        }
    }
    fun read(input:DataInputStream):ResumePoint{
        require(input.readInt()==0x50475301)
        val data=ByteArray(input.readInt().also{require(it in 1..8_388_608)})
        input.readFully(data)
        val graph=StudioGraph.read(data.toString(Charsets.UTF_8))
        val stage=input.readInt().also{require(it in 0..256)}
        fun area()=DetailArea(input.readUTF(),input.readFloat(),input.readFloat(),input.readFloat(),input.readFloat(),input.readFloat()).also{
            require(it.kind in listOf("Face","Hand","Feet") && it.x.isFinite() && it.y.isFinite() &&
                it.w.isFinite() && it.h.isFinite() && it.w>0 && it.h>0 && it.score.isFinite())
        }
        fun count()=input.readInt().also{require(it in 0..1024)}
        val crops=if(input.readBoolean()){
            val next=count()
            val jobs=List(count()){DetailPick(area(),true,input.readInt())}
            require(next<=jobs.size)
            CropCursor(jobs,List(count()){area()},next)
        }else null
        return ResumePoint(graph,stage,crops)
    }
}
internal class StudioRecovery(c:Context){
    private val file=AtomicFile(File(c.noBackupFilesDir,"studio-recovery.bin"))
    fun available()=file.baseFile.isFile
    fun clear()=file.delete()
    fun save(graph:StudioGraph,stage:Int,crops:CropCursor?,bitmap:Bitmap,faceCheckpoint:Boolean=false):Long{
        // BitmapFactory reads either encoding after the unchanged recovery header.
        // For lossless WebP the quality argument selects compression effort.
        if (faceCheckpoint && android.os.Build.VERSION.SDK_INT >= 30 &&
            bitmap.config == Bitmap.Config.ARGB_8888 && bitmap.colorSpace?.isSrgb == true &&
            bitmap.width in 1..16383 && bitmap.height in 1..16383) {
            try {
                return write(graph,stage,crops,bitmap,Bitmap.CompressFormat.WEBP_LOSSLESS,0)
            } catch (_: Exception) {
                // A codec failure leaves the previous atomic checkpoint intact. Retry with PNG.
            }
        }
        return write(graph,stage,crops,bitmap,Bitmap.CompressFormat.PNG,100)
    }
    private fun write(graph:StudioGraph,stage:Int,crops:CropCursor?,bitmap:Bitmap,
                      format:Bitmap.CompressFormat,effort:Int):Long{
        val stream=file.startWrite()
        try{
            val out=DataOutputStream(BufferedOutputStream(stream))
            RecoveryHeader.write(out,graph,stage,crops)
            check(bitmap.compress(format,effort,out))
            out.flush()
            file.finishWrite(stream)
            return file.baseFile.length()
        }catch(t:Throwable){file.failWrite(stream);throw t}
    }
    fun read(pixels:Boolean):RenderCursor=file.openRead().buffered().let{buffer->
        DataInputStream(buffer).use{input->
            val (graph,stage,crops)=RecoveryHeader.read(input)
            RenderCursor(graph,stage,crops,if(pixels)checkNotNull(BitmapFactory.decodeStream(input)) else null)
        }
    }
}
internal fun exitReport(c:Context,since:Long)=runCatching{
    val item=c.getSystemService(ActivityManager::class.java)!!
        .getHistoricalProcessExitReasons(c.packageName,0,12)
        .firstOrNull{it.timestamp>=since-1000 && it.processName==android.app.Application.getProcessName()}
        ?:return@runCatching "Android supplied no matching exit record"
    val reason=when(item.reason){
        ApplicationExitInfo.REASON_LOW_MEMORY->"low memory"
        ApplicationExitInfo.REASON_ANR->"unresponsive"
        ApplicationExitInfo.REASON_CRASH_NATIVE->"native crash"
        ApplicationExitInfo.REASON_CRASH->"app crash"
        ApplicationExitInfo.REASON_USER_REQUESTED->"user stop"
        else->"reason "+item.reason
    }
    "Android exit Â· $reason Â· status "+item.status+" Â· last RSS "+item.rss/1024+" MiB"
}.getOrDefault("Exit history unavailable")

internal class CropProgress(val cursor:CropCursor?,val save:(Bitmap,CropCursor)->Unit,val before:(String)->Unit,
                            val faceCache:StudioBaseImageCache?=null)


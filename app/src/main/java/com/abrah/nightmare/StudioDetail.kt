package com.abrah.nightmare

import android.content.Context
import android.graphics.*
import com.abrah.nightmare.detail.PartDetector
import kotlin.math.*

internal const val DETAIL_ALL="Face + hands + feet"
internal val detailModes=listOf(DETAIL_ALL,"Face","Hand","Feet","Both")
internal data class DetailPoint(val x:Float,val y:Float,val score:Float)
internal data class DetailArea(val kind:String,val x:Float,val y:Float,val w:Float,val h:Float,val score:Float)
internal data class DetailCrop(val left:Int,val top:Int,val side:Int)

internal fun StudioGraph.detailSheet(sampler:StudioNode):PromptSheet? {
    var n=sampler
    repeat(64){
        if(n.kind==StudioType.ADVANCED)return n.sheet
        n=index[n.ins["positive"]]?:return null
    }
    return null
}

// Match descriptions by the positive input. Never guess which person a box belongs to.
internal fun detailText(sheet:PromptSheet?,part:String,seed:Int):String=
    detailText(sheet,part,seed,detailSubjects(sheet).singleOrNull()?:0)

internal fun detailText(sheet:PromptSheet?,part:String,seed:Int,subject:Int):String{
    val fields=when(part){
        "Face" -> listOf("age","gender","race","face","skin","color","length","style")
        "Hand" -> listOf("hands","skin")
        else -> listOf("feet","skin")
    }
    val intro=when(part){
        "Face" -> "Close-up of the same face. Preserve identity, expression, gaze and facial proportions. Natural eyes and skin texture."
        "Hand" -> "Detail of the same hand. Preserve the gesture, visible fingers, grip and occlusion. Natural joints and fingernails."
        else -> "Detail of the same foot and ankle. Preserve the pose, orientation and existing footwear. Natural contours."
    }
    val description=if(sheet==null || subject !in detailSubjects(sheet)) "" else fields.mapNotNull{k->
        val value=sheet.phrase("s$subject.$k")
        if(value.isBlank())null else traits.getValue(k)+": "+value
    }.joinToString(", ")
    val text=listOf(intro,description,"Match the original lighting, color and style.").filter{it.isNotBlank()}.joinToString(" ")
    require(text.length<=StudioPrompt.CHARACTERS){"Shorten the subject description for the detail pass."}
    return expandChoices(text,seed)
}

// MoveNet predicts ankles, not toe boxes. Reject incomplete legs and use shin length
// to size a conservative oval around the visible ankle and the ground below it.
internal fun footAreas(points:List<DetailPoint>,w:Int,h:Int,confidence:Float):List<DetailArea>{
    if(points.size!=17)return emptyList()
    fun reliable(p:DetailPoint)=p.score>=max(.30f,confidence) && p.x in 0f..w.toFloat() && p.y in 0f..h.toFloat()
    val found=mutableListOf<DetailArea>()
    for(i in 15..16){
        val hip=points[i-4];val knee=points[i-2];val ankle=points[i]
        if(!reliable(ankle)||!reliable(knee)||!reliable(hip))continue
        val length=hypot(ankle.x-knee.x,ankle.y-knee.y)
        if(length !in max(20f,h*.06f)..(h*.39f) || ankle.y<=hip.y || h-ankle.y<length*.14f)continue
        val size=length*.88f
        val area=DetailArea("Feet",ankle.x,ankle.y+length*.18f,size,length*.69f,min(ankle.score,knee.score))
        if(found.none{hypot(it.x-area.x,it.y-area.y)<.48f*max(it.w,size)})found.add(area)
    }
    return found
}

internal fun detailCrop(a:DetailArea,width:Int,height:Int,pad:Float):DetailCrop? {
    val span=max(a.w,a.h)
    if(min(a.w,a.h)<12f || span>min(width,height) || a.x !in 0f..width.toFloat() || a.y !in 0f..height.toFloat())return null
    val side=ceil(span*(1+2*pad)*1.6f).toInt().coerceIn(min(64,min(width,height)),min(width,height))
    return DetailCrop((a.x-side*.5f).roundToInt().coerceIn(0,width-side),
        (a.y-side*.5f).roundToInt().coerceIn(0,height-side),side)
}

internal fun selectDetails(areas:List<DetailArea>,target:String):List<DetailArea>{
    if(areas.isEmpty())return emptyList()
    return when(target){
        "All" -> areas.sortedByDescending{it.score}.take(6)
        "Leftmost" -> listOf(areas.minBy{it.x})
        "Rightmost" -> listOf(areas.maxBy{it.x})
        "Highest confidence" -> listOf(areas.maxBy{it.score})
        else -> listOf(areas.maxBy{it.w*it.h})
    }
}

internal fun detailStrength(n:StudioNode,part:String):Double {
    val mode=n.value("detect")
    val common=n.value("denoise").toDouble()
    return when{
        mode==part || (mode=="Both" && part!="Feet") -> common
        mode!=DETAIL_ALL -> 0.0
        part=="Hand" -> n.value("hands").toDouble()
        part=="Feet" -> n.value("feet").toDouble()
        else -> common
    }
}

private fun detectDetails(c:Context,src:Bitmap,n:StudioNode,stop:()->Boolean):List<DetailArea>{
    val confidence=n.value("confidence").toFloat()
    val areas=mutableListOf<DetailArea>()
    for((name,part) in listOf("Face" to PartDetector.Part.FACE,"Hand" to PartDetector.Part.HAND)){
        if(detailStrength(n,name)==0.0)continue
        check(!stop()){"cancelled"}
        val found=PartDetector.detectStudio(c,src,part,confidence,stop)
        for(b in found){
            val x=max(0f,b.x1);val y=max(0f,b.y1)
            val w=min(src.width.toFloat(),b.x2)-x;val h=min(src.height.toFloat(),b.y2)-y
            if(w>=12 && h>=12)areas.add(DetailArea(name,x+w/2,y+h/2,w,h,b.score))
        }
    }
    if(detailStrength(n,"Feet")>0){
        check(!stop()){"cancelled"}
        areas.addAll(footAreas(StudioVision.bodyPoints(c,src,stop),src.width,src.height,confidence))
    }
    return areas
}

// Soft grayscale mask in crop coordinates, shared by the diffusion pass and final blend.
// A hand touching a cheek must not repaint that face in a later pass.
internal fun detailMask(a:DetailArea,crop:DetailCrop,pad:Float,feather:Int,faces:List<DetailArea>):IntArray{
    val side=crop.side
    val rx=a.w*(.5f+pad);val ry=a.h*(.5f+pad)
    val fade=feather.toFloat().coerceAtMost(min(rx,ry)*.65f)
    return IntArray(side*side){i->
        val x=crop.left+i%side+.5f;val y=crop.top+i/side+.5f
        val r=hypot((x-a.x)/rx,(y-a.y)/ry)
        val d=(1-r)*min(rx,ry)
        var opacity=when{
            d<=0 -> 0f
            fade==0f -> 1f
            else -> min(1f,d/fade)
        }
        if(opacity>0 && a.kind=="Hand")for(face in faces){
            val dist=hypot((x-face.x)/face.w,(y-face.y)/face.h)
            opacity=min(opacity,((dist-.49f)*10).coerceIn(0f,1f))
        }
        val grey=(opacity*opacity*(3-2*opacity)*255).roundToInt()
        (255 shl 24) or (grey*0x10101)
    }
}

internal fun refineDetails(c:Context,step:ImageStep,source:Bitmap,report:(String)->Unit,stop:()->Boolean,
                           choose:(Bitmap,List<DetailPick>,List<Int>)->List<DetailPick>,progress:CropProgress?):Bitmap{
    val node=step.node
    val plan=checkNotNull(step.settings)
    val pad=node.value("padding").toFloat()
    val edge=node.value("tile").toInt()
    val feather=node.value("feather").toInt()
    report("Locating details")
    val cursor=progress?.cursor
    val tuning=EngineTuning.read(c)
    val all=if(cursor==null)distinctAreas(detectDetails(c,source,node,stop)) else cursor.jobs.map{it.area}
    val faces=cursor?.faces?:all.filter{it.kind=="Face"}
    val sheet=step.detailSheet
    val usable=all.filter{detailCrop(it,source.width,source.height,pad)!=null}
    val ask=node.value("pick")=="on" && usable.isNotEmpty()
    val offered=detailPicks(if(ask)usable else all,node.value("target"),sheet)
    val selected=cursor?.jobs?:if(ask)choose(source,offered,detailSubjects(sheet)) else offered.filter{it.on}
    check(!stop()){"cancelled"}
    if(ask && selected.isEmpty()){
        report("Detailer skipped · no areas chosen")
        return source
    }
    val jobs=selected.sortedBy{kindOrder(it.area.kind)}.mapNotNull{pick->detailCrop(pick.area,source.width,source.height,pad)?.let{pick to it}}
    val counts=listOf("Face","Hand","Feet").joinToString(" "){name->name+"="+jobs.count{it.first.area.kind==name}}
    report("Detailer $counts · $edge px")
    if(jobs.isEmpty()){
        report("Detailer skipped · no clear target")
        return source
    }
    val ordered=jobs.map{it.first}
    if(cursor==null)progress?.save?.invoke(source,CropCursor(ordered,faces,0))
    if(cursor?.next==jobs.size)return source
    val dest=source.copy(Bitmap.Config.ARGB_8888,true)
    val worker=LabEdit(dest,plan,{report(it)},{stop()})
    LabRuntime.editSpeed=plan.speed
    try{
        for((index,job) in jobs.withIndex()){
            if(index<(cursor?.next?:0))continue
            worker.check()
            val (pick,crop)=job
            val a=pick.area
            val label="${a.kind} ${index+1}/${jobs.size}"
            if(!ask && tuning.skip && alreadySharp(dest,a)){
                report("Detailer skipped · sharp $label")
                continue
            }
            progress?.before?.invoke("Detailer $label")
            val pixels=detailMask(a,crop,pad,feather,faces)
            if(pixels.none{(it and 255)>0})continue
            val start=android.os.SystemClock.elapsedRealtime()
            val (x,y,side)=crop
            val size=tuning.size(a.kind,edge,side,StudioStats.read(c).mb)
            val prompt=detailText(sheet,a.kind,plan.seed,pick.subject)
            val strength=detailStrength(node,a.kind)
            report("$label · $size px")
            val scratch=mutableListOf<Bitmap>()
            fun keep(b:Bitmap):Bitmap=b.also{scratch.add(it)}
            try{
                val mask=keep(Bitmap.createBitmap(pixels,side,side,Bitmap.Config.ARGB_8888))
                val matte=keep(Bitmap.createScaledBitmap(mask,size,size,true))
                val tile=keep(LabEdit.sample(dest,RectF(x.toFloat(),y.toFloat(),(x+side).toFloat(),(y+side).toFloat()),size,size,false))
                val cache = progress?.faceCache?.takeIf { a.kind == "Face" }
                val face = cache?.let { StudioBaseImageCache.Face(plan.copy(prefix = ""),prompt,strength) }
                val hit = if (cache != null && face != null) cache.findFace(face,tile,matte) else null
                val redrawn=keep(hit ?: worker.diffuse(tile,matte,prompt,strength,plan.seed,label))
                check(!stop()){"cancelled"}
                if (hit != null) {
                    report("Detailer reused exact face tile")
                    StudioMetrics.current?.signals?.add("Face tile reused")
                } else if (cache != null && face != null) {
                    cache.storeFace(face,tile,matte,redrawn)
                }
                val patch=keep(Bitmap.createScaledBitmap(redrawn,side,side,true))
                LabBlend.merge(dest,patch,mask,x,y,0,0)
                progress?.save?.invoke(dest,CropCursor(ordered,faces,index+1))
                report("Detailer $label · ${a.w.roundToInt()}×${a.h.roundToInt()} crop=$side tile=$size strength=$strength · ${android.os.SystemClock.elapsedRealtime()-start} ms")
            }finally{scratch.forEach{if(!it.isRecycled)it.recycle()}}
        }
        return dest
    }catch(t:Throwable){
        dest.recycle()
        throw t
    }finally{LabRuntime.editSpeed=Double.NaN}
}

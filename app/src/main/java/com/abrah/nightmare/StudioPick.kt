package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CompletableDeferred

internal const val PICK_LIMIT=12
/** Subject 0 uses the neutral detail prompt. */
internal data class DetailPick(val area:DetailArea,val on:Boolean,val subject:Int=0)

/** Detected areas in reading order. The node's Target setting decides which ones start ticked. */
internal fun detailPicks(areas:List<DetailArea>,target:String,sheet:PromptSheet?):List<DetailPick>{
    val chosen=selectDetails(areas,target)
    val shown=(chosen+(areas-chosen.toSet()).sortedByDescending{it.score}).take(PICK_LIMIT)
    val active=detailSubjects(sheet)
    val only=if(areas.count{it.kind=="Face"}<=1)active.singleOrNull()?:0 else 0
    return shown.sortedWith(compareBy({kindOrder(it.kind)},{it.x})).map{DetailPick(it,it in chosen,only)}
}
internal fun detailSubjects(sheet:PromptSheet?)=sheet?.ids?.filter{sheet.active("s$it")}.orEmpty()
internal fun kindOrder(kind:String)=when(kind){"Face"->0;"Hand"->1;else->2}

/** The smallest box under the finger wins, so a hand in front of a face stays reachable. */
internal fun pickAt(picks:List<DetailPick>,x:Float,y:Float,slop:Float=0f):Int=
    picks.withIndex().filter{(_,p)->
        kotlin.math.abs(x-p.area.x)<=p.area.w/2+slop && kotlin.math.abs(y-p.area.y)<=p.area.h/2+slop
    }.minByOrNull{it.value.area.w*it.value.area.h}?.index?:-1

/** One paused detail pass. [image] is a small copy, while areas stay in source pixels. */
internal class DetailQuestion(val image:Bitmap,val width:Int,val height:Int,val picks:List<DetailPick>,
                              val subjects:List<Int>,val more:Boolean){
    val answer=CompletableDeferred<List<DetailPick>>()
}

private fun kindColor(kind:String)=when(kind){"Face"->Color(0xff7cc4ff);"Hand"->Color(0xffffc27a);else->Color(0xff9be08f)}

@Composable internal fun DetailPicker(vm:StudioEngine,ask:DetailQuestion){
    var picks by remember(ask){mutableStateOf(ask.picks)}
    val count=picks.count{it.on}
    fun flip(i:Int){picks=picks.mapIndexed{j,p->if(i==j)p.copy(on=!p.on) else p}}
    val latest by rememberUpdatedState(::flip)
    val pen=rememberTextMeasurer()
    // A tap outside must not start or lose a render. Only the buttons answer.
    PopupCard({}){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("Choose areas to redraw",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold)
            Text("$count of ${picks.size}",fontSize=13.sp,color=Color(0xffb9d8ff))
        }
        Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
                val ratio=ask.width.toFloat()/ask.height
                val w=minOf(maxWidth,380.dp*ratio)
                Box(Modifier.size(w,w/ratio)){
                    Image(ask.image.asImageBitmap(),"Image waiting for detail",Modifier.fillMaxSize(),contentScale=ContentScale.FillBounds)
                    Canvas(Modifier.fillMaxSize().pointerInput(ask){
                        detectTapGestures{p->
                            val scale=ask.width/size.width.toFloat()
                            val i=pickAt(ask.picks,p.x*scale,p.y*scale,12.dp.toPx()*scale)
                            if(i>=0)latest(i)
                        }
                    }){
                        val scale=size.width/ask.width
                        picks.forEachIndexed{i,p->
                            val a=p.area
                            val tint=if(p.on)kindColor(a.kind) else Color(0xffb0b4ba)
                            val at=Offset((a.x-a.w/2)*scale,(a.y-a.h/2)*scale)
                            val box=Size(a.w*scale,a.h*scale)
                            drawRect(Color.Black.copy(alpha=.55f),at,box,style=Stroke(4.dp.toPx()))
                            drawRect(tint,at,box,style=Stroke((if(p.on)2 else 1).dp.toPx()))
                            val label=pen.measure("${i+1}",TextStyle(color=Color.Black,fontSize=11.sp,fontWeight=FontWeight.Bold))
                            val pad=3.dp.toPx()
                            val tag=Size(label.size.width+2*pad,label.size.height.toFloat())
                            val top=Offset(at.x.coerceIn(0f,maxOf(0f,size.width-tag.width)),at.y.coerceIn(0f,maxOf(0f,size.height-tag.height)))
                            drawRect(tint,top,tag)
                            drawText(label,topLeft=Offset(top.x+pad,top.y))
                        }
                    }
                }
            }
            for(kind in listOf("Face","Hand","Feet")){
                val rows=picks.withIndex().filter{it.value.area.kind==kind}
                if(rows.isEmpty())continue
                val all=rows.all{it.value.on}
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(when(kind){"Face"->"Faces";"Hand"->"Hands";else->kind},Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=kindColor(kind))
                    if(rows.size>1)Tool(if(all)"Clear" else "Select all"){picks=picks.map{if(it.area.kind==kind)it.copy(on=!all) else it}}
                }
                for((i,p) in rows)PickRow(i,p,ask.subjects,{flip(i)}){id->picks=picks.mapIndexed{j,x->if(i==j)x.copy(subject=id,on=true) else x}}
            }
            Hint(if(ask.subjects.isEmpty())"Connect Advanced Prompt to describe each area with a subject. Without one, areas keep their look and get cleaner detail."
                else "Assign a subject to use its face, hair, hand or foot description. Neutral keeps the look that is already there.")
        }
        if(ask.more)Tools{Tool("Choose automatically for the rest of this queue"){vm.pickAll(picks.filter{it.on})}}
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick={vm.stop()}){Text("Stop",color=Color(0xffffa4a4))}
            Spacer(Modifier.weight(1f))
            TextButton(onClick={ask.answer.complete(emptyList())}){Text("Skip details")}
            Button(enabled=count>0,onClick={ask.answer.complete(picks.filter{it.on})}){Text(if(count==1)"Redraw 1 area" else "Redraw $count areas")}
        }
    }
}

@Composable private fun PickRow(index:Int,pick:DetailPick,subjects:List<Int>,flip:()->Unit,assign:(Int)->Unit){
    val name="${index+1}. ${pick.area.kind}"
    Column(Modifier.fillMaxWidth().background(Color(0xff1b1d21),RoundedCornerShape(10.dp)).padding(horizontal=6.dp,vertical=2.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Checkbox(pick.on,{flip()},Modifier.semantics{contentDescription=name})
            Text(name,Modifier.weight(1f),fontSize=14.sp)
            Text("${pick.area.w.toInt()} × ${pick.area.h.toInt()} px · ${(pick.area.score*100).toInt().coerceIn(0,100)}%",fontSize=12.sp,color=Color(0xffa9b0ba))
        }
        if(subjects.isNotEmpty())Tools(Modifier.padding(start=6.dp,end=6.dp,bottom=6.dp)){
            for(id in listOf(0)+subjects)Tool(if(id==0)"Neutral" else "Subject $id",on=pick.on && pick.subject==id){assign(id)}
        }
    }
}

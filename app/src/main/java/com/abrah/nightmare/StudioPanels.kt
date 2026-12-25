package com.abrah.nightmare

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*

internal val studioColors=intArrayOf(0xff9ac5ff.toInt(),0xff82e4c0.toInt(),0xffd6b2ff.toInt(),0xfff2f5ff.toInt(),0xffffbd85.toInt())

@Composable internal fun HistoryArrow(redo:Boolean,enabled:Boolean,action:()->Unit) {
    IconButton(onClick=action,enabled=enabled,modifier=Modifier.semantics{contentDescription=if(redo)"Redo" else "Undo"}) {
        val color=LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            fun at(x:Float,y:Float)=Offset((if(redo)24-x else x)*size.width/24,y*size.height/24)
            val path=Path()
            path.moveTo(at(3f,9f).x,at(3f,9f).y)
            path.lineTo(at(13f,9f).x,at(13f,9f).y)
            path.cubicTo(at(18f,9f).x,at(18f,9f).y,at(21f,12f).x,at(21f,12f).y,at(21f,19f).x,at(21f,19f).y)
            drawPath(path,color,style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(),cap=StrokeCap.Round))
            for(y in listOf(4f,14f))drawLine(color,at(8f,y),at(3f,9f),2.dp.toPx(),StrokeCap.Round)
        }
    }
}
@Composable internal fun TabStrip(vm:StudioEngine) {
    var closing by remember {mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically) {
        vm.tabs.indices.forEach { i->
            val g=if(vm.tab==i)vm.graph else vm.tabs[i]
            val name=g.nodes.firstOrNull{it.kind==StudioType.SAVE}?.params?.get("prefix")?:"Preview"
            TextButton(onClick={vm.switchTab(i)},colors=ButtonDefaults.textButtonColors(containerColor=if(vm.tab==i)Color(0xff303844) else Color.Transparent)) {Text("${i+1}  "+name.take(18))}
        }
        TextButton(onClick={vm.switchTab(vm.tabs.size)}){Text("+")}
        TextButton(onClick={closing=true}){Text("Close tab")}
    }
    if(closing) AlertDialog(onDismissRequest={closing=false},title={Text("Close this tab?")},text={Text("Unsaved edits in this tab will be lost.")},
        confirmButton={TextButton(onClick={closing=false;vm.switchTab(vm.tab,true)}){Text("Close tab")}},
        dismissButton={TextButton(onClick={closing=false}){Text("Cancel")}})
}
@Composable internal fun SelectionStrip(vm:StudioEngine){
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
        if(vm.selectMode)Text("Drag a box over nodes") else {
            Text("${vm.selectedIds.size} selected")
            val lock=vm.selectedIds.any{vm.graph.index[it]?.pinned==false}
            TextButton(onClick={vm.change(vm.graph.pin(vm.selectedIds,lock))}){Text(if(lock)"Lock" else "Unlock")}
            TextButton(onClick={vm.panel="Group"}){Text("Group")}
            TextButton(onClick={Lab.clip.clear();Lab.clip.addAll(vm.graph.nodes.filter{it.id in vm.selectedIds});Lab.note("Selection copied")}){Text("Copy")}
            TextButton(onClick={vm.change(vm.graph.copy(nodes=vm.graph.nodes.map{if(it.id in vm.selectedIds)it.copy(group="") else it}));vm.selectedIds=emptySet()}){Text("Ungroup")}
        }
        TextButton(onClick={vm.selectMode=false;vm.selectedIds=emptySet()}){Text("Done")}
    }
}
@Composable internal fun Shortcuts(vm:StudioEngine,dismiss:()->Unit){
    fun change(action:()->StudioGraph) {
        try {vm.change(action());vm.reset++;dismiss()}catch(e:Exception){vm.notice=e.message;dismiss()}
    }
    TextButton(onClick={change{vm.graph.toPhoto()}}){Text("Wire image-to-image")}
    TextButton(onClick={change{vm.graph.nextSampler()}}){Text("Append KSampler · image pass")}
    TextButton(onClick={change{vm.graph.withDetailer()}}){Text("Auto refine faces, hands and feet")}
    val dest=vm.graph.nodes.singleOrNull{it.kind in sinks}
    if(dest!=null){
        val target=if(dest.kind==StudioType.SAVE)StudioType.PREVIEW else StudioType.SAVE
        TextButton(onClick={change{vm.graph.replace(dest.copy(kind=target,params=target.defaults))}}){Text("Switch to "+target.title)}
    }
    HorizontalDivider()
}
@Composable internal fun StudioPanel(vm:StudioEngine) {
    val ctx=LocalContext.current
    val close={vm.panel=""}
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.padding(14.dp).widthIn(max=640.dp).fillMaxWidth().imePadding(),shape=RoundedCornerShape(18.dp),color=Color(0xff21242a)){
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(vm.panel,Modifier.weight(1f),fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                    TextButton(onClick=close){Text("Done")}
                }
                Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    when(vm.panel){
                        "Appearance" -> {
                            StudioChoice("Theme",listOf("Slate","Forest","Plum","OLED")[vm.theme],listOf("Slate","Forest","Plum","OLED")){
                                vm.theme=listOf("Slate","Forest","Plum","OLED").indexOf(it);vm.saveStyle()
                            }
                            StudioChoice("Grid",listOf("None","Dots","Lines")[vm.grid],listOf("None","Dots","Lines")){vm.grid=listOf("None","Dots","Lines").indexOf(it);vm.saveStyle()}
                            val wires=listOf("Around nodes","Curves","Elbows")
                            StudioChoice("Wire routing",wires[vm.wiring],wires){vm.wiring=wires.indexOf(it);vm.saveStyle()}
                            val accents=listOf("By socket","Accent 1","Accent 2","Accent 3","Accent 4")
                            StudioChoice("Header tint",accents[vm.accent],accents){vm.accent=accents.indexOf(it);vm.saveStyle()}
                            Text("Corner radius  ${vm.corner.toInt()}")
                            Slider(vm.corner,{vm.corner=it},valueRange=0f..17f,onValueChangeFinished={vm.saveStyle()})
                            Text("Node opacity  ${(vm.alpha*100).toInt()}%")
                            Slider(vm.alpha,{vm.alpha=it},valueRange=.48f..1f,onValueChangeFinished={vm.saveStyle()})
                            Row(verticalAlignment=Alignment.CenterVertically){Text("Minimap",Modifier.weight(1f));Switch(vm.mini,{vm.mini=it;vm.saveStyle()})}
                            Row(verticalAlignment=Alignment.CenterVertically){Text("Device stats",Modifier.weight(1f));Switch(vm.showStats,{vm.showStats=it;vm.saveStyle()})}
                            Row(verticalAlignment=Alignment.CenterVertically){Text("Node list on wide screens",Modifier.weight(1f));Switch(vm.showDock,{vm.showDock=it;vm.saveStyle()})}
                            Text("Floating preview · ${vm.previewDp.toInt()} dp")
                            Slider(vm.previewDp,{vm.previewDp=it},onValueChangeFinished={vm.saveStyle()},valueRange=96f..256f)
                            Row(verticalAlignment=Alignment.CenterVertically){Text("Split long prompts",Modifier.weight(1f));Switch(vm.compact,{vm.compact=it;vm.saveStyle()},enabled=!vm.busy)}
                            Text("Saves memory beyond 2,048 tokens. Separate blocks lose context across boundaries. Leave off for full attention.",fontSize=13.sp)
                        }
                        "Group"->{
                            val member=vm.graph.nodes.firstOrNull{it.id in vm.selectedIds}
                            var name by remember{mutableStateOf(member?.group.orEmpty())}
                            var tint by remember{mutableIntStateOf(member?.tint?:0)}
                            OutlinedTextField(name,{name=it.take(40)},singleLine=true,label={Text("Group name")})
                            Row {studioColors.forEachIndexed{i,c->TextButton(onClick={tint=i},modifier=Modifier.width(46.dp)){Text(if(i==tint)"◉" else "●",color=Color(c),fontSize=21.sp)}}}
                            Button(enabled=name.isNotBlank(),onClick={
                                vm.change(vm.graph.copy(nodes=vm.graph.nodes.map{if(it.id in vm.selectedIds)it.copy(group=name.trim(),tint=tint) else it}))
                                vm.selectedIds=emptySet();close()
                            }){Text("Apply group")}
                        }
                        "Queue"->{
                            Text(if(vm.busy)vm.status else "Ready")
                            if(vm.busy)TextButton(onClick={vm.paused=!vm.paused}){Text(if(vm.paused)"Resume" else "Pause after current image")}
                            if(vm.queue.isEmpty())Text("No waiting jobs")
                            vm.queue.forEachIndexed{i,g->
                                val p=g.compile()
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    Text("${i+1}.  ${p.prefix}  ·  ${p.seed}\n${p.scheduler}   CFG ${p.cfg}",Modifier.weight(1f),fontSize=13.sp)
                                    for((dir,label) in listOf(-1 to "↑",1 to "↓",0 to "×"))IconButton(onClick={vm.moveJob(i,dir)},enabled=i+dir in vm.queue.indices,modifier=Modifier.semantics{contentDescription=when(dir){-1->"Move earlier";1->"Move later";else->"Cancel pending job"}}){Text(label,fontSize=21.sp)}
                                }
                            }
                        }
                        "Gallery"->Gallery(vm)
                        "Test grid"->TestGrid(vm)
                        "Models"->Models(vm)
                    }
                }
            }
        }
    }
}

@Composable private fun TestGrid(vm:StudioEngine) {
    val export=rememberLauncherForActivityResult(CreateDocument("text/csv")){ if(it!=null)vm.exportBench(it) }
    val sample=runCatching{vm.graph.samplerNode()}.getOrNull()
    val options=listOf("sampler","scheduler","cfg","strength")
    var makeSheet by remember{mutableStateOf(true)}
    Row(verticalAlignment=Alignment.CenterVertically){Text("Save labeled comparison sheet",Modifier.weight(1f));Switch(makeSheet,{makeSheet=it})}
    var field by remember{mutableStateOf("sampler")}
    var values by remember{mutableStateOf("euler, heun")}
    var axis by remember{mutableStateOf("None")}
    var second by remember{mutableStateOf("")}
    val loras=vm.graph.nodes.filter{it.kind==StudioType.LORA && !it.bypassed}
    var target by remember{mutableIntStateOf(loras.lastOrNull()?.id?:0)}
    var warning by remember{mutableStateOf("")}
    Text("Compare one or two settings. Use comma-separated values. Jobs use one seed and run in row order. Up to 16 images.")
    if(loras.isNotEmpty())TextButton(onClick={field="strength";values="0, 0.5, 0.75, 1";axis="None"}){Text("LoRA sweep · 0 to 1")}
    StudioChoice("Rows",field,options){field=it;values=""}
    OutlinedTextField(values,{values=it},label={Text("Row values")})
    StudioChoice("Columns",axis,listOf("None")+options.filter{it!=field}){axis=it;second=""}
    if(axis!="None")OutlinedTextField(second,{second=it},label={Text("Column values")})
    if("strength" in listOf(field,axis))StudioChoice("LoRA","#"+target,loras.map{"#${it.id} ${it.value("lora")}"}){target=it.substringBefore(" ").drop(1).toInt()}
    Text("Examples · euler, heun  /  normal, beta57  /  1, 1.5",fontSize=13.sp)
    if(warning.isNotBlank())Text(warning,color=MaterialTheme.colorScheme.error)
    Button(enabled=sample!=null && !vm.busy,onClick={
        try{
            val seed=sample!!.value("seed").toInt().takeIf{it>0}?:42
            val jobs=mutableListOf<StudioGraph>()
            fun valuesOf(s:String)=s.split(',').map{it.trim()}.also{require(it.size in 1..16 && it.none{v->v.isEmpty()}){"Enter 1–16 values."}}
            val rows=valuesOf(values)
            val cols=if(axis=="None")listOf("") else valuesOf(second)
            require(rows.size*cols.size<=16 && field!=axis){"Use different settings and up to 16 images."}
            for((r,x) in rows.withIndex())for((c,y) in cols.withIndex()){
                var g=vm.graph.replace(sample.copy(params=sample.params+mapOf("seed" to "$seed","batch" to "1","after" to "fixed")))
                for((key,v) in listOf(field to x,axis to y))if(key!="None"){
                    val n=g.index[if(key=="strength")target else sample.id]?:error("Enable a LoRA first.")
                    StudioGraph.validateField(key,v);g=g.replace(n.copy(params=n.params+(key to v)))
                }
                val save=g.nodes.singleOrNull{it.kind==StudioType.SAVE}?:error("Connect Save Image for comparisons.")
                g=g.replace(save.copy(params=mapOf("prefix" to "Grid_${r+1}_${c+1}")))
                g.compile();jobs.add(g)
            }
            val labels=rows.flatMap{x->cols.map{y->"$field $x"+if(axis=="None")"" else " / $axis $y"}}
            if(makeSheet)vm.submitSheet(jobs,labels,cols.size) else vm.submit(jobs)
            vm.panel=""
        }catch(e:Exception){warning=e.message?:"Check values."}
    }){Text("Queue comparison")}
    OutlinedButton(onClick={export.launch("Studio-benchmarks.csv")}){Text("Export benchmark CSV")}
}

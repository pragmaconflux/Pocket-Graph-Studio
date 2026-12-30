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
    val dest=vm.graph.nodes.singleOrNull{it.kind in sinks}
    Heading("Quick setup")
    Tools{
        Tool("Wire image-to-image"){change{vm.graph.toPhoto()}}
        Tool("Append KSampler · image pass"){change{vm.graph.nextSampler()}}
        Tool("Auto refine faces, hands and feet"){change{vm.graph.withDetailer()}}
        if(dest!=null){
            val target=if(dest.kind==StudioType.SAVE)StudioType.PREVIEW else StudioType.SAVE
            Tool("Switch to "+target.title){change{vm.graph.replace(dest.copy(kind=target,params=target.defaults))}}
        }
    }
}
@Composable internal fun StudioPanel(vm:StudioEngine) {
    val ctx=LocalContext.current
    val child=vm.panel in listOf("Templates","Sketch","Batch & variations","Node groups","Workflow versions","Generation timeline","Extend canvas")
    val close={vm.panel=""}
    val member=vm.graph.nodes.firstOrNull{it.id in vm.selectedIds}
    var name by remember(vm.panel){mutableStateOf(member?.group.orEmpty())}
    var tint by remember(vm.panel){mutableIntStateOf(member?.tint?:0)}
    PopupCard(close,640) {
        key(vm.panel){
                Row(verticalAlignment=Alignment.CenterVertically){
                    if(child)IconButton(onClick={vm.panel="Create & manage"},modifier=Modifier.semantics{contentDescription="Back to Create and manage"}){
                        StudioGlyph(StudioIcon.BACK)
                    }
                    Text(if(vm.panel=="History")"Gallery" else vm.panel,Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                    IconButton(onClick=close,modifier=Modifier.semantics{contentDescription="Close panel"}){StudioGlyph(StudioIcon.CLOSE,18,StudioChrome.secondary)}
                }
                Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    when(vm.panel){
                        STREAM_PANEL -> StreamPanel(vm)
                        "Offline chat" -> ChatPanel(vm)
                        "Performance & recovery" -> PerformancePanel(vm)
                        "Appearance" -> {
                            StudioChoice("Theme",listOf("Slate","Forest","Plum","OLED")[vm.theme],listOf("Slate","Forest","Plum","OLED")){
                                vm.theme=listOf("Slate","Forest","Plum","OLED").indexOf(it);vm.saveStyle()
                            }
                            StudioChoice("Grid",listOf("None","Dots","Lines")[vm.grid],listOf("None","Dots","Lines")){vm.grid=listOf("None","Dots","Lines").indexOf(it);vm.saveStyle()}
                            val wires=listOf("Around nodes","Curves","Elbows")
                            StudioChoice("Wire routing",wires[vm.wiring],wires){vm.wiring=wires.indexOf(it);vm.saveStyle()}
                            val accents=listOf("By socket","Accent 1","Accent 2","Accent 3","Accent 4")
                            StudioChoice("Header tint",accents[vm.accent],accents){vm.accent=accents.indexOf(it);vm.saveStyle()}
                            Level("Corner radius","${vm.corner.toInt()}"){size->Slider(vm.corner,{vm.corner=it},size,valueRange=0f..17f,onValueChangeFinished={vm.saveStyle()})}
                            Level("Node opacity","${(vm.alpha*100).toInt()}%"){size->Slider(vm.alpha,{vm.alpha=it},size,valueRange=.48f..1f,onValueChangeFinished={vm.saveStyle()})}
                            Toggle("Minimap",vm.mini){vm.mini=it;vm.saveStyle()}
                            Toggle("Device stats",vm.showStats){vm.showStats=it;vm.saveStyle()}
                            Toggle("Node list on wide screens",vm.showDock){vm.showDock=it;vm.saveStyle()}
                            Level("Floating preview","${vm.previewDp.toInt()} dp"){size->Slider(vm.previewDp,{vm.previewDp=it},size,onValueChangeFinished={vm.saveStyle()},valueRange=96f..256f)}
                            Toggle("Split long prompts",vm.compact,"Saves memory beyond 2,048 tokens. Separate blocks lose context across boundaries. Leave off for full attention.",!vm.busy){vm.compact=it;vm.saveStyle()}
                        }
                        "Group"->{
                            OutlinedTextField(name,{name=it.take(40)},Modifier.fillMaxWidth(),singleLine=true,label={Text("Group name")})
                            Tool("Save reusable copy",enabled=name.isNotBlank()){
                                try{
                                    vm.groups.save(name.trim(),vm.graph.extractGroup(vm.selectedIds),false)
                                    vm.notice="Saved to Create & manage → Node groups."
                                }catch(e:Exception){vm.notice=e.message?:"Could not save group."}
                            }
                            Row {studioColors.forEachIndexed{i,c->TextButton(onClick={tint=i},modifier=Modifier.width(46.dp)){Text(if(i==tint)"◉" else "●",color=Color(c),fontSize=21.sp)}}}
                        }
                        "Queue"->{
                            Toggle("Live previews",vm.live,"Native previews take effect at the start of each job."){vm.toggleLive()}
                            RunSummary(vm)
                            if(vm.busy)RenderProgress(vm)
                            if(vm.queue.isEmpty())Note(if(vm.busy)"Nothing else is waiting." else "Nothing is waiting. Tap Generate to run the workflow in the open tab.")
                            else Heading("${vm.queue.size} waiting")
                            vm.queue.forEachIndexed{i,g->WaitingJob(vm,i,g)}
                        }
                        "History","Generation timeline"->History(vm)
                        "Test grid"->TestGrid(vm)
                        "Models"->Models(vm)
                        else->ProjectPanel(vm)
                    }
                }
                Footer {
                    if(vm.panel=="Group"){
                        TextButton(onClick=close){Text("Cancel")}
                        Button(enabled=name.isNotBlank(),onClick={
                            vm.change(vm.graph.copy(nodes=vm.graph.nodes.map{if(it.id in vm.selectedIds)it.copy(group=name.trim(),tint=tint) else it}))
                            vm.selectedIds=emptySet();close()
                        }){Text("Apply")}
                    } else Button(onClick=close) {
                        Text(if (vm.panel == STREAM_PANEL && vm.stream.active) "Hide" else "Done")
                    }
                }
        }
    }
}

@Composable private fun TestGrid(vm:StudioEngine) {
    val export=rememberLauncherForActivityResult(CreateDocument("text/csv")){ if(it!=null)vm.exportBench(it) }
    val results=rememberLauncherForActivityResult(CreateDocument("text/markdown")){if(it!=null)vm.exportResults(it)}
    val sample=runCatching{vm.graph.index[vm.graph.pipeline().sampler]}.getOrNull()
    RunSummary(vm)
    val options=listOf("sampler","scheduler","cfg","steps","rescale","seed","strength")
    var makeSheet by remember{mutableStateOf(vm.graph.saveNode()!=null)}
    Toggle("Save labeled comparison sheet",makeSheet){makeSheet=it}
    var field by remember{mutableStateOf("cfg")}
    var values by remember{mutableStateOf("1, 1.25, 1.5")}
    var axis by remember{mutableStateOf("None")}
    var second by remember{mutableStateOf("")}
    val loras=vm.graph.nodes.filter{it.kind==StudioType.LORA && !it.bypassed}
    var target by remember{mutableIntStateOf(loras.lastOrNull()?.id?:0)}
    var warning by remember{mutableStateOf("")}
    Note("Compare one or two settings. Use comma-separated values. Jobs share a seed unless you vary it and run in row order. Up to 16 images.")
    if(loras.isNotEmpty())Tools{Tool("LoRA sweep · 0 to 1"){field="strength";values="0, 0.5, 0.75, 1";axis="None"}}
    StudioChoice("Rows",field,options){field=it;values=""}
    OutlinedTextField(values,{values=it},Modifier.fillMaxWidth(),label={Text("Row values")})
    StudioChoice("Columns",axis,listOf("None")+options.filter{it!=field}){axis=it;second=""}
    if(axis!="None")OutlinedTextField(second,{second=it},Modifier.fillMaxWidth(),label={Text("Column values")})
    if("strength" in listOf(field,axis))StudioChoice("LoRA","#"+target,loras.map{"#${it.id} ${it.value("lora")}"}){target=it.substringBefore(" ").drop(1).toInt()}
    Note("Examples · euler, heun  /  normal, beta57  /  1, 1.5")
    if(warning.isNotBlank())Text(warning,color=MaterialTheme.colorScheme.error)
    Tools{Tool("Queue comparison",on=true,enabled=sample!=null && !vm.busy){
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
                g.pipeline();jobs.add(g.batch().first.single())
            }
            val labels=rows.flatMap{x->cols.map{y->"$field $x"+if(axis=="None")"" else " / $axis $y"}}
            if(makeSheet)vm.submitSheet(jobs,labels,cols.size) else vm.submit(jobs)
            vm.panel=""
        }catch(e:Exception){warning=e.message?:"Check values."}
    }
    Tool("Export results table"){results.launch("Studio-results.md")}
    Tool("Export benchmark CSV"){export.launch("Studio-benchmarks.csv")}}
    Note("The results table has one row per run and can be pasted into a GitHub page. It names the phone model. Prompts, pictures and file names are left out.")
}

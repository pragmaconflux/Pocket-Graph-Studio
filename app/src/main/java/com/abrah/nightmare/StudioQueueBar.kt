package com.abrah.nightmare

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val soft=Color(0xffc4ccd8)
private val card=Color(0xff2a2e36)
private val snug=PaddingValues(horizontal=10.dp)

/** The running job: stage, time, pause and stop. */
@Composable internal fun RenderProgress(vm:StudioEngine,modifier:Modifier=Modifier) {
    val start=vm.startedAt
    val elapsed by produceState(0.0,start) {
        value=0.0
        while(start>0L) {
            value=(SystemClock.elapsedRealtime()-start)/1000.0
            delay(200)
        }
    }
    val fraction=vm.fraction
    val remaining=vm.etaMs/1000.0-elapsed
    val time=listOfNotNull(
        if(start>0L)"%.1f s".format(elapsed) else null,
        if(start>0L && remaining>1)"~${remaining.toInt()} s left" else null,
        if(vm.paused && !vm.pausedBetween)"pausing after this image" else null,
    ).joinToString("   ·   ")
    Surface(modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),color=card,contentColor=Color.White) { Tight {
        Column(Modifier.padding(start=12.dp,end=8.dp,top=6.dp,bottom=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(vm.status,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=14.sp,fontWeight=FontWeight.SemiBold)
                    if(time.isNotEmpty())Text(time,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
                }
                Tool(if(vm.paused)"Resume" else "Pause",Modifier.semantics{contentDescription=if(vm.paused)"Resume queue" else "Pause after current image"},on=vm.paused) { vm.paused=!vm.paused }
                TextButton(onClick={vm.stop()},contentPadding=snug) { Text("Stop",color=Color(0xffffa4a4)) }
            }
            val bar=Modifier.fillMaxWidth().height(4.dp).padding(end=4.dp)
            when {
                vm.pausedBetween -> LinearProgressIndicator(progress={0f},modifier=bar)
                fraction>0f && fraction<1f -> LinearProgressIndicator(progress={fraction},modifier=bar)
                else -> LinearProgressIndicator(modifier=bar)
            }
        }
    } }
}

@Composable internal fun CanvasTools(
    vm: StudioEngine, zoom: Int, add: () -> Unit, fit: () -> Unit, modifier: Modifier = Modifier,
    compact: Boolean = false
) = Tight {
    val shape = RoundedCornerShape(14.dp)
    val border = BorderStroke(1.dp, StudioChrome.divider)
    val locked = vm.graph.nodes.isNotEmpty() && vm.graph.nodes.all { it.pinned }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(onClick = add, shape = shape, color = StudioChrome.well, border = border,
            modifier = Modifier.semantics { contentDescription = "Add node" }) {
            Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioGlyph(StudioIcon.PLUS, tint = MaterialTheme.colorScheme.primary)
                if (!compact) Text("Node", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (!compact) Spacer(Modifier.weight(1f))
        Surface(shape = shape, color = StudioChrome.well, border = border) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clickable(role = Role.Button, onClickLabel = "Fit all nodes", onClick = fit)
                    .heightIn(min = 44.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StudioGlyph(StudioIcon.FIT, 16)
                    Text("$zoom%", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                VerticalDivider(Modifier.height(20.dp), color = StudioChrome.divider)
                IconButton(enabled = vm.graph.nodes.isNotEmpty(),
                    onClick = { vm.change(vm.graph.pin(vm.graph.index.keys, !locked)) },
                    modifier = Modifier.size(44.dp).semantics {
                        contentDescription = if (locked) "Unlock all nodes" else "Lock all nodes"
                    }) {
                    StudioGlyph(if (locked) StudioIcon.LOCK else StudioIcon.UNLOCK, 17)
                }
            }
        }
    }
}

@Composable internal fun QueueBar(
    vm: StudioEngine, wide: Boolean, ready: Boolean, zoom: Int,
    add: () -> Unit, fit: () -> Unit, queue: () -> Unit
) = Tight {
    val busy = vm.busy
    val guide=remember(vm.graph){
        if(vm.graph.nodes.none{it.kind==StudioType.REFERENCE && it.standalone && !it.bypassed &&
            it.value("photo").isNotBlank() && it.value("influence").toDoubleOrNull()!=0.0})null
        else runCatching{vm.graph.pipeline().let{p->
            val used=p.guides.count{it.standalone}
            if(used==0)"Reference inactive · no MOSS text pass" else "$used "+(if(used==1)"reference" else "references")+" → KSampler #"+p.sampler
        }}.getOrElse{"Check references and workflow in Queue"}
    }
    @Composable fun status(modifier: Modifier) {
        Row(modifier.clickable(role = Role.Button, onClickLabel = "Performance and recovery") {
            vm.panel = "Performance & recovery"
        }.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(6.dp).background(if (ready) MaterialTheme.colorScheme.primary else Color(0xffffc582), CircleShape))
            Text(if (!ready) "Setup" else if (busy) "Running" else "Ready", color = soft, fontSize = 12.sp)
            if (vm.showStats) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { StatsStrip(vm) }
                StudioGlyph(StudioIcon.NEXT, 14, soft)
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
        if(!busy && guide!=null)Note(guide,StudioChrome.mint)
        if (!busy && vm.status.isNotBlank() && vm.status != "Ready")
            Text(vm.status, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = soft)
        if (!wide) status(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (wide) {
                CanvasTools(vm, zoom, add, fit, compact = true)
                status(Modifier.weight(1f))
            }
            Button(onClick = { vm.panel = "Queue" }, shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = StudioChrome.button, contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = 10.dp),
                modifier = (if (wide) Modifier else Modifier.weight(.4f)).heightIn(min = 48.dp).clearAndSetSemantics {
                    contentDescription = QueueCount.spoken(vm.started, vm.waiting)
                    role = Role.Button
                    onClick { vm.panel = "Queue"; true }
                }) {
                if (vm.waiting == 0) {
                    StudioGlyph(StudioIcon.QUEUE, 17)
                    Spacer(Modifier.width(6.dp))
                }
                Text(QueueCount.label(vm.started, vm.waiting), fontSize = 13.sp, maxLines = 2)
            }
            Button(onClick = queue, enabled = !vm.releasing && !vm.importing,
                modifier = (if (wide) Modifier.widthIn(min = 134.dp) else Modifier.weight(.6f)).heightIn(min = 48.dp),
                shape = RoundedCornerShape(13.dp), contentPadding = PaddingValues(horizontal = 12.dp),
                colors = if (busy) ButtonDefaults.buttonColors(containerColor = StudioChrome.well,
                    contentColor = MaterialTheme.colorScheme.primary) else ButtonDefaults.buttonColors()) {
                if (ready && !vm.importing) {
                    StudioGlyph(if (busy) StudioIcon.PLUS else StudioIcon.PLAY, 16)
                    Spacer(Modifier.width(7.dp))
                }
                Text(when {
                    !ready -> "Set up MOSS"
                    vm.importing -> "Importing…"
                    busy -> "Add to queue"
                    else -> "Generate"
                }, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable internal fun WaitingJob(vm:StudioEngine,i:Int,g:StudioGraph) {
    val detail=remember(g) { runCatching { g.compile().let{"${it.width} × ${it.height}   ·   seed ${it.seed}   ·   ${it.scheduler}   ·   CFG ${it.cfg}"} }.getOrDefault("") }
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(10.dp),color=StudioChrome.well,contentColor=MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.padding(start=12.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical=6.dp)) {
                Text("${i+1}.  "+g.title().ifEmpty{"Preview"},fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(detail.isNotEmpty())Note(detail)
            }
            for((dir,label,says) in listOf(Triple(-1,"↑","Move earlier"),Triple(1,"↓","Move later"),Triple(0,"×","Cancel pending job")))
                IconButton(onClick={vm.moveJob(i,dir)},enabled=i+dir in vm.queue.indices,modifier=Modifier.size(40.dp).semantics{contentDescription=says}) { Text(label,fontSize=19.sp) }
        }
    }
}

@Composable internal fun RenameImage(old:String,close:()->Unit,apply:(String)->Unit) {
    var name by rememberSaveable { mutableStateOf(old) }
    val title=name.trim()
    val ok=ImageTitle.valid(title)
    PopupAlert(onDismissRequest=close,title={Text("Image title")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name,{name=it.take(ImageTitle.LIMIT)},Modifier.fillMaxWidth(),singleLine=true,isError=!ok)
            Note(if(ok)"Renames the saved picture. The date and time stay in the file name." else ImageTitle.HELP)
        }
    },confirmButton={Button(enabled=ok,onClick={close();if(title!=old)apply(title)}) { Text("Rename") }},
        dismissButton={TextButton(onClick=close) { Text("Cancel") }})
}

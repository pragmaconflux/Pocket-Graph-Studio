package com.abrah.nightmare

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** One tab per open workflow. The + stays in view while the names scroll. */
@Composable internal fun TabStrip(vm:StudioEngine,close:(WorkTab)->Unit)=Tight {
    val accent=MaterialTheme.colorScheme.primary
    val list=rememberLazyListState()
    LaunchedEffect(vm.tab,vm.tabs.size) { list.animateScrollToItem(vm.tab.coerceAtLeast(0)) }
    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f),state=list,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            itemsIndexed(vm.tabs,key={_,t->t.id}) { i,t ->
                val on=i==vm.tab
                Column(Modifier.width(IntrinsicSize.Max).clip(RoundedCornerShape(topStart=10.dp,topEnd=10.dp)).background(if(on)card else Color.Transparent)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Row(Modifier.selectable(on,role=Role.Tab){vm.switchTab(i)}
                            .semantics{if(t.dirty)stateDescription="Unsaved changes"}
                            .heightIn(min=38.dp).padding(start=12.dp),verticalAlignment=Alignment.CenterVertically) {
                            if(t.dirty)Box(Modifier.padding(end=6.dp).size(6.dp).background(accent,CircleShape))
                            Text(t.name,Modifier.widthIn(min=36.dp,max=136.dp),fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis,
                                fontWeight=if(on)FontWeight.SemiBold else FontWeight.Normal,color=if(on)Color.White else soft)
                        }
                        IconButton(onClick={close(t)},modifier=Modifier.size(38.dp).semantics{contentDescription="Close ${t.name}"}) {
                            Text("×",fontSize=17.sp,color=soft)
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if(on)accent else Color.Transparent))
                }
            }
        }
        IconButton(onClick={vm.newTab()},modifier=Modifier.semantics{contentDescription="New workflow tab"}) { Text("+",fontSize=22.sp,color=accent) }
    }
}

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

/** Canvas tools, the image title and Queue Prompt. */
@Composable internal fun QueueBar(vm:StudioEngine,wide:Boolean,ready:Boolean,zoom:Int,add:()->Unit,fit:()->Unit,title:(Int)->Unit,queue:()->Unit)=Tight {
    val busy=vm.busy
    val accent=MaterialTheme.colorScheme.primary
    val output=vm.graph.saveNode()
    val status=vm.status.takeUnless{busy || it=="Ready"}
    @Composable fun name(modifier:Modifier) = output?.let { n ->
        Surface(onClick={title(n.id)},modifier=modifier.height(if(wide)40.dp else 48.dp),shape=RoundedCornerShape(12.dp),color=card,contentColor=Color.White) {
            Column(Modifier.padding(horizontal=12.dp),verticalArrangement=Arrangement.Center) {
                Text("Image title",fontSize=10.sp,lineHeight=12.sp,color=soft,maxLines=1)
                Text(n.value("prefix"),fontSize=14.sp,lineHeight=18.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
    @Composable fun run(modifier:Modifier) = Button(onClick=queue,enabled=!vm.releasing && !vm.importing,modifier=modifier.height(if(wide)40.dp else 48.dp),
        shape=RoundedCornerShape(12.dp),contentPadding=PaddingValues(horizontal=14.dp),
        // Quieter while a job runs, because it only adds to the queue.
        colors=if(busy)ButtonDefaults.buttonColors(containerColor=Color(0xff274766),contentColor=Color.White)
            else ButtonDefaults.buttonColors(containerColor=accent,contentColor=Color(0xff0f1824))) {
        Text(when { !ready->"Set up MOSS"; vm.importing->"Importing…"; busy->"+  Add to queue"; else->"▶  Queue Prompt" },
            fontSize=if(wide)14.sp else 16.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal=8.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(if(wide)6.dp else 0.dp)) {
            TextButton(onClick=add,contentPadding=snug) { Text("+ Node",maxLines=1) }
            TextButton(onClick=fit,contentPadding=snug) { Text("Fit · $zoom%",maxLines=1) }
            if(wide && status!=null)Text(status,Modifier.weight(1f),fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=soft)
            else Spacer(Modifier.weight(1f))
            TextButton(onClick={vm.panel="Queue"},contentPadding=snug,modifier=Modifier.clearAndSetSemantics{contentDescription=QueueCount.spoken(vm.started,vm.waiting);role=Role.Button;onClick{vm.panel="Queue";true}}) {
                Text(QueueCount.label(vm.started,vm.waiting),maxLines=1)
            }
            if(wide) {
                HistoryButton(vm,Modifier.height(40.dp),true)
                name(Modifier.widthIn(max=180.dp))
                run(Modifier)
            }
        }
        if(!wide) {
            if(status!=null)Text(status,Modifier.padding(start=10.dp,end=10.dp,bottom=6.dp),fontSize=12.sp,lineHeight=16.sp,maxLines=2,overflow=TextOverflow.Ellipsis,color=soft)
            Row(Modifier.fillMaxWidth().padding(bottom=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                HistoryButton(vm,Modifier.size(60.dp,48.dp),false)
                name(Modifier.weight(.38f))
                run(Modifier.weight(.62f))
            }
        } else Spacer(Modifier.height(4.dp))
    }
}

@Composable internal fun WaitingJob(vm:StudioEngine,i:Int,g:StudioGraph) {
    val detail=remember(g) { runCatching { g.compile().let{"${it.width} × ${it.height}   ·   seed ${it.seed}   ·   ${it.scheduler}   ·   CFG ${it.cfg}"} }.getOrDefault("") }
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(10.dp),color=Color(0xff1f2126),contentColor=MaterialTheme.colorScheme.onSurface) {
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

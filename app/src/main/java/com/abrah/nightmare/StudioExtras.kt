package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import kotlin.math.pow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

@Composable
internal fun ZoomResult(bitmap:Bitmap,modifier:Modifier) {
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var pan by remember(bitmap) { mutableStateOf(Offset.Zero) }
    Box(modifier.clipToBounds().pointerInput(bitmap) {
        awaitPointerEventScope {
            while(true) {
                val event=awaitPointerEvent()
                if(event.type!=PointerEventType.Scroll)continue
                val change=event.changes.firstOrNull() ?: continue
                val next=(scale*1.18f.pow(-change.scrollDelta.y)).coerceIn(1f,8f)
                val focus=change.position-Offset(size.width/2f,size.height/2f)
                val pos=focus+(pan-focus)*(next/scale)
                val x=size.width*(next-1)/2
                val y=size.height*(next-1)/2
                pan=Offset(pos.x.coerceIn(-x,x),pos.y.coerceIn(-y,y))
                scale=next
                change.consume()
            }
        }
    }.pointerInput(bitmap) {
        detectTapGestures(onDoubleTap={ scale=if(scale>1f) 1f else 2f; pan=Offset.Zero })
    }.pointerInput(bitmap) {
        detectTransformGestures { center, move, zoom, _ ->
            val next=(scale*zoom).coerceIn(1f,8f)
            val focus=center-Offset(size.width/2f,size.height/2f)
            val pos=focus+(pan-focus)*(next/scale)+move
            val maxX=size.width*(next-1)/2
            val maxY=size.height*(next-1)/2
            pan=Offset(pos.x.coerceIn(-maxX,maxX),pos.y.coerceIn(-maxY,maxY))
            scale=next
        }
    }) {
        Image(bitmap.asImageBitmap(),"Latest image",Modifier.fillMaxSize().graphicsLayer {
            translationX=pan.x;translationY=pan.y;scaleX=scale;scaleY=scale
        })
    }
}

@Composable
internal fun ManageWorkflow(entry:String,vm:StudioEngine,close:()->Unit) {
    var name by remember { mutableStateOf(entry) }
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest=close,title={Text(if(deleting) "Delete workflow?" else "Manage workflow")},text={
        Column {
            if(deleting) Text("Delete “$entry” from Studio? This cannot be undone.")
            else {
                OutlinedTextField(name,{name=it.take(64)},singleLine=true,label={Text("Name")})
                TextButton(onClick={deleting=true;error=""}) { Text("Delete…",color=MaterialTheme.colorScheme.error) }
            }
            if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
        }
    },dismissButton={ TextButton(onClick=close) {Text("Cancel")} },
    confirmButton={ TextButton(enabled=deleting || (name.isNotBlank() && name.trim()!=entry),onClick={
        try {
            if(deleting) vm.library.delete(entry) else vm.library.rename(entry,name.trim())
            close()
        } catch(e:Exception) { error=e.message ?: "Cannot change workflow" }
    }) {Text(if(deleting) "Delete" else "Rename")} })
}

internal enum class NodeAction(val label:String,val pathData:String) {
    LOCK("Lock","M5 10H19V21H5Z M8 10V7a4 4 0 0 1 8 0v3 M12 14v3"),
    UNLOCK("Unlock","M5 10H19V21H5Z M8 10V7a4 4 0 0 1 8 0 M12 14v3"),
    COLLAPSE("Collapse","M6 4l6 6 6-6 M6 20l6-6 6 6"),
    EXPAND("Expand","M6 9l6-6 6 6 M6 15l6 6 6-6"),
    COPY("Copy","M9 9h12v12H9Z M5 15H3V3h12v2"),
    DUPLICATE("Duplicate","M7 7h14v14H7Z M3 16V3h13 M11 14h6 M14 11v6"),
    BYPASS("Bypass","M21 12a9 9 0 1 1 -18 0a9 9 0 1 1 18 0 M6 18L18 6"),
    ENABLE("Enable","M21 12a9 9 0 1 1 -18 0a9 9 0 1 1 18 0 M8 12l3 3 5-6"),
    RESET("Reset size","M3 10V4h6 M15 4h6v6 M21 14v6h-6 M9 20H3v-6"),
    DELETE("Delete","M3 6h18 M9 6V3h6v3 M5 6l1 15h12l1-15 M10 10v7 M14 10v7"),
    CLOSE("Close","M6 6l12 12 M18 6L6 18")
}

internal fun StudioGraph.nodeActions(n:StudioNode):List<NodeAction> = buildList {
    add(if(n.pinned)NodeAction.UNLOCK else NodeAction.LOCK)
    add(if(n.collapsed)NodeAction.EXPAND else NodeAction.COLLAPSE)
    add(NodeAction.COPY)
    add(NodeAction.DUPLICATE)
    if(canBypass(n))add(if(n.bypassed)NodeAction.ENABLE else NodeAction.BYPASS)
    if(!n.pinned && (n.width!=260f || n.extra!=0f))add(NodeAction.RESET)
    add(NodeAction.DELETE)
}

@Composable
private fun ActionGlyph(action:NodeAction,tint:Color) {
    val path=remember(action){PathParser().parsePathString(action.pathData).toPath()}
    Canvas(Modifier.size(18.dp)) {
        scale(size.width/24f,pivot=Offset.Zero){
            drawPath(path,tint,style=Stroke(1.85f,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    }
}

@Composable
internal fun NodeActions(vm:StudioEngine,n:StudioNode,close:()->Unit) {
    fun invokeAction(action:NodeAction) {
        try {
            when(action) {
                NodeAction.LOCK,NodeAction.UNLOCK -> vm.change(vm.graph.pin(setOf(n.id),!n.pinned))
                NodeAction.COPY -> { Lab.clip.clear(); Lab.clip.add(n) }
                NodeAction.EXPAND,NodeAction.COLLAPSE -> vm.change(vm.graph.replace(n.copy(collapsed=!n.collapsed)))
                NodeAction.BYPASS,NodeAction.ENABLE -> vm.change(vm.graph.toggleBypass(n.id))
                NodeAction.DUPLICATE -> vm.change(vm.graph.duplicate(n.id))
                NodeAction.RESET -> vm.change(vm.graph.replace(n.copy(width=260f,extra=0f)))
                NodeAction.DELETE -> vm.change(vm.graph.remove(n.id))
                NodeAction.CLOSE -> Unit
            }
        } catch(e:Exception) {vm.notice=e.message}
        close()
    }
    val actions=vm.graph.nodeActions(n)
    val colors=MaterialTheme.colorScheme
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.padding(horizontal=12.dp,vertical=8.dp).widthIn(max=296.dp).fillMaxWidth(),
            shape=RoundedCornerShape(16.dp),color=colors.surfaceContainerHigh,contentColor=colors.onSurface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start=16.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.size(8.dp).background(Color(StudioCanvas.color(n.kind.output)),CircleShape))
                    Spacer(Modifier.width(9.dp))
                    Text(n.title,Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=16.sp,
                        lineHeight=20.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text("#"+n.id,Modifier.padding(start=6.dp),color=colors.onSurfaceVariant,fontSize=12.sp)
                    IconButton(onClick=close,modifier=Modifier.semantics{contentDescription="Close node menu"}){
                        ActionGlyph(NodeAction.CLOSE,colors.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color=colors.outlineVariant.copy(alpha=.65f))
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f,fill=false)){
                    val columns=if(maxWidth.value/LocalDensity.current.fontScale>=256f)2 else 1
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal=4.dp,vertical=3.dp)){
                        for(row in actions.chunked(columns)){
                            if(NodeAction.DELETE in row)
                                HorizontalDivider(Modifier.padding(horizontal=10.dp),color=colors.outlineVariant.copy(alpha=.5f))
                            Row(Modifier.fillMaxWidth()){
                                for(action in row){
                                    val danger=action==NodeAction.DELETE
                                    val hint=when(action){
                                        NodeAction.LOCK,NodeAction.UNLOCK -> action.label+" position"
                                        NodeAction.BYPASS,NodeAction.ENABLE -> if(n.kind==StudioType.LORA)action.label+" LoRA" else action.label
                                        else -> action.label
                                    }
                                    Row(Modifier.weight(1f).heightIn(min=48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(role=Role.Button,onClickLabel=hint){invokeAction(action)}
                                        .padding(horizontal=12.dp,vertical=6.dp),
                                        verticalAlignment=Alignment.CenterVertically){
                                        ActionGlyph(action,if(danger)colors.error else colors.primary)
                                        Spacer(Modifier.width(9.dp))
                                        Text(action.label,color=if(danger)colors.error else colors.onSurface,
                                            fontSize=14.sp,lineHeight=18.sp,fontWeight=FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatsStrip(vm:StudioEngine) {
    val stats by produceState<StudioStats?>(null,vm.releasing,vm.busy) {
        while (true) {
            value=withContext(Dispatchers.IO) { runCatching { StudioStats.read(vm.getApplication()) }.getOrNull() }
            delay(2000)
        }
    }
    stats?.let { s ->
        Text("RAM %.1f GiB free   ·   %s   ·   %s   ·   %s".format(s.mb/1024.0,s.temperature,s.thermal,s.engine),
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp,vertical=3.dp),
            fontSize=11.sp,color=Color(0xffc4ccd8),maxLines=1)
    }
}

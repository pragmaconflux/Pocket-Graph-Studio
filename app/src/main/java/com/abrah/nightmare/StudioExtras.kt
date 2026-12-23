package com.abrah.nightmare

import android.graphics.Bitmap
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

@Composable
internal fun NodeActions(vm:StudioEngine,n:StudioNode,close:()->Unit) {
    AlertDialog(onDismissRequest=close,title={Text("#${n.id}  ${n.title}")},text={
        Column {
            fun change(block:()->StudioGraph) {
                try { vm.change(block()) } catch(e:Exception) {vm.notice=e.message}
                close()
            }
            TextButton(onClick={Lab.clip.clear();Lab.clip.add(n);close()}) {Text("Copy")}
            TextButton(onClick={change {vm.graph.replace(n.copy(collapsed=!n.collapsed))}}) { Text(if(n.collapsed) "Expand" else "Collapse") }
            TextButton(onClick={change {vm.graph.duplicate(n.id)}}) { Text("Duplicate") }
            TextButton(onClick={change {vm.graph.replace(n.copy(width=260f,extra=0f))}}) { Text("Reset size") }
            TextButton(onClick={change {vm.graph.remove(n.id)}}) { Text("Delete",color=MaterialTheme.colorScheme.error) }
        }
    },confirmButton={TextButton(onClick=close) { Text("Close") }})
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

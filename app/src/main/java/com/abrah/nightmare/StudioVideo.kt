package com.abrah.nightmare

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun publishClip(app:Context,file:File,prefix:String):Uri {
    check(file.length()>0) { "Empty video" }
    val cr=app.contentResolver
    val values=ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME,"$prefix-${System.currentTimeMillis()}.mp4")
        put(MediaStore.MediaColumns.MIME_TYPE,"video/mp4")
        put(MediaStore.MediaColumns.RELATIVE_PATH,"Movies/PocketGraphStudio")
        put(MediaStore.MediaColumns.IS_PENDING,1)
    }
    val target=checkNotNull(cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values))
    try {
        checkNotNull(cr.openOutputStream(target)).use { out -> file.inputStream().use { it.copyTo(out) } }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING,0)
        check(cr.update(target,values,null,null)>0)
        return target
    } catch(e:Exception) { cr.delete(target,null,null); throw e }
}

@Composable
internal fun WorkflowTabs(vm:StudioEngine) {
    val active=vm.graph.video
    val enabled=!vm.busy && !vm.importing && !vm.releasing
    Row(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,bottom=6.dp)
        .clip(RoundedCornerShape(10.dp)).background(Color(0xff141519)).padding(3.dp).selectableGroup()) {
        for(video in listOf(false,true)) {
            val current=active==video
            Box(Modifier.weight(1f).heightIn(min=42.dp).clip(RoundedCornerShape(8.dp))
                .background(if(current) Color(0xff324563) else Color.Transparent)
                .selectable(current,role=Role.Tab,enabled=enabled,onClick={vm.switchTo(video)}),
                contentAlignment=Alignment.Center) {
                Text(if(video) "Image to Video" else "Text to Image",fontSize=14.sp,
                    color=if(current) Color.White else if(enabled) Color(0xffbccce1) else Color(0xff90939b))
            }
        }
    }
}

internal fun photoLabel(source:String) = if(source.startsWith("content://")) "Selected image" else source

@Composable
internal fun rememberPhotos(graph:StudioGraph):Map<String,Bitmap> {
    val ctx=LocalContext.current
    val sources=graph.nodes.filter { it.kind==StudioType.PHOTO }.map { it.value("source") }
        .distinct().filter { it.startsWith("content://") }
    return produceState<Map<String,Bitmap>>(emptyMap(),sources) {
        value=withContext(Dispatchers.IO) {
            sources.mapNotNull { source ->
                try {
                    val image=ImageDecoder.createSource(ctx.contentResolver,Uri.parse(source))
                    val thumb=ImageDecoder.decodeBitmap(image) { decoder,info,_ ->
                        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetSampleSize((maxOf(info.size.width,info.size.height)/240).coerceAtLeast(1))
                    }
                    source to thumb
                } catch(_:Exception) { null }
            }.toMap()
        }
    }.value
}

@Composable
internal fun ClipResult(uri:Uri,modifier:Modifier) {
    var failed by remember(uri) { mutableStateOf(false) }
    Box(modifier,contentAlignment=Alignment.Center) {
        if(failed) Text("Video unavailable. Check Movies/PocketGraphStudio.",color=Color.White)
        else key(uri) {
            AndroidView(factory={ context ->
                VideoView(context).apply {
                    setMediaController(MediaController(context).also { it.setAnchorView(this) })
                    setOnErrorListener { _,_,_ -> failed=true; true }
                    setOnPreparedListener { it.isLooping=true; start() }
                    setVideoURI(uri)
                }
            },modifier=Modifier.fillMaxSize(),onRelease={it.stopPlayback()},onReset=null)
        }
    }
}

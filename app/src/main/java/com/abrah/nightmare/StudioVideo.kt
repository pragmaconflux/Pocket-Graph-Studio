package com.abrah.nightmare

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

internal fun publishClip(app:Context,file:File) {
    check(file.length()>0) { "Empty video" }
    val cr=app.contentResolver
    val values=ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME,"Studio-${System.currentTimeMillis()}.mp4")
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
    } catch(e:Exception) { cr.delete(target,null,null); throw e }
}

@Composable
internal fun StudioVideo(vm:StudioEngine,close:()->Unit) {
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    var prompt by rememberSaveable { mutableStateOf("Slow natural movement, steady camera") }
    var seconds by rememberSaveable { mutableStateOf("1") }
    var shape by rememberSaveable { mutableStateOf("320x320") }
    val folder=rememberLauncherForActivityResult(OpenDocumentTree()) { if(it!=null) vm.importWan(it) }
    val pick=rememberLauncherForActivityResult(OpenDocument()) { if(it!=null) photo=it }
    AlertDialog(onDismissRequest=close,title={Text("Image to video")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("Experimental · Wan 2.2 Turbo, 4 steps, seed 42. Start with one second. Keep Studio open. Rendering can take minutes.")
            if(!vm.videoReady) {
                Text("Select the separate WAN-Video folder. Allow at least 7 GB free for the private copy.")
                Button(enabled=!vm.importing,onClick={folder.launch(null)}) { Text(if(vm.importing) "Importing…" else "Import WAN-Video") }
                Text(vm.importLabel)
            } else {
                Text(if(photo!=null) "Using selected image" else if(vm.preview!=null) "Using latest Studio image" else "Select a starting image")
                OutlinedButton(onClick={pick.launch(arrayOf("image/*"))}) { Text("Choose image…") }
                if(photo!=null && vm.preview!=null) TextButton(onClick={photo=null}) { Text("Use latest result") }
                OutlinedTextField(prompt,{prompt=it},label={Text("Motion prompt")},maxLines=5)
                StudioChoice("Size",shape,listOf("320x320","320x512","512x320","480x832","832x480")) {shape=it}
                StudioChoice("Seconds",seconds,listOf("1","2","3")) {seconds=it}
                Text("Output in Movies/PocketGraphStudio")
            }
        }
    },dismissButton={TextButton(onClick=close){Text("Close")}},confirmButton={
        if(vm.videoReady) Button(enabled=!vm.busy && !vm.importing && prompt.isNotBlank() && (photo!=null || vm.preview!=null),onClick={
            vm.animate(photo,prompt,seconds.toInt(),shape.substringBefore('x').toInt(),shape.substringAfter('x').toInt())
            close()
        }) { Text("Generate") }
    })
}

package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val quiet=Color(0xffc4ccd8)
private val tile=StudioChrome.well

private fun picture(f:File)=File(f.parent,f.nameWithoutExtension+".jpg")

@Composable private fun loaded(f:File?,sample:Int):Bitmap? {
    val result by produceState<Bitmap?>(null,f,sample) {
        value=if(f==null)null else withContext(Dispatchers.IO){
            BitmapFactory.decodeFile(f.path,BitmapFactory.Options().apply{inSampleSize=sample})
        }
    }
    return result
}

/** Opens the pictures made before. Shows the newest one. */
@Composable internal fun HistoryButton(vm:StudioEngine,modifier:Modifier,wide:Boolean) {
    val newest by produceState<File?>(null,vm.savedImage,vm.busy,vm.panel) {
        // A new picture is written just after its render ends, so look twice.
        repeat(2) {
            value=withContext(Dispatchers.IO){runCatching{Lab.entries().firstOrNull{picture(it).isFile}?.let(::picture)}.getOrNull()}
            delay(1000)
        }
    }
    val bitmap=loaded(newest,8)
    @Composable fun art(size:Int) {
        if(bitmap!=null)Image(bitmap.asImageBitmap(),null,Modifier.size(size.dp).clip(RoundedCornerShape(5.dp)),contentScale=ContentScale.Crop)
        else Icon(painterResource(R.drawable.ic_gallery),null,Modifier.size(size.dp),tint=quiet)
    }
    Surface(onClick={vm.panel="History"},modifier=modifier.semantics{contentDescription="History of saved pictures"},
        shape=RoundedCornerShape(12.dp),color=Color(0xff2a2e36),contentColor=Color.White) {
        if(wide)Row(Modifier.padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            art(26)
            Text("History",fontSize=14.sp,maxLines=1)
        } else Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            art(26)
            Text("History",fontSize=11.sp,lineHeight=14.sp,maxLines=1)
        }
    }
}

/** Saved pictures, newest first. Tap one to see it large and reopen its workflow. */
@Composable internal fun History(vm:StudioEngine) {
    val prefs=Lab.prefs()
    val timeline=vm.panel=="Generation timeline"
    val entries=remember{Lab.entries().toList()}
    var query by remember{mutableStateOf("")}
    val matches by produceState<Set<File>?>(null,entries,query){
        value=null
        if(query.isNotBlank()){
            delay(250)
            value=withContext(Dispatchers.IO){entries.filter{file->
                ensureActive()
                file.name.contains(query,true) || runCatching{
                    val g=StudioGraph.read(file.readText())
                    g.title().contains(query,true) || g.nodes.any{n->
                        n.kind in listOf(StudioType.TEXT,StudioType.ADVANCED,StudioType.SAMPLE) &&
                            n.params.values.any{it.contains(query,true)}
                    }
                }.getOrDefault(false)
            }.toSet()}
        }
    }
    val scope=rememberCoroutineScope()
    var stars by remember{mutableStateOf(entries.filter{prefs.getBoolean("star-"+it.name,false)}.toSet())}
    var only by remember{mutableStateOf(false)}
    var comparing by remember{mutableStateOf(false)}
    var pair by remember{mutableStateOf(emptyList<File>())}
    var open by remember{mutableStateOf<File?>(null)}
    var count by remember(only){mutableIntStateOf(18)}
    if(entries.isEmpty()) {
        Note("No pictures yet. Tap Generate. Each picture you save appears here.")
        return
    }
    Tools {
        Tool(if(timeline)"Grid" else "Timeline"){vm.panel=if(timeline)"History" else "Generation timeline"}
        Tool("★ Favorites",on=only){only=!only}
        Tool("Compare two",on=comparing){comparing=!comparing;pair=emptyList()}
    }
    if(comparing) {
        if(pair.size==2)key(pair){Compare(pair[0],pair[1])}
        else Note(if(pair.isEmpty())"Tap two pictures to compare them." else "Tap one more picture.")
    }
    OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("Search title, prompt or seed")})
    val shown=entries.filter{(!only || it in stars) && (query.isBlank() || matches?.contains(it)==true)}
    if(query.isNotBlank() && matches==null)Note("Searching…") else if(shown.isEmpty())Note("No matching pictures.")
    val columns=if(LocalConfiguration.current.screenWidthDp>=600)4 else 3
    if(timeline)shown.take(count).forEach{f->key(f){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            PictureTile(f,f in stars,pair.indexOf(f),Modifier.width(86.dp)){
                if(comparing)pair=if(f in pair)pair-f else (pair+f).takeLast(2) else open=f
            }
            Column(Modifier.weight(1f).padding(start=10.dp)){
                Note(savedAt(f.name))
                Tool("Branch workflow"){scope.launch{
                    try{
                        val g=withContext(Dispatchers.IO){StudioGraph.read(f.readText())}
                        vm.openBranch(g,"Branch "+g.title())
                    }catch(e:Exception){vm.notice="Unable to read this workflow."}
                }}
            }
        }
    }} else shown.take(count).chunked(columns).forEach { row ->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            row.forEach { f -> key(f) {
                PictureTile(f,f in stars,pair.indexOf(f),Modifier.weight(1f)) {
                    if(comparing)pair=if(f in pair)pair-f else (pair+f).takeLast(2) else open=f
                }
            } }
            repeat(columns-row.size){Spacer(Modifier.weight(1f))}
        }
    }
    if(count<shown.size)TextButton(onClick={count+=18}){Text("Show more")}
    Note("Keeps your last 40 saved pictures, plus every favorite. The full-size originals stay in Pictures/PocketGraphStudio.")
    open?.let { f ->
        PictureDetails(vm,f,f in stars,{
            stars=if(f in stars)stars-f else stars+f
            prefs.edit().putBoolean("star-"+f.name,f in stars).apply()
        }){open=null}
    }
}

@Composable private fun PictureTile(f:File,star:Boolean,letter:Int,modifier:Modifier,click:()->Unit) {
    val bitmap=loaded(remember(f){picture(f)},2)
    val title by produceState("",f) {
        value=withContext(Dispatchers.IO){runCatching{StudioGraph.read(f.readText()).title()}.getOrDefault("")}
    }
    val time=remember(f){savedAt(f.name)}
    Column(modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick=click)
        .clearAndSetSemantics{contentDescription="$title, $time"+if(star)", favorite" else "";role=Role.Button;selected=letter>=0;onClick{click();true}}) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(tile)
            .then(if(letter>=0)Modifier.border(2.dp,MaterialTheme.colorScheme.primary,RoundedCornerShape(8.dp)) else Modifier)) {
            if(bitmap!=null)Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
            val badge=listOfNotNull(if(letter>=0)"AB"[letter].toString() else null,if(star)"★" else null).joinToString(" ")
            if(badge.isNotEmpty())Text(badge,Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0xb3000000),RoundedCornerShape(6.dp)).padding(horizontal=6.dp),
                fontSize=13.sp,color=Color.White)
        }
        Text(title,Modifier.padding(top=3.dp),fontSize=12.sp,lineHeight=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(time,Modifier.padding(bottom=4.dp),fontSize=11.sp,lineHeight=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=quiet)
    }
}

@Composable private fun PictureDetails(vm:StudioEngine,f:File,star:Boolean,favorite:()->Unit,close:()->Unit) {
    val bitmap=loaded(remember(f){picture(f)},1)
    val words by produceState("" to "",f) {
        value=withContext(Dispatchers.IO){runCatching{StudioGraph.read(f.readText()).let{it.title() to pictureFacts(it)}}.getOrDefault("" to "")}
    }
    val scope=rememberCoroutineScope()
    val ctx=androidx.compose.ui.platform.LocalContext.current
    val uri=remember(f){Lab.prefs().getString("original-"+f.nameWithoutExtension,null)}
    var pending by remember{mutableStateOf(false)}
    PopupCard(close,640) {
        Text(words.first.ifBlank{"Picture"},fontSize=18.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
        if(bitmap!=null)ZoomResult(bitmap,Modifier.weight(1f,false).fillMaxWidth().aspectRatio(bitmap.width/bitmap.height.toFloat()).clip(RoundedCornerShape(8.dp)))
        Note(listOf(savedAt(f.name),words.second).filter{it.isNotBlank()}.joinToString("  ·  "))
        if(uri!=null)Tools{
            for(t in listOf(StudioTemplate.PHOTO,StudioTemplate.PAINT,StudioTemplate.EXTEND))Tool(t.label,enabled=!pending){
                pending=true
                scope.launch{
                    try{
                        val g=withContext(Dispatchers.IO){t.create(importPhoto(ctx,android.net.Uri.parse(uri)))}
                        vm.openBranch(g,t.label)
                    }catch(e:Exception){vm.notice="Could not read the original. Select a local image using Templates."}
                    finally{pending=false}
                }
            }
        }
        Footer({TextButton(onClick=favorite){Text(if(star)"★ Favorite" else "☆ Favorite")}}) {
            TextButton(onClick=close){Text("Close")}
            Button(onClick={
                try{val g=StudioGraph.read(f.readText());vm.openTab(g,g.title(),g)}
                catch(e:Exception){vm.notice=e.message}
                vm.panel=""
            }){Text("Open workflow")}
        }
    }
}

@Composable private fun Compare(first:File,second:File) {
    val a=loaded(remember(first){picture(first)},1)
    val b=loaded(remember(second){picture(second)},1)
    var pos by remember{mutableFloatStateOf(.5f)}
    if(a==null || b==null)return
    Box(Modifier.fillMaxWidth().aspectRatio(1.35f).pointerInput(Unit) {
        detectHorizontalDragGestures { change,_ -> pos=(change.position.x/size.width).coerceIn(0f,1f) }
    }) {
        Image(b.asImageBitmap(),"Picture B",Modifier.fillMaxSize())
        Image(a.asImageBitmap(),"Picture A",Modifier.fillMaxSize().drawWithContent {
            clipRect(right=size.width*pos){this@drawWithContent.drawContent()}
            drawLine(Color.White,Offset(size.width*pos,0f),Offset(size.width*pos,size.height),2.dp.toPx())
        })
    }
    Slider(pos,{pos=it})
    Note("A is on the left, B on the right. Drag to compare.")
}

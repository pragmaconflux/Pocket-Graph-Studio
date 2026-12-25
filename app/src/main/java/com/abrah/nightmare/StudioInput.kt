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

import android.util.JsonReader
import java.text.Normalizer
import java.lang.ref.SoftReference
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange

internal object StudioTokens {
    @Synchronized fun count(c:Context,text:String)=StudioNative.count(c,text)
}

@Composable internal fun PromptMeter(text:String,vm:StudioEngine){
    val ctx=LocalContext.current
    val classic=vm.graph.nodes.any{it.kind==StudioType.MODEL && StudioNative.classic(it.params["model"])}
    val count by produceState<Int?>(null,text,vm.busy,classic){
        value=null
        delay(650)
        if(!vm.busy && !classic)value=withContext(Dispatchers.IO){runCatching{StudioTokens.count(ctx,text)}.getOrNull()}
    }
    val warning=StudioPrompt.warning(count?:0)
    val caption=when{
        classic->"Checkpoint CLIP"
        vm.busy->"Count after render"
        count==null->"Qwen token count pending or unavailable"
        else->"$count / ${StudioPrompt.TOKENS} tokens incl. template"
    }
    Text("$caption · ${text.length} / ${StudioPrompt.CHARACTERS} characters",fontSize=12.sp,
        color=if(warning.isEmpty())MaterialTheme.colorScheme.onSurface else Color(0xffffbd86))
    if(warning.isNotEmpty())Text(warning,color=Color(0xffffbd86),fontSize=12.sp)
}

@Composable internal fun PromptInput(text:String,vm:StudioEngine,onText:(String)->Unit){
    val ctx=LocalContext.current
    var input by remember{mutableStateOf(TextFieldValue(text))}
    LaunchedEffect(text){if(input.text!=text)input=TextFieldValue(text,TextRange(text.length))}
    var overflow by remember{mutableStateOf(false)}
    fun accept(next:TextFieldValue){
        overflow=next.text.length>StudioPrompt.CHARACTERS
        if(!overflow){input=next;onText(next.text)}
    }
    fun appendText(next:String)=accept(TextFieldValue(next,TextRange(next.length)))
    var ideas by remember(text){mutableStateOf<List<String>>(emptyList())}
    var thinking by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    var power by remember{mutableFloatStateOf(1.2f)}
    var more by remember{mutableStateOf(false)}
    OutlinedTextField(input,{accept(it)},modifier=Modifier.fillMaxWidth(),minLines=6,maxLines=16,label={Text("Prompt")},isError=overflow)
    if(overflow)Text(StudioPrompt.TOO_LONG,color=MaterialTheme.colorScheme.error)
    PromptMeter(input.text,vm)
    PromptHistory(input.text,::appendText)
    var rewrite by remember(text){mutableStateOf<String?>(null)}
    var rewriteRange by remember{mutableStateOf(TextRange.Zero)}
    Row(verticalAlignment=Alignment.CenterVertically){
        TextButton(enabled=text.isNotBlank() && !thinking && !vm.busy,onClick={
            val original=input.text
            val r=input.selection.let{if(it.collapsed)TextRange(0,original.length) else it}
            rewrite=null
            thinking=true
            scope.launch{
                try{
                    val candidate=withContext(Dispatchers.Default){StudioWriter.suggest(ctx,original.substring(r.min,r.max))}
                    if(input.text==original){rewriteRange=r;rewrite=candidate}
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(e:Exception){vm.notice=if(e is IllegalArgumentException)e.message else "Offline rewrite failed. Try a short selection."}
                finally{thinking=false}
            }
        }){Text(if(thinking)"Working…" else if(input.selection.collapsed)"AI rewrite" else "Rewrite selection")}
        if(!input.selection.collapsed)TextButton(onClick={
            val r=input.selection
            val phrase=text.substring(r.min,r.max).trim()
            if(phrase.isNotEmpty())appendText(phrase+", "+text.removeRange(r.min,r.max).trimStart(' ',','))
        }){Text("Move to front")}
    }
    rewrite?.let{candidate->
        Text(candidate)
        Row{
            TextButton(onClick={appendText(text.replaceRange(rewriteRange.min,rewriteRange.max,candidate));rewrite=null}){Text("Use rewrite")}
            TextButton(onClick={rewrite=null}){Text("Discard")}
        }
    }
    Row(verticalAlignment=Alignment.CenterVertically){
        TextButton(enabled=text.isNotBlank() && !thinking && !vm.busy,onClick={
            val original=text
            thinking=true
            scope.launch{
                try{val found=withContext(Dispatchers.Default){StudioNeural.suggest(ctx,original)}
                    if(input.text==original)ideas=found
                }catch(e:Exception){vm.notice="No offline suggestions available."}finally{thinking=false}
            }
        }){Text(if(thinking)"Matching…" else "Offline AI suggestions")}
        TextButton(onClick={more=!more}){Text(if(more)"Hide helper" else "Prompt helper")}
    }
    for(idea in ideas) OutlinedButton(onClick={appendText(text.trimEnd()+", "+idea)}){
        Text("+ "+idea)
    }
    if(more){
        val selected=input.selection
        val start=selected.min;val end=selected.max
        Text("Select words to weight them. Choices like {dawn|dusk} follow the seed. Braces with no | stay as written.",fontSize=13.sp)
        Row(verticalAlignment=Alignment.CenterVertically){
            Slider(power,{power=it},Modifier.weight(1f),valueRange=.1f..2f,steps=18)
            val amount="%.1f".format(java.util.Locale.ROOT,power)
            TextButton(enabled=start<end && end<=text.length,onClick={
                val next=text.replaceRange(start,end,"("+text.substring(start,end)+":"+amount+")")
                appendText(next)
            }){ Text("Weight "+amount) }
        }
        vm.graph.nodes.filter{it.kind==StudioType.LORA && !it.bypassed}.forEach{n->
            val trigger=vm.options.getString("trigger-"+n.value("lora"),"").orEmpty()
            if(trigger.isNotBlank() && !text.contains(trigger)) TextButton(onClick={appendText(listOf(text,trigger).filter{it.isNotBlank()}.joinToString(", "))}){Text("Append · "+trigger)}
        }
        val prefs=ctx.getSharedPreferences("studio-prompt-presets",0)
        val names=prefs.all.keys.sorted()
        if(names.isNotEmpty())StudioChoice("Append fragment","Select",names){name->
            appendText(listOf(text,prefs.getString(name,"").orEmpty()).filter{it.isNotBlank()}.joinToString(", "))
        }
        var enabled by remember{mutableStateOf(listOf<String>())}
        Text("Offline suggestions · tap to append",fontSize=13.sp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for(phrase in listOf("soft side lighting","natural texture","shallow depth of field","clean background","balanced composition"))
                TextButton(onClick={appendText(listOf(text.trim(),phrase).filter{it.isNotEmpty()}.joinToString(", "))}){Text(phrase)}
        }
    }
}
@Composable internal fun PhotoPicker(key:String,preview:Boolean=true,change:(String)->Unit){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var reading by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val open=rememberLauncherForActivityResult(OpenDocument()){uri->if(uri!=null)scope.launch{
        reading=true
        try{ change(withContext(Dispatchers.IO){ importPhoto(c,uri) });error="" }
        catch(e:Exception){error="Choose a local JPEG, PNG or WebP."}finally{reading=false}
    }}
    val image by produceState<android.graphics.Bitmap?>(null,key){
        value=if(!preview)null else withContext(Dispatchers.IO){runCatching{ BitmapFactory.decodeFile(imageFile(c,key).path,BitmapFactory.Options().apply{inSampleSize=2}) }.getOrNull()}
    }
    image?.let{Image(it.asImageBitmap(),"Input photo",Modifier.fillMaxWidth().heightIn(max=220.dp))}
    Button(enabled=!reading,onClick={open.launch(arrayOf("image/*"))}){Text(if(reading)"Reading…" else "Choose photo")}
    Text(error.ifBlank{"A local copy up to 2048 px stays on this device."},fontSize=12.sp)
}

@Composable internal fun PaintMask(vm:StudioEngine,raw:String,reference:android.graphics.Bitmap?=null,edit:(String)->Unit){
    val c=LocalContext.current
    val photo=vm.graph.nodes.firstOrNull{it.kind==StudioType.PHOTO}
    val b=reference?:remember(photo,vm.preview){photo?.let{runCatching{readPhoto(c,it)}.getOrNull()}?:vm.preview}
    if(b==null){Text("Run the first pass or choose a Load Image photo before painting.");return}
    var erase by remember{mutableStateOf(false)}
    var brush by remember{mutableFloatStateOf(700f)}
    var shape by remember{mutableStateOf("")}
    val redo=remember{mutableStateListOf<String>()}
    Row{
        for((id,label) in listOf("" to "Brush","R" to "Box","O" to "Oval")){
            TextButton(onClick={shape=id},enabled=shape!=id){Text(label)}
        }
    }
    var points by remember{mutableStateOf("")}
    Box(Modifier.fillMaxWidth().heightIn(max=320.dp).aspectRatio(b.width.toFloat()/b.height).background(Color.Black)){
        Image(b.asImageBitmap(),"Mask background",Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.FillBounds)
        val mask=remember(raw,points){
            val f=560f/maxOf(b.width,b.height)
            runCatching{strokeMask(listOf(raw,points).filter{it.isNotBlank()}.joinToString(";"),maxOf(1,(b.width*f).toInt()),maxOf(1,(b.height*f).toInt()))}.getOrNull()
        }
        mask?.let {Image(it.asImageBitmap(),"Region to redraw",Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.FillBounds,alpha=.52f,colorFilter=ColorFilter.tint(Color.Cyan))}
        Box(Modifier.fillMaxSize().pointerInput(brush,raw,erase,shape){
            fun xy(p:Offset)=","+(p.x/size.width*10000).toInt().coerceIn(0,10000)+","+(p.y/size.height*10000).toInt().coerceIn(0,10000)
            awaitEachGesture{
                val down=awaitFirstDown();down.consume()
                val start=(if(erase)"-" else "")+shape+brush.toInt().toString()+xy(down.position)
                points=start
                do {
                    val m=awaitPointerEvent().changes.first()
                    if(shape!="")points=start+xy(m.position) else if(m.pressed && points.length+raw.length<30000)points+=xy(m.position)
                    m.consume()
                }while(m.pressed)
                if(raw.length+points.length<30000){redo.clear();edit(listOf(raw,points).filter{it.isNotBlank()}.joinToString(";"))}
                points=""
            }
        })
    }
    Row(verticalAlignment=Alignment.CenterVertically){
        Text(if(erase)"Erase mask" else "Paint mask",Modifier.weight(1f))
        TextButton(onClick={erase=!erase}){Text(if(erase)"Switch to brush" else "Use eraser")}
    }
    Row(verticalAlignment=Alignment.CenterVertically){
        if(shape==""){
            Text("%.1f%%".format(brush/100f))
            Slider(brush,{brush=it},Modifier.weight(1f),valueRange=100f..2500f)
        }
    }
    Row{
        TextButton(enabled=raw.isNotEmpty(),onClick={redo.add(raw);edit(raw.substringBeforeLast(';',""))}){Text("Undo")}
        TextButton(enabled=redo.isNotEmpty(),onClick={edit(redo.removeAt(redo.lastIndex))}){Text("Redo")}
        TextButton(onClick={redo.clear();edit("")}){Text("Clear")}
    }
}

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
import androidx.compose.ui.input.pointer.PointerType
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
        count==null->"Token count pending"
        else->"$count / ${StudioPrompt.TOKENS} tokens"
    }
    Text("$caption · ${text.length} / ${StudioPrompt.CHARACTERS} chars",fontSize=12.sp,lineHeight=16.sp,
        color=if(warning.isEmpty())MaterialTheme.colorScheme.onSurface else Color(0xffffbd86))
    if(warning.isNotEmpty())Text(warning,color=Color(0xffffbd86),fontSize=12.sp)
}

@Composable internal fun PromptInput(text:String,vm:StudioEngine,extra:@Composable ()->Unit={},onText:(String)->Unit){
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
    var panel by remember{mutableStateOf("")}
    OutlinedTextField(input,{accept(it)},modifier=Modifier.fillMaxWidth(),minLines=5,maxLines=16,label={Text("Prompt")},isError=overflow)
    if(overflow)Text(StudioPrompt.TOO_LONG,color=MaterialTheme.colorScheme.error)
    PromptMeter(input.text,vm)
    Completion(vm,input.text,::appendText)
    var rewrite by remember(text){mutableStateOf<String?>(null)}
    var rewriteRange by remember{mutableStateOf(TextRange.Zero)}
    Tools{
        Tool(if(thinking)"Working…" else if(input.selection.collapsed)"AI rewrite" else "Rewrite selection",enabled=text.isNotBlank() && !thinking && !vm.busy){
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
        }
        if(!input.selection.collapsed)Tool("Move to front"){
            val r=input.selection
            val phrase=text.substring(r.min,r.max).trim()
            if(phrase.isNotEmpty())appendText(phrase+", "+text.removeRange(r.min,r.max).trimStart(' ',','))
        }
        Tool("Suggest",enabled=text.isNotBlank() && !thinking && !vm.busy){
            val original=text
            thinking=true
            scope.launch{
                try{val found=withContext(Dispatchers.Default){StudioNeural.suggest(ctx,original)}
                    if(input.text==original)ideas=found
                }catch(e:Exception){vm.notice="No offline suggestions available."}finally{thinking=false}
            }
        }
        Tool("Helper",on=panel=="helper"){panel=if(panel=="helper")"" else "helper"}
        Tool("History & favorites",on=panel=="history"){panel=if(panel=="history")"" else "history"}
        extra()
    }
    rewrite?.let{candidate->
        Surface(color=Color(0xff16171a),shape=RoundedCornerShape(10.dp)){
            Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(candidate,fontSize=14.sp)
                Tools{
                    Tool("Use rewrite",on=true){appendText(text.replaceRange(rewriteRange.min,rewriteRange.max,candidate));rewrite=null}
                    Tool("Discard"){rewrite=null}
                }
            }
        }
    }
    if(ideas.isNotEmpty())Tools{for(idea in ideas)Tool("+ "+idea){appendText(text.trimEnd()+", "+idea)}}
    if(panel=="history")PromptHistory(input.text){appendText(it);panel=""}
    if(panel=="helper"){
        val selected=input.selection
        val start=selected.min;val end=selected.max
        Note("Select words to weight them. Choices like {dawn|dusk} follow the seed. Braces with no | stay as written.")
        Row(verticalAlignment=Alignment.CenterVertically){
            Slider(power,{power=it},Modifier.weight(1f).height(34.dp).padding(end=10.dp),valueRange=.1f..2f,steps=18)
            val amount="%.1f".format(java.util.Locale.ROOT,power)
            Tool("Weight "+amount,enabled=start<end && end<=text.length){
                val next=text.replaceRange(start,end,"("+text.substring(start,end)+":"+amount+")")
                appendText(next)
            }
        }
        vm.graph.nodes.filter{it.kind==StudioType.LORA && !it.bypassed}.forEach{n->
            val trigger=vm.options.getString("trigger-"+n.value("lora"),"").orEmpty()
            val automatic=n.params["trigger"].orEmpty()
            if(automatic.isNotBlank())Note("Added by LoRA #${n.id} · $automatic")
            else if(trigger.isNotBlank() && !text.contains(trigger)) Tool("Append · "+trigger){appendText(listOf(text,trigger).filter{it.isNotBlank()}.joinToString(", "))}
        }
        val prefs=ctx.getSharedPreferences("studio-prompt-presets",0)
        val names=prefs.all.keys.sorted()
        if(names.isNotEmpty())StudioChoice("Append fragment","Select",names){name->
            appendText(listOf(text,prefs.getString(name,"").orEmpty()).filter{it.isNotBlank()}.joinToString(", "))
        }
        Heading("Tap to append")
        Tools{
            for(phrase in listOf("soft side lighting","natural texture","shallow depth of field","clean background","balanced composition"))
                Tool(phrase){appendText(listOf(text.trim(),phrase).filter{it.isNotEmpty()}.joinToString(", "))}
        }
    }
}
@Composable internal fun PhotoPicker(key:String,preview:Boolean=true,busy:(Boolean)->Unit={},extra:@Composable ()->Unit={},change:(String)->Unit){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var reading by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val open=rememberLauncherForActivityResult(OpenDocument()){uri->if(uri!=null)scope.launch{
        reading=true;busy(true)
        try{ change(withContext(Dispatchers.IO){ importPhoto(c,uri) });error="" }
        catch(e:Exception){error="Choose a local JPEG, PNG or WebP."}finally{reading=false;busy(false)}
    }}
    val image by produceState<android.graphics.Bitmap?>(null,key){
        value=if(!preview)null else withContext(Dispatchers.IO){runCatching{ BitmapFactory.decodeFile(imageFile(c,key).path,BitmapFactory.Options().apply{inSampleSize=2}) }.getOrNull()}
    }
    image?.let{Image(it.asImageBitmap(),"Input photo",Modifier.fillMaxWidth().heightIn(max=220.dp))}
    Tools{
        Tool(if(reading)"Reading…" else if(key.isBlank())"Choose photo" else "Replace photo",enabled=!reading,on=key.isBlank()){open.launch(arrayOf("image/*"))}
        extra()
    }
    if(error.isNotBlank())Note(error,MaterialTheme.colorScheme.error) else Note("A local copy up to 2048 px stays on this device.")
}

@Composable internal fun PaintMask(vm:StudioEngine,raw:String,source:Int?,edit:(String)->Unit){
    val c=LocalContext.current
    val photo=vm.graph.index[source]?.takeIf{it.kind==StudioType.PHOTO}
    val loaded by produceState<android.graphics.Bitmap?>(null,photo){
        value=withContext(Dispatchers.IO){photo?.let{runCatching{
            BitmapFactory.decodeFile(imageFile(c,it.value("photo")).path,BitmapFactory.Options().apply{inSampleSize=2})
        }.getOrNull()}}
    }
    val b=if(photo!=null)loaded else vm.preview
    if(b==null){Text("Run the first pass or choose a Load Image photo before painting.",fontSize=13.sp);return}
    var erase by remember{mutableStateOf(false)}
    var penOnly by remember{mutableStateOf(false)}
    var opacity by remember{mutableFloatStateOf(.52f)}
    Toggle("S Pen only",penOnly,"Pressure at the start of each stroke sets its width."){penOnly=it}
    var brush by remember{mutableFloatStateOf(700f)}
    var shape by remember{mutableStateOf("")}
    val redo=remember{mutableStateListOf<String>()}
    Tools{
        for((id,label) in listOf("" to "Brush","R" to "Box","O" to "Oval"))Tool(label,on=shape==id){shape=id}
        Tool(if(erase)"Erasing" else "Eraser",on=erase){erase=!erase}
    }
    var points by remember{mutableStateOf("")}
    Box(Modifier.fillMaxWidth().heightIn(max=320.dp).aspectRatio(b.width.toFloat()/b.height).background(Color.Black)){
        Image(b.asImageBitmap(),"Mask background",Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.FillBounds)
        val mask=remember(b,raw,points){
            val f=560f/maxOf(b.width,b.height)
            runCatching{strokeMask(listOf(raw,points).filter{it.isNotBlank()}.joinToString(";"),maxOf(1,(b.width*f).toInt()),maxOf(1,(b.height*f).toInt()))}.getOrNull()
        }
        mask?.let {Image(it.asImageBitmap(),"Region to redraw",Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.FillBounds,alpha=opacity,colorFilter=ColorFilter.tint(StudioChrome.mint))}
        Box(Modifier.fillMaxSize().pointerInput(brush,raw,erase,shape,penOnly){
            fun xy(p:Offset)=","+(p.x/size.width*10000).toInt().coerceIn(0,10000)+","+(p.y/size.height*10000).toInt().coerceIn(0,10000)
            awaitEachGesture{
                val down=awaitFirstDown()
                val pen=down.type==PointerType.Stylus || down.type==PointerType.Eraser
                if(penOnly && !pen)return@awaitEachGesture
                down.consume()
                val width=if(pen)brush*(down.pressure*1.5f).coerceIn(.25f,1.75f) else brush
                val start=(if(erase || down.type==PointerType.Eraser)"-" else "")+shape+width.toInt().toString()+xy(down.position)
                if(raw.length+start.length+16>=30000)return@awaitEachGesture
                points=start
                do {
                    val m=awaitPointerEvent().changes.firstOrNull{it.id==down.id}?:break
                    if(shape!="")points=start+xy(m.position) else if(m.pressed && points.length+raw.length<29985)points+=xy(m.position)
                    m.consume()
                }while(m.pressed)
                if(raw.length+points.length<30000){redo.clear();edit(listOf(raw,points).filter{it.isNotBlank()}.joinToString(";"))}
                points=""
            }
        })
    }
    Level("Mask opacity",(opacity*100).toInt().toString()+"%"){Slider(opacity,{opacity=it},it,valueRange=.05f..1f)}
    if(raw.length>=29940)Note("Mask full. Undo a stroke or clear the mask.",MaterialTheme.colorScheme.error)
    if(shape=="")Level("Brush size","%.1f%%".format(brush/100f)){Slider(brush,{brush=it},it,valueRange=100f..2500f)}
    Tools{
        Tool("Undo",enabled=raw.isNotEmpty()){redo.add(raw);edit(raw.substringBeforeLast(';',""))}
        Tool("Redo",enabled=redo.isNotEmpty()){edit(redo.removeAt(redo.lastIndex))}
        Tool("Clear"){redo.clear();edit("")}
    }
}

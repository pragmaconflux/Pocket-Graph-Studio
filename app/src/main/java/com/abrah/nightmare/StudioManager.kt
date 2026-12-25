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


import android.provider.DocumentsContract as Doc
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import org.json.JSONArray
import org.json.JSONObject

@Composable private fun thumb(f:File,sample:Int):ImageBitmap? {
    val result by produceState<ImageBitmap?>(null,f,sample) {
        value=withContext(Dispatchers.IO){BitmapFactory.decodeFile(f.path,BitmapFactory.Options().apply{inSampleSize=sample})?.asImageBitmap()}
    }
    return result
}
@Composable internal fun Gallery(vm:StudioEngine) {
    val prefs=Lab.prefs()
    val entries=remember {Lab.entries().toList()}
    var stars by remember{mutableStateOf(entries.filter{prefs.getBoolean("star-"+it.name,false)}.toSet())}
    var only by remember{mutableStateOf(false)}
    var pair by remember{mutableStateOf(entries.filter{File(it.parent,it.nameWithoutExtension+".jpg").isFile}.take(2))}
    var pos by remember{mutableFloatStateOf(.5f)}
    fun photo(f:File)=File(f.parent,f.nameWithoutExtension+".jpg")
    if(entries.isEmpty())Text("Save a render to start your gallery.")
    if(pair.size==2)key(pair){
        val a=thumb(photo(pair[0]),1)
        val b=thumb(photo(pair[1]),1)
        if(a!=null && b!=null){
            Box(Modifier.fillMaxWidth().aspectRatio(1.35f).pointerInput(Unit){
                detectHorizontalDragGestures {change,_->pos=(change.position.x/size.width).coerceIn(0f,1f)}
            }){
                Image(b,"B",Modifier.fillMaxSize())
                Image(a,"A",Modifier.fillMaxSize().drawWithContent {
                    clipRect(right=size.width*pos){this@drawWithContent.drawContent()}
                    drawLine(Color.White,Offset(size.width*pos,0f),Offset(size.width*pos,size.height),2.dp.toPx())
                })
            }
            Slider(pos,{pos=it})
            Text("A   ·   Swipe to compare   ·   B",fontSize=13.sp)
        }
    }
    TextButton(onClick={only=!only}){Text(if(only)"Show all" else "★  Favorites only")}
    val visible=entries.filter{!only || it in stars}
    var count by remember(only){mutableIntStateOf(12)}
    visible.take(count).chunked(2).forEach {row->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            row.forEach { f->key(f){
                Column(Modifier.weight(1f)){
                    val b=thumb(photo(f),4)
                    val label=remember(f){runCatching{val g=StudioGraph.read(f.readText())
                        val n=g.samplerNode()
                        g.nodes.firstOrNull{it.kind==StudioType.SAVE}?.params?.get("prefix").orEmpty()+" · "+n.value("sampler")+" · "+n.value("scheduler")+" · CFG "+n.value("cfg")+" · "+g.nodes.filter{it.kind==StudioType.LORA && !it.bypassed}.joinToString { "#"+it.id+" × "+it.value("strength") }
                    }.getOrDefault(f.nameWithoutExtension)}
                    if(b!=null) Image(b,label,Modifier.fillMaxWidth().height(112.dp).clickable{
                        pair=if(f in pair)pair-f else (pair+f).takeLast(2)
                    })
                    Text(label,fontSize=12.sp,maxLines=5)
                    Row(verticalAlignment=Alignment.CenterVertically){
                        IconButton(onClick={stars=if(f in stars)stars-f else stars+f
                            prefs.edit().putBoolean("star-"+f.name,f in stars).apply()}){
                            Text(if(f in stars)"★" else "☆",fontSize=22.sp)
                        }
                        if(f in pair)Text(if(pair.first()==f)"A" else "B")
                    }
                    TextButton(onClick={try{vm.change(StudioGraph.read(f.readText()));vm.reset++;vm.panel=""}
                        catch(e:Exception){vm.notice=e.message;vm.panel=""}}){Text("Restore")}
                }
            }}
            if(row.size==1)Spacer(Modifier.weight(1f))
        }
    }
    if(count<visible.size)TextButton(onClick={count+=12}){Text("More images")}
}
internal data class PackItem(val role:String,val name:String,val hash:String)
internal fun parsePack(raw:String):List<PackItem>{
    require(raw.length<=32768)
    val json=JSONObject(raw)
    require(json.getInt("studioPack")==1)
    val files=json.getJSONArray("files")
    require(files.length() in 1..12)
    val items=List(files.length()){i->
        val f=files.getJSONObject(i)
        val role=f.getString("role")
        val name=f.getString("name")
        val hash=f.getString("sha256")
        require(role in listOf("model","encoder","vae","lora") && name.length in 1..160)
        require(name.none{it in "/\\:"||it.isISOControl()} && hash.matches(Regex("[a-f0-9]{64}")))
        PackItem(role,name,hash)
    }
    require(items.map{it.name}.distinct().size==items.size)
    return items
}
private data class Found(val uri:Uri,val title:String,val bytes:Long)
private fun scan(c:Context,tree:Uri,pack:Boolean=false):List<Found>{
    val result=mutableListOf<Found>()
    val dir=Doc.buildChildDocumentsUriUsingTree(tree,Doc.getTreeDocumentId(tree))
    c.contentResolver.query(dir,arrayOf("document_id","_display_name","_size"),null,null,null)?.use{cur->
        while(cur.moveToNext()){
            val name=cur.getString(1)?:continue
            if(name.endsWith(".gguf",true)||name.endsWith(".safetensors",true)||(pack && name.endsWith(".studiopack.json")))
                result.add(Found(Doc.buildDocumentUriUsingTree(tree,cur.getString(0)),name,cur.getLong(2)))
        }
    }?:error("Cannot read this folder.")
    return result.sortedBy{it.title}
}
@Composable internal fun Models(vm:StudioEngine){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var found by remember{mutableStateOf(emptyList<Found>())}
    var msg by remember{mutableStateOf("")}
    var tick by remember{mutableIntStateOf(0)}
    var selected by remember{mutableStateOf("model")}
    var detail by remember(selected){mutableStateOf("")}
    var remove by remember(selected){mutableStateOf("")}
    val free=!vm.busy && !vm.importing && !vm.releasing && !LabEdit.running
    val linkPicker=rememberLauncherForActivityResult(OpenDocument()){uri->
        if(uri!=null)vm.linkWeight(selected,uri){msg="Linked · "+it;tick++}
    }
    val scanFolder=rememberLauncherForActivityResult(OpenDocumentTree()){tree->if(tree!=null)scope.launch{
        msg="Scanning…";found=emptyList()
        try{found=withContext(Dispatchers.IO){scan(c,tree)};msg="${found.size} files in this folder"}
        catch(e:Exception){msg="Choose a local model folder."}
    }}
    var pending by remember{mutableStateOf(emptyList<Pair<PackItem,Uri>>())}
    val packPicker=rememberLauncherForActivityResult(OpenDocumentTree()){tree->if(tree!=null)scope.launch{
        msg="Checking pack…"
        try{
            pending=withContext(Dispatchers.IO){
                val listing=scan(c,tree,true)
                val manifest=listing.singleOrNull{it.title.endsWith(".studiopack.json")}?:error("Choose a folder with one .studiopack.json file.")
                val raw=c.contentResolver.openInputStream(manifest.uri)!!.bufferedReader().use{reader->
                    val b=CharArray(32769);var n=0
                    while(n<b.size){val m=reader.read(b,n,b.size-n);if(m<=0)break;n+=m}
                    String(b,0,n)
                }
                parsePack(raw).map{item->item to (listing.singleOrNull{it.title==item.name}?.uri?:error("Missing or duplicate file: "+item.name))}
            }
            msg=""
        }catch(e:Exception){msg=e.message?:"Check the pack manifest and files."}
    }}
    if(pending.isNotEmpty())AlertDialog(onDismissRequest={pending=emptyList()},title={Text("Install local pack?")},
        text={Text(pending.joinToString("\n"){it.first.role+" · "+it.first.name}+"\n\nVerified files are kept if a later file fails.",Modifier.verticalScroll(rememberScrollState()))},
        confirmButton={TextButton(enabled=free,onClick={vm.installPack(pending){tick++};pending=emptyList()}){Text("Verify & import")}},
        dismissButton={TextButton(onClick={pending=emptyList()}){Text("Cancel")}})
    var query by remember{mutableStateOf("")}
    OutlinedTextField(query,{query=it},singleLine=true,label={Text("Find model, note or trigger")},modifier=Modifier.fillMaxWidth())
    Tools{
        Tool("Scan model folder",on=true,enabled=free){scanFolder.launch(null)}
        Tool("Install offline model pack…",enabled=free){packPicker.launch(null)}
    }
    Hint("Import once for all workflows. Keep the five-file MOSS pack with its four-step adapter. Use Load Text Encoder for split files.")
    if(vm.importing)LinearProgressIndicator(Modifier.fillMaxWidth()) else if(msg.isNotBlank())Text(msg,fontSize=13.sp)
    for(f in found.filter{it.title.contains(query,true)}){
        Text(f.title,fontSize=14.sp,fontWeight=FontWeight.Medium)
        val keys=when{
            f.title.endsWith(".safetensors",true)->listOf("lora","vae","model")
            f.title in StudioNative.quants->listOf("model")
            f.bytes==3217359072L->listOf("model")
            f.bytes==StudioEncoder.BYTES->listOf("encoder")
            else->emptyList()
        }
        if(keys.isEmpty())Note("Unrecognized GGUF. Use Base, Huihui, or a verified SFT K filename.")
        if(keys.isNotEmpty())Tools{keys.forEach{kind->
            Tool("Import "+kind,enabled=free){msg="";vm.importWeights(kind,f.uri){msg="Ready · "+it;selected=kind;tick++}}
        }}
    }
    HorizontalDivider()
    StudioChoice("Library",selected,listOf("model","encoder","vae","lora")){selected=it}
    if(selected=="encoder" || selected=="model"){
        Hint("Optional · use a complete local "+(if(selected=="model")"Base" else "Huihui")+" GGUF in place. Keep the file on this device. Split files need an import.")
        Tools{Tool("Verify and link GGUF",enabled=free){linkPicker.launch(arrayOf("*/*"))}}
    }
    val names=remember(tick,selected){vm.weightOptions(selected)}
    val visible=names.withIndex().filter{(_,name)->
        query.isBlank() || listOf(name,vm.options.getString("notes-"+name,"").orEmpty(),vm.options.getString("trigger-"+name,"").orEmpty()).any{it.contains(query,true)}
    }
    for((i,name) in visible)key(name){
        Tool(if(i==0)"$name  ·  Stock" else if(vm.weights.isLinked(selected,name))"$name  ·  Linked" else name,Modifier.fillMaxWidth(),on=detail==name){detail=if(detail==name)"" else name}
        if(detail==name){
            val pref=vm.options
            fun field(k:String)=pref.getString(k+name,"").orEmpty()
            var notes by remember{mutableStateOf(field("notes-"))}
            var trigger by remember{mutableStateOf(field("trigger-"))}
            var photo by remember{mutableStateOf(field("thumb-"))}
            PhotoPicker(photo){photo=it;pref.edit().putString("thumb-"+name,it).apply()}
            OutlinedTextField(notes,{notes=it},Modifier.fillMaxWidth(),label={Text("Description")})
            if(selected=="lora")OutlinedTextField(trigger,{trigger=it},Modifier.fillMaxWidth(),label={Text("Required trigger words")},placeholder={Text("Leave blank if it needs none")})
            if(selected=="lora")Hint("Turned on and filled in when you pick this LoRA in a Load LoRA node.")
            Tools{
                Tool("Save details",on=true){pref.edit().putString("notes-"+name,notes).putString("trigger-"+name,trigger.trim().take(TRIGGER_LIMIT)).apply();detail=""}
                if(i>0)Tool("Remove",enabled=free){remove=name}
            }
        }
    }
    if(remove.isNotEmpty())AlertDialog(onDismissRequest={remove=""},title={Text("Remove from Studio?")},
        text={Text("Workflows using $remove will need it again. Your original file stays in place.")},
        confirmButton={TextButton(enabled=free,onClick={
            try{vm.weights.remove(selected,remove);tick++;detail="";msg="Removed"}
            catch(e:Exception){msg="Could not remove file."};remove=""
        }){Text("Remove")}},dismissButton={TextButton(onClick={remove=""}){Text("Cancel")}})
    if(selected=="lora")Stacks(vm)
}
@Composable private fun Stacks(vm:StudioEngine){
    var title by remember{mutableStateOf("")}
    val prefs=vm.options
    var names by remember{mutableStateOf(prefs.all.keys.filter{it.startsWith("stack-")})}
    var warning by remember{mutableStateOf("")}
    fun chain(g:StudioGraph):List<StudioNode>{
        val list=mutableListOf<StudioNode>()
        var n=g.index[g.samplerNode().ins["model"]]
        while(n!=null && n.kind==StudioType.LORA){list.add(n);n=g.index[n.ins["model"]]}
        require(n?.kind==StudioType.MODEL && g.nodes.count{it.kind==StudioType.SAMPLE}==1){"Use a single sampler and a direct LoRA chain."}
        return list.reversed()
    }
    OutlinedTextField(title,{title=it.take(48)},Modifier.fillMaxWidth(),label={Text("LoRA combination name")})
    Tools{Tool("Save current combination",enabled=title.isNotBlank()){
        try{val entries=JSONArray();chain(vm.graph).forEach{entries.put(JSONObject(it.params))}
            require(entries.length()>0){"Connect a LoRA first."}
            val id="stack-"+title.trim()
            prefs.edit().putString(id,entries.toString()).apply();names=(names+id).distinct();title="";warning=""
        }catch(e:Exception){warning=e.message.orEmpty()}
    }}
    if(warning.isNotBlank())Note(warning,MaterialTheme.colorScheme.error)
    names.forEach {id->Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Tool("Apply "+id.drop(6),Modifier.weight(1f)){
            try{var g=vm.graph
                chain(g).forEach{g=g.remove(it.id)}
                val entries=JSONArray(prefs.getString(id,"[]")!!)
                for(i in 0 until entries.length()){
                    val o=entries.getJSONObject(i)
                    g=g.insertLora(0f,0f)
                    g=g.replace(g.nodes.last().copy(params=StudioType.LORA.defaults.mapValues{o.optString(it.key,it.value)}))
                }
                g.compile();vm.change(g);vm.reset++;vm.panel=""
            }catch(e:Exception){warning=e.message.orEmpty()}
        }
        Tool("Forget"){prefs.edit().remove(id).apply();names=names-id}
    }}
}

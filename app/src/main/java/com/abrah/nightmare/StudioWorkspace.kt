package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable internal fun FloatingDraft(photo:Bitmap,dp:Float,dock:Boolean){
    BoxWithConstraints(Modifier.fillMaxSize().padding(end=if(dock)224.dp else 8.dp,bottom=8.dp)){
        var offset by remember{mutableStateOf(IntOffset.Zero)}
        var measured by remember{mutableStateOf(IntSize.Zero)}
        val left=minOf(0,measured.width-constraints.maxWidth)
        val top=minOf(0,measured.height-constraints.maxHeight)
        fun clamp(p:IntOffset)=IntOffset(p.x.coerceIn(left,0),p.y.coerceIn(top,0))
        Surface(Modifier.align(Alignment.BottomEnd).offset{clamp(offset)}.onSizeChanged{measured=it}
            .pointerInput(left,top){detectDragGestures{event,delta->
                event.consume();offset=clamp(clamp(offset)+IntOffset(delta.x.roundToInt(),delta.y.roundToInt()))
            }},shape=RoundedCornerShape(12.dp),tonalElevation=6.dp){
            Column(Modifier.padding(6.dp)){
                Image(photo.asImageBitmap(),"Draft preview",Modifier.size(minOf(dp.dp,this@BoxWithConstraints.maxHeight-34.dp).coerceAtLeast(32.dp)))
                Text("Draft · drag",fontSize=11.sp)
            }
        }
    }
}
@Composable internal fun CompareResult(vm:StudioEngine,after:Bitmap,modifier:Modifier){
    val stages=vm.stageImages
    var stage by remember(after){mutableIntStateOf(0)}
    val before=stages.getOrNull(stage)?.second?:vm.before
    val comparison=stages.getOrNull(stage+1)?.second?:after
    var compare by remember(after){mutableStateOf(false)}
    var split by remember{mutableFloatStateOf(.5f)}
    if(!compare || before==null)ZoomResult(after,modifier) else {
        Box(modifier){
            Image(comparison.asImageBitmap(),"After",Modifier.fillMaxSize())
            Image(before.asImageBitmap(),"Before",Modifier.fillMaxSize().drawWithContent{
                clipRect(right=size.width*split){this@drawWithContent.drawContent()}
                drawLine(androidx.compose.ui.graphics.Color.White,androidx.compose.ui.geometry.Offset(size.width*split,0f),androidx.compose.ui.geometry.Offset(size.width*split,size.height),2f)
            })
        }
        if(stages.isNotEmpty())StudioChoice("Pass",stages.getOrNull(stage)?.first?:stages.first().first,stages.map{it.first}){
            stage=stages.indexOfFirst{p->p.first==it}.coerceAtLeast(0)
        }
        Slider(split,{split=it},Modifier.padding(horizontal=12.dp))
    }
    if(before!=null)TextButton(onClick={compare=!compare}){Text(if(compare)"Before   |   After   ·   Back to zoom" else "Compare before and after")}
    if(vm.breakdown.isNotBlank())Text(vm.breakdown,Modifier.padding(horizontal=12.dp),fontSize=13.sp,color=androidx.compose.ui.graphics.Color.White)
}
@Composable internal fun ControlSelector(id:String,vm:StudioEngine,done:(String)->Unit){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    val pick=rememberLauncherForActivityResult(OpenDocument()){uri->
        if(uri!=null)scope.launch{
            vm.importing=true
            try{done(withContext(Dispatchers.IO){StudioVision.importControl(c,uri)})}
            catch(e:Exception){vm.notice=e.message?:"ControlNet import failed."}
            finally{vm.importing=false}
        }
    }
    Note(if(id.isEmpty())"Choose SD 1.5 ControlNet weights in original safetensors format." else "ControlNet · "+id.take(12))
    Tools{Tool(if(vm.importing)"Importing…" else "Import ControlNet",enabled=!vm.importing&&!vm.busy){pick.launch(arrayOf("*/*"))}}
}
@Composable internal fun RegionBounds(value:String,w:Int,h:Int,update:(String)->Unit){
    val layout=remember(value){MossLayout.read(value)}
    if(layout.boxes.isEmpty())return
    var selected by remember{mutableIntStateOf(0)}
    val i=selected.coerceIn(layout.boxes.indices)
    val b=layout.boxes[i]
    StudioChoice("Box", (i+1).toString(),layout.boxes.indices.map{(it+1).toString()}){selected=it.toInt()-1}
    var fields by remember(value,i,w,h){mutableStateOf(listOf(w*b.x1,h*b.y1,w*(b.x2-b.x1),h*(b.y2-b.y1)).map{it.roundToInt().toString()})}
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        listOf("X","Y","Width","Height").forEachIndexed{j,label->
            OutlinedTextField(fields[j],{s->if(s.length<=4&&s.all{it.isDigit()})fields=fields.toMutableList().apply{set(j,s)}},Modifier.weight(1f),label={Text(label,maxLines=1)},singleLine=true)
        }
    }
    Tools{Tool("Apply pixel bounds",enabled=fields.all{it.toIntOrNull()!=null}){
        val (x,y,width,height)=fields.map{it.toInt()}
        val l=x.coerceIn(0,w-16);val t=y.coerceIn(0,h-16)
        val next=b.copy(x1=l.toDouble()/w,y1=t.toDouble()/h,x2=(l+width.coerceIn(16,w-l)).toDouble()/w,y2=(t+height.coerceIn(16,h-t)).toDouble()/h)
        update(MossLayout.write(layout.copy(boxes=layout.boxes.toMutableList().apply{set(i,next)})))
    }}
}

internal fun nodeCategories(search:String)=StudioType.entries.groupBy{t->
    when(t){
        StudioType.MODEL,StudioType.VAE,StudioType.LORA,StudioType.CLIP,StudioType.SUPER->"Models"
        StudioType.POSE,StudioType.GUIDE,StudioType.CONTROL,StudioType.REFERENCE,StudioType.PHOTO->"Reference & pose"
        StudioType.SAMPLE,StudioType.LATENT,StudioType.ENCODE,StudioType.DECODE->"Sampling & latents"
        StudioType.PREVIEW,StudioType.SAVE->"Output"
        StudioType.NOTE->"Notes"
        else->when{t.name.startsWith("ROUTE")->"Reroutes";t.output=="CONDITIONING"->"Prompts";else->"Image editing"}
    }
}.mapValues{(group,types)->types.filter{t->
    val keywords=when(t){
        StudioType.SUPER,StudioType.UPSCALE,StudioType.REFINE->"upscale hires neural real-esrgan super resolution"
        StudioType.GUIDE->"image conditioning weight"
        StudioType.TEXT->"normal plain simple basic positive negative clip text encode"
        StudioType.ADVANCED->"structured character subject scene"
        StudioType.REFERENCE->"photo crop mask strength"
        StudioType.DETAIL->"automatic face hand feet foot detailer"
        StudioType.NOTE->"comment help guide text"
        else->""
    }
    search.trim().split(' ').all{word->"$group ${t.desktop} ${t.title} $keywords".contains(word,true)}
}}.filterValues{it.isNotEmpty()}

internal data class StudioPreset(val title:String,val kind:StudioType,val params:Map<String,String>){
    fun json()=JSONObject().put("studioNode",1).put("title",title).put("type",kind.desktop).put("params",JSONObject(params)).toString()
    companion object{
        fun parse(raw:String):StudioPreset{
            require(raw.length<=65536)
            val obj=JSONObject(raw)
            require(obj.getInt("studioNode")==1)
            val kind=StudioType.entries.single{it.desktop==obj.getString("type")}
            val title=obj.getString("title").trim()
            require(title.length in 1..48 && title.none{it.isISOControl()})
            val values=obj.getJSONObject("params")
            val params=kind.defaults+values.keys().asSequence().associate{k->
                require(k in kind.defaults)
                val v=values.getString(k)
                StudioGraph.validateField(k,v)
                when(k){
                    "filter"->require(v in listOf("Smooth","Pixel","Neural","Real-ESRGAN","Photo 2x","Anime 2x"))
                    "scale"->require(v in listOf("1","1.5","2","3","4"))
                    "tile"->require(v in listOf("512","768","1024"))
                    "model","encoder","vae"->require(v==kind.defaults[k] || StudioGraph.validPart(k,v))
                    "lora"->require(StudioGraph.validAdapter(v))
                    "photo","control"->require(v.isEmpty()||v.matches(Regex("[0-9a-f]{64}")))
                    "width","height"->require(v.toInt() in 512..2048 && v.toInt()%64==0)
                    "pixels"->require(v.toInt() in 32..512)
                    "batch"->require(v.toInt() in 1..5)
                    "strength"->require(v.toDouble() in -2.0..2.0)
                    "sampler"->require(v in StudioGraph.samplers)
                    "scheduler"->require(v in StudioGraph.schedules)
                }
                k to v
            }
            if(kind==StudioType.REFERENCE)validateReference(params)
            return StudioPreset(title,kind,params)
        }
    }
}
private fun storePreset(vm:StudioEngine,preset:StudioPreset){
    val key="custom-"+preset.title
    require(!vm.options.contains(key)){"Choose an unused preset name."}
    val json=preset.json()
    StudioPreset.parse(json)
    vm.options.edit().putString(key,json).apply()
}
@Composable internal fun SaveNodePreset(kind:StudioType,values:Map<String,String>,vm:StudioEngine){
    if(kind.defaults.isEmpty())return
    var name by remember{mutableStateOf("")}
    var open by remember{mutableStateOf(false)}
    Tools{Tool("Save as custom node…",on=open){open=!open}}
    if(open){
        OutlinedTextField(name,{name=it.take(48)},Modifier.fillMaxWidth(),label={Text("New preset name")},singleLine=true)
        Tools{Tool("Save local preset",enabled=name.isNotBlank()){
            try{storePreset(vm,StudioPreset(name.trim(),kind,values));open=false;name="";vm.notice="Saved in + Node."}
            catch(e:Exception){vm.notice=e.message?:"Check preset fields."}
        }}
    }
}
internal data class StudioMacro(val title:String,val steps:List<StudioPreset>){
    fun insert(original:StudioGraph):StudioGraph{
        require(original.nodes.size+steps.size<=64){"This workflow would exceed 64 nodes."}
        var g=original
        for(s in steps){
            g=g.insertImage(s.kind)
            val n=g.nodes.last()
            g=g.replace(n.copy(params=s.params,group=title.take(40),tint=2))
        }
        return g
    }
    companion object{
        fun parse(text:String):StudioMacro{
            require(text.length<=65536)
            val obj=JSONObject(text)
            require(obj.getInt("studioNode")==2)
            val title=obj.getString("title").trim()
            val list=obj.getJSONArray("steps")
            require(list.length() in 1..8)
            val steps=List(list.length()){i->
                val p=StudioPreset.parse(list.getJSONObject(i).put("title",title).put("studioNode",1).toString())
                require(p.kind in listOf(StudioType.UPSCALE,StudioType.CUTOUT,StudioType.BACKDROP,StudioType.SHARP,StudioType.POSE))
                p
            }
            return StudioMacro(title,steps)
        }
    }
}
@Composable internal fun CustomNodes(vm:StudioEngine,search:String,close:()->Unit,add:(StudioType,Map<String,String>)->Unit){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var tick by remember{mutableIntStateOf(0)}
    val pick=rememberLauncherForActivityResult(OpenDocument()){uri->
        if(uri!=null)scope.launch{
            try{
                val p=withContext(Dispatchers.IO){
                    val raw=c.contentResolver.openInputStream(uri)!!.bufferedReader().use{r->
                        val b=CharArray(65537);var n=0
                        while(n<b.size){val m=r.read(b,n,b.size-n);if(m<=0)break;n+=m}
                        String(b,0,n)
                    }
                    require(raw.length<=65536)
                    raw
                }
                if(JSONObject(p).optInt("studioNode")==2){
                    val key="macro-"+StudioMacro.parse(p).title
                    require(!vm.options.contains(key))
                    vm.options.edit().putString(key,p).apply()
                }else storePreset(vm,StudioPreset.parse(p))
                tick++
            }catch(e:Exception){vm.notice="Choose a Studio node JSON with a unique name and valid fields (64K max)."}
        }
    }
    val presets=remember(tick){vm.options.all.filterKeys{it.startsWith("custom-")}.values.mapNotNull{runCatching{StudioPreset.parse(it.toString())}.getOrNull()}.sortedBy{it.title}}
    if(search.isBlank())Tools{Tool("Import custom node JSON…"){pick.launch(arrayOf("*/*"))}}
    val macros=remember(tick){vm.options.all.filterKeys{it.startsWith("macro-")}.values.mapNotNull{runCatching{StudioMacro.parse(it.toString())}.getOrNull()}}
    for(m in macros.filter{it.title.contains(search,true)}){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
            Tool(m.title+" · "+m.steps.size+" nodes",Modifier.weight(1f)){try{vm.change(m.insert(vm.graph));vm.reset++;close()}catch(e:Exception){vm.notice=e.message}}
            Tool("Remove"){vm.options.edit().remove("macro-"+m.title).apply();tick++}
        }
    }
    for(p in presets.filter{(it.title+" "+it.kind.title).contains(search,true)}){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
            Tool(p.title,Modifier.weight(1f)){try{add(p.kind,p.params)}catch(e:Exception){vm.notice=e.message}}
            Tool("Remove"){vm.options.edit().remove("custom-"+p.title).apply();tick++}
        }
    }
}

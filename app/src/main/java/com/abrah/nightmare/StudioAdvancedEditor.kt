package com.abrah.nightmare

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val accent=Color(0xff9dccff)

@Composable internal fun PromptTabs(current:Int,enabled:Boolean,choose:(Int)->Unit){
    Row(Modifier.fillMaxWidth().background(Color(0xff14161a),RoundedCornerShape(12.dp)).padding(3.dp)){
        listOf("Subjects","Scene","Images","Preview").forEachIndexed{i,label->
            val active=current==i
            Box(Modifier.weight(if(i==0 || i==3)1.15f else 1f).heightIn(min=40.dp)
                .background(if(active)Color(0xff354a65) else Color.Transparent,RoundedCornerShape(9.dp))
                .selectable(active,enabled=enabled,role=Role.Tab){choose(i)},contentAlignment=Alignment.Center){
                Text(label,fontSize=13.sp,fontWeight=if(active)FontWeight.SemiBold else FontWeight.Normal,
                    color=if(active)Color.White else Color(0xffc6cad4))
            }
        }
    }
}

@Composable private fun DeleteSubject(id:Int,onClick:()->Unit){
    IconButton(onClick=onClick,modifier=Modifier.semantics{contentDescription="Delete Subject $id"}){
        Canvas(Modifier.size(21.dp)){
            val u=size.width/24
            val tint=Color(0xffffabab)
            drawRoundRect(tint,Offset(6*u,6*u),Size(12*u,15*u),CornerRadius(2*u),style=Stroke(1.7f*u))
            drawLine(tint,Offset(3*u,6*u),Offset(21*u,6*u),1.7f*u)
            drawLine(tint,Offset(9*u,3*u),Offset(15*u,3*u),1.7f*u)
            for(x in listOf(10,14))drawLine(tint,Offset(x*u,10*u),Offset(x*u,17*u),1.5f*u)
        }
    }
}

@Composable private fun Fold(label:String,start:Boolean=false,tools:@Composable ()->Unit={},content:@Composable ()->Unit){
    var open by remember{mutableStateOf(start)}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(Modifier.fillMaxWidth().background(Color(0xff30343c),RoundedCornerShape(10.dp)).padding(horizontal=8.dp),
            verticalAlignment=Alignment.CenterVertically){
            Text((if(open)"▾  " else "▸  ")+label,Modifier.weight(1f).clickable{open=!open}.padding(vertical=10.dp),
                fontSize=14.sp,fontWeight=FontWeight.SemiBold)
            tools()
        }
        if(open)content()
    }
}

@Composable private fun CharacterLibrary(sheet:PromptSheet,id:Int,apply:(PromptSheet)->Unit){
    val ctx=LocalContext.current
    val prefs=remember{ctx.getSharedPreferences("studio-characters",0)}
    var names by remember{mutableStateOf(prefs.all.keys.sorted())}
    var name by remember{mutableStateOf("")}
    var confirm by remember{mutableStateOf("")}
    Fold("Character presets"){
        Note("Save or replace this subject’s text and weights. Photos stay on their own nodes.")
        OutlinedTextField(name,{name=it.take(48)},label={Text("Preset name")},singleLine=true,modifier=Modifier.fillMaxWidth())
        val k=name.trim()
        Tools{Tool("Save Subject $id",enabled=k.isNotBlank() && k !in names && sheet.subject(id).isNotEmpty() && names.size<60){
            prefs.edit().putString(k,JSONObject(sheet.subject(id)).toString()).apply()
            names=(names+k).sorted()
            name=""
        }}
        for(title in names)Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Tool(title,Modifier.weight(1f)){
                val obj=JSONObject(prefs.getString(title,"{}")!!)
                apply(sheet.applySubject(id,obj.keys().asSequence().associateWith{obj.getString(it)}))
            }
            Tool(if(confirm==title)"Confirm" else "Delete",on=confirm==title){
                if(confirm==title){prefs.edit().remove(title).apply();names=names-title;confirm=""}
                else confirm=title
            }
        }
    }
}

@Composable internal fun AdvancedEditor(node:StudioNode,vm:StudioEngine,p:Map<String,String>,ins:Map<String,Int>,
                                        pending:Map<Int,StudioNode>,stage:(Map<Int,StudioNode>)->Unit,busy:(Boolean)->Unit,
                                        tab:Int,excluded:Set<Int>,detach:(Set<Int>,Set<Int>)->Unit,
                                        change:(Map<String,String>,Map<String,Int>)->Unit){
    val sheet=remember(p["builder"]){PromptSheet.read(p.getValue("builder"))}
    val targets=remember(sheet.ids){sheet.targets()}
    val graph=remember(vm.graph,pending){
        StudioGraph(vm.graph.nodes.filterNot{it.id in pending}+pending.values)
    }
    // Names follow the unsaved choices in this editor.
    val named=remember(graph,p,ins){graph.replace(node.copy(params=p,ins=ins))}
    val sources=graph.nodes.filter{it.id !in excluded && it.kind in listOf(StudioType.PHOTO,StudioType.REFERENCE,StudioType.ROUTE_IMAGE)}
    var warning by remember{mutableStateOf("")}
    var remove by remember{mutableIntStateOf(0)}
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var destination by remember{mutableStateOf("")}
    var reading by remember{mutableStateOf(false)}
    LaunchedEffect(warning){if(warning.isNotBlank())vm.notice=warning}
    val pick=rememberLauncherForActivityResult(OpenDocument()){uri->
        if(uri!=null)scope.launch{
            reading=true
            busy(true)
            try{
                val (fresh,slot)=graph.attachReference(node.copy(params=p,ins=ins),destination)
                val photo=withContext(Dispatchers.IO){importPhoto(ctx,uri)}
                val ref=fresh.copy(params=StudioType.REFERENCE.defaults+("photo" to photo))
                stage(pending+(ref.id to ref))
                change(p+("target$slot" to destination),ins+(referencePorts[slot] to ref.id))
                warning=""
            }catch(e:Exception){warning=e.message?:"Could not open the photo."}
            finally{reading=false;busy(false)}
        }
    }
    if(reading){LinearProgressIndicator(Modifier.fillMaxWidth());Text("Preparing photo…");return}
    fun update(s:PromptSheet){
        val raw=s.json()
        if(raw.length>131072){warning="Shorten the prompt before adding more.";return}
        warning=""
        change(p+("builder" to raw),ins)
    }
    fun set(k:String,v:String)=update(sheet.set(k,v))
    if(remove!=0){
        val plan=remember(remove,p,ins,graph){graph.planSubjectRemoval(node.copy(params=p,ins=ins),remove)}
        var chosen by remember(remove){mutableStateOf(emptySet<Int>())}
        PopupAlert(onDismissRequest={remove=0},title={Text("Delete Subject $remove?")},
            text={
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("This removes the subject’s details. Other subject numbers stay the same.")
                    if(plan.mentions)Text(if(remove==sheet.ids.maxOrNull())
                        "Scene mentions Subject $remove. If you reuse this number, those mentions will refer to the new subject."
                        else "Review mentions of Subject $remove in Scene before applying.",color=accent)
                    if(plan.disconnected.isNotEmpty()){
                        Text("Its image links will disconnect. Shared nodes and original photos stay safe.")
                        if(plan.optional.isNotEmpty())Text("Also remove from the canvas",fontWeight=FontWeight.SemiBold)
                        for(ref in plan.optional){
                            Row(Modifier.fillMaxWidth().clickable{chosen=if(ref in chosen)chosen-ref else chosen+ref},
                                verticalAlignment=Alignment.CenterVertically){
                                Checkbox(ref in chosen,{chosen=if(it)chosen+ref else chosen-ref})
                                Text("#$ref "+(named.index[ref]?.let{named.name(it)}?:"Image Reference"))
                            }
                        }
                    }
                }
            },confirmButton={Button(onClick={
                detach(plan.disconnected,chosen)
                change(plan.draft.params,plan.draft.ins)
                remove=0
            }){Text("Delete subject")}},
            dismissButton={TextButton(onClick={remove=0}){Text("Cancel")}})
    }
    // One tap adds the node and connects it, then asks for its photo. Without a photo the node is skipped.
    fun attach(k:String){
        try{
            val (ref,slot)=graph.attachReference(node.copy(params=p,ins=ins),k)
            stage(pending+(ref.id to ref))
            change(p+("target$slot" to k),ins+(referencePorts[slot] to ref.id))
            warning=""
            destination=k
            pick.launch(arrayOf("image/*"))
        }catch(e:Exception){warning=e.message?:"Could not add the node."}
    }
    @Composable fun binding(k:String){
        val portIndex=referencePorts.indices.firstOrNull{p["target$it"]==k && referencePorts[it] in ins}
        if(portIndex==null && !takesImage(k))return
        var show by remember(k){mutableStateOf(false)}
        Box{
            TextButton(onClick={if(portIndex==null)attach(k) else show=true},contentPadding=PaddingValues(horizontal=6.dp)){
                Text(if(portIndex==null)"+ Attach image" else {
                    val src=graph.index[ins[referencePorts[portIndex]]]
                    (if(src?.params?.get("photo")=="")"○ " else "● ")+"Image #${src?.id}"
                },color=accent,fontSize=13.sp,maxLines=1)
            }
            DropdownMenu(expanded=show,onDismissRequest={show=false}){
                DropdownMenuItem(text={Text("Choose or replace photo…")},onClick={
                    show=false
                    destination=k
                    pick.launch(arrayOf("image/*"))
                })
                if(portIndex!=null)DropdownMenuItem(text={Text("Disconnect")},onClick={
                    change(p,ins-referencePorts[portIndex]);show=false
                })
                for(src in sources){
                    val current=referencePorts.indexOfFirst{ins[it]==src.id}
                    val slot=if(current>=0)current else portIndex?:referencePorts.indexOfFirst{port->
                        port !in ins || graph.index[ins[port]]?.params?.get("photo")==""
                    }
                    val old=if(current<0 || src.kind==StudioType.REFERENCE)"" else " · "+targets[p["target$current"]].orEmpty()
                    DropdownMenuItem(text={Text("#${src.id} ${named.name(src)}$old")},enabled=slot>=0,onClick={
                        val keep=if(portIndex!=null)ins-referencePorts[portIndex] else ins
                        change(p+("target$slot" to k),keep+(referencePorts[slot] to src.id))
                        show=false
                    })
                }
            }
        }
    }
    @Composable fun toggle(k:String,label:String=targets[k]?:k){
        val on=sheet.get("off:$k")!="1"
        Switch(checked=on,onCheckedChange={set("off:$k",if(it)"" else "1")},modifier=Modifier.semantics{contentDescription="Use $label"})
    }
    // Switching off keeps the text, so switching back on restores it.
    @Composable fun section(k:String,label:String,ref:Boolean,content:@Composable ()->Unit){
        val off=sheet.get("off:$k")=="1"
        Fold(if(off)"$label · Off" else label,tools={if(ref)binding(k);toggle(k,"Subject ${k.substringBefore('.').drop(1)} $label")}){
            if(off)Note("Left out of the prompt. Your text is kept.") else content()
        }
    }
    @Composable fun field(k:String,label:String,showRef:Boolean=true){
        var value by remember(k){mutableStateOf(TextFieldValue(sheet.get(k)))}
        LaunchedEffect(sheet.get(k)){if(value.text!=sheet.get(k))value=TextFieldValue(sheet.get(k))}
        fun accept(v:TextFieldValue){
            if(v.text.length<=StudioPrompt.CHARACTERS && sheet.set(k,v.text).json().length<=131072){
                value=v
                if(v.text!=sheet.get(k))set(k,v.text)
            }else warning=StudioPrompt.TOO_LONG
        }
        var weight by remember(k){mutableStateOf(false)}
        if(showRef && sheet.get("off:$k")=="1"){
            Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                Text("$label · Off",Modifier.weight(1f),color=Color(0xffc6cad4),fontSize=14.sp)
                toggle(k)
            }
            return
        }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
            OutlinedTextField(value,::accept,label={Text(if(sheet.get("off:$k")=="1")"$label · Off" else label)},modifier=Modifier.fillMaxWidth(),minLines=if(k=="scene")3 else 1,maxLines=8)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                if(showRef){
                    binding(k)
                    toggle(k)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick={weight=!weight},contentPadding=PaddingValues(horizontal=5.dp)){Text((if(weight)"▾ " else "▸ ")+"Weight ×"+sheet.get("w:$k").ifEmpty{"1.0"},fontSize=12.sp)}
            }
            if(weight)Level("$label weight",sheet.get("w:$k").ifEmpty{"1.0"}){Slider(sheet.get("w:$k").toFloatOrNull()?.coerceIn(.1f,2f)?:1f,{
                set("w:$k", "%.1f".format(java.util.Locale.US,it))
            },it,valueRange=.1f..2f,steps=18)}
            if(k=="scene") Fold("Scene tools"){
                Toggle("Subject shortcuts",sheet.get("shortcuts")!="off"){set("shortcuts",if(it)"" else "off")}
                if(sheet.get("shortcuts")!="off")Tools{
                    for(i in sheet.ids)Tool("Subject $i",enabled=sheet.active("s$i")){
                        val a=value.selection.min
                        val b=value.selection.max
                        val before=if(value.text.getOrNull(a-1)?.isLetterOrDigit()==true)" " else ""
                        val after=if(value.text.getOrNull(b)?.isWhitespace()==true)" " else ""
                        val token=before+"Subject $i"+after
                        accept(TextFieldValue(value.text.replaceRange(a,b,token),TextRange(a+token.length)))
                    }
                }
                var draft by remember(value.text){mutableStateOf<String?>(null)}
                var rewriting by remember{mutableStateOf(false)}
                Tools{Tool(if(rewriting)"Working…" else "Offline scene rewrite",enabled=!vm.busy && !rewriting && value.text.isNotBlank()){
                    val original=value.text
                    rewriting=true
                    scope.launch{
                        try{
                            val result=withContext(Dispatchers.Default){StudioWriter.suggest(ctx,original)}
                            fun mentions(t:String)=subjectPattern.findAll(t).map{it.groupValues[1]}.toList()
                            if(mentions(original)!=mentions(result))warning="Rewrite changed subject numbers. Original kept."
                            else if(original==value.text)draft=result
                        }catch(e:Exception){warning="Try rewriting a shorter scene."}
                        finally{rewriting=false}
                    }
                }}
                draft?.let{out->
                    Text(out,fontSize=14.sp)
                    Tools{
                        Tool("Use rewrite",on=true){accept(TextFieldValue(out,TextRange(out.length)));draft=null}
                        Tool("Discard"){draft=null}
                    }
                }
                Toggle("Separate subjects into regions",sheet.get("columns")=="1","2–4 subjects, left to right. Uses MOSS layout boxes. Leave off with a hand-drawn layout."){set("columns",if(it)"1" else "")}
                Toggle("Expand subject descriptions",sheet.get("expand")=="1","Off keeps numbered mentions. On adds the subject’s details at each mention."){set("expand",if(it)"1" else "")}
            }
        }
    }

    val missing=remember(sheet){subjectPattern.findAll(sheet.get("scene")).map{it.groupValues[1]}
        .filter{it.toIntOrNull() !in sheet.ids}.distinct().toList()}
    if(missing.isNotEmpty()){
        Text("Scene mentions deleted subjects ("+missing.joinToString()+"). Edit Scene or remove their names.",color=Color(0xffffcd90),fontSize=13.sp)
        Tools{Tool("Remove missing mentions"){update(sheet.clearMissingMentions())}}
    }
    if(tab==0){
        if(sheet.ids.isEmpty())Text("No subjects. Add one or describe a scene on its own.",color=accent)
        for(i in sheet.ids)key(i){
            val prefix="s$i"
            Fold("Subject $i"+if(sheet.active(prefix))"" else " · Off",tools={binding(prefix);DeleteSubject(i){remove=i}}){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Include",Modifier.padding(end=8.dp),fontSize=14.sp)
                    toggle(prefix)
                    Spacer(Modifier.weight(1f))
                    Tool("Duplicate",enabled=sheet.canAdd){update(sheet.add(i))}
                }
                section("$prefix.basics","Basics",false){
                    for((k,label) in subjectBasics)key(k){field("$prefix.$k",label)}
                }
                section("$prefix.appearance","Appearance",false){
                    for(k in listOf("face","height","body","chest","butt","skin","hands","feet"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                section("$prefix.hair","Hair",true){
                    for(k in listOf("color","length","style"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                section("$prefix.clothes","Clothing",true){
                    for(k in listOf("headwear","upper","lower"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                CharacterLibrary(sheet,i,::update)
            }
        }
        Tool("+ Add subject",Modifier.fillMaxWidth(),enabled=sheet.canAdd){update(sheet.add())}
    }
    if(tab==1)for((k,label) in sharedFields)key(k){
        Fold(label,k=="scene",{binding(k);toggle(k)}){field(k,label,false)}
    }
    if(tab==2){
        Note("Tap Attach image where a subject or field offers it. It adds an Image Reference node, connects it and asks for a photo. Adjust crop and mask on that node.",accent)
        Note("Up to three images including KSampler inputs. Empty slots are skipped.")
        for((i,port) in referencePorts.withIndex()){
            val options=listOf("Disconnected")+sources.map{"#${it.id} ${named.name(it)}"}
            StudioChoice("Image ${i+1}",options.firstOrNull{it.startsWith("#${ins[port]} ")}?:options.first(),options){choice->
                val id=choice.substringBefore(" ").removePrefix("#").toIntOrNull()
                change(p,if(id==null)ins-port else ins+(port to id))
            }
            StudioChoice("Use for",targets[p["target$i"]]?: "Choose a field",targets.filterKeys(::takesImage).values.toList()){label->
                change(p+("target$i" to targets.entries.first{it.value==label}.key),ins)
            }
        }
    }
    if(tab!=3)return
    val result=remember(p,ins,graph){
        runCatching{
            val draft=node.copy(params=p,ins=ins)
            val g=graph.replace(draft).unroute()
            g.resolveAdvanced(g.index.getValue(node.id))
        }
    }
    if(warning.isNotEmpty())Text(warning,color=MaterialTheme.colorScheme.error)
    result.exceptionOrNull()?.let{Text(it.message?:"Check reference connections.",color=MaterialTheme.colorScheme.error)}
    result.getOrNull()?.let{out->
        Text("Compiled prompt  ·  ${out.images.size} / 3 images",fontWeight=FontWeight.SemiBold,color=accent)
        SelectionContainer{Text(out.text.ifBlank{"Fill in any field to begin."},fontSize=14.sp)}
        PromptMeter(out.text,vm)
        val review=remember(graph,p,ins){
            runCatching{promptReview(graph.replace(node.copy(params=p,ins=ins)).pipeline().first)}
                .getOrElse{listOf(it.message?:"Check the active workflow.")}
        }
        review.forEach{Note(it)}
        if(sheet.get("columns")=="1")Note("MOSS assigns each active subject a column in list order.")
        Tool("Copy to offline chat",enabled=out.text.isNotBlank() && !vm.chat.running){
            vm.chat.question=("Improve this image prompt while preserving subject numbers and all specific traits. Return only the prompt.\n"+out.text).take(8192)
            warning="Copied to Offline chat in Menu."
        }
    }
}

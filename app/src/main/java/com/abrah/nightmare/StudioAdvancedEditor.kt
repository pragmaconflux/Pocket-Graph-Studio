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
            Box(Modifier.weight(if(i==0 || i==3)1.15f else 1f).heightIn(min=46.dp)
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
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.fillMaxWidth().background(Color(0xff30343c),RoundedCornerShape(10.dp)).padding(horizontal=8.dp),
            verticalAlignment=Alignment.CenterVertically){
            Text((if(open)"▾  " else "▸  ")+label,Modifier.weight(1f).clickable{open=!open}.padding(vertical=13.dp),
                fontSize=15.sp,fontWeight=FontWeight.SemiBold)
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
        Text("Save or replace this subject’s text and weights. Photos stay on their own nodes.",fontSize=12.sp)
        OutlinedTextField(name,{name=it.take(48)},label={Text("Preset name")},singleLine=true,modifier=Modifier.fillMaxWidth())
        val k=name.trim()
        TextButton(enabled=k.isNotBlank() && k !in names && sheet.subject(id).isNotEmpty() && names.size<60,onClick={
            prefs.edit().putString(k,JSONObject(sheet.subject(id)).toString()).apply()
            names=(names+k).sorted()
            name=""
        }){Text("Save Subject $id")}
        for(title in names)Row{
            TextButton(modifier=Modifier.weight(1f),onClick={
                val obj=JSONObject(prefs.getString(title,"{}")!!)
                apply(sheet.applySubject(id,obj.keys().asSequence().associateWith{obj.getString(it)}))
            }){Text(title)}
            TextButton(onClick={
                if(confirm==title){prefs.edit().remove(title).apply();names=names-title;confirm=""}
                else confirm=title
            }){Text(if(confirm==title)"Confirm" else "Delete")}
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
                val slot=referencePorts.indices.firstOrNull{p["target$it"]==destination && referencePorts[it] in ins}
                    ?:referencePorts.indices.firstOrNull{referencePorts[it] !in ins}
                    ?:referencePorts.indices.firstOrNull{i->graph.index[ins[referencePorts[i]]]?.let{
                        it.kind==StudioType.REFERENCE && it.value("photo").isBlank() && it.value("locked")!="on"
                    }==true}
                    ?:error("All three images are in use. Disconnect one first.")
                val port=referencePorts[slot]
                val old=graph.index[ins[port]]
                val reusable=old?.takeIf{it.kind==StudioType.REFERENCE && it.value("locked")!="on" &&
                    graph.nodes.filter{it.id!=node.id}.none{other->it.id in other.ins.values} && ins.values.count{v->v==it.id}==1}
                require(old?.params?.get("locked")!="on"){"Unlock the reference before replacing it."}
                val fresh=reusable?:graph.add(StudioType.REFERENCE,
                    ((graph.nodes.minOfOrNull{it.x}?:0f)-340f).coerceAtLeast(-49999f),node.y).nodes.last()
                val photo=withContext(Dispatchers.IO){importPhoto(ctx,uri)}
                val ref=fresh.copy(params=StudioType.REFERENCE.defaults+("photo" to photo))
                stage(pending+(ref.id to ref))
                change(p+("target$slot" to destination),ins+(port to ref.id))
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
        AlertDialog(onDismissRequest={remove=0},title={Text("Delete Subject $remove?")},
            text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("This removes the subject’s details. Other subject numbers stay the same.")
                    if(plan.mentions)Text("Review mentions of Subject $remove in Scene before applying.",color=accent)
                    if(plan.disconnected.isNotEmpty()){
                        Text("Its image links will disconnect. Shared nodes and original photos stay safe.")
                        if(plan.optional.isNotEmpty())Text("Also remove from the canvas",fontWeight=FontWeight.SemiBold)
                        for(ref in plan.optional){
                            Row(Modifier.fillMaxWidth().clickable{chosen=if(ref in chosen)chosen-ref else chosen+ref},
                                verticalAlignment=Alignment.CenterVertically){
                                Checkbox(ref in chosen,{chosen=if(it)chosen+ref else chosen-ref})
                                Text("Image Reference #$ref")
                            }
                        }
                    }
                }
            },confirmButton={TextButton(onClick={
                detach(plan.disconnected,chosen)
                change(plan.draft.params,plan.draft.ins)
                remove=0
            }){Text("Delete subject",color=Color(0xffffaaaa))}},
            dismissButton={TextButton(onClick={remove=0}){Text("Cancel")}})
    }
    @Composable fun binding(k:String){
        val portIndex=referencePorts.indices.firstOrNull{p["target$it"]==k && referencePorts[it] in ins}
        var show by remember(k){mutableStateOf(false)}
        Box{
            TextButton(onClick={show=true},contentPadding=PaddingValues(horizontal=6.dp)){
                Text(if(portIndex==null)"○ Ref" else {
                    val src=graph.index[ins[referencePorts[portIndex]]]
                    (if(src?.params?.get("photo")=="")"○ " else "● ")+"#${src?.id}"
                },color=accent,fontSize=13.sp)
            }
            DropdownMenu(expanded=show,onDismissRequest={show=false}){
                DropdownMenuItem(text={Text(if(portIndex==null)"Choose photo…" else "Choose or replace photo…")},onClick={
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
                    val old=if(current<0)"" else " · "+targets[p["target$current"]].orEmpty()
                    DropdownMenuItem(text={Text("#${src.id} ${src.title}$old")},enabled=slot>=0,onClick={
                        val keep=if(portIndex!=null)ins-referencePorts[portIndex] else ins
                        change(p+("target$slot" to k),keep+(referencePorts[slot] to src.id))
                        show=false
                    })
                }
            }
        }
    }
    @Composable fun toggle(k:String){
        val on=sheet.get("off:$k")!="1"
        Switch(checked=on,onCheckedChange={set("off:$k",if(it)"" else "1")})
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
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
            OutlinedTextField(value,::accept,label={Text(if(sheet.get("off:$k")=="1")"$label · Off" else label)},modifier=Modifier.fillMaxWidth(),minLines=if(k=="scene")3 else 1,maxLines=8)
            Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
                if(showRef){
                    binding(k)
                    val skipped=sheet.get("off:$k")=="1"
                    TextButton(onClick={set("off:$k",if(skipped)"" else "1")},
                        contentPadding=PaddingValues(horizontal=5.dp)){
                        Text(if(skipped)"Enable" else "Bypass",
                            color=if(skipped)Color(0xffffcd90) else accent,fontSize=12.sp)
                    }
                }
                TextButton(onClick={weight=!weight}){Text("Weight ×"+sheet.get("w:$k").ifEmpty{"1.0"},fontSize=12.sp)}
            }
            if(weight)Slider(sheet.get("w:$k").toFloatOrNull()?.coerceIn(.1f,2f)?:1f,{
                set("w:$k", "%.1f".format(java.util.Locale.US,it))
            },valueRange=.1f..2f,steps=18)
            if(k=="scene") Fold("Scene tools"){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Subject shortcuts",Modifier.weight(1f))
                    Switch(sheet.get("shortcuts")!="off",{set("shortcuts",if(it)"" else "off")})
                }
                if(sheet.get("shortcuts")!="off")Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    for(i in sheet.ids)OutlinedButton(enabled=sheet.active("s$i"),onClick={
                        val a=value.selection.min
                        val b=value.selection.max
                        val before=if(value.text.getOrNull(a-1)?.isLetterOrDigit()==true)" " else ""
                        val after=if(value.text.getOrNull(b)?.isWhitespace()==true)"" else " "
                        val token=before+"Subject $i"+after
                        accept(TextFieldValue(value.text.replaceRange(a,b,token),TextRange(a+token.length)))
                    }){Text("Subject $i")}
                }
                var draft by remember(value.text){mutableStateOf<String?>(null)}
                var rewriting by remember{mutableStateOf(false)}
                TextButton(enabled=!vm.busy && !rewriting && value.text.isNotBlank(),onClick={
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
                }){Text(if(rewriting)"Working…" else "Offline scene rewrite")}
                draft?.let{out->
                    Text(out)
                    Row{
                        TextButton(onClick={accept(TextFieldValue(out,TextRange(out.length)));draft=null}){Text("Use rewrite")}
                        TextButton(onClick={draft=null}){Text("Discard")}
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Expand subject descriptions",Modifier.weight(1f))
                    Switch(sheet.get("expand")=="1",{set("expand",if(it)"1" else "")})
                }
                Text("Off keeps numbered mentions. On adds the subject’s details at each mention.",fontSize=12.sp)
            }
        }
    }

    val missing=remember(sheet){subjectPattern.findAll(sheet.get("scene")).map{it.groupValues[1]}
        .filter{it.toIntOrNull() !in sheet.ids}.distinct().toList()}
    if(missing.isNotEmpty()){
        Text("Scene mentions deleted subjects ("+missing.joinToString()+"). Edit Scene or remove their names.",color=Color(0xffffcd90),fontSize=13.sp)
        TextButton(onClick={update(sheet.clearMissingMentions())}){Text("Remove missing mentions")}
    }
    if(tab==0){
        if(sheet.ids.isEmpty())Text("No subjects. Add one or describe a scene on its own.",color=accent)
        for(i in sheet.ids)key(i){
            val prefix="s$i"
            Fold("Subject $i"+if(sheet.active(prefix))"" else " · Off",tools={binding(prefix);DeleteSubject(i){remove=i}}){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Include",Modifier.weight(1f))
                    toggle(prefix)
                    TextButton(enabled=sheet.canAdd,onClick={update(sheet.add(i))}){Text("Duplicate")}
                }
                Fold("Basics"){
                    for((k,label) in subjectBasics)key(k){field("$prefix.$k",label)}
                }
                Fold("Appearance"){
                    for(k in listOf("face","body","skin","hands","feet"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                Fold("Hair",tools={binding("$prefix.hair");toggle("$prefix.hair")}){
                    for(k in listOf("color","length","style"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                Fold("Clothing",tools={binding("$prefix.clothes");toggle("$prefix.clothes")}){
                    for(k in listOf("headwear","upper","lower"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                CharacterLibrary(sheet,i,::update)
            }
        }
        OutlinedButton(enabled=sheet.canAdd,onClick={update(sheet.add())},modifier=Modifier.fillMaxWidth()){Text("+ Add subject")}
    }
    if(tab==1)for((k,label) in sharedFields)key(k){
        Fold(label,k=="scene",{binding(k);toggle(k)}){field(k,label,false)}
    }
    if(tab==2){
        Text("Tap Ref beside a subject or field to choose a photo. Adjust crop and mask on its Image Reference node.",fontSize=13.sp,color=accent)
        Text("Up to three images including KSampler inputs. Empty slots are skipped.",fontSize=13.sp)
        for((i,port) in referencePorts.withIndex()){
            val options=listOf("Disconnected")+sources.map{"#${it.id} ${it.title}"}
            StudioChoice("Image ${i+1}",options.firstOrNull{it.startsWith("#${ins[port]} ")}?:options.first(),options){choice->
                val id=choice.substringBefore(" ").removePrefix("#").toIntOrNull()
                change(p,if(id==null)ins-port else ins+(port to id))
            }
            StudioChoice("Use for",targets[p["target$i"]]?: "Choose a field",targets.values.toList()){label->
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
    }
}

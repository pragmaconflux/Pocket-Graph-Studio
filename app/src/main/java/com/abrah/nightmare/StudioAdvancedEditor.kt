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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val accent=StudioChrome.mint

@Composable internal fun PromptTabs(current:Int,enabled:Boolean,choose:(Int)->Unit){
    EditorTabs(listOf("Character","Scene & style","Preview"),current,enabled,choose)
}

@Composable internal fun EditorTabs(labels:List<String>,selected:Int,enabled:Boolean=true,choose:(Int)->Unit){
    Row(Modifier.fillMaxWidth()){
        labels.forEachIndexed{i,label->
            val active=selected==i
            Column(Modifier.weight(1f).selectable(active,enabled=enabled,role=Role.Tab){choose(i)},horizontalAlignment=Alignment.CenterHorizontally){
                Text(label,Modifier.padding(vertical=10.dp),fontSize=13.sp,fontWeight=FontWeight.SemiBold,
                    color=if(active)accent else StudioChrome.secondary)
                HorizontalDivider(thickness=2.dp,color=if(active)accent else StudioChrome.divider)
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
        Row(Modifier.fillMaxWidth().background(StudioChrome.well,RoundedCornerShape(10.dp)).padding(horizontal=8.dp),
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
                                        tab:Int,detach:(Set<Int>)->Unit,
                                        change:(Map<String,String>,Map<String,Int>)->Unit){
    val sheet=remember(p["builder"]){PromptSheet.read(p.getValue("builder"))}
    val targets=remember(sheet.ids){sheet.targets()}
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val graph=vm.graph
    val named=graph.replace(node.copy(params=p,ins=ins))
    var warning by remember{mutableStateOf("")}
    var remove by remember{mutableIntStateOf(0)}
    LaunchedEffect(warning){if(warning.isNotBlank())vm.notice=warning}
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
                detach(chosen)
                change(plan.draft.params,plan.draft.ins)
                remove=0
            }){Text("Delete subject")}},
            dismissButton={TextButton(onClick={remove=0}){Text("Cancel")}})
    }
    @Composable fun toggle(k:String,label:String=targets[k]?:k){
        val on=sheet.get("off:$k")!="1"
        Switch(checked=on,onCheckedChange={set("off:$k",if(it)"" else "1")},modifier=Modifier.semantics{contentDescription="Use $label"})
    }
    // Switching off keeps the text, so switching back on restores it.
    @Composable fun section(k:String,label:String,content:@Composable ()->Unit){
        val off=sheet.get("off:$k")=="1"
        Fold(if(off)"$label · Off" else label,tools={toggle(k,"Subject ${k.substringBefore('.').drop(1)} $label")}){
            if(off)Note("Left out of the prompt. Your text is kept.") else content()
        }
    }
    @Composable fun field(k:String,label:String,inlineToggle:Boolean=true){
        var value by remember(k){mutableStateOf(TextFieldValue(sheet.get(k)))}
        LaunchedEffect(sheet.get(k)){if(value.text!=sheet.get(k))value=TextFieldValue(sheet.get(k))}
        fun accept(v:TextFieldValue){
            if(v.text.length<=StudioPrompt.CHARACTERS && sheet.set(k,v.text).json().length<=131072){
                value=v
                if(v.text!=sheet.get(k))set(k,v.text)
            }else warning=StudioPrompt.TOO_LONG
        }
        var weight by remember(k){mutableStateOf(false)}
        if(inlineToggle && sheet.get("off:$k")=="1"){
            Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                Text("$label · Off",Modifier.weight(1f),color=StudioChrome.secondary,fontSize=14.sp)
                toggle(k)
            }
            return
        }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
            OutlinedTextField(value,::accept,label={Text(if(sheet.get("off:$k")=="1")"$label · Off" else label)},modifier=Modifier.fillMaxWidth(),minLines=if(k=="scene")3 else 1,maxLines=8)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                if(inlineToggle){
                    toggle(k)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick={weight=!weight},contentPadding=PaddingValues(horizontal=5.dp)){Text((if(weight)"▾ " else "▸ ")+"Weight ×"+sheet.get("w:$k").ifEmpty{"1.0"},fontSize=12.sp)}
            }
            if(weight)Level("$label weight",sheet.get("w:$k").ifEmpty{"1.0"}){Slider(sheet.get("w:$k").toFloatOrNull()?.coerceIn(.1f,2f)?:1f,{
                set("w:$k", "%.1f".format(java.util.Locale.US,it))
            },it,valueRange=.1f..2f,steps=18)}
            if(k=="scene") Fold("Scene tools"){
                Completion(vm,value.text){accept(TextFieldValue(it,androidx.compose.ui.text.TextRange(it.length)))}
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
            Fold("Subject $i"+if(sheet.active(prefix))"" else " · Off",tools={DeleteSubject(i){remove=i}}){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Include",Modifier.padding(end=8.dp),fontSize=14.sp)
                    toggle(prefix)
                    Spacer(Modifier.weight(1f))
                    Tool("Duplicate",enabled=sheet.canAdd){update(sheet.add(i))}
                }
                section("$prefix.basics","Basics"){
                    for((k,label) in subjectBasics)key(k){field("$prefix.$k",label)}
                }
                section("$prefix.appearance","Appearance"){
                    for(k in listOf("face","height","body","chest","butt","skin","hands","feet"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                section("$prefix.hair","Hair"){
                    for(k in listOf("color","length","style"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                section("$prefix.clothes","Clothing"){
                    for(k in listOf("headwear","upper","lower"))key(k){field("$prefix.$k",traits.getValue(k))}
                }
                CharacterLibrary(sheet,i,::update)
            }
        }
        Tool("+ Add subject",Modifier.fillMaxWidth(),enabled=sheet.canAdd){update(sheet.add())}
    }
    if(tab==1)CreativeTools(sheet,::update)
    if(tab==1)for((k,label) in sharedFields)key(k){
        Fold(label,k=="scene",{toggle(k)}){field(k,label,false)}
    }
    if(tab!=2)return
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
        val export=androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")){uri->
            if(uri!=null)scope.launch{
                try{
                    withContext(Dispatchers.IO){checkNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(out.text)}}
                    vm.notice="Prompt exported."
                }catch(e:Exception){vm.notice="Could not save the prompt."}
            }
        }
        Text("Compiled prompt",fontWeight=FontWeight.SemiBold,color=accent)
        SelectionContainer{Text(out.text.ifBlank{"Fill in any field to begin."},fontSize=14.sp)}
        PromptMeter(out.text,vm)
        val review=remember(graph,p,ins){
            runCatching{
                val pipe = graph.replace(node.copy(params=p,ins=ins)).pipeline()
                val review = promptReview(pipe.first)
                if (pipe.first.subtraction > 0 && pipe.stages.any {
                        it.node.kind == StudioType.DETAIL && it.node.ins["settings"] == pipe.sampler
                    }) review + "Negative Subtract applies to the base image. Detail crops use the regular refinement pass."
                else review
            }
                .getOrElse{listOf(it.message?:"Check the active workflow.")}
        }
        review.forEach{Note(it)}
        if(sheet.get("columns")=="1")Note("MOSS assigns each active subject a column in list order.")
        Tool("Export prompt (.txt)",Modifier.fillMaxWidth(),on=true,enabled=out.text.isNotBlank()){export.launch("Studio-prompt.txt")}
        Tool("Copy to offline chat",enabled=out.text.isNotBlank() && !vm.chat.running){
            vm.chat.question=("Improve this image prompt while preserving subject numbers and all specific traits. Return only the prompt.\n"+out.text).take(8192)
            warning="Copied to Offline chat in Menu."
        }
    }
}

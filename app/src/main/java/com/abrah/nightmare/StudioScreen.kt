package com.abrah.nightmare

import androidx.activity.compose.BackHandler
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val blue = Color(0xff9ac5ff)
private val chrome = Color(0xff202126)

@Composable
internal fun StudioScreen(setup: PocketSetup, vm: StudioEngine) {
    var canvas by remember { mutableStateOf<StudioCanvas?>(null) }
    var field by remember { mutableStateOf<StudioField?>(null) }
    var actions by remember { mutableIntStateOf(0) }
    var warn by remember { mutableStateOf<StudioPlan?>(null) }
    var library by remember { mutableStateOf(false) }
    var showImage by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var zoom by remember { mutableIntStateOf(100) }
    var hint by remember { mutableStateOf<String?>(null) }
    val view = LocalView.current
    DisposableEffect(vm.busy,view) {
        val original = view.keepScreenOn
        if (vm.busy) view.keepScreenOn = true
        onDispose { view.keepScreenOn = original }
    }
    val pick = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) vm.read(it) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/json")) { if (it != null) vm.export(it,vm.graph.json()) }
    val logs = rememberLauncherForActivityResult(CreateDocument("text/plain")) { if (it != null) vm.exportDiagnostics(it) }
    val folder=rememberLauncherForActivityResult(OpenDocumentTree()) { if(it!=null) vm.importWan(it) }
    val graph = vm.graph
    val photos=rememberPhotos(graph)
    val clip=vm.lastClip
    LaunchedEffect(graph.video) { hint=null; field=null; showImage=false }
    val preview = vm.preview
    val busy = vm.busy
    val reset = vm.reset
    MaterialTheme(colorScheme = darkColorScheme(primary = blue, background = chrome, surface = chrome,
        surfaceContainerHigh = Color(0xff282a30), onSurface = Color(0xffeceef4))) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding(),color=chrome,contentColor=MaterialTheme.colorScheme.onSurface) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().zIndex(1f).background(chrome).heightIn(min=54.dp).padding(horizontal=6.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    StudioMenu(vm,fit={canvas?.fit()},add={library=true},result={showImage=true},
                        openJson={pick.launch(arrayOf("*/*"))}, exportJson={save.launch(if(graph.video) "PocketGraph-Wan-I2V.json" else "PocketGraph-MOSS.json")},
                        logs={logs.launch("PocketGraph-Studio-"+System.currentTimeMillis()+".txt")})
                    Column(Modifier.weight(1f)) {
                        Text(if(vm.dirty) "Studio *" else "Studio",color=Color.White, fontSize=16.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
                        Text(if (setup.ready) "v${setup.runtimeArch}" else "Canvas only",fontSize=11.sp,color=blue)
                    }
                    TextButton(enabled=vm.canUndo,onClick={vm.undo()},contentPadding=PaddingValues(2.dp)) { Text("Undo") }
                    TextButton(enabled=vm.canRedo,onClick={vm.redo()},contentPadding=PaddingValues(2.dp)) { Text("Redo") }
                    TextButton(enabled=vm.hasResult,onClick={showImage=true}) { Text("Result") }
                }
                WorkflowTabs(vm)
                Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                    AndroidView(factory={ctx -> StudioCanvas(ctx).also { v ->
                        v.vm=vm
                        v.edit={selected=it}
                        v.actions={actions=it}
                        v.quickEdit={id,k,x,y -> field=StudioField(id,k,x,y)}
                        v.showImage={showImage=true}
                        v.tip={hint=it}
                        v.zoomChanged={zoom=it}
                        canvas=v
                    }}, modifier=Modifier.fillMaxSize().clipToBounds(),update={ v ->
                        // AndroidView tracks the graph and result snapshots to invalidate its native canvas.
                        v.contentDescription="Workflow with ${graph.nodes.size} nodes, " + (if (busy) "running" else "idle") +
                            (if (preview != null) ", result available" else "")
                        v.photos=photos
                        v.clipAvailable=clip!=null
                        v.isActivated=vm.lit.isNotEmpty()
                        v.sync(reset)
                    })
                    if (hint != null) Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), shape=RoundedCornerShape(10.dp)) {
                        Text(hint.orEmpty(), color=blue,modifier=Modifier.padding(10.dp),fontSize=13.sp)
                    }
                }
                StatsStrip(vm)
                if (busy) RenderProgress(vm)
                Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={library=true}) { Text("+ Node") }
                    TextButton(onClick={canvas?.fit()}) { Text("Fit · $zoom%") }
                    Spacer(Modifier.width(8.dp))
                    if (!busy) Text(if(vm.importing && graph.video) vm.importLabel else vm.status, fontSize=12.sp, maxLines=2, color=Color(0xffc4ccd8))
                }
                Button(enabled=!vm.releasing && !vm.videoBusy && !vm.importing,onClick={
                    if (graph.video && !vm.videoReady) folder.launch(null)
                    else if (graph.video) vm.submitVideo()
                    else if (!setup.ready) setup.canvas=false
                    else {
                        val plan=runCatching { vm.graph.compile() }.getOrNull()
                        if(plan!=null && maxOf(plan.width,plan.height)>1024) warn=plan else vm.submit()
                    }
                },
                    modifier=Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,bottom=10.dp).height(48.dp),
                    shape=RoundedCornerShape(12.dp),colors=ButtonDefaults.buttonColors(containerColor=Color(0xff3475db),contentColor=Color.White)) {
                    Text(when { vm.videoBusy -> "Generating video…"; vm.importing -> "Importing…"
                        graph.video && !vm.videoReady -> "Import WAN-Video folder"
                        graph.video -> "▶   Queue Video"
                        !setup.ready -> "Set up MOSS"; busy -> "+ Queue prompt  ·  ${vm.waiting} waiting"; else -> "▶   Queue Prompt" },
                        fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                }
            }
            if(showImage && graph.video && clip!=null) {
                BackHandler { showImage=false }
                Surface(Modifier.fillMaxSize().zIndex(2f),color=Color.Black) {
                    Column(Modifier.fillMaxSize().padding(horizontal=14.dp)) {
                        TextButton(onClick={showImage=false}) { Text("‹  Back to graph") }
                        ClipResult(clip,Modifier.fillMaxWidth().weight(1f))
                        Text("Movies/PocketGraphStudio",Modifier.padding(vertical=12.dp),fontSize=13.sp,color=Color.White)
                    }
                }
            } else if (showImage && !graph.video && preview!=null) {
                BackHandler { showImage=false }
                Surface(Modifier.fillMaxSize().zIndex(2f),color=Color.Black) {
                    Column(Modifier.fillMaxSize().padding(horizontal=14.dp)) {
                        Row(Modifier.fillMaxWidth().heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={showImage=false}) { Text("‹  Back to graph") }
                            Spacer(Modifier.weight(1f))
                            Text("${preview.width} × ${preview.height}",fontSize=14.sp,color=Color.White)
                        }
                        ZoomResult(preview,Modifier.fillMaxWidth().weight(1f))
                        Text("Pictures/PocketGraphStudio",Modifier.padding(vertical=12.dp),fontSize=13.sp,color=Color.White)
                    }
                }
            }
            field?.let { hit ->
                graph.index[hit.id]?.let { node ->
                    Box(Modifier.fillMaxSize().imePadding().zIndex(3f)) {
                        QuickField(hit,node,vm,close={field=null},more={field=null;selected=hit.id})
                    }
                }
            }
        }
        }
        graph.index[actions]?.let { node -> NodeActions(vm,node) { actions=0 } }
        warn?.let { plan ->
            AlertDialog(onDismissRequest={warn=null},title={Text("Experimental resolution")},
                text={Text("${plan.width} × ${plan.height} can exceed available memory, heat the phone or stop the app. Try 1152 first. Your draft is auto-saved.")},
                confirmButton={TextButton(onClick={warn=null;vm.submit()}) { Text("Queue anyway") }},
                dismissButton={TextButton(onClick={warn=null}) { Text("Cancel") }})
        }
        if (library) {
            var search by remember { mutableStateOf("") }
            AlertDialog(onDismissRequest={library=false},title={Text("Add node")},text={
                Column {
                    OutlinedTextField(search,{search=it},label={Text("Search nodes")},singleLine=true)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        for (t in StudioType.entries.filter { it.video==graph.video && (it.title+" "+it.desktop).contains(search,true) }) {
                            Text(t.title,Modifier.fillMaxWidth().clickable {
                                library=false
                                try { canvas?.add(t) } catch (e:Exception) { vm.notice=e.message }
                            }.padding(vertical=14.dp),color=Color(StudioCanvas.color(t.output)),fontSize=16.sp)
                        }
                    }
                }
            }, confirmButton={TextButton(onClick={library=false}) {Text("Close")}})
        }
        graph.index[selected]?.let { node ->
            key(node.id) { StudioEditor(node,vm) { selected=0 } }
        }
        vm.notice?.let { msg ->
            AlertDialog(onDismissRequest={vm.notice=null},title={Text("Studio")},text={Text(msg,Modifier.verticalScroll(rememberScrollState()))},
                confirmButton={TextButton(onClick={vm.notice=null}) {Text("OK")}})
        }
    }
}

@Composable
private fun StudioEditor(node: StudioNode, vm: StudioEngine, close: () -> Unit) {
    var values by remember { mutableStateOf(node.params) }
    var ins by remember { mutableStateOf(node.ins) }
    val ctx=LocalContext.current
    val imagePicker=rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if(uri!=null && uri.scheme=="content") {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onFailure { vm.notice="The photo may need to be selected again after restart." }
            vm.change(vm.graph.replace(node.copy(params=mapOf("source" to uri.toString()))))
            close()
        }
    }
    var invalid by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri!=null) vm.importAdapter(uri) { values = values + ("lora" to it) }
    }
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth().widthIn(max=560.dp).padding(16.dp).imePadding(),
            shape=RoundedCornerShape(20.dp),color=chrome,contentColor=MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text("#${node.id}    ${node.title}",color=Color(StudioCanvas.color(node.kind.output)),fontSize=20.sp,fontWeight=FontWeight.SemiBold)
                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    for ((k,v) in values) {
                        val choices = fieldOptions(k,vm)
                        when {
                            k=="source" -> {
                                Text(photoLabel(v),color=blue)
                                Button(onClick={imagePicker.launch(arrayOf("image/*"))}) { Text("Choose image…") }
                                OutlinedButton(onClick={
                                    vm.change(vm.graph.replace(node.copy(params=mapOf("source" to "Latest result"))))
                                    close()
                                }) { Text("Use latest Studio image") }
                                Text("Choosing an image applies immediately. Local saves remember the selection. Exported JSON leaves out the photo and its location.",fontSize=13.sp)
                            }
                            node.kind.video && node.kind.fixed(k) -> {
                                Text("$k    $v   ·   fixed",color=blue)
                                val filename=when(k) {
                                    "model" -> "dit.gguf"
                                    "encoder" -> "umt5.gguf"
                                    "vae" -> "tae.safetensors"
                                    else -> null
                                }
                                if(filename!=null) Text("WAN-Video / $filename\nThis loader uses the verified Wan 2.2 Turbo pack.",fontSize=14.sp)
                            }
                            choices.isNotEmpty() -> StudioChoice(k,v,choices){values=values+(k to it)}
                            k in listOf("model","encoder","vae") -> {
                                Text(v,fontSize=18.sp)
                                Text(when(k) { "model" -> "dit.gguf"; "encoder" -> "llm.gguf  +  tokenizer.json"; else -> "vae.safetensors" },color=blue)
                                Text("This loader uses the installed MOSS-S24 pack. Other model families are unavailable in this build.",fontSize=14.sp)
                            }
                            else -> OutlinedTextField(v,{ s -> if (s.length<=32768) values=values+(k to s) },
                                modifier=Modifier.fillMaxWidth(),label={Text(k)},singleLine=k!="text",
                                minLines=if (k=="text") 5 else 1, maxLines=if(k=="text") 12 else 1,
                                keyboardOptions=KeyboardOptions(keyboardType=when(k){
                                    "steps","seed" -> KeyboardType.Number
                                    "cfg" -> KeyboardType.Decimal
                                    else -> KeyboardType.Text
                                }))
                        }
                    }
                    when (node.kind) {
                        StudioType.I2V -> Text("Experimental · ${(values["seconds"]?.toIntOrNull() ?: 1)*24+1} frames at 24 fps. Start with one second and keep Studio open.",fontSize=13.sp)
                        StudioType.WAN_SAMPLE -> Text("The mobile Wan 2.2 Turbo preset uses four LCM steps. Seed 0 randomizes.",fontSize=13.sp)
                        StudioType.VIDEO -> Text("Saves an MP4 in Movies/PocketGraphStudio. Result plays the last video.",fontSize=13.sp)
                        StudioType.LORA,StudioType.WAN_LORA -> {
                            OutlinedButton(enabled=!vm.importing,onClick={pick.launch(arrayOf("*/*"))}) {
                                Text(if(vm.importing) "Importing…" else "Import .safetensors")
                            }
                            Text(if(node.kind.video) "Use only Wan 2.2 TI2V 5B adapters. None bypasses this node. Studio cannot check model compatibility." else "Use lora_latest at 1.0 for the 8-step preset. Chain additional model LoRAs before KSampler. Strength range −2 to 2.",fontSize=13.sp)
                        }
                        StudioType.SAMPLE -> Text("After sets the next seed when queued. Batch runs 1–5 images sequentially. Fixed repeats the seed. Seed 0 randomizes. Use 8 steps and CFG 1 with the speed LoRA. Negative conditioning requires CFG above 1.",fontSize=13.sp)
                        StudioType.SAVE -> Text("Saves a PNG in Pictures/PocketGraphStudio. Result opens your last image.",fontSize=13.sp)
                        else -> Unit
                    }
                    if (node.kind.inputs.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Connections",fontWeight=FontWeight.SemiBold)
                        for ((name,type) in node.kind.inputs) {
                            val choices = listOf("Disconnected") + vm.graph.nodes.filter { it.id!=node.id && it.kind.output==type }
                                .map { "#${it.id} ${it.title}" }
                            StudioChoice(name,choices.firstOrNull { it.startsWith("#${ins[name]} ") } ?: "Disconnected",choices) { picked ->
                                val id=picked.substringBefore(' ').removePrefix("#").toIntOrNull()
                                ins=if (id==null) ins-name else ins+(name to id)
                            }
                        }
                    }
                    invalid?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={vm.change(vm.graph.remove(node.id)); close()}) {Text("Delete",color=Color(0xffffa6a6))}
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick=close) {Text("Cancel")}
                    Button(enabled=!vm.importing,onClick={
                        try {
                            for ((k,v) in values) StudioGraph.validateField(k,v)
                            var g=vm.graph.replace(node.copy(params=values,ins=emptyMap()))
                            for ((key,id) in ins) g=g.connect(id,node.id,key)
                            vm.change(g); close()
                        } catch(e:Exception) { invalid=e.message }
                    }) {Text("Apply")}
                }
            }
        }
    }
}

@Composable
internal fun StudioChoice(title: String,value:String,options:List<String>,choose:(String)->Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().background(Color(0xff16171a),RoundedCornerShape(9.dp)).clickable {open=true}
            .padding(13.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(title,fontSize=13.sp,color=Color.LightGray)
            Text(value,Modifier.weight(1f),fontSize=14.sp,color=blue)
            Text("▾")
        }
        DropdownMenu(expanded=open,onDismissRequest={open=false}) {
            options.forEach { option -> DropdownMenuItem(text={Text(option)},onClick={open=false;choose(option)}) }
        }
    }
}

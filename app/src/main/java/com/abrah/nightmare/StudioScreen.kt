package com.abrah.nightmare

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
    var menu by remember { mutableStateOf(false) }
    var library by remember { mutableStateOf(false) }
    var showImage by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(0) }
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
    val graph = vm.graph
    val preview = vm.preview
    val busy = vm.busy
    val reset = vm.reset
    MaterialTheme(colorScheme = darkColorScheme(primary = blue, background = chrome, surface = chrome,
        surfaceContainerHigh = Color(0xff282a30), onSurface = Color(0xffeceef4))) {
        Column(Modifier.fillMaxSize().background(chrome).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal=6.dp), verticalAlignment=Alignment.CenterVertically) {
                Box {
                    TextButton(onClick={menu=true},contentPadding=PaddingValues(8.dp)) { Text("☰",fontSize=22.sp) }
                    DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                        @Composable fun item(title: String, action: () -> Unit) {
                            DropdownMenuItem(text={Text(title)}, onClick={menu=false;action()})
                        }
                        item("New MOSS workflow") { vm.change(StudioGraph.starter()); vm.reset++ }
                        item("Open workflow…") { pick.launch(arrayOf("*/*")) }
                        item("Save workflow JSON…") { save.launch("PocketGraph-MOSS.json") }
                        item("Export diagnostics…") { logs.launch("PocketGraph-Studio-diagnostics.txt") }
                        item("Canvas controls") {
                            vm.notice = "Tap a node to edit it. Drag to move. Pinch to zoom. Drag from a right socket to a matching input, or tap both in turn. Tap a connected input to unplug it. Fit frames all nodes. Edits autosave locally."
                        }
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("Pocket Graph Studio", fontSize=16.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
                    Text(if (setup.ready) "MOSS SFT   /   v${setup.runtimeArch}" else "Canvas only",fontSize=11.sp,color=blue)
                }
                TextButton(enabled=vm.canUndo,onClick={vm.undo()}) { Text("Undo") }
                TextButton(enabled=preview!=null,onClick={showImage=true}) { Text("Result") }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(factory={ctx -> StudioCanvas(ctx).also { v ->
                    v.vm=vm
                    v.edit={selected=it}
                    v.showImage={showImage=true}
                    v.tip={hint=it}
                    v.zoomChanged={zoom=it}
                    canvas=v
                }}, modifier=Modifier.fillMaxSize(),update={ v ->
                    // AndroidView tracks the graph and result snapshots to invalidate its native canvas.
                    v.contentDescription="Workflow with ${graph.nodes.size} nodes, " + (if (busy) "running" else "idle") +
                        (if (preview != null) ", result available" else "")
                    v.sync(reset)
                })
                if (hint != null) Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), shape=RoundedCornerShape(10.dp)) {
                    Text(hint.orEmpty(), color=blue,modifier=Modifier.padding(10.dp),fontSize=13.sp)
                }
            }
            if (busy) LinearProgressIndicator(progress={vm.fraction},modifier=Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick={library=true}) { Text("+ Node") }
                TextButton(onClick={canvas?.fit()}) { Text("Fit · $zoom%") }
                Spacer(Modifier.weight(1f))
                Text(vm.status, fontSize=12.sp, maxLines=1, color=Color(0xffc4ccd8))
                if (busy) TextButton(onClick={vm.stop()}) { Text("Stop", color=Color(0xffffa4a4)) }
            }
            Button(onClick={if (setup.ready) vm.submit() else setup.canvas=false},
                modifier=Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,bottom=10.dp).height(48.dp),
                shape=RoundedCornerShape(12.dp),colors=ButtonDefaults.buttonColors(containerColor=Color(0xff3475db),contentColor=Color.White)) {
                Text(when { !setup.ready -> "Set up MOSS"; busy -> "+ Queue prompt  ·  ${vm.waiting} waiting"; else -> "▶   Queue Prompt" },
                    fontSize=16.sp,fontWeight=FontWeight.SemiBold)
            }
        }
        if (library) {
            var search by remember { mutableStateOf("") }
            AlertDialog(onDismissRequest={library=false},title={Text("Add node")},text={
                Column {
                    OutlinedTextField(search,{search=it},label={Text("Search nodes")},singleLine=true)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        for (t in StudioType.entries.filter { (it.title+" "+it.desktop).contains(search,true) }) {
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
        if (showImage && preview!=null) Dialog(onDismissRequest={showImage=false},
            properties=DialogProperties(usePlatformDefaultWidth=false)) {
            Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(14.dp)) {
                Image(preview.asImageBitmap(),"Latest image",Modifier.fillMaxWidth().weight(1f))
                Text("${preview.width} × ${preview.height}  ·  Pictures/PocketGraphStudio",fontSize=13.sp,color=Color.White)
                Button(onClick={showImage=false},modifier=Modifier.fillMaxWidth()) { Text("Back to graph") }
            }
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
    var invalid by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri!=null) vm.importAdapter(uri) { values = values + ("lora" to it) }
    }
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxWidth().widthIn(max=560.dp).padding(16.dp).imePadding(),
            shape=RoundedCornerShape(20.dp),color=chrome) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text("#${node.id}    ${node.title}",color=Color(StudioCanvas.color(node.kind.output)),fontSize=20.sp,fontWeight=FontWeight.SemiBold)
                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    for ((k,v) in values) {
                        val choices = when(k) {
                            "width","height" -> (512..1024 step 64).map { it.toString() }
                            "sampler" -> StudioGraph.samplers
                            "scheduler" -> StudioGraph.schedules
                            "lora" -> vm.adapters()
                            else -> emptyList()
                        }
                        when {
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
                        StudioType.LORA -> {
                            OutlinedButton(enabled=!vm.importing,onClick={pick.launch(arrayOf("*/*"))}) {
                                Text(if(vm.importing) "Importing…" else "Import .safetensors")
                            }
                            Text("Use lora_latest at 1.0 for the 8-step preset. Chain additional model LoRAs before KSampler. Strength range −2 to 2.",fontSize=13.sp)
                        }
                        StudioType.SAMPLE -> Text("Seed 0 randomizes. Use 8 steps and CFG 1 with the speed LoRA. Negative conditioning requires CFG above 1.",fontSize=13.sp)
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
                            for ((k,v) in values) when(k) {
                                "seed" -> require((v.toIntOrNull() ?: -1)>=0) { "Use seed 0 to 2147483647." }
                                "steps" -> require((v.toIntOrNull() ?: 0) in 1..50) { "Use 1 to 50 steps." }
                                "cfg" -> require((v.toDoubleOrNull() ?: 0.0) in 1.0..15.0) { "Use CFG 1 to 15." }
                                "strength" -> require((v.toDoubleOrNull() ?: 99.0) in -2.0..2.0) { "Use a strength from −2 to 2." }
                            }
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
private fun StudioChoice(title: String,value:String,options:List<String>,choose:(String)->Unit) {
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

package com.abrah.nightmare

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun RowScope.StudioMenu(vm: StudioEngine, closeTab: (WorkTab) -> Unit, title: (Int) -> Unit, fit: () -> Unit, add: () -> Unit, result: () -> Unit,
                        storage: () -> Unit, tools: () -> Unit, openJson: () -> Unit, exportJson: () -> Unit, logs: () -> Unit) {
    var section by remember { mutableStateOf("") }
    var popup by rememberSaveable { mutableStateOf("") }
    fun close() { section = "" }
    fun dialog(name: String) { close(); popup = name }
    val current = vm.tabs.getOrNull(vm.tab)
    IconButton(onClick = { section = "Menu" }, modifier = Modifier.semantics { contentDescription = "Menu" }) {
        StudioGlyph(StudioIcon.MENU, 21)
    }
    Row(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Switch workflow") { section = "Workflow" }
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(current?.name ?: StudioTabs.BLANK, Modifier.weight(1f, fill = false), maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Spacer(Modifier.width(6.dp))
        StudioGlyph(StudioIcon.DOWN, 15, StudioChrome.secondary)
        if (current?.dirty == true) Box(Modifier.padding(start = 6.dp).size(6.dp)
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp))
            .semantics { contentDescription = "Unsaved changes" })
    }
    if (section.isNotEmpty()) {
        val back: (() -> Unit)? = when (section) {
            "Menu" -> null
            "Edit", "View", "Help" -> { { section = "Studio settings" } }
            else -> { { section = "Menu" } }
        }
        StudioSheet(if (section == "Menu") "Studio" else section, ::close, back) {
            @Composable fun item(label: String, enabled: Boolean = true, action: () -> Unit) {
                StudioRow(label, enabled = enabled) { close(); action() }
            }
            when (section) {
                "Menu" -> {
                    StudioSection("Workspace") {
                        StudioRow("Workflows", StudioIcon.FOLDER, current?.name.orEmpty()) { section = "Workflow" }
                        StudioRow("Create & manage", StudioIcon.GRAPH) { close(); vm.panel="Create & manage" }
                        StudioRow("Node library", StudioIcon.PLUS) { close(); add() }
                        StudioRow("Models & LoRAs", StudioIcon.MODELS) { section = "Models" }
                    }
                    StudioSection("Generation") {
                        StudioRow("MOSS image to image", StudioIcon.PICTURE) {
                            close()
                            vm.openTab(StudioDefault.imageEdit(), "MOSS image to image", null)
                        }
                        StudioRow(STREAM_PANEL, StudioIcon.GRAPH, if (vm.stream.active) "Running" else "With sound") {
                            close()
                            vm.panel = STREAM_PANEL
                        }
                        StudioRow("Queue", StudioIcon.QUEUE, if (vm.waiting > 0) "${vm.waiting} waiting" else "") {
                            close(); vm.panel = "Queue"
                        }
                        StudioRow("Gallery", StudioIcon.PICTURE) { close(); vm.panel = "History" }
                        StudioRow("Performance & recovery", StudioIcon.PULSE) { close(); vm.panel = "Performance & recovery" }
                    }
                    StudioSection("Preferences") {
                        Column(Modifier.padding(horizontal = 14.dp)) {
                            Toggle("Snap to grid", vm.snapNodes) { vm.toggleNodeSnap() }
                            Toggle("Lock node positions", vm.graph.nodes.all { it.pinned }, enabled = vm.graph.nodes.isNotEmpty()) {
                                vm.change(vm.graph.pin(vm.graph.index.keys, it))
                            }
                        }
                        StudioRow("Studio settings", StudioIcon.SETTINGS) { section = "Studio settings" }
                        StudioRow("Studio tools", StudioIcon.GRID) { close(); tools() }
                    }
                }
                "Studio settings" -> {
                    StudioSection("Workspace") {
                        StudioRow("Canvas appearance", StudioIcon.GRID) { close(); vm.panel = "Appearance" }
                        StudioRow("Edit & arrange", StudioIcon.GRAPH) { section = "Edit" }
                        StudioRow("View options", StudioIcon.PICTURE) { section = "View" }
                        item("PNG workflow metadata") { dialog("Privacy") }
                    }
                    StudioSection("Generation") {
                        item("Offline chat") { vm.panel = "Offline chat" }
                        item("Test grid & benchmarks") { vm.panel = "Test grid" }
                        item("Performance & recovery") { vm.panel = "Performance & recovery" }
                    }
                    StudioSection("Support") {
                        StudioRow("Help & about") { section = "Help" }
                        item("Export logs…", action = logs)
                    }
                }
                "Workflow" -> {
                    StudioSection("Open tabs") {
                        vm.tabs.forEachIndexed { i, tab ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { vm.switchTab(i); close() }, enabled = !vm.importing,
                                    modifier = Modifier.weight(1f)) {
                                    Text(tab.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        color = if (i == vm.tab) MaterialTheme.colorScheme.primary else Color.White)
                                    if (tab.dirty) Note("Unsaved")
                                }
                                IconButton(onClick = { close(); closeTab(tab) }, enabled = !vm.importing,
                                    modifier = Modifier.semantics { contentDescription = "Close ${tab.name}" }) {
                                    StudioGlyph(StudioIcon.CLOSE, 17)
                                }
                            }
                        }
                        StudioRow("New workflow tab", StudioIcon.PLUS, enabled = !vm.importing) { close(); vm.newTab() }
                    }
                    vm.graph.saveNode()?.let { output ->
                        StudioRow("Image title", value = output.value("prefix")) { close(); title(output.id) }
                    }
                    item("Recent workflows…") { dialog("Recent workflows") }
                    item("Open workflow…") { dialog("Open workflow") }
                    item("Save as…") { dialog("Save as") }
                    HorizontalDivider()
                    item("Restore previous draft") { vm.restorePrevious() }
                    item("PNG workflow metadata…") { dialog("Privacy") }
                    item("Import JSON or PNG…", action=openJson)
                    item("Export workflow JSON…", action=exportJson)
                }
                "Edit" -> {
                    item("Undo", vm.canUndo) { vm.undo() }
                    item("Redo",vm.canRedo) { vm.redo() }
                    item("Add node…", action=add)
                    item(if(vm.snapNodes)"Snap to grid · On" else "Snap to grid · Off"){vm.toggleNodeSnap()}
                    item(if(vm.snapSizes)"Snap to node sizes · On" else "Snap to node sizes · Off"){vm.toggleSizeSnap()}
                    item("Box select") {vm.selectMode=true;vm.selectedIds=emptySet()}
                    item("Lock all nodes", vm.graph.nodes.any{!it.pinned}){vm.change(vm.graph.pin(vm.graph.index.keys,true))}
                    item("Unlock all nodes", vm.graph.nodes.any{it.pinned}){vm.change(vm.graph.pin(vm.graph.index.keys,false))}
                    item("Arrange nodes",vm.graph.nodes.any{!it.pinned}) { try{vm.change(vm.graph.arrangeByDepth());vm.reset++}catch(e:Exception){vm.notice=e.message} }
                }
                "View" -> {
                    item("Count workflow tokens",!vm.busy){vm.checkPrompt()}
                    item(if(vm.live)"Live previews · On" else "Live previews · Off"){vm.toggleLive()}
                    item("Canvas appearance") {vm.panel="Appearance"}
                    item("Fit all nodes", action=fit)
                    item("Last result", vm.preview != null, result)
                }
                "Models" -> {
                    item("Manage models") {vm.panel="Models"}
                    val idle = !LabEdit.running && !vm.busy && !vm.importing && !vm.releasing
                    item(if (LabShared.active!=null) "Shared MOSS-S24 · read only…" else "MOSS storage…",idle,storage)
                    item("Unload model",idle) { vm.release(false) }
                    item("Unload & clear cache",idle) { vm.release(true) }
                    Text(if (idle) "Clears render memory only. Files stay on your phone. The next run reloads the model."
                        else "Available when rendering and imports finish.",
                        Modifier.width(244.dp).padding(16.dp),color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=13.sp)
                }
                "Help" -> {
                    item("Keyboard and mouse") { vm.notice=StudioKeys.guide }
                    item("Canvas controls") {
                        vm.notice = "Long-press for node actions. Tap the title arrow to fold. Drag the bottom right corner to resize. Studio settings → Edit & arrange → Snap to node sizes matches other nodes. Tap a value to change it. Tap a node title for all settings, LoRA import and connections. Drag nodes to move them. Pinch to zoom.\n\nDrag from an output to a matching input, or tap the two sockets in turn. Tap a connected input to unplug it.\n\nEach open workflow has its own tab. The draft of every tab saves automatically. Tap the workflow name → Save as for a named copy or export JSON for a backup."
                    }
                    item("About Studio") { vm.notice = "Pocket Graph Studio " + BuildConfig.VERSION_NAME + "\nOffline MOSS SFT / Base · S24+ profile\nImages save to Pictures/PocketGraphStudio.\n\nExport logs saves a text file with timing, settings and errors. Prompts, images, paths and identifiers are omitted." }
                }
            }
        }
    }
    if(popup=="Privacy") PopupAlert(onDismissRequest={popup=""},title={Text("Embed workflow in PNG?")},
        text={Text("Enabled images include prompts, model and LoRA names, seed, settings and layout. Anyone with the file can read them. Applies to future saves. Currently "+if(vm.embed) "on." else "off.")},
        confirmButton={Button(onClick={vm.toggleEmbed();popup=""}) { Text(if(vm.embed) "Disable" else "Enable") }},
        dismissButton={TextButton(onClick={popup=""}) { Text("Cancel") }})
    else if (popup.isNotEmpty()) {
        val saving = popup == "Save as"
        var revision by remember { mutableIntStateOf(0) }
        val names = remember(popup,revision) { vm.library.names().let { if(popup=="Recent workflows") it.take(6) else it } }
        var manage by remember { mutableStateOf<String?>(null) }
        var name by rememberSaveable { mutableStateOf(if(saving)vm.tabs.getOrNull(vm.tab)?.takeIf{it.library}?.name.orEmpty() else "") }
        var replace by remember { mutableStateOf(false) }
        val target = name.trim()
        PopupAlert(onDismissRequest={popup=""},title={Text(popup)},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if (saving) {
                    OutlinedTextField(name,{ name=it.take(64); replace=false },Modifier.fillMaxWidth(),singleLine=true, label={Text("Workflow name")})
                    Text(if (replace) "Replace “$target”? The previous copy will be kept in Workflow versions."
                        else "Saved in Studio on this phone. Export JSON to keep a copy outside the app.",fontSize=13.sp)
                } else if (names.isEmpty()) Text("No saved workflows yet. Open a JSON file or use Save as to save your draft.")
                if (!replace) LazyColumn(Modifier.heightIn(max=280.dp)) {
                    items(names) { entry ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(entry,Modifier.weight(1f).clickable {
                                if (saving) name=entry else { popup=""; vm.openNamed(entry) }
                            }.padding(vertical=12.dp),color=MaterialTheme.colorScheme.primary)
                            if(!saving) TextButton(onClick={manage=entry}) { Text("Manage") }
                        }
                    }
                }
            }
        },dismissButton={ TextButton(onClick={popup=""}) { Text("Cancel") } },
        confirmButton={
            if (saving) Button(enabled=target.isNotBlank(),onClick={
                if (target in names && !replace) replace=true
                else { vm.saveNamed(target,replace); popup="" }
            }) { Text(if (replace) "Replace" else "Save") }
            else Button(onClick={popup="";openJson()}) { Text("JSON or PNG…") }
        })
        manage?.let { entry -> ManageWorkflow(entry,vm) { manage=null; revision++ } }
    }
}

internal data class StudioField(val id:Int, val key:String, val x:Float, val y:Float)
internal fun fieldOptions(k: String, vm: StudioEngine): List<String> = when(k) {
    "guidance" -> listOf("Fixed","Taper")
    "device" -> ImageNetwork.routes
    "placement" -> listOf("Left","Right","Top","Bottom","Center","Custom")
    "keepOriginal","pick" -> listOf("off","on")
    "scale" -> listOf("1","1.5","2","3","4")
    "tile" -> listOf("512","768","1024")
    "filter" -> listOf("Neural","Real-ESRGAN","Photo 2x","Anime 2x","Smooth","Pixel")
    "upscaler" -> listOf("Real-ESRGAN","Photo 2x","Anime 2x","Neural")
    "radius" -> listOf("1","2","3")
    "invert" -> listOf("off","on")
    "fill" -> listOf("Mirror","Edge")
    "target" -> listOf("Largest","Highest confidence","Leftmost","Rightmost","All")
    "side" -> listOf("All","Left","Right","Top","Bottom","Horizontal","Vertical","Top left","Top right","Bottom left","Bottom right")
    "detect" -> detailModes
    "after" -> StudioGraph.modes
    "batch" -> (1..5).map { it.toString() }
    "width","height" -> (512..2048 step 64).map { it.toString() }
    "sampler" -> StudioGraph.samplers
    "scheduler" -> StudioGraph.schedules
    "lora" -> vm.adapters()
    else -> emptyList()
}

private val wholeNumbers=setOf("seed","steps","pixels","overlap","feather","x","y","regionWidth","regionHeight")
private val decimals=setOf("cfg","strength","amount","denoise","hands","feet","rescale","confidence","padding","continuation",
    "blend","sharpen","influence","threshold","edge","softness","preserve")

/** Same names as the node editor, so a setting reads alike in both places. */
internal fun fieldTitle(key:String)=when(key){
    "cfg"->"CFG"
    "rescale"->"CFG rescale"
    "continuation"->"Latent continuation denoise"
    "blend"->"Neural strength"
    "preserve"->"Preserve original composition"
    "edge"->"Foreground threshold"
    "hands","feet"->key.replaceFirstChar{it.uppercase()}+" denoise"
    "amount"->"Subtract"
    "after"->"After generation"
    "keepOriginal"->"Keep original"
    "pick"->"Choose areas before redrawing"
    "regionWidth"->"Region width"
    "regionHeight"->"Region height"
    "trigger"->"Required trigger words"
    "prefix"->"Image title"
    "lora"->"LoRA"
    else->key.replaceFirstChar{it.uppercase()}
}

@Composable
internal fun QuickField(hit: StudioField, node: StudioNode, vm: StudioEngine, close: () -> Unit, more: () -> Unit) {
    val key=hit.key
    FieldEditor(key,node.value(key),vm,"#"+node.id+"  "+vm.graph.name(node),close,more){
        vm.change(vm.graph.replace(node.copy(params=node.params+(key to it))))
    }
}

@Composable internal fun SamplerSettings(vm:StudioEngine,values:Map<String,String>,continuation:Boolean,change:(String,String)->Unit){
    var edit by remember{mutableStateOf("")}
    for((title,fields) in listOf(
        "Sampling" to listOf("steps","cfg","sampler","scheduler"),
        "Noise" to listOf("seed","after","batch"),
        "Guidance" to (listOf("rescale","guidance")+if(continuation)listOf("continuation") else emptyList())
    )){
        StudioSection(title){
            fields.forEachIndexed{i,key->
                if(i>0)HorizontalDivider(Modifier.padding(horizontal=14.dp),color=StudioChrome.divider)
                StudioRow(fieldTitle(key),value=values.getValue(key)){edit=key}
            }
        }
    }
    if(edit.isNotBlank())key(edit){
        val field=edit
        FieldEditor(field,values.getValue(field),vm,"KSampler",{edit=""},null){change(field,it)}
    }
}

@Composable private fun FieldEditor(key:String,old:String,vm:StudioEngine,label:String,close:()->Unit,more:(()->Unit)?,commit:(String)->Unit){
    val options=remember(key){fieldOptions(key,vm)}
    val numeric=key in wholeNumbers || key in decimals
    var value by rememberSaveable(stateSaver=TextFieldValue.Saver){
        mutableStateOf(TextFieldValue(old,if(numeric)TextRange(0,old.length) else TextRange(old.length)))
    }
    var error by remember{mutableStateOf<String?>(null)}
    fun set(v:String){value=TextFieldValue(v,TextRange(v.length));error=null}
    fun apply(){
        try{
            val v=if(numeric)value.text.trim().replace(',','.') else value.text
            StudioGraph.validateField(key,v)
            commit(v);close()
        }catch(e:Exception){error=e.message?:"Check this setting."}
    }
    PopupCard(close,440){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Text(fieldTitle(key),fontWeight=FontWeight.SemiBold,fontSize=17.sp)
            Text(label,Modifier.weight(1f),fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=StudioChrome.secondary)
            IconButton(onClick=close,modifier=Modifier.semantics{contentDescription="Close editor"}){StudioGlyph(StudioIcon.CLOSE)}
        }
        Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(options.isNotEmpty()){
                Tools{for(option in options)Tool(option,Modifier.semantics{selected=option==value.text},on=option==value.text){set(option)}}
            }else{
                val keyboard=when{
                    key in wholeNumbers->KeyboardType.Number
                    key in decimals && key!="strength"->KeyboardType.Decimal
                    else->KeyboardType.Text
                }
                val limits=when(key){
                    "steps"->1..50
                    "seed"->0..Int.MAX_VALUE
                    "pixels"->32..512
                    "feather","overlap"->0..128
                    else->null
                }
                fun adjust(by:Int){
                    val i=value.text.toLongOrNull()?:0L
                    val range=limits?:return
                    set((i.coerceIn(range.first.toLong(),range.last.toLong())+by).coerceIn(range.first.toLong(),range.last.toLong()).toString())
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    if(limits!=null)Tool("−"){adjust(-1)}
                    OutlinedTextField(value,{if(it.text.length<=32768){value=it;error=null}},Modifier.weight(1f).semantics{contentDescription=fieldTitle(key)},
                        singleLine=true,isError=error!=null,keyboardOptions=KeyboardOptions(keyboardType=keyboard,imeAction=ImeAction.Done),
                        keyboardActions=KeyboardActions(onDone={apply()}),
                        textStyle=TextStyle(fontSize=if(numeric)18.sp else 15.sp,textAlign=androidx.compose.ui.text.style.TextAlign.Center))
                    if(limits!=null)Tool("+"){adjust(1)}
                }
                val presets=when(key){
                    "steps"->listOf("4","8","12","16","24")
                    "cfg"->listOf("1","1.25","1.5","2","6")
                    "rescale"->listOf("0","0.15","0.35","0.5","1")
                    "pixels"->listOf("64","128","256","512")
                    "denoise","continuation"->listOf("0.25","0.45","0.65","0.85")
                    else->emptyList()
                }
                if(presets.isNotEmpty())Tools{for(preset in presets)Tool(preset,on=value.text==preset){set(preset)}}
                if(key=="seed")Tools{
                    Tool("Random each run"){set("0")}
                    Tool("Pick a seed"){set(kotlin.random.Random.nextInt(1,Int.MAX_VALUE).toString())}
                }
                if(key=="steps" && vm.graph.nodes.any{it.kind==StudioType.LORA && !it.bypassed && it.params["lora"]==PocketComfy.SPEED})
                    Note("Your speed LoRA is tuned for 4 steps.")
            }
            error?.let{Note(it,MaterialTheme.colorScheme.error)}
        }
        HorizontalDivider(color=StudioChrome.divider)
        Footer({if(more!=null)TextButton(onClick=more){Text("Node…")}}){
            TextButton(onClick=close){Text("Cancel")}
            Button(onClick=::apply,modifier=Modifier.widthIn(min=104.dp),shape=RoundedCornerShape(12.dp)){Text("Apply")}
        }
    }
}

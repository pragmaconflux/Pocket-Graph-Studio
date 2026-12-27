package com.abrah.nightmare

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun StudioMenu(vm: StudioEngine, fit: () -> Unit, add: () -> Unit, result: () -> Unit,
                        storage: () -> Unit, tools: () -> Unit, openJson: () -> Unit, exportJson: () -> Unit, logs: () -> Unit) {
    var section by remember { mutableStateOf("") }
    var popup by rememberSaveable { mutableStateOf("") }
    fun close() { section = "" }
    fun dialog(name: String) { close(); popup = name }
    Box {
        IconButton(onClick={section="Menu"},modifier=Modifier.semantics{contentDescription="Menu"}) { Text("☰",fontSize=22.sp) }
        DropdownMenu(expanded=section.isNotEmpty(),onDismissRequest={close()}, modifier=Modifier.widthIn(min=232.dp)) {
            @Composable fun item(label: String, enabled: Boolean = true, action: () -> Unit) {
                DropdownMenuItem(text={Text(label)}, enabled=enabled,onClick={close();action()})
            }
            if (section != "Menu" && section.isNotEmpty()) {
                item("‹   $section") { section="Menu" }
                HorizontalDivider()
            }
            when(section) {
                "Menu" -> {
                    for (name in listOf("Workflow","Edit","View","Models","Generate","Help")) {
                        DropdownMenuItem(text={Text(name)}, trailingIcon={Text("›",fontSize=20.sp)}, onClick={section=name})
                    }
                    HorizontalDivider()
                    item("Offline chat") {vm.panel="Offline chat"}
                    item("Performance & recovery") {vm.panel="Performance & recovery"}
                    item("Studio tools…",action=tools)
                    item("Export logs…", action=logs)
                }
                "Workflow" -> {
                    item("New workflow tab") { vm.newTab() }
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
                    item("Arrange nodes",vm.graph.nodes.any{!it.pinned}) { vm.change(vm.graph.arrange()); vm.reset++ }
                }
                "View" -> {
                    item("Count workflow tokens",!vm.busy){vm.checkPrompt()}
                    item(if(vm.live)"Live previews · On" else "Live previews · Off"){vm.toggleLive()}
                    item("Canvas appearance") {vm.panel="Appearance"}
                    item("Fit all nodes", action=fit)
                    item("Last result", vm.preview != null, result)
                }
                "Generate" -> {
                    item("Queue") {vm.panel="Queue"}
                    item("Test grid & benchmarks") {vm.panel="Test grid"}
                    item("Picture history") {vm.panel="History"}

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
                        vm.notice = "Long-press for node actions. Tap the title arrow to fold. Drag the bottom right corner to resize. Edit → Snap to node sizes matches other nodes. Tap a value to change it. Tap a node title for all settings, LoRA import and connections. Drag nodes to move them. Pinch to zoom.\n\nDrag from an output to a matching input, or tap the two sockets in turn. Tap a connected input to unplug it.\n\nEach open workflow has its own tab. The draft of every tab saves automatically. Use Workflow → Save as for a named copy or export JSON for a backup."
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
                    Text(if (replace) "Replace “$target”? The previously saved copy will be overwritten."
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
    "device" -> listOf("CPU","GPU test")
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
    BackHandler { close() }
    val key = hit.key
    val options = remember(hit) { fieldOptions(key,vm) }
    val old = node.value(key)
    val numeric = key in wholeNumbers || key in decimals
    val prompt = key == "text" || key=="phrase"
    var value by rememberSaveable(stateSaver=TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(old, if (numeric) TextRange(0,old.length) else TextRange(old.length)))
    }
    var error by remember { mutableStateOf<String?>(null) }
    fun apply(s:String) {
        try {
            val v = if (numeric) s.trim().replace(',','.') else s
            StudioGraph.validateField(key,v)
            vm.change(vm.graph.replace(node.copy(params=node.params+(key to v))))
            close()
        } catch (e:Exception) { error=e.message }
    }
    // A number or a few short choices need only a small card.
    val width=when {
        prompt -> 600
        options.isNotEmpty() -> if(options.size<=6 && options.all{it.length<=3})272 else 328
        numeric -> 232
        else -> 328
    }
    // Position in canvas pixels. Remeasure on keyboard insets so Apply stays reachable.
    Box(Modifier.fillMaxSize().background(Color(0x55000000)).clickable(onClickLabel="Cancel edit") { close() })
    Surface(Modifier.layout { measurable, constraints ->
        val margin = 6.dp.roundToPx()
        val card = measurable.measure(constraints.copy(minWidth=0,minHeight=0,
            maxWidth=minOf(width.dp.roundToPx(),(constraints.maxWidth-2*margin).coerceAtLeast(0)),
            maxHeight=(constraints.maxHeight-2*margin).coerceAtLeast(0)))
        layout(constraints.maxWidth,constraints.maxHeight) {
            val x = (hit.x.toInt()-card.width/2).coerceIn(margin,maxOf(margin,constraints.maxWidth-card.width-margin))
            val y = (hit.y.toInt()+54.dp.roundToPx()-card.height/2).coerceIn(margin,maxOf(margin,constraints.maxHeight-card.height-margin))
            card.place(x,y)
        }
    },shape=RoundedCornerShape(14.dp),tonalElevation=8.dp,shadowElevation=8.dp) {
        Tight { Column(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,top=10.dp,bottom=if(prompt)10.dp else 6.dp),verticalArrangement=Arrangement.spacedBy(if(prompt)8.dp else 6.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(fieldTitle(key),Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=16.sp)
                Text(if(width<300)"#${node.id}" else "#${node.id}  ${vm.graph.name(node)}",if(width<300)Modifier else Modifier.weight(1f,false),fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis,
                    color=Color(StudioCanvas.color(node.kind.output)))
            }
            // Only the middle scrolls. The title and buttons stay in view.
            if (options.isNotEmpty()) Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if (options.all { it.length<=20 }) Tools {
                    for (option in options) Tool(option,Modifier.semantics{selected=option==old},on=option==old) { apply(option) }
                } else for (option in options) Tool(option,Modifier.fillMaxWidth().semantics{selected=option==old},on=option==old) { apply(option) }
                error?.let { Note(it,MaterialTheme.colorScheme.error) }
            }
            val focus = remember { FocusRequester() }
            val typed:(TextFieldValue)->Unit = {
                if(it.text.length<=(if(prompt)StudioPrompt.CHARACTERS else 32768)){value=it;error=null}
                else error=if(prompt)StudioPrompt.TOO_LONG else "Value too long."
            }
            val keys=KeyboardOptions(keyboardType=when {
                        key in wholeNumbers -> KeyboardType.Number
                        // Some keyboards have no minus sign on the decimal layout.
                        key in decimals && key!="strength" -> KeyboardType.Decimal
                        else -> KeyboardType.Text
                    },imeAction=if(prompt) ImeAction.Default else ImeAction.Done)
            val done=KeyboardActions(onDone={apply(value.text)})
            @Composable fun input(modifier:Modifier) {
                val field=modifier.focusRequester(focus).semantics{contentDescription=fieldTitle(key)}
                val colors=MaterialTheme.colorScheme
                if(prompt)OutlinedTextField(value,typed,field,minLines=5,maxLines=12,keyboardOptions=keys,keyboardActions=done,isError=error!=null)
                else BasicTextField(value,typed,field,singleLine=true,keyboardOptions=keys,keyboardActions=done,
                    textStyle=TextStyle(color=colors.onSurface,fontSize=if(numeric)18.sp else 16.sp),cursorBrush=SolidColor(colors.primary),
                    decorationBox={ inner ->
                        Box(Modifier.fillMaxWidth().heightIn(min=44.dp).border(1.5.dp,if(error!=null)colors.error else colors.primary,RoundedCornerShape(8.dp))
                            .padding(horizontal=12.dp),contentAlignment=Alignment.CenterStart) { inner() }
                    })
            }
            if (options.isEmpty()) {
                LaunchedEffect(Unit) { focus.requestFocus() }
                Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    input(Modifier.fillMaxWidth())
                    if(prompt)PromptMeter(value.text,vm)
                    error?.let { Note(it,MaterialTheme.colorScheme.error) }
                }
            }
            Footer({ if (options.isNotEmpty()) TextButton(onClick=more) { Text("Node…") } }) {
                TextButton(onClick=close) { Text("Cancel") }
                if (options.isEmpty()) Button(onClick={apply(value.text)}) { Text("Apply") }
            }
        } }
    }
}

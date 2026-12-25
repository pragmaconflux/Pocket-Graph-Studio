package com.abrah.nightmare

import android.os.SystemClock
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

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
                    item("Studio tools…",action=tools)
                    item("Export logs…", action=logs)
                }
                "Workflow" -> {
                    item("New tab") { vm.switchTab(if(vm.tabs.isEmpty())1 else vm.tabs.size) }
                    item("New MOSS workflow") { vm.change(StudioGraph.starter()); vm.reset++ }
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
                    item("Gallery & compare") {vm.panel="Gallery"}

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
                        vm.notice = "Long-press for node actions. Tap the title arrow to fold. Drag the bottom right corner to resize. Edit → Snap to node sizes matches other nodes. Tap a value to change it. Tap a node title for all settings, LoRA import and connections. Drag nodes to move them. Pinch to zoom.\n\nDrag from an output to a matching input, or tap the two sockets in turn. Tap a connected input to unplug it.\n\nThe draft saves automatically. Use Workflow → Save as for a named copy or export JSON for a backup."
                    }
                    item("About Studio") { vm.notice = "Pocket Graph Studio " + BuildConfig.VERSION_NAME + "\nOffline MOSS SFT / Base · S24+ profile\nImages save to Pictures/PocketGraphStudio.\n\nExport logs saves a text file with timing, settings and errors. Prompts, images, paths and identifiers are omitted." }
                }
            }
        }
    }
    if(popup=="Privacy") AlertDialog(onDismissRequest={popup=""},title={Text("Embed workflow in PNG?")},
        text={Text("Enabled images include prompts, model and LoRA names, seed, settings and layout. Anyone with the file can read them. Applies to future saves. Currently "+if(vm.embed) "on." else "off.")},
        confirmButton={TextButton(onClick={vm.toggleEmbed();popup=""}) { Text(if(vm.embed) "Disable" else "Enable") }},
        dismissButton={TextButton(onClick={popup=""}) { Text("Cancel") }})
    else if (popup.isNotEmpty()) {
        val saving = popup == "Save as"
        var revision by remember { mutableIntStateOf(0) }
        val names = remember(popup,revision) { vm.library.names().let { if(popup=="Recent workflows") it.take(6) else it } }
        var manage by remember { mutableStateOf<String?>(null) }
        var name by rememberSaveable { mutableStateOf("") }
        var replace by remember { mutableStateOf(false) }
        val target = name.trim()
        AlertDialog(onDismissRequest={popup=""},title={Text(popup)},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if (saving) {
                    OutlinedTextField(name,{ name=it.take(64); replace=false },singleLine=true, label={Text("Workflow name")})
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
            if (saving) TextButton(enabled=target.isNotBlank(),onClick={
                if (target in names && !replace) replace=true
                else { vm.saveNamed(target,replace); popup="" }
            }) { Text(if (replace) "Replace" else "Save") }
            else TextButton(onClick={popup="";openJson()}) { Text("JSON or PNG…") }
        })
        manage?.let { entry -> ManageWorkflow(entry,vm) { manage=null; revision++ } }
    }
}

@Composable
internal fun RenderProgress(vm: StudioEngine) {
    val start = vm.startedAt
    val elapsed by produceState(0.0,start) {
        while (start > 0L) {
            value = (SystemClock.elapsedRealtime()-start)/1000.0
            delay(200)
        }
    }
    val fraction = vm.fraction
    val remaining=vm.etaMs/1000.0-elapsed
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(vm.status,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=14.sp)
        if (start > 0L) Text("%.1f s".format(elapsed)+(if(remaining>1) "  ~${remaining.toInt()}s left" else ""),color=MaterialTheme.colorScheme.primary,fontSize=14.sp)
        TextButton(onClick={vm.stop()}) { Text("Stop",color=Color(0xffffa4a4)) }
    }
    if (fraction > 0f && fraction < 1f) LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth())
    else LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
}

internal data class StudioField(val id:Int, val key:String, val x:Float, val y:Float)
internal fun fieldOptions(k: String, vm: StudioEngine): List<String> = when(k) {
    "device" -> listOf("CPU","GPU test")
    "placement" -> listOf("Left","Right","Top","Bottom","Center","Custom")
    "keepOriginal","pick" -> listOf("off","on")
    "scale" -> listOf("1","1.5","2","3","4")
    "tile" -> listOf("512","768","1024")
    "filter" -> listOf("Neural","Real-ESRGAN","Smooth","Pixel")
    "upscaler" -> listOf("Real-ESRGAN","Neural")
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

@Composable
internal fun QuickField(hit: StudioField, node: StudioNode, vm: StudioEngine, close: () -> Unit, more: () -> Unit) {
    BackHandler { close() }
    val key = hit.key
    val options = remember(hit) { fieldOptions(key,vm) }
    val old = node.value(key)
    val numeric = key in listOf("seed","steps","cfg","strength","amount","denoise","hands","feet","pixels","rescale","confidence","padding","overlap","feather","continuation")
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
    // Position in canvas pixels. Remeasure on keyboard insets so Apply stays reachable.
    Box(Modifier.fillMaxSize().background(Color(0x55000000)).clickable(onClickLabel="Cancel edit") { close() })
    Surface(Modifier.layout { measurable, constraints ->
        val margin = 6.dp.roundToPx()
        val card = measurable.measure(constraints.copy(minWidth=0,minHeight=0,
            maxWidth=minOf((if(prompt)600.dp else 328.dp).roundToPx(),(constraints.maxWidth-2*margin).coerceAtLeast(0)),
            maxHeight=(constraints.maxHeight-2*margin).coerceAtLeast(0)))
        layout(constraints.maxWidth,constraints.maxHeight) {
            val x = (hit.x.toInt()-card.width/2).coerceIn(margin,maxOf(margin,constraints.maxWidth-card.width-margin))
            val y = (hit.y.toInt()+54.dp.roundToPx()-card.height/2).coerceIn(margin,maxOf(margin,constraints.maxHeight-card.height-margin))
            card.place(x,y)
        }
    },shape=RoundedCornerShape(14.dp),tonalElevation=8.dp,shadowElevation=8.dp) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text("#${node.id}   ${node.title}   /   $key",fontWeight=FontWeight.SemiBold,fontSize=14.sp)
            if (options.isNotEmpty()) {
                for (option in options) {
                    Text((if (option==old) "✓  " else "")+option,
                        Modifier.fillMaxWidth().clickable { apply(option) }.padding(vertical=11.dp),
                        color=if(option==old) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                }
            } else {
                val focus = remember { FocusRequester() }
                OutlinedTextField(value,{
                    if(it.text.length<=(if(prompt)StudioPrompt.CHARACTERS else 32768)){value=it;error=null}
                    else error=if(prompt)StudioPrompt.TOO_LONG else "Value too long."
                },
                    modifier=Modifier.fillMaxWidth().focusRequester(focus), singleLine=!prompt,
                    minLines=if(prompt) 5 else 1,maxLines=if(prompt) 12 else 1,
                    keyboardOptions=KeyboardOptions(keyboardType=when(key) {
                        "steps","seed" -> KeyboardType.Number
                        "cfg","amount","denoise","hands","feet" -> KeyboardType.Decimal
                        else -> KeyboardType.Text
                    },imeAction=if(prompt) ImeAction.Default else ImeAction.Done),
                    keyboardActions=KeyboardActions(onDone={apply(value.text)}),isError=error!=null)
                if(prompt)PromptMeter(value.text,vm)
                LaunchedEffect(Unit) { focus.requestFocus() }
                error?.let { Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp) }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                if (options.isNotEmpty()) TextButton(onClick=more) { Text("Node…") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick=close) { Text("Cancel") }
                if (options.isEmpty()) Button(onClick={apply(value.text)}) { Text("Apply") }
            }
        }
    }
}

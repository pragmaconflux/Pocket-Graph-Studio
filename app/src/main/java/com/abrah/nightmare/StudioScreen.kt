package com.abrah.nightmare

import androidx.activity.compose.BackHandler
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

private val blue = StudioChrome.mint
private val chrome = StudioChrome.panel

@Composable
internal fun StudioScreen(setup: PocketSetup, vm: StudioEngine, activity: StudioActivity) {
    var canvas by remember { mutableStateOf<StudioCanvas?>(null) }
    var field by remember { mutableStateOf<StudioField?>(null) }
    var actions by remember { mutableIntStateOf(0) }
    var warn by remember { mutableStateOf<StudioPlan?>(null) }
    var library by remember { mutableStateOf(false) }
    var showImage by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableIntStateOf(100) }
    var hint by remember { mutableStateOf<String?>(null) }
    var closing by remember { mutableStateOf<WorkTab?>(null) }
    var renaming by remember { mutableStateOf(false) }
    val view = LocalView.current
    DisposableEffect(vm.busy,vm.importing,vm.stream.active,view) {
        val original = view.keepScreenOn
        if (vm.busy || vm.importing || vm.stream.active) view.keepScreenOn = true
        onDispose { view.keepScreenOn = original }
    }
    val pick = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) vm.read(it) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/json")) { if (it != null) vm.export(it,vm.graph.json()) }
    val logs = rememberLauncherForActivityResult(CreateDocument("text/plain")) { if (it != null) vm.exportDiagnostics(it) }
    fun closeTab(t:WorkTab) { if(t.dirty) closing=t else vm.closeTab(t.id) }
    val canRun=setup.ready || remember(vm.graph){
        runCatching{!vm.graph.pipeline().needsDiffusion}.getOrDefault(false)
    }
    fun queuePrompt() {
        if(vm.releasing || vm.importing) return
        if(!canRun) setup.canvas=false
        else {
            val plan=runCatching { vm.graph.compile() }.getOrNull()
            if(plan!=null && maxOf(plan.width,plan.height)>1024) warn=plan else vm.submit()
        }
    }
    DisposableEffect(activity,vm) {
        activity.graphKeys = keys@{ e ->
            if (vm.panel.isNotEmpty() || field!=null || library || selected!=0 || actions!=0 || warn!=null || closing!=null || renaming || vm.notice!=null) return@keys false
            if (showImage) {
                if(e.keyCode==android.view.KeyEvent.KEYCODE_ESCAPE && e.action==0){ showImage=false;return@keys true }
                return@keys false
            }
            val action=StudioKeys.command(e.keyCode,e.isCtrlPressed||e.isMetaPressed,e.isShiftPressed,e.isAltPressed)
                ?: return@keys false
            if(action=="space") {
                if(canvas?.hasFocus()!=true) return@keys false
                canvas?.space(e.action==0)
                return@keys true
            }
            if(e.action!=0)return@keys false
            if(e.repeatCount>0 && !StudioKeys.repeatable(action))return@keys true
            when(action) {
                "newTab" -> vm.newTab()
                "closeTab" -> vm.tabs.getOrNull(vm.tab)?.let(::closeTab)
                "nextTab","backTab" -> vm.switchTab((vm.tab+(if(action=="backTab")-1 else 1)+vm.tabs.size)%vm.tabs.size)
                "create" -> vm.panel="Create & manage"
                "versions" -> vm.panel="Workflow versions"
                "models" -> vm.panel="Models"
                "gallery" -> vm.panel="History"
                "queuePanel" -> vm.panel="Queue"
                "queue" -> queuePrompt()
                "stop" -> if(vm.busy)vm.stop()
                "undo" -> vm.undo()
                "redo" -> vm.redo()
                "add" -> library=true
                "open" -> pick.launch(arrayOf("*/*"))
                "save" -> save.launch("PocketGraph-MOSS.json")
                "tools" -> Lab.open(activity,vm)
                "help" -> vm.notice=StudioKeys.guide
                else -> {
                    if(action in listOf("edit","left","right","up","down","delete","bypass") && canvas?.hasFocus()!=true) return@keys false
                    return@keys canvas?.shortcut(action)==true
                }
            }
            true
        }
        onDispose {activity.graphKeys=null}
    }
    val wide=LocalConfiguration.current.screenWidthDp>=680 || (LocalConfiguration.current.screenWidthDp>=600 && LocalConfiguration.current.screenHeightDp<450)
    val dock=vm.showDock && LocalConfiguration.current.screenWidthDp>=900
    val blue=if(vm.theme==0) StudioChrome.mint else Color(studioColors[vm.theme])
    val chrome=if(vm.theme==3)Color(0xff0b0d11) else StudioChrome.background
    val graph = vm.graph
    val photos=remember(graph){graph.nodes.filter{it.kind==StudioType.REFERENCE}.map{it.value("photo")}.filter{it.isNotBlank()}.distinct()}
    val thumbnails by produceState<Map<String, android.graphics.Bitmap>>(emptyMap(), photos) {
        value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            photos.mapNotNull { id -> runCatching {
                android.graphics.BitmapFactory.decodeFile(imageFile(activity,id).path,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize=8 })?.let { id to it }
            }.getOrNull() }.toMap()
        }
    }
    val preview = vm.preview
    val busy = vm.busy
    val reset = vm.reset
    MaterialTheme(colorScheme = darkColorScheme(primary = blue, onPrimary = Color(0xff10241f), background = chrome, surface = chrome,
        surfaceContainerHigh = StudioChrome.well, onSurface = Color(0xffeceef4))) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding(),color=chrome,contentColor=MaterialTheme.colorScheme.onSurface) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().zIndex(1f).background(chrome).heightIn(min=54.dp).padding(horizontal=6.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    StudioMenu(vm, closeTab = ::closeTab,
                        title = { id -> field = StudioField(id, "prefix", view.width / 2f, view.height.toFloat()) },
                        tools={Lab.open(activity,vm)},storage={if(!LabEdit.running)setup.canvas=false},fit={canvas?.fit()},add={library=true},result={showImage=true},
                        openJson={pick.launch(arrayOf("*/*"))}, exportJson={save.launch("PocketGraph-MOSS.json")},
                        logs={logs.launch("PocketGraph-Studio-"+System.currentTimeMillis()+".txt")})
                    if(dock)TextButton(onClick={vm.panel="Create & manage"}){Text("Create")}
                    if (wide) TextButton(onClick = { vm.panel = "Models" }) { Text("Models") }
                    HistoryArrow(false,vm.canUndo){vm.undo()}
                    HistoryArrow(true,vm.canRedo){vm.redo()}
                    IconButton(onClick = { if (preview != null) showImage = true else vm.panel = "History" },
                        modifier = Modifier.semantics { contentDescription = if (preview != null) "Last result" else "Gallery" }) {
                        StudioGlyph(StudioIcon.PICTURE, 20)
                    }
                }
                HorizontalDivider(color = StudioChrome.divider)
                if(vm.selectMode || vm.selectedIds.isNotEmpty()) SelectionStrip(vm)
                Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                    AndroidView(factory={ctx -> StudioCanvas(ctx).also { v ->
                        v.vm=vm
                        v.edit={selected=it}
                        v.actions={actions=it}
                        v.addMenu={library=true}
                        v.quickEdit={id,k,x,y -> if(k in listOf("control","photo","mask","layout","side"))selected=id else field=StudioField(id,k,x,y)}
                        v.showImage={showImage=true}
                        v.tip={hint=it}
                        v.zoomChanged={zoom=it}
                        canvas=v
                    }}, modifier=Modifier.fillMaxSize().padding(end=if(dock && selected!=0)420.dp else if(dock)216.dp else 0.dp, bottom=if(wide)0.dp else 56.dp).clipToBounds(),update={ v ->
                        // AndroidView tracks the graph and result snapshots to invalidate its native canvas.
                        v.contentDescription="Workflow with ${graph.nodes.size} nodes, " + (if (busy) "running" else "idle") +
                            (if (preview != null) ", result available" else "")
                        v.isActivated=vm.lit.isNotEmpty()
                        v.appearance(vm.theme,vm.grid,vm.mini,vm.alpha,vm.selectMode,vm.selectedIds)
                        if(v.thumbnails !== thumbnails){v.thumbnails=thumbnails;v.invalidate()}
                        v.sync(reset)
                    })
                    if(dock && selected==0)Column(Modifier.align(Alignment.CenterEnd).width(208.dp).fillMaxHeight().background(chrome).verticalScroll(rememberScrollState()).padding(8.dp)){
                        Text("Workflow · ${graph.nodes.size} nodes",fontWeight=FontWeight.SemiBold)
                        var query by remember { mutableStateOf("") }
                        OutlinedTextField(query,{query=it},label={Text("Find a node")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        graph.nodes.filter{graph.name(it).contains(query,true)||it.title.contains(query,true)||it.id.toString()==query}.forEach {n->
                            TextButton(onClick={selected=n.id},modifier=Modifier.fillMaxWidth()){
                                Text("#${n.id}  ${graph.name(n)}",Modifier.fillMaxWidth(),maxLines=2,overflow=TextOverflow.Ellipsis,color=if(n.kind in vm.lit)blue else Color.White)
                            }
                        }
                    }
                    if (!wide) CanvasTools(vm, zoom, { library = true }, { canvas?.fit() },
                        Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 6.dp))
                    if(busy && vm.live)vm.liveImage?.let {photo->
                        FloatingDraft(photo,vm.previewDp,dock)
                    }
                    if (hint != null) Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), shape=RoundedCornerShape(10.dp)) {
                        Text(hint.orEmpty(), color=blue,modifier=Modifier.padding(10.dp),fontSize=13.sp)
                    }
                }
                HorizontalDivider(color = StudioChrome.divider)
                if (vm.stream.active) TextButton(onClick = { vm.panel = STREAM_PANEL }) {
                    Text("Video · " + vm.stream.simpleStatus, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (busy) RenderProgress(vm,Modifier.padding(horizontal=8.dp,vertical=4.dp))
                QueueBar(vm, wide, canRun, zoom, add = { library = true }, fit = { canvas?.fit() },
                    queue = { queuePrompt() })
            }
            if (showImage && preview!=null) {
                BackHandler { showImage=false }
                Surface(Modifier.fillMaxSize().zIndex(2f),color=StudioChrome.panel) {
                    Column(Modifier.fillMaxSize().padding(horizontal=14.dp)) {
                        Row(Modifier.fillMaxWidth().heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={showImage=false}) { Text("‹  Canvas") }
                            TextButton(onClick={showImage=false;vm.panel="Create & manage"}){Text("Edit result")}
                            Spacer(Modifier.weight(1f))
                            Text("${preview.width} × ${preview.height}",fontSize=14.sp,color=Color.White)
                        }
                        CompareResult(vm,preview,Modifier.fillMaxWidth().weight(1f))
                        val image=vm.savedImage?.takeIf{vm.lastSaved}
                        Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                if(image!=null)Text(image.title,fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(if(vm.lastSaved)"Pictures/PocketGraphStudio" else "Preview only",fontSize=13.sp,color=Color(0xffc4ccd8))
                            }
                            if (image != null && !vm.stream.active) TextButton(onClick = {
                                vm.stream.draft = vm.stream.draft.copy(input = ClipInput.FIRST, picture = image.uri)
                                showImage = false
                                vm.panel = STREAM_PANEL
                            }) { Text("Animate") }
                            if(image!=null)TextButton(onClick={renaming=true}) { Text("Rename") }
                        }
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
        if(vm.panel.isNotEmpty()) StudioPanel(vm)
        vm.picker?.let { DetailPicker(vm,it) }
        graph.index[actions]?.let { node -> NodeActions(vm,node) { actions=0 } }
        if(renaming) vm.savedImage?.let { image -> RenameImage(image.title,close={renaming=false}) { vm.renameImage(it) } }
        closing?.let { t ->
            PopupAlert(onDismissRequest={closing=null},title={Text("Close “${t.name}”?")},
                text={Text("Unsaved changes in this tab will be lost.")},
                confirmButton={Button(onClick={closing=null;vm.closeTab(t.id)}) { Text("Close tab") }},
                dismissButton={TextButton(onClick={closing=null}) { Text("Cancel") }})
        }
        warn?.let { plan ->
            PopupAlert(onDismissRequest={warn=null},title={Text("Experimental resolution")},
                text={Text("${plan.width} × ${plan.height} can exceed available memory, heat the phone or stop the app. Try 1152 first. Your draft is auto-saved.")},
                confirmButton={Button(onClick={warn=null;vm.submit()}) { Text("Queue anyway") }},
                dismissButton={TextButton(onClick={warn=null}) { Text("Cancel") }})
        }
        if (library) {
            var search by remember { mutableStateOf("") }
            PopupCard({library=false}) {
                Text("Add node",fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),label={Text("Search nodes")},singleLine=true)
                Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    if(search.isEmpty()) Shortcuts(vm){library=false}
                    CustomNodes(vm,search,{library=false}){kind,params->canvas?.add(kind,params);library=false}
                    for((group,types) in nodeCategories(search)){
                        Heading(group)
                        for(pair in types.chunked(2)) Row(Modifier.height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            for(t in pair) Surface(onClick={
                                library=false
                                try { canvas?.add(t) } catch (e:Exception) { vm.notice=e.message }
                            },modifier=Modifier.weight(1f).fillMaxHeight().heightIn(min=44.dp),shape=RoundedCornerShape(10.dp),color=StudioChrome.well) {
                                Box(Modifier.padding(horizontal=12.dp,vertical=8.dp),contentAlignment=Alignment.CenterStart) {
                                    Text(t.title,color=Color(StudioCanvas.color(t.output)),fontSize=14.sp,lineHeight=18.sp)
                                }
                            }
                            if(pair.size==1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Footer { TextButton(onClick={library=false}) {Text("Close")} }
            }
        }
        graph.index[selected]?.let { node ->
            key(node.id) { StudioEditor(node,vm) { selected=0 } }
        }
        vm.notice?.let { msg ->
            PopupAlert(onDismissRequest={vm.notice=null},title={Text("PocketGraph")},text={Text(msg)},
                confirmButton={Button(onClick={vm.notice=null}) {Text("OK")}})
        }
    }
}

@Composable
private fun StudioEditor(node: StudioNode, vm: StudioEngine, close: () -> Unit) {
    var values by remember { mutableStateOf(node.params) }
    var ins by remember { mutableStateOf(node.ins) }
    var connections by remember{mutableStateOf(false)}
    var promptTab by remember { mutableIntStateOf(0) }
    var deleteRefs by remember { mutableStateOf(emptySet<Int>()) }
    var bypass by remember(node.id) { mutableStateOf(node.bypassed) }
    var readingRef by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf<String?>(null) }
    // Trigger words belong to one file. Another LoRA brings its own saved words or none.
    fun withLora(name:String)=values+mapOf("lora" to name,"enabled" to "on")+
        if(name==values["lora"]) emptyMap() else mapOf("trigger" to vm.options.getString("trigger-"+name,"").orEmpty().take(TRIGGER_LIMIT))
    val splitPick = rememberLauncherForActivityResult(OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && node.kind==StudioType.CLIP) {
            vm.importWeights("encoder",uris.first(),uris) { name -> values=values+("encoder" to name) }
        }
    }
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri!=null) {
            val key=if(node.kind==StudioType.LORA) "lora" else node.params.keys.first()
            vm.importWeights(key,uri) { name ->
                values=if(key=="lora") withLora(name) else values+(key to name)
            }
        }
    }
    @Composable fun entry(k:String,modifier:Modifier) {
        val v=values.getValue(k)
        val choices=fieldOptions(k,vm)
        if(choices.isNotEmpty()) Box(modifier) { StudioChoice(k,v,choices) { values=values+(k to it) } }
        else OutlinedTextField(v,{ s -> if (s.length<=32768) values=values+(k to s) },modifier,label={Text(if(k=="prefix")fieldTitle(k) else k,maxLines=1)},singleLine=true,
            keyboardOptions=KeyboardOptions(keyboardType=when(k){
                "steps","seed" -> KeyboardType.Number
                "cfg","amount" -> KeyboardType.Decimal
                else -> KeyboardType.Text
            }))
    }
    PopupCard({if(!vm.importing && !readingRef) close()},width=if(LocalConfiguration.current.screenWidthDp>=900)420 else 560,color=chrome) {
                val advanced=node.kind==StudioType.ADVANCED
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("#${node.id}  ${vm.graph.name(node)}",Modifier.weight(1f),color=Color.White,fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                    if(!advanced) values["enabled"]?.let { state ->
                        Text(if(state=="on") "Enabled" else "Bypassed",Modifier.padding(end=8.dp),fontSize=13.sp)
                        Switch(checked=state=="on",onCheckedChange={on -> values=values+("enabled" to if(on)"on" else "off")},
                            modifier=Modifier.semantics{contentDescription="Node enabled"})
                    }
                }
                val tabbed=!advanced && node.kind.inputs.isNotEmpty() && node.params.isNotEmpty()
                if(advanced)PromptTabs(promptTab,!readingRef){promptTab=it}
                if(tabbed)EditorTabs(listOf("Settings","Connections"),if(connections)1 else 0){connections=it==1}
                val scroll=key(promptTab,connections){rememberScrollState()}
                Column(Modifier.weight(1f,fill=advanced).verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(!connections){
                    if(node.kind==StudioType.TEXT && vm.graph.nodes.none{node.id in it.ins.values})
                        Note("Write a plain prompt. Connect this node to a positive or negative input on KSampler.")
                    if(node.kind==StudioType.DETAIL){
                        Note("Optional. Your picture is complete without it, and it is off in a new workflow. To switch it, hold the node and tap Enable or Bypass.",blue)
                        Note("Off: the picture passes through exactly as it was made, and finishes sooner.")
                        Note("On: after the picture is made, this finds human faces, hands and feet and redraws each one. It can fix small faces, eyes, fingers and toes. It can also change how they look, more so at a higher denoise, and each area adds time. If nothing clear is found, the picture is unchanged.")
                        Note("For people only. For animals or pictures without people, leave it off and use High-res Refine to sharpen fur, eyes and other detail.")
                        Hint("Refines detected areas one at a time. A single enabled subject supplies its own descriptions. With multiple subjects, Studio uses neutral detail prompts.")
                        if(values["detect"] in listOf(DETAIL_ALL,"Feet"))
                            Hint("Feet are estimated from the clearest person’s knees and ankles. Uncertain areas are skipped.",blue)
                    }
                    if(advanced) {
                        AdvancedEditor(node,vm,values,ins,promptTab,{deleteRefs=deleteRefs+it}){next,links->
                            values=next;ins=links;invalid=null
                        }
                    } else if(node.kind==StudioType.REFERENCE) {
                        Toggle("Enabled",!bypass){bypass=!it}
                        ReferenceEditor(vm,node,values,{readingRef=it}){values=it}
                    } else if(node.kind==StudioType.SAMPLE){
                        SamplerSettings(vm,values,vm.graph.index[ins["latent_image"]]?.kind==StudioType.SAMPLE){k,v->values=values+(k to v)}
                    } else for (row in fieldRows(values)) {
                        if(row.size>1) {
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                                for(k in row) entry(k,Modifier.weight(if(k=="seed")1.5f else 1f))
                            }
                            continue
                        }
                        val k = row.single()
                        val v = values.getValue(k)
                        val choices = fieldOptions(k,vm)
                        when {
                            k=="rescale" || k=="continuation" -> {
                                if(k=="rescale" || vm.graph.index[ins["latent_image"]]?.kind==StudioType.SAMPLE){
                                    Level(if(k=="rescale")"CFG rescale" else "Latent continuation denoise",v) {
                                        Slider(v.toFloatOrNull()?:0f,{x->values=values+(k to "%.2f".format(java.util.Locale.US,x))},it,valueRange=(if(k=="rescale")0f else .01f)..1f)
                                    }
                                    if(k=="rescale")Hint("At CFG above 1, 0.35 can soften blown highlights. Taper eases guidance toward 1 as noise falls. Fixed keeps your original CFG.")
                                }
                            }
                            k=="hands" || k=="feet" -> if(values["detect"]==DETAIL_ALL){
                                Level(k.replaceFirstChar{it.uppercase()}+" denoise",if(v.toFloatOrNull()==0f)"Off" else v) {
                                    Slider((v.toFloatOrNull()?:.25f).coerceIn(0f,1f),{x->values=values+(k to "%.2f".format(java.util.Locale.US,x))},it,valueRange=0f..1f,steps=99)
                                }
                            }
                            k=="denoise" -> {
                                Level(if(values["detect"]==DETAIL_ALL)"Face denoise" else "Denoise",v) {
                                    Slider((v.toFloatOrNull()?:.45f).coerceIn(.01f,1f),{x->values=values+(k to "%.2f".format(java.util.Locale.US,x))},it,valueRange=.01f..1f,steps=98)
                                }
                                Hint("Lower values stay closer to the original. Higher values redraw more of it.")
                            }
                            k=="amount" -> {
                                Level("Subtract",v) {
                                    Slider((v.toFloatOrNull()?:0f).coerceIn(0f,1f),{x->values=values+(k to "%.2f".format(java.util.Locale.US,x))},it,valueRange=0f..1f,steps=99)
                                }
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){for(x in listOf("0","0.10","0.15","0.25"))
                                    Tool(if(x=="0")"Off" else x,Modifier.weight(1f),on=v.toDoubleOrNull()==x.toDouble()){values=values+(k to x)}}
                            }
                            k=="control" -> ControlSelector(v,vm){values=values+(k to it)}
                            k=="feather" -> {
                                Level("Feather","$v px") {
                                    Slider(v.toFloatOrNull()?:6f,{x->values=values+(k to x.toInt().toString())},it,valueRange=0f..128f,steps=127)
                                }
                            }
                            k=="device" && (vm.graph.index[ins["upscale_model"]]?.params?.get("upscaler")?:values["filter"]) !in listOf("Neural","Real-ESRGAN","Photo 2x","Anime 2x") -> Unit
                            k=="blend" && (vm.graph.index[ins["upscale_model"]]?.params?.get("upscaler")?:values["filter"]) !in listOf("Neural","Real-ESRGAN","Photo 2x","Anime 2x") -> Unit
                            k in listOf("influence","threshold","sharpen","blend","preserve","edge","softness") -> {
                                Level(when(k){"blend"->"Neural strength";"preserve"->"Preserve original composition";"edge"->"Foreground threshold";else->k.replaceFirstChar{it.uppercase()}},v) {
                                    Slider(v.toFloatOrNull()?:0f,{x->values=values+(k to "%.2f".format(java.util.Locale.US,x))},it,valueRange=0f..(if(k=="influence")1.5f else 1f))
                                }
                            }
                            k=="photo" -> PhotoPicker(v,busy={readingRef=it}) {values=values+(k to it)}
                            k=="mask" -> key(ins["image"]){PaintMask(vm,v,ins["image"]) {values=values+(k to it)}}
                            k=="side" -> ExpandDirection(v){values=values+(k to it)}
                            k=="note" -> OutlinedTextField(v,{if(it.length<=StudioPrompt.CHARACTERS)values=values+(k to it)},Modifier.fillMaxWidth(),
                                minLines=8,maxLines=20,placeholder={Text("Anything you want to remember. It never affects a picture.")})
                            k=="text" || k=="phrase" -> PromptInput(v,vm,{if(node.kind==StudioType.TEXT) PromptPresets(v) { values=values+(k to it) }}) {values=values+(k to it)}
                            k == "layout" -> {
                                val size = vm.graph.unroute().let {g->
                                    var src=runCatching{g.mainSampler()}.getOrNull()
                                    repeat(8){ if(src?.kind==StudioType.SAMPLE)src=g.index[src?.ins?.get("latent_image")] }
                                    src?.takeIf{it.kind==StudioType.LATENT}?:g.nodes.firstOrNull{it.kind==StudioType.LATENT}
                                }
                                val w = size?.params?.get("width")?.toIntOrNull()?.coerceIn(512,2048) ?: 512
                                val h = size?.params?.get("height")?.toIntOrNull()?.coerceIn(512,2048) ?: 512
                                Hint("Draw a box for each subject, then describe it. The positive prompt describes the whole scene.")
                                Tools{for(mode in listOf("Columns","Rows","Snap 16 px"))Tool(mode){values=values+(k to alignRegions(v,w,h,mode))}}
                                RegionBounds(v,w,h){values=values+(k to it)}
                                com.abrah.nightmare.canvas.MossLayoutPanel(v,w,h) { values = values + (k to it) }
                            }
                            k=="pick" -> Toggle("Choose areas before redrawing",v=="on",
                                "Pauses after detection. Untick areas or assign each one to a subject.") { values=values+(k to if(it)"on" else "off") }
                            choices.isNotEmpty() -> StudioChoice(k,v,choices){
                                values=if(k=="lora") withLora(it) else values+(k to it)
                            }
                            k in listOf("model","encoder","vae") -> {
                                StudioChoice(k,v,vm.weightOptions(k)) { values=values+(k to it) }
                                Hint(when(k) {
                                    "model" -> "MOSS SFT or Base. Experimental CPU options include verified SFT Q4_K_M / Q5_K_M and complete SD 1.x, SD 2.x, SDXL, SSD-1B, Vega or SDXS safetensors. For SD use stock loader slots and bypass MOSS LoRAs. CLIP and VAE come from the checkpoint."
                                    "encoder" -> "Qwen3.5 9B Q4_0 or Huihui i1-Q4_0. Both prompts must use the same encoder."
                                    else -> "MOSS VAE with the same tensor layout as the S24 pack."
                                })
                                if (k=="encoder" && vm.importing) {
                                    Text(if(vm.encoderPart>0) "Checking Huihui part ${vm.encoderPart} of 5…" else "Opening encoder…",color=blue)
                                } else {
                                    Tools {
                                        Tool(if(vm.importing) "Checking file…" else if(k=="vae") "Import .safetensors" else "Import model file",
                                            enabled=!vm.importing && !vm.busy) {pick.launch(arrayOf("*/*"))}
                                        if(k=="encoder") Tool("Import 5 parts",enabled=!vm.busy) {splitPick.launch(arrayOf("*/*"))}
                                    }
                                    if(k=="encoder") {
                                        Hint("For a split transfer, select all five Huihui .part files together. Tap Apply after verification.")
                                    }
                                }
                                Hint("Imports are stored once on this phone and available in every workflow. Alternate models are experimental.")
                            }
                            else -> entry(k,Modifier.fillMaxWidth())
                        }
                    }
                    when (node.kind) {
                        StudioType.LORA -> {
                            Tools{Tool(if(vm.importing) "Importing…" else "Import .safetensors",enabled=!vm.importing && !vm.busy) {pick.launch(arrayOf("*/*"))}}
                            Hint("Choose a MOSS LoRA and set its strength from −2 to 2. Bypass keeps the wiring and strength. Use one acceleration LoRA at a time.")
                            if(values["lora"]!=PocketComfy.SPEED || !values["trigger"].isNullOrBlank())
                                TriggerWords(values.getValue("lora"),values["trigger"].orEmpty(),values["lora"]!=node.params["lora"],vm) {values=values+("trigger" to it)}
                            if (values["lora"]==PocketComfy.SPEED)
                                Hint("SFT 4-step · 60K. Start at strength 1.0. Add another LoRA node for a style.",blue)
                        }
                        StudioType.SUBTRACT -> Hint("At CFG 1 this subtracts negative embeddings. Above 1, Studio keeps your amount but switches to standard negative guidance.")
                        StudioType.SAMPLE -> {
                            Note(when {
                                values["seed"]=="0" -> "Studio will pick a random seed for the next image."
                                values["after"]=="fixed" -> "Fixed repeats the seed. Unchanged settings can return a cached image."
                                else -> "Studio uses the displayed seed first, then changes it for the next image."
                            })
                            val modelName=vm.graph.unroute().let{g->
                                var source=g.index[g.index[node.id]?.ins?.get("model")]
                                repeat(64){if(source?.kind==StudioType.LORA)source=g.index[source?.ins?.get("model")]}
                                source?.params?.get("model")
                            }
                            val classic=StudioNative.classic(modelName)
                            val base=modelName==StudioFiles.BASE_NAME
                            val preset=when{
                                classic->mapOf("steps" to "20","cfg" to "6","rescale" to "0")
                                base->mapOf("steps" to "8","cfg" to "1","rescale" to "0")
                                else->emptyMap()
                            }
                            Tools {
                                Tool("New seed every run",on=values["seed"]=="0" && values["after"]=="randomize") {values=values+mapOf("seed" to "0","after" to "randomize")}
                                Tool(when{classic->"SD checkpoint · 20 steps · CFG 6";base->"Base adapter · 8 steps · CFG 1";else->"Four-step · CFG 1.25"}) {values=values+StudioGraph.fourSettings+preset}
                            }
                            if(classic)Hint("CPU experiment. Bypass all LoRAs and use a 512 px first test.")
                            else if(base)Hint("Use the dedicated Base eight-step LoRA with this preset.")
                            else Hint("Add an Image Reference node for automatic guidance on the first text pass. For latent passes, keep the same schedule and prompt.")
                            if(!classic && !base)
                            Hint("Euler · normal uses 1 → 0.91 → 0.717 → 0.024 → 0 with the SFT speed LoRA. CFG 1 is fastest. Above 1, standard guidance handles negatives and bypasses subtraction.")
                            if(!classic && !base && (values["cfg"]?.toDoubleOrNull()?:1.0)>1.5)Hint("Bright areas may lose detail with the speed LoRA. Try CFG 1.25.",Color(0xffffc183))
                        }
                        StudioType.UPSCALE,StudioType.REFINE->Hint("KeepOriginal saves the original and the processed PNG. Turn it off to save just the final image. Neural runs an offline 3× model in tiles and fits the requested scale. A model loader overrides Filter. Photo 2x and Anime 2x run at native 2×. Auto times each processor. Studio checks the first accelerated tile against CPU and uses CPU if the check fails. The Performance processor override takes priority.")
                        StudioType.REGION->Hint("Describe one subject per region. Custom coordinates are percentages of the canvas.")
                        StudioType.BACKDROP->Hint("Connect Load Image to background or enter a solid hex color. The photo is center-cropped to fill.")
                        StudioType.ENCODE -> {
                            Hint("Denoise changes how much is regenerated. Preserve blends the source back in after rendering.")
                            Tools {
                                Tool("Light edit") { values = values + mapOf("denoise" to "0.25", "preserve" to "0.20") }
                                Tool("Balanced") { values = values + mapOf("denoise" to "0.45", "preserve" to "0") }
                                Tool("Restyle") { values = values + mapOf("denoise" to "0.75", "preserve" to "0") }
                            }
                        }
                        StudioType.SAVE -> Hint("Saves a PNG in Pictures/PocketGraphStudio. The title starts the file name, followed by the date and time. Rename a finished image from Result.")
                        else -> Unit
                    }
                    }
                    if (node.kind.inputs.isNotEmpty() && (!advanced || promptTab==2) && (!tabbed || connections)) {
                        Heading(if(advanced)"Text encoder" else "Connections")
                        for(port in referencePorts)ins[port]?.let { old->
                            Tool("Disconnect legacy guide #"+old){ins=ins-port}
                        }
                        if(node.kind==StudioType.SAMPLE){
                            val guides=vm.graph.nodes.filter{it.kind in listOf(StudioType.CONTROL,StudioType.GUIDE,StudioType.POSE)}
                            if(guides.isNotEmpty() && ins["reference"]==null)
                                StudioChoice("Pose or control","None",listOf("None")+guides.map{"#"+it.id+" "+it.title}){
                                    it.substringBefore(' ').removePrefix("#").toIntOrNull()?.let{id->ins=ins+("reference" to id)}
                                }
                        }
                        for ((name,type) in node.visibleInputs) {
                            if(node.kind==StudioType.ADVANCED && name!="clip")continue
                            val choices = listOf("Disconnected") + vm.graph.nodes.filter { it.id!=node.id && it.socketOutput==type }
                                .map { "#${it.id} ${vm.graph.name(it)}" }
                            StudioChoice(name,choices.firstOrNull { it.startsWith("#${ins[name]} ") } ?: "Disconnected",choices) { picked ->
                                val id=picked.substringBefore(' ').removePrefix("#").toIntOrNull()
                                ins=if (id==null) ins-name else ins+(name to id)
                            }
                        }
                    }
                    if(!connections && (!advanced || promptTab==2) && node.kind!=StudioType.REFERENCE)SaveNodePreset(node.kind,values,vm)
                }
                invalid?.let { Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp,maxLines=3,overflow=TextOverflow.Ellipsis) }
                Footer({TextButton(enabled=!vm.importing && !readingRef,onClick={vm.change(vm.graph.remove(node.id)); close()}) {Text("Delete",color=dangerText)}}) {
                    TextButton(enabled=!vm.importing && !readingRef,onClick=close) {Text("Cancel")}
                    Button(enabled=!vm.importing && !readingRef,onClick={
                        try {
                            for ((k,v) in values) StudioGraph.validateField(k,v)
                            if(node.kind==StudioType.REFERENCE)validateReference(values)
                            var g=vm.graph.replace(node.copy(params=values,ins=emptyMap(),
                                skipped=if(node.kind==StudioType.REFERENCE)bypass else node.skipped))
                            for ((key,id) in ins) g=g.connect(id,node.id,key)
                            g=g.dropUnusedReferences(deleteRefs)
                            require(g.nodes.size<=64){"Remove an unused node to make room for this image."}
                            if(node.kind==StudioType.ADVANCED)g.unroute().let{it.resolveAdvanced(it.index.getValue(node.id))}
                            vm.change(g); close()
                        } catch(e:Exception) { invalid=e.message }
                    }) {Text("Apply")}
                }
    }
}

@Composable
private fun TriggerWords(lora:String,words:String,picked:Boolean,vm:StudioEngine,change:(String)->Unit) {
    val key="trigger-$lora"
    var saved by remember(lora) { mutableStateOf(vm.options.getString(key,"").orEmpty().trim().take(TRIGGER_LIMIT)) }
    var stated by remember(lora) { mutableStateOf("") }
    var required by remember(lora) { mutableStateOf(words.isNotBlank()) }
    val current by rememberUpdatedState(words)
    val known=saved.ifEmpty{stated}
    LaunchedEffect(lora) {
        stated=vm.statedTrigger(lora)
        // Only a newly chosen file fills the field. Reopening a node keeps what was set on it.
        if(picked && !required && saved.isEmpty() && current.isBlank() && stated.isNotEmpty()) {required=true;change(stated)}
    }
    Toggle("Requires a trigger word",required,when{
        required -> ""
        known.isNotEmpty() -> "This LoRA lists “${if(known.length>40)known.take(39)+"…" else known}”."
        else -> "Most LoRAs don’t. Its download page says if one is needed."
    }) {on -> required=on;change(if(on)known else "")}
    if(!required) return
    OutlinedTextField(words,{ if(it.length<=TRIGGER_LIMIT) change(it) },Modifier.fillMaxWidth(),
        label={Text("Required trigger words")},maxLines=4)
    val typed=words.trim()
    if(typed.isEmpty()) Note("Enter the exact words, or switch this off.")
    if(typed!=known) Tools {
        if(known.isNotEmpty()) Tool("Use “${if(known.length>28)known.take(27)+"…" else known}”",on=typed.isEmpty()) {change(known)}
        if(typed.isNotEmpty()) Tool("Remember for this LoRA") {vm.options.edit().putString(key,typed).apply();saved=typed}
    }
    Hint("Added to the start of the positive prompt while this LoRA is on, unless the prompt already has them. Face, hand and foot detail passes use their own prompts.")
}

private val narrow=setOf("width","height","batch","seed","after","steps","cfg","strength","confidence","padding","overlap","pixels","radius","tile","scale",
    "x","y","regionWidth","regionHeight")

/** Short values share a row. Other fields keep the full width. */
private fun fieldRows(values:Map<String,String>):List<List<String>> {
    val rows=mutableListOf<List<String>>()
    var run=mutableListOf<String>()
    fun flush() { rows.addAll(run.chunked(if(run.size==3 && "after" !in run)3 else 2)); run=mutableListOf() }
    for(k in values.keys) {
        if(k=="enabled" || k=="trigger" || k in listOf("x","y","regionWidth","regionHeight") && values["placement"]!="Custom") continue
        if(k in narrow) run.add(k) else { flush(); rows.add(listOf(k)) }
    }
    flush()
    return rows
}

@Composable
internal fun StudioChoice(title: String,value:String,options:List<String>,choose:(String)->Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().background(StudioChrome.well,RoundedCornerShape(9.dp)).clickable {open=true}
            .heightIn(min=40.dp).padding(horizontal=12.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(fieldTitle(title),fontSize=13.sp,color=StudioChrome.secondary)
            Text(value,Modifier.weight(1f),fontSize=14.sp,color=blue)
            StudioGlyph(StudioIcon.DOWN,14,StudioChrome.secondary)
        }
        DropdownMenu(expanded=open,onDismissRequest={open=false}) {
            options.forEach { option -> DropdownMenuItem(text={Text(option)},onClick={open=false;choose(option)}) }
        }
    }
}

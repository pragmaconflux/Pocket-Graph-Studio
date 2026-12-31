package com.abrah.nightmare

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

internal class PocketSetup(app: Application) : AndroidViewModel(app) {
    var status by mutableStateOf("Preparing the on-device engine…")
    var progress by mutableFloatStateOf(0f)
    var busy by mutableStateOf(true)
    var runtimeArch by mutableIntStateOf(0)
    val supported get() = runtimeArch != 0
    var ready by mutableStateOf(false)
    var canvas by mutableStateOf(false)
    var sharedFailure by mutableStateOf(false)
    var fresh by mutableStateOf(false)
    private var job: Job? = null

    init { checkPack() }

    fun checkPack(tree: Uri? = null, shared: Boolean = false, privateOnly: Boolean = false) {
        if (job?.isActive == true) return
        val ctx = getApplication<Application>()
        ready = false
        sharedFailure = false
        busy = true
        status = if (tree != null) "Opening MOSS-S24…" else "Preparing the on-device engine…"
        progress = 0f
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    runtimeArch = PocketPack.runtime(ctx)
                    val job = currentCoroutineContext().job
                    val report = LabShared.Report { label, fraction ->
                        job.ensureActive()
                        status = label
                        progress = fraction
                    }
                    if (privateOnly || tree != null) {
                        BackendProcess.stop()
                        LabShared.disconnect(ctx,privateOnly)
                    }
                    when {
                        tree != null && shared -> LabShared.bind(ctx,tree,false,report,null)
                        tree != null -> {
                            PocketPack.install(ctx,tree) { label,fraction -> report.show(label,fraction) }
                            LabShared.forget(ctx)
                            fresh=true
                        }
                        !privateOnly -> LabShared.reopen(ctx,null,null,report)
                    }
                    if (tree == null && !privateOnly) SharedH3.reopen(ctx)
                    ready = PocketPack.ready(ctx)
                }
                status = if (ready && LabShared.active != null) "Shared MOSS-S24 · read only" else if (ready) "All five files installed" else "Choose the folder containing all five files."
                canvas = ready
            } catch (e: CancellationException) {
                status = "Setup stopped. Your model files are unchanged."
                throw e
            } catch (e: Exception) {
                sharedFailure = shared || LabShared.settings(ctx).contains(LabShared.TREE)
                status = e.message ?: "Could not open the pack."
            } catch (e: LinkageError) {
                status = "Folder access is unsupported on this device. Try a private import."
            } catch (e: OutOfMemoryError) {
                status = "Not enough available memory. Close other apps and retry."
            } finally { busy = false }
        }
    }

    fun cancel() { job?.cancel() }
}

private val Mint = StudioChrome.mint

@Composable
internal fun PocketInstaller(setup: PocketSetup) {
    val inPlace = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if(it != null) setup.checkPack(it,shared=true) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) setup.checkPack(it)
    }
    val view = LocalView.current
    DisposableEffect(setup.busy, view) {
        val was = view.keepScreenOn
        if (setup.busy) view.keepScreenOn = true
        onDispose { view.keepScreenOn = was }
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = Mint, onPrimary=Color(0xff10241f), background = StudioChrome.background, surface=StudioChrome.panel)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState())
                .widthIn(max = 540.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Spacer(Modifier.height(14.dp))
                Text("POCKETGRAPH    /    STUDIO", color = Mint, letterSpacing = 1.6.sp, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold)
                if (setup.supported) Text("Hexagon v${setup.runtimeArch}  ·  S24+ memory profile", color = Mint)
                Text("Set up MOSS-Image", fontSize = 23.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold)
                Text("Add the new four-step LoRA to MOSS-S24 alongside the original GGUFs, VAE and tokenizer. Choose that folder, or use MOSS-S24-4step. Keep shared files in place.",
                    color = StudioChrome.secondary, fontSize=14.sp, lineHeight = 20.sp)
                Column(Modifier.fillMaxWidth().background(StudioChrome.well, RoundedCornerShape(16.dp)).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    listOf("Diffusion" to "MOSS SFT  ·  Q4_0", "Encoder" to "Qwen3.5 9B  ·  Q4_0",
                        "Decoder" to "MOSS VAE", "LoRA" to "4 steps  ·  1.0").forEach { (k,v) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(k, color = StudioChrome.secondary, fontSize = 14.sp)
                            Text(v, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    HorizontalDivider(color = StudioChrome.divider)
                    Text("9.46 GB  ·  5 files including tokenizer", color = Mint, fontSize = 14.sp)
                }
                Text("Shared access reads the weights in place and keeps a verified 20 MB tokenizer in Studio. A private import needs about 11 GB free. Switching never deletes the other copy.", fontSize = 14.sp)
                if (setup.busy) {
                    if (setup.progress == 0f) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { setup.progress }, modifier = Modifier.fillMaxWidth())
                }
                Text(setup.status, color = Mint, fontSize = 14.sp)
                if (setup.sharedFailure) {
                    Text("Your model files are unchanged. If you imported them before, use the existing private copy below. Otherwise, import a private copy or open the canvas and choose Menu → Studio settings → Export logs.", fontSize = 14.sp)
                }
                if (setup.busy) {
                    if (setup.supported) TextButton(onClick = setup::cancel) { Text("Cancel import") }
                } else {
                    if (setup.supported) {
                        Button(onClick = { inPlace.launch(null) }, modifier = Modifier.fillMaxWidth()) { Text("Use MOSS-S24 in place") }
                        OutlinedButton(onClick = { folder.launch(null) }, modifier = Modifier.fillMaxWidth()) { Text("Import a private copy") }
                        TextButton(onClick = { setup.checkPack(privateOnly=true) }) { Text("Use existing private copy / forget shared folder") }
                    }
                    OutlinedButton(onClick = { setup.canvas = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (setup.ready) "Back to canvas" else "Explore the canvas without a model")
                    }
                }
            }
        }
    }
}

private fun readPlan(app: android.content.Context, uri: Uri): PocketComfy.Plan {
    val data = ByteArrayOutputStream()
    app.contentResolver.openInputStream(uri)?.use { input ->
        val buf = ByteArray(32768)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            require(data.size() + n <= 4_194_304) { "Choose a workflow under 4 MB." }
            data.write(buf, 0, n)
        }
    } ?: error("Cannot open the document.")
    return PocketComfy.read(data.toString("UTF-8"))
}

private fun exportPlan(vm: HarnessViewModel): PocketComfy.Plan {
    val graph = vm.canvas.workflow.graph
    val sampler = graph.byId["generate"]
    val p = sampler?.params.orEmpty()
    require(graph.nodes.size == 3 && graph.byId["prompt"]?.type == "core.prompt" &&
        graph.byId["output"]?.type == "core.output" && graph.byId["output"]?.inputs?.get("media")?.node == "generate" &&
        sampler?.inputs?.get("prompt")?.node == "prompt" && p["model"] == PocketPack.MODEL) {
        "Export supports the three-node MOSS text-to-image workflow. Use the library to save a full native graph."
    }
    require(p[SdSampler.LORAS].isNullOrBlank()) { "Save additional LoRAs in a native workflow." }
    val text = graph.byId.getValue("prompt").params["prompt"].orEmpty()
    require(text.isNotBlank()) { "Enter a positive prompt first." }
    return PocketComfy.Plan(text, p.getValue("width").toInt(), p.getValue("height").toInt(), p["seed"]?.toInt() ?: 0)
}

@Composable
internal fun PocketWorkspace(setup: PocketSetup, vm: HarnessViewModel, editor: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf<PocketComfy.Plan?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var exporting by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmExport by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try { plan = withContext(Dispatchers.IO) { readPlan(app, uri) } }
            catch (e: Exception) { notice = "Cannot import this workflow. " + e.message }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val json = exporting
        exporting = null
        if (uri != null && json != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    checkNotNull(app.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(json) }
                }
                notice = "Saved a ComfyUI workflow with 10 nodes."
            } catch (e: Exception) { notice = "Export failed. " + e.message }
        }
    }
    LaunchedEffect(setup.fresh) {
        if (setup.fresh) {
            setup.fresh = false
            vm.refreshModels()
            plan = PocketComfy.Plan(ModelCatalog.byId(PocketPack.MODEL)!!.starterPrompt)
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(Color(0xff171a20)).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Pocket Graph", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                modifier = Modifier.weight(1f), maxLines = 1)
            val colors = ButtonDefaults.textButtonColors(contentColor = Mint)
            TextButton(enabled = !vm.working, colors = colors, onClick = {
                if (!setup.ready || !PocketPack.ready(app)) { setup.ready = false; setup.canvas = false }
                else plan = PocketComfy.Plan(ModelCatalog.byId(PocketPack.MODEL)!!.starterPrompt)
            }) { Text(if (setup.ready) "MOSS" else "Set up") }
            TextButton(enabled = !vm.working, colors = colors, onClick = {
                pick.launch(arrayOf("application/json", "text/plain", "*/*"))
            }) { Text("Import") }
            TextButton(colors = colors, onClick = {
                try {
                    exporting = PocketComfy.write(exportPlan(vm))
                    confirmExport = true
                } catch (e: Exception) { notice = e.message }
            }) { Text("Export") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { editor() }
    }
    plan?.let { p ->
        PopupAlert(onDismissRequest = { plan = null }, title = { Text("Open MOSS-Image?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (setup.supported) Text("Hexagon v${setup.runtimeArch}  ·  S24+ memory profile")
                    Text(p.prompt, maxLines = 6)
                    Text("${p.width} × ${p.height}   ·   Seed " + (if (p.seed == 0) "random" else p.seed.toString()))
                    Text("This replaces the canvas. Save any edits first. Only the positive prompt, fitted size and mobile seed carry over. The sampler combines the Q4_0 models, VAE and speed LoRA at 4 steps, Euler, CFG 1.25. Enhancer, negative prompt and other desktop nodes are omitted.")
                    if (!setup.ready) Text("Install the model pack before rendering.")
                }
            },
            confirmButton = { Button(enabled = !vm.working, onClick = {
                plan = null
                try { vm.openPocketPlan(p) } catch (e: Exception) { notice = e.message }
            }) { Text("Open canvas") } },
            dismissButton = { TextButton(onClick = { plan = null }) { Text("Cancel") } })
    }
    if (confirmExport) PopupAlert(onDismissRequest = { confirmExport = false },
        title = { Text("Export to ComfyUI") },
        text = { Text("Exports prompt, size and seed in a four-step Studio workflow. On desktop use Manual Sigmas with 1, 0.91, 0.717, 0.024, 0.") },
        confirmButton = { Button(onClick = { confirmExport = false; save.launch("PocketGraph-MOSS.json") }) { Text("Save JSON") } },
        dismissButton = { TextButton(onClick = { confirmExport = false }) { Text("Cancel") } })
    notice?.let { message ->
        PopupAlert(onDismissRequest = { notice = null }, title = { Text("ComfyUI workflow") },
            text = { Text(message) }, confirmButton = { Button(onClick = { notice = null }) { Text("OK") } })
    }
}

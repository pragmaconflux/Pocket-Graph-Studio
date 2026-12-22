package com.abrah.nightmare

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject

class StudioActivity : ComponentActivity() {
    override fun onStart() { super.onStart(); BackendIdle.visible() }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) BackendIdle.hidden() }
    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) BackendIdle.exited("Studio closed")
        super.onDestroy()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CrashReport.installHandler(this)
        SelectedModel.load(this)
        DeviceProbe.loadHmxVerdict(this)
        com.abrah.nightmare.canvas.RunProgress.load(this)
        UpscalerCatalog.refresh(this)
        ModelCatalog.refreshInstalled(this)
        MaskDefaults.load(this)
        Prefs.load(this)
        DitEngine.refresh(this)
        setContent {
            val setup: PocketSetup = viewModel()
            if (!setup.canvas) PocketInstaller(setup)
            else StudioScreen(setup, viewModel<StudioEngine>())
        }
    }
}

internal class StudioEngine(private val app: Application) : AndroidViewModel(app) {
    companion object {
        // The engine has one native render at a time. Set only for a submitted snapshot.
        @Volatile var speed = 1.0
            private set
    }
    private val draft = File(app.filesDir, "studio.json")
    private val backup = File(app.filesDir,"studio.previous.json")
    private val marker = File(app.filesDir,"studio-render.pending")
    private fun recover() = StudioJobs.recover(draft,backup)
    private val prefs = app.getSharedPreferences("studio",0)
    var embed by mutableStateOf(prefs.getBoolean("embed",false))
    fun toggleEmbed() { embed=!embed; prefs.edit().putBoolean("embed",embed).apply() }
    private val redoStack=ArrayDeque<StudioGraph>()
    var canRedo by mutableStateOf(false)
    var dirty by mutableStateOf(prefs.getBoolean("dirty",false))
    private fun mark(value:Boolean) { dirty=value; prefs.edit().putBoolean("dirty",value).apply() }
    var lit by mutableStateOf(emptySet<StudioType>())
    var etaMs by mutableLongStateOf(0)
    var videoReady by mutableStateOf(PocketPack.videoReady(app))
    var videoBusy by mutableStateOf(false)
    private fun stats(tag:String) {
        runCatching { track("$tag "+StudioStats.read(app).line()) }
    }
    private fun monitor() = viewModelScope.launch(Dispatchers.IO) {
        while (isActive) { stats("During"); delay(5000) }
    }
    fun undo() { if(history.isNotEmpty()) { redoStack.addLast(graph); change(history.removeLast(),false) } }
    fun redo() { if(redoStack.isNotEmpty()) { history.addLast(graph); change(redoStack.removeLast(),false) } }
    fun restorePrevious() {
        runCatching { change(StudioGraph.read(backup.readText())); reset++ }
            .onFailure { notice="No previous draft available." }
    }
    private val last = File(app.filesDir, "last.png")
    private val history = ArrayDeque<StudioGraph>()
    private val loraDir get() = BackendProcess.lorasDir(app)
    private val queue = ArrayDeque<StudioGraph>()
    val library = StudioLibrary(File(app.filesDir, "studio/workflows"))
    var graph by mutableStateOf(recover())
        private set
    private var savedGraph: StudioGraph? = graph.takeUnless { dirty }
    private fun saved() { savedGraph=graph; mark(false) }
    var notice by mutableStateOf<String?>(null)
    var preview by mutableStateOf(if (last.isFile) BitmapFactory.decodeFile(last.path) else null)
    var status by mutableStateOf("Ready")
    var fraction by mutableFloatStateOf(0f)
    var waiting by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var startedAt by mutableLongStateOf(0L)
    var releasing by mutableStateOf(false)
        private set
    var importing by mutableStateOf(false)
    var canUndo by mutableStateOf(false)
    var reset by mutableIntStateOf(0)
    private var lastIssue = ""
    private val opsHolder = lazy { HarnessOps(app, object: HarnessOps.Sink {
        override fun say(text: String, bad: Boolean) { if (bad) lastIssue = text }
    }) }
    private val ops by opsHolder
    private val engine by lazy { ApiCore(app, ops, "studio") }

    fun release(clear: Boolean) {
        if (busy || releasing || importing) return
        releasing = true
        status = "Unloading…"
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    stats("Before unload")
                    check(RunLock.tryAcquire("studio-release")) { "Wait for generation to finish." }
                    try {
                        synchronized(BackendIdle) {
                            check(!BackendIdle.inUse()) { "A render is still using the model." }
                            BackendProcess.stop()
                            if (clear && opsHolder.isInitialized()) {
                                ops.dropNodeCache()
                                ops.images.clear()
                            }
                        }
                        stats("After unload")
                        track(if (clear) "Model unloaded and render cache cleared" else "Model unloaded")
                    } finally { RunLock.release("studio-release") }
                }
                status = if (clear) "Unloaded · cache cleared" else "Model unloaded"
            } catch (e: Exception) {
                notice = e.message ?: "Could not unload the model."
                track("Release failed: ${failureKind(e)}")
                status = "Release failed"
            } finally { releasing = false }
        }
    }

    fun saveNamed(name: String, overwrite: Boolean) {
        val snapshot = graph
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { library.save(name,snapshot,overwrite) }
                if(graph==snapshot) saved()
                notice = "Saved “$name” in Workflows on this phone."
            } catch (e: Exception) { notice = "Could not save workflow. " + e.message }
        }
    }
    fun openNamed(name: String) = viewModelScope.launch {
        try {
            val saved = withContext(Dispatchers.IO) { library.open(name) }
            change(saved); this@StudioEngine.saved()
            reset++
        } catch (e: Exception) { notice = "Could not open workflow. " + e.message }
    }

    fun change(g: StudioGraph, remember: Boolean = true) {
        if (graph == g) return
        if (remember) {
            redoStack.clear()
            history.addLast(graph)
            if (history.size > 30) history.removeFirst()
        }
        graph = g
        mark(g!=savedGraph)
        canRedo=redoStack.isNotEmpty()
        canUndo = history.isNotEmpty()
        runCatching {
            val tmp = File(app.filesDir, "studio.tmp")
            val content=g.json()
            require(content.length<=4194304) { "Draft too large." }
            tmp.outputStream().use { it.write(content.toByteArray()); it.fd.sync() }
            if(draft.exists()) draft.copyTo(backup,overwrite=true)
            check(tmp.renameTo(draft))
        }.onFailure { notice = "Could not save the draft. " + it.message }
    }

    fun adapters() = listOf(PocketComfy.SPEED) + loraDir.list().orEmpty().filter(StudioGraph::validAdapter).sorted()
    fun read(uri: Uri) = viewModelScope.launch {
        try {
            val (g, converted) = withContext(Dispatchers.IO) {
                val raw = checkNotNull(app.contentResolver.openInputStream(uri)).buffered().use { source ->
                    source.mark(8)
                    val png=source.read()==137 && source.read()==80 && source.read()==78 && source.read()==71
                    source.reset()
                    if(png) return@use PngInfo.read(source)["workflow"] ?: error("This PNG has no embedded workflow.")
                    val input=source.bufferedReader()
                    val b = CharArray(8192)
                    val text = StringBuilder()
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        require(text.length + n <= 4194304) { "Choose a workflow smaller than 4 MB." }
                        text.append(b, 0, n)
                    }
                    text.toString()
                }
                StudioGraph.read(raw).upgradeLayout() to (JSONObject(raw).optJSONObject("extra")?.optInt("pocketStudio") != 1)
            }
            change(g)
            if(!converted) saved()
            reset++
            if (converted) notice = "Converted the MOSS prompt, fitted size and seed to the 8-step phone preset. Extra desktop nodes, settings and layout were omitted. Undo restores the previous graph."
        } catch (e: Exception) { notice = "Cannot open this MOSS workflow. " + e.message }
    }
    fun export(uri: Uri, text: String) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) {
                checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
            }
            if(graph.json()==text) saved()
            notice = "Workflow saved. Desktop ComfyUI needs the corresponding desktop weights."
        } catch (e: Exception) { notice = "Export failed. " + e.message }
    }
    fun importAdapter(uri: Uri, done: (String) -> Unit) = viewModelScope.launch {
        if (importing || busy || releasing) { notice="Wait for the current job to finish."; return@launch }
        importing = true
        try {
            val name = withContext(Dispatchers.IO) {
                val cr = app.contentResolver
                val label = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: error("Cannot determine filename.")
                require(StudioGraph.validAdapter(label) && label != PocketComfy.SPEED) { "Choose an additional MOSS .safetensors LoRA." }
                val target = File(loraDir.apply { mkdirs() }, label)
                require(!target.exists()) { "This file already exists. Select it in the LoRA node." }
                val temp = File.createTempFile("studio", ".partial", loraDir)
                try {
                    checkNotNull(cr.openInputStream(uri)).use { input ->
                        temp.outputStream().use { output -> input.copyTo(output, 1024 * 1024) }
                    }
                    temp.inputStream().use { stream ->
                        val data = java.io.DataInputStream(stream)
                        val len = java.lang.Long.reverseBytes(data.readLong())
                        require(len in 2..16_777_216L && len < temp.length() - 8) { "Invalid safetensors header." }
                        val head = ByteArray(len.toInt()).also { data.readFully(it) }
                        val keys = JSONObject(head.decodeToString()).keys().asSequence()
                        require(keys.any { it.contains("lora", true) }) { "No LoRA weights found." }
                    }
                    check(temp.renameTo(target)) { "Could not save LoRA." }
                } finally { temp.delete() }
                label
            }
            done(name)
        } catch (e: Exception) { notice = e.message ?: "Import failed." }
        finally { importing = false }
    }

    // Only structured events. Do not write prompts, filenames, paths, hardware IDs or raw engine output.
    private val report = File(app.filesDir, "studio-events.txt")
    @Synchronized private fun track(event: String) {
        runCatching {
            if (report.length() > 96_000) report.writeText(report.readLines().takeLast(180).joinToString("\n", postfix="\n"))
            report.appendText("${java.time.Instant.now()}  $event\n")
        }
    }
    fun exportDiagnostics(uri: Uri) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) {
                val text = buildString {
                    appendLine("Pocket Graph Studio " + BuildConfig.VERSION_NAME)
                    appendLine("Android API " + android.os.Build.VERSION.SDK_INT)
                    appendLine("Hexagon v" + DeviceProbe.caps().arch + "  |  S24+ MOSS profile")
                    appendLine("Pack present: " + PocketPack.ready(app))
                    appendLine("Time in UTC. Prompts, media, paths and identifiers omitted.")
                    synchronized(this@StudioEngine) {
                        if (report.isFile) append(report.readText())
                    }
                }
                checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
            }
            notice = "Log saved. You can review the text file before sharing."
        } catch (e: Exception) { notice = "Could not save diagnostics. " + e.message }
    }

    init {
        if(marker.exists()) {
            notice="An interrupted job was detected. Restored the last editable draft. Review it before queuing again."
            track("Recovered draft after interrupted job")
            marker.delete()
        }
    }
    fun submit() {
        if (releasing || videoBusy || importing) return
        try {
            check(PocketPack.ready(app)) { "Choose the MOSS-S24 folder before running." }
            val p = graph.compile()
            require(p.adapters.all { it.first in adapters() }) { "Import the missing LoRA in its node." }
            require(p.scheduler in ModelCatalog.schedulersFor(Family.MOSS)) { "Unsupported scheduler." }
            val (jobs,next)=graph.batch()
            require(queue.size+jobs.size<=5) { "Only ${5-queue.size} queue slots left." }
            queue.addAll(jobs)
            change(next)
            waiting = queue.size
        } catch (e: Exception) {
            track("Queue rejected before render: ${failureKind(e)} ${e.javaClass.simpleName}, nodes=${graph.nodes.size}, waiting=$waiting")
            notice = e.message
            return
        }
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                while (queue.isNotEmpty()) {
                    val snapshot = queue.removeFirst()
                    waiting = queue.size
                    fraction = 0f
                    status = "Starting engine"
                    startedAt = android.os.SystemClock.elapsedRealtime()
                    val plan=snapshot.compile()
                    val key="time-${plan.width}-${plan.height}-${plan.steps}-${plan.cfg}-${plan.speed}"
                    val count=prefs.getInt(key+"count",0)
                    val mean=prefs.getLong(key,0)
                    etaMs=if (count>=2) mean else 0L
                    marker.writeText("MOSS")
                    val watcher=monitor()
                    val png = try { withContext(Dispatchers.IO) { render(snapshot) } }
                    finally { watcher.cancel(); stats("After MOSS"); marker.delete() }
                    val duration=android.os.SystemClock.elapsedRealtime()-startedAt
                    if(status=="Saving PNG" && duration>1000) prefs.edit()
                        .putLong(key,(mean*count+duration)/(count+1)).putInt(key+"count",minOf(6,count+1)).apply()
                    preview = png
                    val elapsed = (android.os.SystemClock.elapsedRealtime() - startedAt) / 1000.0
                    status = "Saved · %.1f s".format(elapsed)
                    fraction = 1f
                }
            } catch (e: Exception) {
                status = "Stopped"
                if (e.message != "cancelled") notice = e.message ?: "Render failed."
            } finally {
                lit=emptySet()
                busy = false
                queue.clear()
                waiting = 0
            }
        }
    }
    var importLabel by mutableStateOf("")
    fun importWan(uri:Uri) {
        if(busy || releasing || importing) return
        importing=true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PocketPack.install(app,uri,true) { name,ratio ->
                        importLabel="$name · ${(ratio*100).toInt()}%"
                    }
                }
                videoReady=PocketPack.videoReady(app)
                notice="Wan 2.2 Turbo verified."
            } catch(e:Exception) {
                notice="Video import failed. "+e.message
                track("Wan import failed: ${failureKind(e)}")
            } finally { importing=false; importLabel="" }
        }
    }

    fun animate(uri:Uri?,motion:String,seconds:Int,w:Int,h:Int) {
        if (busy || releasing || importing || !videoReady) return
        busy=true
        videoBusy=true
        fraction=0f
        startedAt=android.os.SystemClock.elapsedRealtime()
        etaMs=0
        status="Starting Wan"
        viewModelScope.launch {
            val watcher=monitor()
            try {
                withContext(Dispatchers.IO) {
                    marker.writeText("Wan")
                    stats("Before Wan")
                    val source=uri?.toString() ?: last.absolutePath
                    require(uri!=null || last.isFile) { "Select an image first." }
                    val workflow=StudioJobs.video(source,motion,seconds,w,h)
                    track("Wan 2.2 Turbo I2V ${w}x$h seconds=$seconds seed=42")
                    lastIssue=""
                    val job=ApiCore.Prepared("v"+System.currentTimeMillis(),workflow)
                    var prior=""
                    val answer=engine.run(job) { event,data ->
                        when(event) {
                            "node" -> status=when(data.optString("node")) {
                                "video" -> "Generating video"
                                "output" -> "Encoding MP4"
                                else -> "Preparing image"
                            }
                            "progress" -> {
                                val step=data.optInt("step")
                                val total=data.optInt("total").coerceAtLeast(1)
                                fraction=(step.toFloat()/total).coerceIn(0f,1f)
                                status="Wan · $step / $total"
                                if(status!=prior) { prior=status; track(status) }
                            }
                            "done_node" -> if(data.optString("outcome")=="failed") lastIssue=data.optString("detail")
                        }
                    }.answer
                    if(answer.has("error")) error(answer.getString("error")+" "+lastIssue)
                    val results=answer.getJSONArray("results")
                    val out=(0 until results.length()).map { results.getJSONObject(it) }.firstOrNull {
                        it.optString("kind")=="video"
                    } ?: error(lastIssue.ifBlank { "No MP4 returned" })
                    status="Saving MP4"
                    publishClip(app,engine.resultFileOf(out.getString("url")))
                    track("Saved MP4 after ${android.os.SystemClock.elapsedRealtime()-startedAt} ms")
                }
                status="Saved MP4"
                notice="Video saved in Movies/PocketGraphStudio."
            } catch(e:Exception) {
                track("Wan failure ${failureKind(e)} ${e.javaClass.simpleName} stage=$status")
                status="Video stopped"
                notice=e.message ?: "Video generation failed"
            } finally {
                watcher.cancel()
                stats("After Wan")
                marker.delete()
                busy=false
                videoBusy=false
            }
        }
    }

    fun stop() {
        queue.clear()
        waiting = 0
        if (busy) {
            status = "Stopping"
            engine.cancel()
        }
    }
    private fun render(snapshot: StudioGraph): android.graphics.Bitmap {
        val p = snapshot.compile()
        val started = android.os.SystemClock.elapsedRealtime()
        track("MOSS ${p.width}x${p.height} steps=${p.steps} cfg=${p.cfg} seed=${p.seed} sampler=${p.scheduler} speed=${p.speed} adapters=${p.adapters.size}")
        lastIssue = ""
        SelectedModel.set(app, PocketPack.MODEL)
        val base = defaultWorkflow()
        val nodes = base.graph.nodes.map { n ->
            val settings = when (n.id) {
                "prompt" -> mapOf("prompt" to p.positive, "negative" to p.negative)
                "generate" -> mapOf("model" to PocketPack.MODEL, "width" to p.width.toString(), "height" to p.height.toString(),
                    "seed" to p.seed.toString(), "cfg" to p.cfg.toString(), "steps" to p.steps.toString(), "scheduler" to p.scheduler,
                    SdSampler.LORAS to LoraSpec.format(p.adapters.map { LoraSpec.Entry(it.first, it.second) }))
                else -> emptyMap()
            }
            n.copy(params = n.params + settings)
        }
        val native = base.copy(graph = base.graph.copy(nodes = nodes))
        val job = ApiCore.Prepared("s" + System.currentTimeMillis(), native)
        speed = p.speed
        stats("Before MOSS")
        var previous=-1
        val encoderDone=java.util.concurrent.atomic.AtomicBoolean()
        var cached=false
        StudioTiming.listener={ stage,seconds ->
            track("Native $stage ${seconds}s")
            if(stage=="TEXT") {
                encoderDone.set(true)
                status="Sampling 1 / ${p.steps}"
                lit=setOf(StudioType.SAMPLE)
            } else if(stage=="DIT") {
                status="Decoding"
                lit=setOf(StudioType.DECODE,StudioType.VAE)
            }
        }
        try {
            val answer = engine.run(job) { event, data ->
                when (event) {
                    "node" -> {
                        status = when(data.optString("node")) {
                            "generate" -> "Encoding prompt"
                            "prompt" -> "Preparing"
                            else -> "Preparing output"
                        }
                        lit=when(data.optString("node")) {
                            "generate" -> setOf(StudioType.CLIP,StudioType.TEXT)
                            "prompt" -> setOf(StudioType.TEXT)
                            else -> setOf(StudioType.SAVE)
                        }
                        track("$status at ${android.os.SystemClock.elapsedRealtime()-started} ms")
                    }
                    "progress" -> {
                        val step = data.optInt("step")
                        val total = data.optInt("total", p.steps).coerceAtLeast(1)
                        if(step!=previous) {
                            previous=step
                            val decode=total==p.steps+1 && step>=p.steps
                            val shown=step.coerceIn(0,p.steps)
                            fraction=(step.toFloat()/total).coerceIn(0f,1f)
                            status=when {
                                decode -> "Decoding"
                                step==0 && !encoderDone.get() -> "Encoding prompt"
                                step==0 -> "Sampling 1 / ${p.steps}"
                                else -> "Sampling $shown / ${p.steps}"
                            }
                            lit=when {
                                decode -> setOf(StudioType.DECODE,StudioType.VAE)
                                step==0 && !encoderDone.get() -> setOf(StudioType.CLIP,StudioType.TEXT)
                                else -> setOf(StudioType.SAMPLE)
                            }
                            track("$status at ${android.os.SystemClock.elapsedRealtime()-started} ms")
                            if(step==1 || decode) stats("Stage")
                        }
                    }
                    "done_node" -> {
                        val outcome = data.optString("outcome")
                        if (data.optString("node")=="generate" && outcome=="cached") cached=true
                        if (outcome == "failed") lastIssue = data.optString("detail")
                        track("$status · $outcome in ${data.optLong("ms")} ms")
                    }
                }
            }.answer
            if (answer.has("error")) error(answer.getString("error") + if (lastIssue.isBlank()) "" else "\n$lastIssue")
            val output = answer.getJSONArray("results").optJSONObject(0) ?: error(lastIssue.ifBlank { "No image returned." })
            val file = engine.resultFileOf(output.getString("url"))
            status = "Saving PNG"
            val bitmap = checkNotNull(BitmapFactory.decodeFile(file.path)) { "Cannot decode result." }
            file.copyTo(last, overwrite = true)
            File(file.parentFile, "workflow.json").writeText(snapshot.json())
            ImageSaver.savePngFile(app, file, p.prefix,if(embed) PngInfo.Info("","",snapshot.json()) else null)
            if(cached) status="Saved cached result"
            track("Saved PNG after ${android.os.SystemClock.elapsedRealtime()-started} ms")
            return bitmap
        } catch (e: Exception) {
            val category=failureKind(e)
            track("Failure: $category, ${e.javaClass.simpleName}, stage=$status")
            throw e
        } finally { StudioTiming.listener=null; speed = 1.0 }
    }
}

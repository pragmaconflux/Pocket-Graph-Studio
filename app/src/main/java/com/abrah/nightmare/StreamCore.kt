package com.abrah.nightmare

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.h3ReferenceWorkflow
import com.abrah.nightmare.canvas.h3VideoWorkflow
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.H3Prompt
import com.abrah.nightmare.npu.WanVideoNode
import com.abrah.nightmare.npu.WanParts
import java.io.File
import kotlinx.coroutines.*
import kotlin.random.Random

internal enum class ClipInput(val label: String) {
    TEXT("Text"), FIRST("First frame"), REFERENCE("Reference subject")
}

internal data class StreamDraft(
    val input: ClipInput = ClipInput.TEXT,
    val picture: String = "",
    val scene: String = "",
    val camera: String = "",
    val lighting: String = "",
    val ending: String = "",
    val secondVoice: String = "",
    val reply: String = "",
    val compare: Boolean = false,
    val live: Boolean = false,
    val parts: Int = 1,
    val refWeights: Boolean = false,
    val continuation: String = "",
    val lockColour: Boolean = true,
    val voice: String = "",
    val dialogue: String = "",
    val sound: String = "",
    val width: Int = H3Node.DEFAULT_W,
    val height: Int = H3Node.DEFAULT_H,
    val frames: Int = H3Node.framesFor(H3Node.DEFAULT_SECONDS),
    val seed: String = "0",
    val serial: Boolean = false,
    val trimTo: Int? = null,
    val tail: Int? = null,
    val crispPicture: Boolean = true,
    val clearSpeech: Boolean = false,
    val studioMic: Boolean = false,
    val preciseAudio: Boolean = false,
    val packedGate: Boolean = false,
    val autoSpeech: Boolean = true,
    val steadyHands: Boolean = false,
    val scale: StreamScale? = null
) {
    val seedNumber: Int? get() = seed.trim().takeIf { value ->
        value.isNotEmpty() && value.all { it in '0'..'9' }
    }?.toIntOrNull()

    val totalFrames get() = (frames - 1) * (parts - 1) + (tail ?: frames)
    val outputFrames get() = trimTo ?: totalFrames
    val diskBytes get() = remainingDiskBytes(0)

    fun remainingDiskBytes(done: Int): Long {
        require(done in 0..parts)
        val held = if (done == parts) totalFrames else if (done == 0) 0 else 1 + (frames - 1) * done
        val staging = if (done == parts) 0 else frames
        return maxOf(1L shl 30, (512L shl 20) + 3L * width * height * (totalFrames - held + staging))
    }

    fun spaceHint(available: Long?, done: Int): String {
        val needed = remainingDiskBytes(done)
        val basis = when {
            done == parts -> "Encoding"
            done > 0 -> "Resume"
            input == ClipInput.FIRST && parts > 1 -> "New render"
            else -> "Render"
        }
        val required = (needed + StreamPolicy.MIB - 1) / StreamPolicy.MIB
        val estimate = "$basis · allow $required MiB of temporary space"
        if (available == null || available < 0) return estimate
        if (available < needed) {
            val gap = (needed - available + StreamPolicy.MIB - 1) / StreamPolicy.MIB
            return "$estimate · free another $gap MiB"
        }
        return estimate + " · " + available / StreamPolicy.MIB + " MiB free"
    }

    fun checkSpace(available: Long, done: Int) {
        val needed = remainingDiskBytes(done)
        check(available >= needed) {
            val gap = (needed - available.coerceAtLeast(0) + StreamPolicy.MIB - 1) / StreamPolicy.MIB
            "Free another " + gap + " MiB to continue." +
                if (done > 0) " Your saved parts are still available." else ""
        }
    }
    val processing get() = StreamProcessing.entries.single {
        it.tiles == (scale?.fitTiles == true) && it.audio == preciseAudio
    }

    fun processed(mode: StreamProcessing): StreamDraft {
        require(!mode.tiles || scale?.canFitTiles == true)
        return copy(scale = scale?.withFittedTiles(mode.tiles), preciseAudio = mode.audio)
    }

    // Keep prompts, seed, actual source/output, steps and enhancement settings fixed.
    // Compare the original choices separately so the report names every changed option.
    internal fun speedChanges(previous: StreamDraft): List<String>? {
        fun StreamDraft.key() = processed(StreamProcessing.STANDARD).copy(serial = false, packedGate = false)
        if (key() != previous.key()) return null
        return buildList {
            if (serial != previous.serial) add("Force sequential loading")
            if (packedGate != previous.packedGate) add("Reduce memory copies")
            if (processing.tiles != previous.processing.tiles) add("Faster video frames")
            if (preciseAudio != previous.preciseAudio) add("High precision audio")
        }
    }

    fun portrait720() = scaled(StreamScale.plan(720, 1280, StreamScale.Quality.DETAIL))
    fun scaled(plan: StreamScale) = copy(width = plan.sourceWidth, height = plan.sourceHeight,
        frames = 243, parts = 1, trimTo = 240, tail = null, scale = plan)
    fun standardSize() = if (scale != null) copy(width = 384, height = 384, scale = null) else this
    val outputWidth get() = scale?.width ?: width
    val outputHeight get() = scale?.height ?: height
    val canProject get() = scale == null && !refWeights && input == ClipInput.TEXT && parts == 1 && !compare
    val useReference get() = refWeights || input == ClipInput.REFERENCE
    val spec get() = if (useReference) ModelCatalog.MINIMAX_H3_REF else ModelCatalog.MINIMAX_H3
    val structured get() = "subject_definitions:" in scene || H3Prompt.OFFICIAL in scene

    fun lengths(): List<Int> {
        val caps = DeviceProbe.caps()
        return H3Node.LENGTHS.filter {
            WanVideoNode.fitsPhone(width, height, it, 0, caps.ramBytes, caps.arch, WanVideoNode.H3)
        }
    }

    val hasSpokenLine get() = dialogue.isNotBlank() || reply.isNotBlank()

    val canSplitSpeech get() = parts > 1 && hasSpokenLine && continuation.isBlank() && !structured
    val smoothSpeech get() = canSplitSpeech && autoSpeech
    val cleanupAvailable get() = totalFrames <= 12*24 - 4
    fun audioJoins() = if (smoothSpeech) IntArray(parts-1) { 1 + (it+1)*(frames-1) } else intArrayOf()

    private fun soundscape(): String {
        val ambient = sound.trim().ifBlank { "Natural sounds of the scene." }
        if (!studioMic || !hasSpokenLine) return ambient
        return "Close-miked studio dialogue with a natural, full-bodied tone, crisp consonants and minimal echo. " +
            "The voice stays clear above quiet background sounds. " + ambient
    }

    fun prompt(): String = prompt(StreamDialogue.plan(this))

    private fun prompt(script: List<StreamDialogue.Lines>): String {
        if (structured) return H3Prompt.build(scene, frames)
        val first = when {
            voice.isNotBlank() -> "S1: " + voice.trim()
            hasSpokenLine -> "S1: The main speaker in the scene, natural voice."
            else -> "N/A - no speaking character."
        }
        val subject = if (reply.isBlank()) first else first + "\nS2: " +
            secondVoice.trim().ifBlank { "A second speaker with a distinct voice." }
        val kind = when (input) {
            ClipInput.TEXT -> "Text to video with audio."
            ClipInput.FIRST -> "Image to video with audio."
            ClipInput.REFERENCE -> "Reference to video with audio. Show the subject of Picture 1 in a new scene."
        }
        val keep = when (input) {
            ClipInput.TEXT -> "N/A - no reference images."
            ClipInput.FIRST -> "Start from the supplied frame. Keep its subjects, setting, lighting and colours."
            ClipInput.REFERENCE -> "Keep the subject's identity, clothing and colours from Picture 1."
        }
        val lines = script.firstOrNull() ?: StreamDialogue.Lines(dialogue.trim(), reply.trim())
        val shot = StreamDialogue.shot(this, lines, script.isEmpty(), script.isNotEmpty())
        val continuity = if (script.isEmpty()) "" else
            " Preserve each speaker's voice, accent, pitch and recording distance. Speak only the supplied words once."
        return H3Prompt.build(listOf(
            "subject_definitions:\n" + subject,
            "summary:\n" + kind + " One continuous shot. " + scene.trim(),
            "retention_analysis:\n" + keep,
            "detailed_description:\nThe target video lasts 0 seconds.\n[Shot 1] " +
                shot,
            "overall_soundscape:\n" + soundscape() + continuity,
            "non_diegetic_music:\nN/A - no score."
        ).joinToString("\n\n"), frames)
    }

    fun workflow(actualSeed: Int): Workflow {
        require(parts in 1..WanParts.MAX && (input != ClipInput.REFERENCE || parts == 1))
        require(tail == null || (parts > 1 && tail in H3Node.LENGTHS && tail < frames))
        scale?.let {
            require(input == ClipInput.TEXT && !refWeights && it.source == (width to height) &&
                frames == 243 && parts == 1 && trimTo == 240 && tail == null)
        }
        val recipe = if (input == ClipInput.REFERENCE) h3ReferenceWorkflow() else h3VideoWorkflow(input == ClipInput.FIRST)
        // Deliberately leave the gallery sink out. Save copies this exact, reviewed MP4.
        val script = StreamDialogue.plan(this)
        val later = if (script.isEmpty()) continuation else script.indices.drop(1).joinToString("\n") { i ->
            StreamDialogue.shot(this, script[i], i == script.lastIndex, true)
        }
        val nodes = recipe.graph.nodes.filterNot { it.type == "core.output" }.map { node ->
            val params = when (node.type) {
                "core.prompt" -> mapOf("prompt" to prompt(script))
                "core.image" -> mapOf("uri" to picture)
                H3Node.name -> mapOf("width" to width.toString(), "height" to height.toString(),
                    "seconds" to H3Node.label(frames), "seed" to actualSeed.toString(),
                    H3Node.WEIGHTS to spec.id,
                    WanParts.PARTS to parts.toString(), WanParts.KEEP_COLOURS to lockColour.toString(),
                    WanParts.PART_PROMPTS to if (parts > 1) later else "") +
                    if (input == ClipInput.FIRST) mapOf(WanVideoNode.STREAM_CROP to "true") else emptyMap()
                else -> error("Unexpected H3 workflow node.")
            }
            node.copy(params = node.params + params)
        }
        val video = nodes.single { it.type == H3Node.name }
        check(H3Node.specFor(video).id == spec.id && PocketVideoPolicy.allowsVideoModel(spec.id))
        return Workflow(Graph(nodes), recipe.positions)
    }
}

/** Owned by StudioEngine so rotation and dismissing the panel keep the current task. */
internal class StreamCore(
    private val app: Application,
    private val scope: CoroutineScope,
    private val ops: () -> HarnessOps,
    private val exclusive: suspend (suspend () -> Unit) -> Unit
) {
    var draft by mutableStateOf(StreamDraft())
    var authorized by mutableStateOf(false)
    var active by mutableStateOf(false)
        private set
    var cooling by mutableStateOf(false)
        private set
    var partStatus by mutableStateOf("")
        private set
    var progress by mutableStateOf<StreamProgress?>(null)
        private set
    var renderStartedAt by mutableStateOf<Long?>(null)
        private set
    val simpleStatus get() = when {
        stopping -> "Stopping…"
        cooling -> StreamProgress.waiting(partStatus)
        renderStartedAt != null -> StreamProgress.friendly(status)
        else -> status
    }

    var stopping by mutableStateOf(false)
        private set
    private var message by mutableStateOf("")
    var status: String
        get() = if (stopping) "Stopping…" else message
        private set(value) { message = value }
    var warning by mutableStateOf("")
        private set
    var totalTime by mutableStateOf<StreamClock.Total?>(null)
        private set
    var metrics by mutableStateOf("")
        private set
    var preview by mutableStateOf<File?>(null)
        private set
    var details by mutableStateOf("")
        private set
    private data class Baseline(val draft: StreamDraft, val hashes: Pair<String, String>, val report: String, val loads: Int,
                                val timing: StreamSession.Timing)
    private val sceneCache = StreamSceneCache(app.cacheDir)
    private var recentScene by mutableStateOf<StreamSceneCache.Scene?>(null)
    var keepScene by mutableStateOf(false)
    var keepFrames by mutableStateOf(false)
    val hasFrames get() = recentScene?.decoded != null
    val canUseFrames get() = recentScene?.canUseFrames(draft) == true
    val hasScene get() = recentScene != null
    val sceneResizeBase get() = recentScene?.resizeBase(draft)
    val sceneNeedsUpdate get() = canReuseScene && recentScene?.draft != draft
    val canReuseScene get() = recentScene?.accepts(draft) == true
    val sceneSource get() = recentScene?.draft?.let { it.width to it.height }

    init {
        // Children, including native renders, have stopped before this runs.
        scope.coroutineContext[Job]?.invokeOnCompletion {
            sceneCache.clear()
        }
    }

    fun discardScene() {
        start("Removing saved scene…") {
            exclusive {
                sceneCache.clear()
                recentScene = null
                keepScene = false
                keepFrames = false
                status = "Quick edits cleared. Your video is unchanged."
            }
        }
    }

    private val latentFile = StreamLatents.file(app.cacheDir)
    private var savedDraft by mutableStateOf<StreamDraft?>(null)
    private var latentHash: String? = null
    var projected by mutableStateOf(false)
        private set
    val hasMotion get() = projected && savedDraft != null && latentHash != null
    val canDecode get() = hasMotion && savedDraft == draft

    fun restoreDraftFields() {
        if (!active && hasMotion) savedDraft?.let { draft = it }
    }

    fun latentAvailable() = StreamLatents.matches(latentFile, latentHash)

    var keptMotion by mutableStateOf(false)
        private set

    fun keepMotion() {
        val file = preview ?: return
        val hash = latentHash ?: return
        if (!canDecode || active) return
        val motion = StreamRecovery.Motion(draft, hash, file, exports.expected(file))
        start("Keeping motion draft…") {
            withContext(Dispatchers.IO) {
                StreamRecovery.keepMotion(app.cacheDir, motion)
                keptMotion = true
            }
            status = "Motion draft kept in private cache."
        }
    }

    fun restoreMotion(motion: StreamRecovery.Motion) {
        if (preview != null || active) return
        start("Checking motion draft…") {
            val restored = withContext(Dispatchers.IO) { StreamRecovery.findMotion(app.cacheDir) }
            check(restored == motion) { "Cached draft expired or changed. Generate another draft." }
            draft = motion.draft
            savedDraft = motion.draft
            latentHash = motion.hash
            keptMotion = true
            projected = true
            exports.staged(motion.preview, motion.bytes, null)
            preview = motion.preview
            details = "Restored motion draft · " + draft.width + " × " + draft.height +
                " · " + draft.frames + " frames · seed " + draft.seed
            status = "Review the settings before decoding."
        }
    }

    fun forgetVideoSettings(settings: StreamRecovery.Settings) {
        start("Removing video settings…") {
            exclusive {
                currentCoroutineContext().ensureActive()
                StreamRecovery.forgetMissing(app.cacheDir, settings)
                status = "Saved settings removed. Current fields kept."
            }
        }
    }

    fun clearLeftovers(selected: StreamRecovery.Leftovers) {
        start("Clearing incomplete files…") {
            exclusive {
                currentCoroutineContext().ensureActive()
                StreamRecovery.clearLeftovers(app.cacheDir, selected)
                status = "Incomplete files cleared. Saved settings kept."
            }
        }
    }

    fun discardVideo(saved: StreamRecovery.Saved) {
        start("Removing saved parts…") {
            exclusive {
                currentCoroutineContext().ensureActive()
                StreamRecovery.discard(app.cacheDir, saved)
                status = "Saved parts removed. Current settings kept."
            }
        }
    }

    fun forgetMotionSettings() {
        if (active || preview != null) return
        start("Removing draft settings…") {
            check(withContext(Dispatchers.IO) { StreamRecovery.forgetMotion(app.cacheDir) }) {
                "Could not remove draft settings. Try again."
            }
            keptMotion = false
            status = "Saved draft settings removed."
        }
    }

    private fun clearMotionRecord() {
        keptMotion = false
        StreamRecovery.forgetMotion(app.cacheDir)
    }

    internal fun rememberDraft(locked: StreamDraft?,
                               hash: String? = locked?.let { StreamLatents.fingerprint(latentFile) }) {
        clearMotionRecord()
        projected = locked != null
        latentHash = hash
        savedDraft = locked?.takeIf { latentHash != null }
        if (latentHash == null) latentFile.delete()
    }

    fun discardLatent() {
        if (active) return
        clearMotionRecord()
        savedDraft = null
        latentHash = null
        latentFile.delete()
        File(latentFile.path + ".part").delete()
        status = "Draft cache discarded."
    }

    private var baseline: Baseline? = null
    internal var comparisonHashes: Pair<String, String>? = null
        private set
    var liveFrame by mutableStateOf<android.graphics.Bitmap?>(null)
        private set
    private var runDescription = ""
    var comparison by mutableStateOf("")
        private set
    var previousClip by mutableStateOf<File?>(null)
        private set
    var showingPrevious by mutableStateOf(false)
    val selectedClip get() = if (showingPrevious) previousClip else preview
    private var job: Job? = null
    private val prefs = app.getSharedPreferences("streamcore", 0)
    private fun failedKey(spec: ModelSpec) = "failed-" + spec.id
    fun failedCheck(spec: ModelSpec) = prefs.getBoolean(failedKey(spec), false)

    private fun start(message: String, export: StreamExportAttempt? = null,
                      rendering: Boolean = false, stopped: () -> String = { "Stopped." }, task: suspend () -> Unit) {
        if (active) return
        renderStartedAt = if (rendering) android.os.SystemClock.elapsedRealtime() else null
        if (rendering) {
            metrics = ""
            totalTime = null
            comparison = ""
            comparisonHashes = null
        }
        active = true
        status = message
        warning = ""
        val work = scope.launch(start = CoroutineStart.LAZY) {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = export?.result(e) ?: e.message ?: "Could not finish the job."
            }
        }
        job = work
        // A cancellation before the first dispatch never enters the coroutine body.
        work.invokeOnCompletion { cause ->
            if (job === work) {
                if (cause is CancellationException) status = export?.result() ?: stopped()
                progress = null
                partStatus = ""
                cooling = false
                liveFrame = null
                job = null
                renderStartedAt = null
                stopping = false
                active = false
            }
        }
        work.start()
    }

    fun cancel() {
        val running = job?.takeIf { it.isActive } ?: return
        cooling = false
        stopping = true
        running.cancel()
    }

    fun pack(tree: Uri?) {
        val spec = draft.spec
        start(if (tree == null) "Checking installed files…" else "Reading folder…") {
            check(authorized) { "Confirm permission to use these files." }
            exclusive {
                val result = try {
                    StreamStorage.importOrVerify(app, spec, tree) { status = it }
                } catch (e: java.io.IOException) {
                    if (tree == null) prefs.edit().putBoolean(failedKey(spec), true).apply()
                    throw e
                }
                if (tree != null && recentScene != null) {
                    recentScene = null
                    sceneCache.clear()
                }
                prefs.edit().remove(failedKey(spec)).apply()
                status = result
            }
        }
    }

    private fun displayProgress(display: StreamProgress.Display) {
        progress = display.progress
        status = display.label
    }

    fun render(project: Boolean = false, replay: Boolean = false, retry: StreamRecovery.Saved? = null,
               picture: StreamPicture.Info? = null, reuseScene: Boolean = false) {
        val request = draft
        val sample = if (reuseScene) recentScene else null
        val decodeOnly = replay || reuseScene
        val captureScene = keepScene && !decodeOnly && !project && retry == null &&
            StreamSceneCache.eligible(request)
        val captureFrames = captureScene && keepFrames
        val before = preview
        start(if (retry == null) "Preparing H3…" else "Checking saved tracks…",
            rendering = true, stopped = { exports.renderStopped(before, preview, selectedClip, readyMessage(project)) }) {
            check(!reuseScene || (!project && !replay && retry == null && sample?.accepts(request) == true)) {
                "The settings no longer match the saved scene."
            }
            check(retry == null || (!project && !decodeOnly && retry.completion != null && retry.draft == request)) {
                "Settings changed. Restore the saved clip before encoding."
            }
            check(authorized) { "Confirm permission to use H3." }
            check(request.scene.isNotBlank()) { "Describe the scene first." }
            check(request.input == ClipInput.TEXT || request.picture.isNotBlank()) { "Choose a picture." }
            val seed = request.seedNumber ?: error("Use a seed from 0 to 2147483647.")
            check(!project || (request.canProject && !replay))
            check(!replay || canDecode) { "The saved draft no longer matches these settings." }
            if (request.input != ClipInput.TEXT) {
                status = "Checking picture…"
                withContext(Dispatchers.IO) {
                    StreamPicture.checkInput(request, picture) { app.contentResolver.openInputStream(it) }
                }
            }
            val actual = if (seed == 0) Random.nextInt(1, Int.MAX_VALUE) else seed
            val locked = request.copy(seed = actual.toString())
            val changes = baseline?.let { locked.speedChanges(it.draft) }
            if (request.compare || project || captureScene || request.parts > 1) draft = locked
            val path = when {
                retry != null -> "recovery"
                decodeOnly -> "replay"
                project -> "draft"
                request.parts > 1 -> "parts"
                request.serial -> "serial"
                else -> "auto"
            }
            runDescription = "Render path " + path + "\n" + request.spec.label + " · " + request.input.label + " · " +
                request.outputWidth + " × " + request.outputHeight + " · " + request.outputFrames + " frames · seed " + actual +
                "\nLive draft " + request.live + " · compare " + request.compare + " · forced sequential " + request.serial
            runDescription += "\nSections " + request.parts + " · frames " + request.frames + " · last " + (request.tail ?: request.frames) +
                "\nSource " + request.width + " × " + request.height +
                " · scaling " + (request.scale?.quality?.label ?: "native") +
                "\nFaster video frames requested " + (request.scale?.fitTiles == true) +
                "\nReduced copies requested " + request.packedGate +
                "\nSpeech split " + request.smoothSpeech + " · high precision requested " + request.preciseAudio +
                " · studio mic " + (request.studioMic && request.hasSpokenLine && !request.structured) +
                " · cleanup " + (request.clearSpeech && request.cleanupAvailable) + " · steady hands " + request.steadyHands
            exclusive {
                val spec = request.spec
                if (retry == null) {
                    PocketPack.runtime(app)
                    check(!failedCheck(spec) && StreamStorage.ready(app, spec)) {
                        if (SharedH3.directory(spec.id) != null && !failedCheck(spec))
                            SharedH3.recovery(app) ?: SharedH3.CHANGED
                        else "Check the H3 pack before rendering."
                    }
                }
                check(DeviceProbe.caps().ramBytes >= Prefs.RAM_12GB_CLASS_BYTES) { "H3 needs a 12 GB class device." }
                check(request.frames in request.lengths()) { "Choose a shorter clip or smaller size." }
                withContext(Dispatchers.IO) {
                    StreamPreviews.prune(app.cacheDir, preview, previousClip)
                    sceneCache.pruneAbandoned()
                }
                val engine = if (retry == null) ops() else null
                val show: ((android.graphics.Bitmap) -> Unit)? =
                    if (request.live && !decodeOnly) { bitmap -> liveFrame = bitmap } else null
                if (replay) {
                    if (!withContext(Dispatchers.IO) { latentAvailable() }) {
                        clearMotionRecord()
                        savedDraft = null
                        latentHash = null
                        error("Cached draft missing or changed. Generate another draft.")
                    }
                }
                val tensor = when {
                    project -> StreamLatents.prepare(app.cacheDir)
                    replay -> latentFile
                    reuseScene -> sceneCache.read(checkNotNull(sample), request) ?: run {
                        recentScene = null
                        sceneCache.clear()
                        error("The saved scene expired or changed. Generate a new clip.")
                    }
                    captureScene -> sceneCache.tryPrepare()
                    else -> null
                }
                val retained = if (reuseScene && keepFrames) withContext(Dispatchers.IO) {
                    sceneCache.decoded(checkNotNull(sample), request)
                } else null
                val fingerprint = (request.compare && retry == null) || captureFrames || retained != null
                val session = StreamSession(app, spec.id, request.serial, fingerprint,
                    tensor, decodeOnly, currentCoroutineContext().job, show, locked, ::displayProgress,
                    { message, waiting -> progress = null; partStatus = message; cooling = waiting },
                    checkNotNull(renderStartedAt)) { text, time -> metrics = text; totalTime = time }
                if (captureFrames && tensor != null) session.retainDecoded = { v, a, hashes ->
                    sceneCache.keepFrames(v, a, locked, hashes)
                }
                try {
                    session.run {
                        val file = StreamPreviews.destination(app.cacheDir)
                        val tracks = if (retained != null) {
                            StreamRetry.resize(app.cacheDir, locked, retained,
                                checkNotNull(sample?.decoded).fingerprints, file, session)
                        } else if (retry != null) {
                            session.encodingSavedParts(checkNotNull(StreamRecovery.completedTracks(app.cacheDir, retry)))
                            StreamRetry.stage(app.cacheDir, retry, file,
                                { _, _ -> session.beforeEncode(0L) },
                                ::displayProgress).also { session.encoded() }
                        } else {
                            checkNotNull(engine)
                            val workflow = request.workflow(actual)
                            status = "Loading " + spec.label + "…"
                            check(engine.ensureBackendFor(workflow.graph)) { "H3 could not start. Check the runtime and model files." }
                            session.backendReady()
                            val videoId = workflow.graph.nodes.single { it.type == H3Node.name }.id
                            var videoPhase: String? = null
                            val run = engine.runWorkflow(workflow,
                                onStart = { id, _ -> progress = null; status = "Running " + id },
                                onProgress = { id, step, count ->
                                    if (id == videoId) {
                                        displayProgress(StreamProgress.display(step, count, decodeOnly, videoPhase, session.stats.stage()))
                                    }
                                },
                                onPhase = { id, phase -> if (id == videoId) videoPhase = phase },
                                onWarn = { _, line -> warning = line },
                                onLog = { _, line -> if ("Encoding" in line || "carrying on" in line) { progress = null; status = line.take(140) } })
                            currentCoroutineContext().ensureActive()
                            val clip = run.outputs["video"] as? Value.Video
                                ?: error(run.error ?: run.runs.firstOrNull { it.outcome == Outcome.FAILED }?.detail
                                    ?: run.waiting?.second ?: "No video returned.")
                            displayProgress(StreamProgress.Display("Checking MP4…"))
                            StreamStorage.stage(clip, request, file, session::releaseAfterStaging)
                        }
                        val hash = if (project) try {
                            currentCoroutineContext().ensureActive()
                            val candidate = StreamLatents.promote(app.cacheDir)
                            check(candidate != null || (!hasMotion && !StreamRecovery.hasMotionRecord(app.cacheDir))) {
                                "The new draft cache is unavailable. The previous draft was not replaced."
                            }
                            candidate
                        } catch (failure: Exception) {
                            file.delete()
                            throw failure
                        } else null
                        if (captureScene) {
                            val saved = sceneCache.publish(locked)
                            if (saved == null) {
                                warning = "The clip is ready, but the scene could not be kept for quick edits."
                            } else {
                                recentScene = saved
                                if (captureFrames && saved.decoded == null)
                                    warning = "The scene is saved. Resizing will need to rebuild its frames."
                            }
                        } else if (reuseScene) {
                            recentScene = checkNotNull(sample).copy(draft = locked)
                        } else if (recentScene != null) {
                            recentScene = null
                            sceneCache.clear()
                        }
                        rememberDraft(locked.takeIf { project }, hash)
                        val previous = preview
                        previousClip?.delete()
                        previousClip = if (retry == null && !reuseScene && request.compare && changes != null &&
                            previous?.isFile == true) previous else null
                        showingPrevious = false
                        exports.staged(file, file.length(), previousClip)
                        preview = file
                        if (previousClip == null) previous?.delete()
                        details = request.outputWidth.toString() + " × " + request.outputHeight + " · " + request.outputFrames + " frames · seed " +
                            actual + "\n" + tracks
                        status = if (reuseScene) "Clip ready. Reused the saved scene." else readyMessage(project)
                    }
                    val prior = baseline
                    val hashes = session.fingerprint.takeIf { request.compare }
                    comparisonHashes = hashes
                    comparison = when {
                        retained != null -> "Reused the saved frames and sound. This time covers export only."
                        reuseScene -> "Reused the saved scene. This time covers decoding and export only."
                        retry != null -> "Recovered from saved tracks. No new sampling or model loading."
                        !request.compare -> ""
                        hashes == null -> "Raw tracks unavailable for comparison."
                        prior == null || changes == null -> "Baseline recorded. Let the phone cool, change one speed option and generate again."
                        else -> {
                            fun match(a: String, b: String) = if (a == b) "identical" else "different"
                            "Raw video " + match(prior.hashes.first, hashes.first) +
                                " · raw audio " + match(prior.hashes.second, hashes.second) +
                                "\n" + session.timing.comparedWith(prior.timing) +
                                (if (changes.isEmpty()) "\nRepeated the same settings." else "\nChanged " + changes.joinToString()) +
                                (if (changes.size > 1) "\nSeveral options changed. This compares the combination." else "") +
                                (if (locked.serial != prior.draft.serial && prior.loads == 0 && session.stats.overlappedLoads() == 0)
                                    "\nNeither run overlapped loads. These timings cannot measure prefetch gains." else "") +
                                "\nPrevious run\n" + prior.report
                        }
                    }
                    runDescription += "\n" + details.substringAfter('\n')
                    baseline = hashes?.takeIf { retry == null && !reuseScene }?.let { Baseline(locked, it, metrics, session.stats.overlappedLoads(), session.timing) }
                } finally {
                    if (project) StreamLatents.clearPending(app.cacheDir)
                    if (captureScene) sceneCache.discardPending()
                    engine?.dropNodeCache()
                    engine?.images?.clear()
                }
            }
        }
    }

    private fun readyMessage(project: Boolean) = when {
        project && canDecode -> "Motion draft ready. Decode at full quality before saving."
        project -> "Draft shown. Cache unavailable, use Generate clip for full quality."
        else -> "Clip ready. Review it before saving."
    }

    fun saveReport(uri: Uri) {
        val data = listOf("Pocket Graph Studio " + BuildConfig.VERSION_NAME, runDescription, metrics, comparison)
            .filter { it.isNotEmpty() }.joinToString("\n\n")
        val attempt = StreamExportAttempt(StreamDestination.REPORT)
        start("Saving measurements…", attempt) {
            withContext(Dispatchers.IO) {
                StreamStorage.writeReport(data, attempt) { app.contentResolver.openOutputStream(uri, "wt") }
            }
            status = attempt.success()
        }
    }

    private val exports = StreamExports<Uri>()
    val savedMovie get() = exports.published(selectedClip)

    suspend fun refreshMovie(file: File) {
        val missing = exports.refreshMovie(file) { uri ->
            withContext(Dispatchers.IO) {
                // Only inspect a row returned by our own successful MediaStore insert.
                app.contentResolver.query(uri, arrayOf(android.provider.MediaStore.Video.Media._ID),
                    null, null, null)?.use { it.moveToFirst() }
            }
        }
        if (missing && file == selectedClip && !active) {
            status = "The saved movie is no longer available in Movies."
        }
    }

    fun playable(file: File) = exports.playable(file)

    fun saveHint(expired: Boolean) = exports.saveHint(selectedClip, expired)

    fun pick(kind: StreamPicker, open: () -> Unit) {
        if (active) return
        if (kind == StreamPicker.MP4 && !requestSave()) {
            status = "Review the preview and try saving again."
            return
        }
        exports.launch(kind, open)?.let { status = it }
    }

    fun requestSave() = !active && exports.requestPicker(selectedClip, projected)

    fun saveToMovies() {
        if (active) return
        val file = exports.movieSource(selectedClip, projected) ?: return
        val attempt = StreamExportAttempt(StreamDestination.MOVIES)
        start("Saving to Movies…", attempt) {
            withContext(Dispatchers.IO) {
                val uri = StreamStorage.saveToMovies(app, file, exports.source(file), ::displayProgress)
                attempt.completed()
                exports.record(file, uri, preview, previousClip)
            }
            status = attempt.success()
        }
    }

    fun save(uri: Uri?) {
        val file = exports.finishPicker(uri != null, preview, previousClip)
        if (uri == null) return
        if (file == null || active || projected) {
            status = "The selection changed. Review the clip and choose Save MP4 as… again."
            return
        }
        val attempt = StreamExportAttempt(StreamDestination.MP4)
        start("Saving…", attempt) {
            withContext(Dispatchers.IO) {
                val source = exports.source(file)
                StreamStorage.save(app, file, uri, source.bytes, attempt::opened, source, ::displayProgress)
                attempt.completed()
                exports.recordDocument(file, preview, previousClip)
            }
            status = attempt.success()
        }
    }
}

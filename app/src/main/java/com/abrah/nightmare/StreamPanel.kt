package com.abrah.nightmare

import android.content.Intent
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.WanVideoNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal const val STREAM_PANEL = "MiniMax H3 video"

@Composable internal fun StreamPanel(vm: StudioEngine) {
    val stream = vm.stream
    val draft = stream.draft
    var videoRevision by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val app = context.applicationContext
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    var refresh by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) stream.pack(it) }
    val choose = rememberLauncherForActivityResult(OpenDocument()) {
        if (it != null) stream.draft = stream.draft.copy(picture = it.toString())
    }
    val save = rememberLauncherForActivityResult(CreateDocument("video/mp4")) { stream.save(it) }
    val report = rememberLauncherForActivityResult(CreateDocument("text/plain")) { if (it != null) stream.saveReport(it) }
    val spec = draft.spec
    val idle = !vm.chat.running && !vm.busy && !vm.importing && !vm.releasing && !LabEdit.running && !stream.active
    val installed by produceState<Boolean?>(null, spec.id, stream.active, refresh) {
        value = null
        if (!stream.active) value = withContext(Dispatchers.IO) { StreamStorage.ready(app, spec) }
    }
    val local by produceState(false, spec.id, stream.active, refresh) {
        value = !stream.active && withContext(Dispatchers.IO) { StreamStorage.canAdopt(app, spec) }
    }
    if (stream.stopping) {
        Note("Stopping…")
        Tool("Stop", enabled = false) {}
        return
    }
    if (stream.active) {
        val started = stream.renderStartedAt
        if (started != null) {
            VideoStatus(stream.simpleStatus, stream.partStatus, stream.cooling, started, stream.totalTime)
        } else if (stream.status.isNotEmpty()) Note(stream.status)
        if (stream.warning.isNotEmpty()) Note(stream.warning)
        stream.liveFrame?.let { frame ->
            Image(frame.asImageBitmap(), "Video preview", Modifier.fillMaxWidth().height(180.dp))
        }
        if (!stream.cooling) {
            val progress = stream.progress
            if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
        }
        Tools {
            Tool("Stop") { stream.cancel() }
            if (started != null) VideoDetails(stream.metrics, stream.status)
        }
        return
    }
    if (stream.status.isNotEmpty()) Note(stream.status)
    if (stream.warning.isNotEmpty()) Note(stream.warning)
    val inventory by produceState(StreamRecovery.Inventory(), stream.active, refresh) {
        value = withContext(Dispatchers.IO) { StreamRecovery.inventory(app.cacheDir) }
    }
    val jobs = inventory.jobs
    if (inventory.missing.isNotEmpty()) {
        val missing = inventory.missing
        var index by remember(missing) { mutableIntStateOf(0) }
        val selected = missing[index]
        val fields = selected.draft
        val remnants = inventory.remnants[selected.key]
        var removing by remember(selected, remnants, idle) { mutableStateOf(false) }
        Heading("Video settings only")
        Note(fields.scene.trim().take(72) + " · seed " + fields.seed)
        Note("Saved frames or audio are unavailable. Restore replaces the current fields for a new render.")
        Tools {
            if (missing.size > 1) Tool("Next settings", enabled = idle) { index = (index + 1) % missing.size }
            Tool("Restore fields only", enabled = idle && fields != draft) { videoRevision++; stream.draft = fields }
            Tool("Forget video settings", enabled = idle) { removing = true }
        }
        if (remnants != null) IncompleteRemoval(remnants, idle, stream::clearLeftovers)
        if (removing && idle) {
            AlertDialog(
                onDismissRequest = { removing = false },
                title = { Text("Forget video settings?") },
                text = { Text("Remove the saved prompt and settings for seed " + fields.seed +
                    "? Current fields and media files stay unchanged." +
                    if (remnants != null) " Clear incomplete files first if you want to free their storage. " +
                        "Forgetting settings removes that option." else "") },
                dismissButton = { TextButton(onClick = { removing = false }) { Text("Keep settings") } },
                confirmButton = {
                    TextButton(onClick = {
                        if (removing) {
                            removing = false
                            stream.forgetVideoSettings(selected)
                        }
                    }) { Text("Forget settings", color = MaterialTheme.colorScheme.error) }
                }
            )
        }
        HorizontalDivider()
    }
    // Browsing a record never changes which settings the render button uses.
    val interrupted = jobs.firstOrNull { it.draft == draft }
    var viewedKey by remember(jobs) { mutableStateOf<String?>(null) }
    val viewed = jobs.firstOrNull { it.key == viewedKey } ?: interrupted ?: jobs.firstOrNull()
    if (stream.preview == null) {
        val record by produceState<Pair<Boolean, StreamRecovery.Motion?>?>(null, refresh, stream.status) {
            value = withContext(Dispatchers.IO) {
                StreamRecovery.hasMotionRecord(app.cacheDir) to StreamRecovery.findMotion(app.cacheDir)
            }
        }
        if (record?.first == true) {
            Heading("Kept motion draft")
            val saved = record?.second
            if (saved != null) {
                Note("Seed " + saved.draft.seed + " · Restore replaces the current fields. Review before decoding.")
                Tool("Restore motion draft", enabled = idle) { videoRevision++; stream.restoreMotion(saved) }
                Note("Removing the settings prevents reopening this draft.")
            } else Note("The cached draft is missing, changed or incompatible. You can remove its saved prompt and settings.")
            Tool("Remove saved draft settings", enabled = idle) { stream.forgetMotionSettings() }
            HorizontalDivider()
        }
    }
    val matching = interrupted != null
    val retry = interrupted?.takeIf { it.completion != null }
    viewed?.let { saved ->
        Heading(if (saved == interrupted) "Interrupted video" else "Other saved video")
        if (jobs.size > 1) {
            val index = jobs.indexOf(saved)
            Note("Video " + (index + 1) + " of " + jobs.size + " · " +
                saved.draft.scene.trim().lineSequence().first().take(72))
            Tools {
                Tool("Previous video", enabled = idle && index > 0) { viewedKey = jobs[index - 1].key }
                Tool("Next video", enabled = idle && index < jobs.lastIndex) { viewedKey = jobs[index + 1].key }
            }
        }
        Note("Saved " + saved.done + " of " + saved.draft.parts + " parts · seed " + saved.draft.seed)
        if (saved != interrupted) {
            if (interrupted != null) Note("Current settings still match video " + (jobs.indexOf(interrupted) + 1) + ".")
            Note("Restore replaces the current fields. Review them before resuming.")
            Tool("Restore video settings", enabled = idle) {
                videoRevision++; stream.draft = saved.draft
                viewedKey = null
            }
        } else {
            Note(if (retry != null) "All parts are saved. Encode them without loading H3 or sampling again."
                else if (saved.done == saved.draft.parts) "All parts are saved. Retry through H3 to verify the original job."
                else "Use Resume clip below to continue from the saved part. Changing settings may start a new clip.")
        }
        SavedPartsRemoval(saved, idle, stream::discardVideo)
        HorizontalDivider()
    }
    stream.totalTime?.let { Note(it.label()) }
    if (stream.metrics.isNotEmpty()) VideoDetails(stream.metrics, comparison = stream.comparison) {
        stream.pick(StreamPicker.REPORT) { report.launch("StreamCore.txt") }
    }
    stream.selectedClip?.let { file ->
        Heading(if (stream.projected) "Motion draft · approximate colours" else if (stream.showingPrevious) "Previous clip" else "Last clip")
        if (stream.previousClip != null) Tool(if (stream.showingPrevious) "Show latest" else "Show previous") {
            stream.showingPrevious = !stream.showingPrevious
        }
        LaunchedEffect(file, refresh) { stream.refreshMovie(file) }
        val state = key(file, refresh, stream.hasMotion) {
            produceState<Pair<Boolean, Boolean>?>(null) {
                value = withContext(Dispatchers.IO) {
                    stream.playable(file) to (stream.hasMotion && stream.latentAvailable())
                }
            }
        }.value
        val playable = state?.first == true
        val cursor = previewCursor(stream.preview, stream.previousClip, stream.showingPrevious)
        if (playable) key(file) { ClipPlayer(file, stream.projected, cursor) }
        else if (state != null) Note(stream.saveHint(expired = true))
        if (!stream.showingPrevious) Note(stream.details)
        if (!stream.projected) OpenMovie(stream.savedMovie, idle) { intent ->
            stream.pick(StreamPicker.PLAYER) { context.startActivity(intent) }
        }
        if (stream.projected) {
            Note("This projection estimates motion and colour. Only the full decoder produces an exportable clip.")
            if (state?.second == true && stream.canDecode) {
                Tool("Decode at full quality", enabled = idle && stream.authorized && installed == true) {
                    stream.render(replay = true)
                }
                if (!stream.keptMotion) Tool("Keep draft for later", enabled = idle) { stream.keepMotion() }
                Note(if (stream.keptMotion) "Kept in private cache until replaced, decoded or cleared by Android."
                    else "Keep stores the prompt and settings in private cache so you can reopen this draft after restarting Studio.")
            } else if (state?.second == true) {
                Note("Your settings changed. Restore replaces the current fields with those used for this draft.")
                Tool("Restore draft settings", enabled = idle) { videoRevision++; stream.restoreDraftFields() }
            } else if (state != null) Note(if (stream.hasMotion) "Cached draft expired. Generate another draft."
                else "Use Generate clip to render the current settings at full quality.")
            if (stream.hasMotion) Tool("Discard cached latents", enabled = idle) { stream.discardLatent() }
        } else if (playable) {
            Note(stream.saveHint(expired = false))
            Tools {
                if (stream.savedMovie == null) Tool("Save to Movies", enabled = idle) { stream.saveToMovies() }
                Tool("Save MP4 as…", enabled = idle) {
                    stream.pick(StreamPicker.MP4) { save.launch("PocketGraph-H3.mp4") }
                }
            }
        }
        HorizontalDivider()
    }

    StudioChoice("Input", draft.input.label, ClipInput.entries.map { it.label }) { label ->
        val input = ClipInput.entries.first { it.label == label }
        if (input != draft.input) {
            val next = draft.standardSize()
            stream.draft = if (input == ClipInput.REFERENCE) next.copy(input = input, trimTo = null, tail = null, parts = 1)
                else next.copy(input = input)
        }
    }
    if (draft.input != ClipInput.REFERENCE) {
        StudioChoice("Weights", if (draft.refWeights) "Ref2VA" else "FastH3", listOf("FastH3", "Ref2VA")) {
            if ((it == "Ref2VA") != draft.refWeights) stream.draft = draft.standardSize().copy(refWeights = it == "Ref2VA")
        }
        if (draft.refWeights) Note("Experimental Ref2VA with its four-step adapter. No subject reference is required for this input.")
    }
    val size = String.format(Locale.ROOT, "%.2f GB", spec.files.sumOf { it.bytes } / 1e9)
    Heading((if (draft.useReference) "H3 Reference" else "FastH3") + " · " + size)
    Note("Use only where authorized. The community license excludes the US, EU, UK and South Korea, including offline use.")
    SelectionContainer { Note("https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE") }
    Toggle("I have permission to use H3 here and trust these files", stream.authorized) { stream.authorized = it }
    if (!draft.useReference && !local) {
        val recovery by produceState<String?>(null, installed, stream.active, refresh) {
            value = if (installed == false) withContext(Dispatchers.IO) { SharedH3.recovery(app) } else null
        }
        Note(if (installed == true) "Shared folder · read only" else recovery ?:
            "Select the FastH3 folder. Studio reads all five files in place without copying them.")
        Tool(when {
            installed == true -> "Change shared folder"
            recovery != null -> "Reconnect FastH3 folder"
            else -> "Use folder in place"
        },
            enabled = idle && stream.authorized) {
            stream.pick(StreamPicker.FOLDER) { folder.launch(SharedH3.pickerStart(app)) }
        }
    }
    if (installed == true) {
        if (stream.failedCheck(spec)) Note("File verification failed. Check the files again before rendering.")
        Tool("Recheck SHA-256", enabled = idle && stream.authorized) { stream.pack(null) }
    } else if (installed == false && local) {
        Note("Model files found. Verify them here without making another copy.")
        Tool("Verify existing files", enabled = idle && stream.authorized) { stream.pack(null) }
    } else if (installed == false) {
        Note("Choose a folder containing all " + spec.files.size + " files. Original and short names work. " +
            "Each file is checked against its built-in SHA-256 hash. " +
            if (draft.useReference) "A private copy needs " + size + " plus 1 GiB free." else "")
        if (draft.useReference) Note("With FastH3 installed, you can import only dit.gguf, llm_vision.gguf and ref2v_turbo4.safetensors (14.36 GB). Use the Reference DiT in a separate folder.")
        var names by remember(spec.id) { mutableStateOf(false) }
        Tools {
            Tool("Files", on = names) { names = !names }
            if (draft.useReference) Tool("Import folder", enabled = idle && stream.authorized) { stream.pick(StreamPicker.FOLDER) { folder.launch(null) } }
        }
        if (names) SelectionContainer {
            Note(spec.files.joinToString("\n\n") { it.url.substringAfterLast('/') + "\n" + it.bytes + " bytes" })
        }
    }
    val pictureCheck = if (draft.input != ClipInput.TEXT && draft.picture.isNotBlank()) {
        key(draft.input, draft.picture, refresh) {
            produceState<Result<StreamPicture.Info?>?>(null) {
                value = withContext(Dispatchers.IO) {
                    runCatching { StreamPicture.checkInput(draft) { app.contentResolver.openInputStream(it) } }
                }
            }.value
        }
    } else null
    if (draft.input != ClipInput.TEXT) {
        Note(if (draft.input == ClipInput.FIRST) "The photo sets the opening frame. Match its shape to limit cropping."
            else "Keep the subject from Picture 1 in a new scene.")
        Tools {
            Tool(if (draft.picture.isBlank()) "Choose image" else "Change image", enabled = idle) {
                stream.pick(StreamPicker.PICTURE) { choose.launch(arrayOf("image/*")) }
            }
            if (draft.picture.isNotBlank()) Tool("Clear image", enabled = idle) {
                stream.draft = stream.draft.copy(picture = "")
            }
        }
        if (draft.picture.isNotBlank()) {
            val info = pictureCheck?.getOrNull()
            val preview = if (info != null) key(draft.picture, info, refresh) {
                produceState<StreamPicture.Preview?>(null) {
                    value = withContext(Dispatchers.IO) {
                        StreamPicture.thumbnail {
                            android.graphics.ImageDecoder.createSource(app.contentResolver, android.net.Uri.parse(draft.picture))
                        }
                    }
                }.value
            } else null
            if (preview != null) {
                if (draft.input == ClipInput.FIRST) {
                    val crop = WanVideoNode.centredFrame(preview.width, preview.height, draft.width, draft.height)
                    Box(Modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Image(preview.bitmap.asImageBitmap(), "Opening frame crop",
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.heightIn(max = 180.dp).aspectRatio(draft.width.toFloat() / draft.height))
                    }
                    val retained = Math.round(100f * crop[2] * crop[3])
                    val suggested = remember(preview.width, preview.height, draft.width, draft.height, draft.frames) {
                        StreamPicture.suggest(preview.width, preview.height, draft) { draft.frames in it.lengths() }
                    }
                    Note(if (crop[2] == 1f && crop[3] == 1f) "Opening frame · full image"
                        else "Opening frame · center crop keeps about " + retained + "% of the picture.")
                    if (suggested != null) {
                        val (w, h) = suggested
                        Tool("Keep more of the picture · " + w + " × " + h, enabled = idle) {
                            videoRevision++; stream.draft = draft.copy(width = w, height = h)
                        }
                    }
                } else {
                    Image(preview.bitmap.asImageBitmap(), "Selected image",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp))
                }
            }
            Note(when {
                pictureCheck == null -> "Checking picture…"
                preview != null -> "Selected image · " + preview.width + " × " + preview.height
                info != null -> "Selected image · " + info.width + " × " + info.height
                else -> pictureCheck.exceptionOrNull()?.message ?: "Select the picture again."
            })
        }
    }
    Heading("Scene and sound")
    ClipField("Scene, action or full H3 prompt", draft.scene) { stream.draft = draft.copy(scene = it) }
    if (!draft.structured) {
        var suggestion by remember(draft.scene) { mutableStateOf("") }
        var requested by remember(draft.scene) { mutableStateOf(false) }
        Tool("Enhance scene locally", enabled = idle && draft.scene.isNotBlank()) {
            requested = true
            suggestion = ""
            vm.chat.send(draft.scene, videoSeconds = H3Node.label(draft.outputFrames)) { suggestion = it }
        }
        if (requested && vm.chat.running) Tool("Stop enhancement") { vm.chat.cancel() }
        if (requested && suggestion.isBlank()) Note(vm.chat.status)
        if (suggestion.isNotBlank()) {
            Note(suggestion)
            Tools {
                Tool("Append direction") { stream.draft = draft.copy(scene = draft.scene.trimEnd() + " " + suggestion) }
                Tool("Dismiss") { suggestion = ""; requested = false }
            }
        }
        ClipField("Camera movement", draft.camera) { stream.draft = draft.copy(camera = it) }
        Toggle("Gentler hand gestures", draft.steadyHands, "Ask for small, steady gestures to reduce finger distortion.") {
            stream.draft = draft.copy(steadyHands = it)
        }
        ClipField("Speaker and voice", draft.voice) { stream.draft = draft.copy(voice = it) }
        ClipField("Spoken line", draft.dialogue) { stream.draft = draft.copy(dialogue = it) }
        var extended by remember { mutableStateOf(false) }
        Tool("Lighting, ending and second speaker", on = extended) { extended = !extended }
        if (extended) {
            ClipField("Lighting and setting", draft.lighting) { stream.draft = draft.copy(lighting = it) }
            ClipField("Final action", draft.ending) { stream.draft = draft.copy(ending = it) }
            ClipField("Second voice", draft.secondVoice) { stream.draft = draft.copy(secondVoice = it) }
            ClipField("Second spoken line", draft.reply) { stream.draft = draft.copy(reply = it) }
        }
        if (draft.hasSpokenLine) {
            Toggle("Studio mic", draft.studioMic,
                "Ask H3 to generate clear, close-up speech with less echo. This can also change the picture.") {
                stream.draft = draft.copy(studioMic = it)
            }
        }
        ClipField("Ambient sound and effects", draft.sound) { stream.draft = draft.copy(sound = it) }
    } else Note("Using your structured prompt directly.")
    val lengths = remember(draft.width, draft.height) { draft.lengths() }
    val validVideo = key(videoRevision) { VideoControls(stream, lengths) }
    if (draft.input != ClipInput.REFERENCE) {
        if (draft.parts > 1 && validVideo) {
            if (draft.canSplitSpeech) {
                Toggle("Split speech automatically", draft.autoSpeech,
                    "Enter the whole line once. Studio divides it by time and smooths volume changes between parts.") {
                    stream.draft = draft.copy(autoSpeech = it)
                }
                if (draft.autoSpeech) {
                    val script = remember(draft) { StreamDialogue.plan(draft) }
                    Note(script.mapIndexed { i, lines ->
                        val text = listOf(lines.first, lines.second).filter { it.isNotBlank() }.joinToString(" / ")
                        "Part " + (i+1) + " · " + text.ifBlank { "No speech" }
                    }.joinToString("\n"))
                    Note("Leave Next actions empty to keep the automatic split.")
                } else Note("The full line repeats unless you enter separate instructions below.")
            } else if (draft.continuation.isNotBlank()) {
                Note("Manual directions override automatic speech. A blank line repeats the previous part.")
            }
            ClipField("Next actions · one line per later part", draft.continuation) {
                stream.draft = draft.copy(continuation = it.lines().take(draft.parts - 1).joinToString("\n"))
            }
            Toggle("Keep colours", draft.lockColour, "Reduce drift across parts. Turn off for intentional lighting changes.") {
                stream.draft = draft.copy(lockColour = it)
            }
        }
    }
    val validSeed = draft.seedNumber != null
    OutlinedTextField(draft.seed, { stream.draft = draft.copy(seed = it) }, Modifier.fillMaxWidth(),
        singleLine = true, label = { Text("Seed (0 picks a new seed)") }, isError = !validSeed,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
    if (!validSeed) Note("Enter a whole number from 0 to 2147483647.")
    if (draft.seed != "0") Tool("Use random seed", enabled = idle) { stream.draft = draft.copy(seed = "0") }
    Tool("384 × 384 test clip") { videoRevision++; stream.draft = draft.copy(width = 384, height = 384, frames = 22, parts = 1, trimTo = null, tail = null, scale = null) }
    Toggle("Live draft", draft.live, "Show small previews when the engine provides them. Leave off for timing tests.") {
        stream.draft = draft.copy(live = it)
    }
    Toggle("Compare runs", draft.compare, "Keep two matching clips and check raw frames and sound. A random seed is locked after the first run.") {
        stream.draft = draft.copy(compare = it)
    }
    Toggle("Reduce memory copies", draft.packedGate,
        "Experimental speed test. Keeps the same resolution, frame rate and generation steps.") {
        stream.draft = draft.copy(packedGate = it)
    }
    Toggle("Force sequential loading", draft.serial, "Off lets StreamCore prefetch when memory and temperature allow.") {
        stream.draft = draft.copy(serial = it)
    }
    var show by remember { mutableStateOf(false) }
    Tool("Review prompt", on = show) { show = !show }
    if (show) SelectionContainer { Note(draft.prompt()) }
    Note(if (retry != null) "Saved frames and sound · no sampling required."
        else "4 steps per part · 24 fps with audio. Save a clip before starting another render.")
    val available by produceState<Long?>(null, refresh) {
        value = withContext(Dispatchers.IO) { runCatching { app.cacheDir.usableSpace }.getOrNull() }
    }
    if (draft.frames in lengths) Note(draft.spaceHint(available, interrupted?.done ?: 0))
    val canRun = idle && validVideo && validSeed && stream.authorized && installed == true && !stream.failedCheck(spec) &&
        draft.frames in lengths && draft.scene.isNotBlank() && (draft.input == ClipInput.TEXT || pictureCheck?.getOrNull() != null)
    if (StreamSceneCache.eligible(draft)) {
        Toggle("Keep scene for quick edits", stream.keepScene,
            "Stores a small private file and locks this seed. You can change sound settings or resize without generating the scene again.") {
            if (!it && stream.hasScene) stream.discardScene() else {
                stream.keepScene = it
                if (!it) stream.keepFrames = false
            }
        }
        if (stream.keepScene && !stream.hasScene) {
            Toggle("Keep frames for faster resizing", stream.keepFrames,
                "Uses up to " + StreamFrameCache.maxMiB(draft) + " MiB of temporary space. " +
                    "Clear quick edits to free it. Your saved movies stay in place.") {
                stream.keepFrames = it
            }
        }
    }
    if (stream.hasScene) {
        val size = stream.sceneSource
        if (stream.canReuseScene) {
            if (stream.sceneNeedsUpdate) {
                Tool("Apply changes to saved scene", enabled = canRun) { stream.render(reuseScene = true) }
                if (stream.canUseFrames) Note("Studio can reuse the picture and sound without rebuilding them.")
                Note("This replaces the preview. Save it first if you want to keep both versions.")
            } else {
                Note("Scene ready for edits. Change the output size or sound settings above.")
            }
        } else if (size != null) {
            Note("To reuse this scene, keep the same prompt, seed and original " +
                size.first + " × " + size.second + " generation size.")
        }
        if (stream.hasFrames) Note("Temporary frames and sound are stored with this scene.")
        Tool("Clear quick edits", enabled = idle) { stream.discardScene() }
    }
    if (draft.canProject) {
        Tool("Generate motion draft", enabled = canRun) { stream.render(project = true) }
        Note("Sample once and review a rough projection with sound. The private cache lets you decode this draft without repeating the sampling steps.")
    }
    val canEncode = idle && validVideo && validSeed && stream.authorized && draft.frames in lengths
    Button(enabled = if (retry != null) canEncode else canRun,
        onClick = { stream.render(retry = retry, picture = pictureCheck?.getOrNull()) }, modifier = Modifier.fillMaxWidth()) {
        Text(when {
            retry != null -> "Encode saved parts"
            !matching -> "Generate clip"
            interrupted?.done == draft.parts -> "Retry encoding"
            else -> "Resume clip"
        })
    }
}

@Composable internal fun VideoStatus(stage: String, part: String, paused: Boolean, started: Long, total: StreamClock.Total? = null) {
    val elapsed by produceState(0L, started) {
        while (true) {
            value = android.os.SystemClock.elapsedRealtime() - started
            kotlinx.coroutines.delay(1000)
        }
    }
    if (!paused && part.isNotBlank() && !part.startsWith("Encoding")) Heading(part.substringBefore(" · "))
    Text(stage, style = MaterialTheme.typography.bodyLarge)
    Note(total?.label() ?: ("Time spent · " + StreamProgress.elapsed(elapsed)))
    if (paused) Note("Completed parts are saved. Your video will continue automatically when possible.")
    else Note("You can hide this panel. Your video will keep going.")
}

@Composable internal fun VideoDetails(metrics: String, raw: String = "", comparison: String = "",
                                     save: (() -> Unit)? = null) {
    var expanded by remember { mutableStateOf(false) }
    Tool(if (expanded) "Hide details" else "Show details") { expanded = !expanded }
    if (expanded) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectionContainer { Note(listOf(raw, metrics, comparison).filter { it.isNotBlank() }.joinToString("\n")) }
            if (save != null) Tool("Save measurements") { save() }
        }
    }
}

@Composable internal fun OpenMovie(uri: Uri?, idle: Boolean, launch: (Intent) -> Unit) {
    if (uri?.scheme != "content" || uri.authority != android.provider.MediaStore.AUTHORITY) return
    Tool("Open saved movie", enabled = idle) {
        launch(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }
}

@Composable internal fun IncompleteRemoval(files: StreamRecovery.Leftovers, idle: Boolean,
                                           clear: (StreamRecovery.Leftovers) -> Unit) {
    var confirming by remember(files, idle) { mutableStateOf(false) }
    val size = if (files.bytes < 1024L * 100) files.bytes.toString() + " bytes"
        else String.format(Locale.ROOT, "%.1f MiB", files.bytes.toDouble() / StreamPolicy.MIB)
    val count = if (files.slots.size == 1) "1 file" else files.slots.size.toString() + " files"
    Tool("Clear incomplete files · " + size, enabled = idle) { confirming = true }
    if (confirming && idle) {
        val draft = files.settings.draft
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Clear incomplete files?") },
            text = { Text(draft.scene.trim().take(96) + "\n\nSeed " + draft.seed + " · " + count + " · " + size +
                "\n\nPermanently delete the remaining temporary files for this incomplete video? " +
                "Saved settings and exported clips stay unchanged.") },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep files") } },
            confirmButton = {
                TextButton(onClick = {
                    if (confirming) {
                        confirming = false
                        clear(files)
                    }
                }) { Text("Clear files", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}

@Composable internal fun SavedPartsRemoval(saved: StreamRecovery.Saved, idle: Boolean,
                                           discard: (StreamRecovery.Saved) -> Unit) {
    var confirming by remember(saved, idle) { mutableStateOf(false) }
    val size = String.format(Locale.ROOT, "%.1f MiB", saved.bytes.toDouble() / StreamPolicy.MIB)
    Tool("Remove saved parts · " + size, enabled = idle) { confirming = true }
    if (confirming && idle) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Remove saved parts?") },
            text = {
                Text(saved.draft.scene.trim().take(96) + "\n\nSeed " + saved.draft.seed + " · " +
                    saved.done + " of " + saved.draft.parts + " parts · " + size +
                    "\n\nThis permanently removes the saved frames, audio and recovery settings for this video. " +
                    "You will need to render it again. Exported clips and current fields stay unchanged.")
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep parts") } },
            confirmButton = {
                TextButton(onClick = {
                    if (confirming) {
                        confirming = false
                        discard(saved)
                    }
                }) { Text("Remove parts", color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}

@Composable private fun ClipField(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, maxLines = 6)
}

internal fun previewTime(ms: Int): String {
    val ticks = ms.coerceAtLeast(0) / 100
    return String.format(Locale.ROOT, "%d:%02d.%d", ticks / 600, ticks / 10 % 60, ticks % 10)
}

// Keep only positions across decoder teardown, including the asynchronous file check on resume.
@Composable internal fun previewCursor(latest: File?, previous: File?, showingPrevious: Boolean): MutableIntState {
    val current = remember(latest) { mutableIntStateOf(0) }
    val prior = remember(previous) { mutableIntStateOf(0) }
    return if (showingPrevious) prior else current
}

@Composable internal fun ClipPlayer(file: File, projected: Boolean,
                                    cursor: MutableIntState? = null,
                                    create: (android.content.Context) -> VideoView = { VideoView(it) }) {
    val context = LocalContext.current
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    var failed by remember(file) { mutableStateOf(false) }
    if (failed) {
        Note(if (projected) "This draft could not play. Retry playback or decode the draft at full quality."
            else "This preview could not play. Retry playback or save the clip to open it in another player.")
        Tool("Retry playback") { failed = false }
        return
    }
    val player = remember(file, context) {
        create(context).apply {
            setOnErrorListener { _, _, _ -> failed = true; true }
            setVideoPath(file.path)
        }
    }
    var length by remember(player) { mutableIntStateOf(0) }
    var position by (cursor ?: remember(file) { mutableIntStateOf(0) })
    var drag by remember(player) { mutableStateOf<Int?>(null) }
    var playing by remember(player) { mutableStateOf(false) }
    var decoder by remember(player) { mutableStateOf<android.media.MediaPlayer?>(null) }
    fun seek(target: Int) {
        // VideoView's legacy seek snaps to a sync frame, often the start of a short clip.
        val current = decoder
        if (current != null) {
            try {
                current.seekTo(target.toLong(), android.media.MediaPlayer.SEEK_CLOSEST)
                return
            } catch (_: IllegalStateException) {
                // Surface recreation can release the decoder before the next prepare.
                decoder = null
            }
        }
        player.seekTo(target)
    }
    fun pause() {
        playing = false
        player.pause()
    }
    LaunchedEffect(player, playing) {
        while (playing) {
            if (drag == null) position = player.currentPosition.coerceIn(0, length)
            kotlinx.coroutines.delay(100)
        }
    }
    DisposableEffect(player, lifecycle) {
        player.setOnPreparedListener {
            decoder = it
            length = player.duration.coerceAtLeast(0)
            position = position.coerceIn(0, length)
            if (position > 0) seek(position.coerceAtMost(length - 1))
        }
        player.setOnCompletionListener {
            playing = false
            position = length
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) pause()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.setOnPreparedListener(null)
            player.setOnCompletionListener(null)
            player.setOnErrorListener(null)
            player.stopPlayback()
        }
    }
    AndroidView(factory = { player }, modifier = Modifier.fillMaxWidth().height(200.dp))
    if (length > 0) {
        Note(previewTime(drag ?: position) + " / " + previewTime(length))
        Slider(value = (drag ?: position).toFloat(), onValueChange = { drag = it.toInt() },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Preview position" },
            valueRange = 0f..length.toFloat(), onValueChangeFinished = {
                drag?.let {
                    position = it.coerceIn(0, length)
                    seek(position)
                }
                drag = null
            })
    }
    fun play(restart: Boolean) {
        if (restart || (length > 0 && position == length)) {
            position = 0
            seek(0)
        }
        player.start()
        playing = true
    }
    Tools {
        Tool("Play", enabled = !playing) { play(false) }
        Tool("Pause", enabled = playing) { pause() }
        Tool("Replay") { play(true) }
    }
}

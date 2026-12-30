package com.abrah.nightmare

import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.abrah.nightmare.npu.H3Node
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal const val STREAM_PANEL = "MiniMax H3 video"

@Composable internal fun StreamPanel(vm: StudioEngine) {
    val stream = vm.stream
    val draft = stream.draft
    val app = LocalContext.current.applicationContext
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) stream.pack(it) }
    val choose = rememberLauncherForActivityResult(OpenDocument()) {
        if (it != null) stream.draft = stream.draft.copy(picture = it.toString())
    }
    val save = rememberLauncherForActivityResult(CreateDocument("video/mp4")) { if (it != null) stream.save(it) }
    val spec = draft.spec
    val idle = !vm.busy && !vm.importing && !vm.releasing && !LabEdit.running && !stream.active
    val installed by produceState<Boolean?>(null, spec.id, stream.active) {
        value = null
        if (!stream.active) value = withContext(Dispatchers.IO) { StreamStorage.ready(app, spec) }
    }
    if (stream.status.isNotEmpty()) Note(stream.status)
    if (stream.warning.isNotEmpty()) Note(stream.warning)
    if (stream.metrics.isNotEmpty()) SelectionContainer { Note(stream.metrics) }
    if (stream.active) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Tool("Stop") { stream.cancel() }
        return
    }
    stream.preview?.let { file ->
        Heading("Last clip")
        ClipPlayer(file)
        Note(stream.details)
        Tool("Save MP4") { save.launch("PocketGraph-H3.mp4") }
        HorizontalDivider()
    }

    StudioChoice("Input", draft.input.label, ClipInput.entries.map { it.label }) { label ->
        stream.draft = draft.copy(input = ClipInput.entries.first { it.label == label })
    }
    val size = String.format(Locale.ROOT, "%.2f GB", spec.files.sumOf { it.bytes } / 1e9)
    Heading((if (draft.input == ClipInput.REFERENCE) "H3 Reference" else "FastH3") + " · " + size)
    Note("Use only where authorized. The community license excludes the US, EU, UK and South Korea, including offline use.")
    SelectionContainer { Note("https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE") }
    Toggle("I have permission to use H3 here and trust these files", stream.authorized) { stream.authorized = it }
    if (installed == true) {
        if (stream.failedCheck(spec)) Note("File verification failed. Check the files again before rendering.")
        Tool("Recheck SHA-256", enabled = idle && stream.authorized) { stream.pack(null) }
    } else if (installed == false) {
        Note("Choose a folder containing all " + spec.files.size + " files. Original and short names work. " +
            "Include a trusted SHA256SUMS to verify the source. Otherwise only sizes and local hashes are checked. " +
            "A private copy needs " + size + " plus 1 GiB free.")
        var names by remember(spec.id) { mutableStateOf(false) }
        Tools {
            Tool("Files", on = names) { names = !names }
            Tool("Import folder", enabled = idle && stream.authorized) { folder.launch(null) }
        }
        if (names) SelectionContainer {
            Note(spec.files.joinToString("\n\n") { it.url.substringAfterLast('/') + "\n" + it.bytes + " bytes" })
        }
    }
    if (draft.input != ClipInput.TEXT) {
        Note(if (draft.input == ClipInput.FIRST) "The photo sets the opening frame. Match its shape to limit cropping."
            else "Keep the subject from Picture 1 in a new scene.")
        Tool(if (draft.picture.isBlank()) "Choose image" else "Change image") { choose.launch(arrayOf("image/*")) }
        if (draft.picture.isNotBlank()) Note("Selected · " + android.net.Uri.parse(draft.picture).lastPathSegment.orEmpty().takeLast(48))
    }
    Heading("Scene and sound")
    ClipField("Scene, action or full H3 prompt", draft.scene) { stream.draft = draft.copy(scene = it) }
    if (!draft.structured) {
        ClipField("Camera movement", draft.camera) { stream.draft = draft.copy(camera = it) }
        ClipField("Speaker and voice", draft.voice) { stream.draft = draft.copy(voice = it) }
        ClipField("Spoken line", draft.dialogue) { stream.draft = draft.copy(dialogue = it) }
        ClipField("Ambient sound and effects", draft.sound) { stream.draft = draft.copy(sound = it) }
    } else Note("Using your structured prompt directly.")
    val sizes = listOf(384 to 384, 672 to 384, 384 to 672, 832 to 480, 480 to 832, 640 to 640, 1152 to 640, 640 to 1152)
    fun shape(w: Int, h: Int) = w.toString() + " × " + h
    StudioChoice("Frame", shape(draft.width, draft.height), sizes.map { shape(it.first, it.second) }) { value ->
        val (w, h) = sizes.first { shape(it.first, it.second) == value }
        val next = draft.copy(width = w, height = h)
        val lengths = next.lengths()
        stream.draft = next.copy(frames = lengths.lastOrNull { it <= next.frames } ?: lengths.firstOrNull() ?: 0)
    }
    val lengths = remember(draft.width, draft.height) { draft.lengths() }
    if (lengths.isEmpty()) Note("Choose a smaller frame for this device.")
    else StudioChoice("Seconds", H3Node.label(draft.frames), lengths.map { H3Node.label(it) }) { label ->
        stream.draft = draft.copy(frames = lengths.first { H3Node.label(it) == label })
    }
    ClipField("Seed (0 picks a new seed)", draft.seed) { stream.draft = draft.copy(seed = it.filter(Char::isDigit).take(10)) }
    Toggle("Force sequential loading", draft.serial, "Off lets StreamCore prefetch when memory and temperature allow.") {
        stream.draft = draft.copy(serial = it)
    }
    var show by remember { mutableStateOf(false) }
    Tool("Review prompt", on = show) { show = !show }
    if (show) SelectionContainer { Note(draft.prompt()) }
    Note("4 steps · 24 fps · full decode with audio. Save copies the reviewed MP4. A new successful render replaces the last preview.")
    val canRun = idle && stream.authorized && installed == true && !stream.failedCheck(spec) &&
        draft.frames in lengths && draft.scene.isNotBlank() && (draft.input == ClipInput.TEXT || draft.picture.isNotBlank())
    Button(enabled = canRun, onClick = { stream.render() }, modifier = Modifier.fillMaxWidth()) {
        Text("Generate clip")
    }
}

@Composable private fun ClipField(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, maxLines = 6)
}

@Composable private fun ClipPlayer(file: File) {
    val context = LocalContext.current
    val player = remember(file, context) { VideoView(context).apply { setVideoPath(file.path) } }
    DisposableEffect(player) { onDispose { player.stopPlayback() } }
    AndroidView(factory = { player }, modifier = Modifier.fillMaxWidth().height(200.dp))
    Tools {
        Tool("Play") { player.start() }
        Tool("Pause") { player.pause() }
        Tool("Replay") { player.seekTo(0); player.start() }
    }
}

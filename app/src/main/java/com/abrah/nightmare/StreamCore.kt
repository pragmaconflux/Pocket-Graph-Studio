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
    val voice: String = "",
    val dialogue: String = "",
    val sound: String = "",
    val width: Int = H3Node.DEFAULT_W,
    val height: Int = H3Node.DEFAULT_H,
    val frames: Int = H3Node.framesFor(H3Node.DEFAULT_SECONDS),
    val seed: String = "0",
    val serial: Boolean = false
) {
    val spec get() = if (input == ClipInput.REFERENCE) ModelCatalog.MINIMAX_H3_REF else ModelCatalog.MINIMAX_H3
    val structured get() = "subject_definitions:" in scene || H3Prompt.OFFICIAL in scene

    fun lengths(): List<Int> {
        val caps = DeviceProbe.caps()
        return H3Node.LENGTHS.filter {
            WanVideoNode.fitsPhone(width, height, it, 0, caps.ramBytes, caps.arch, WanVideoNode.H3)
        }
    }

    fun prompt(): String {
        if (structured) return H3Prompt.build(scene, frames)
        val subject = when {
            voice.isNotBlank() -> "S1: " + voice.trim()
            dialogue.isNotBlank() -> "S1: The main speaker in the scene, natural voice."
            else -> "N/A - no speaking character."
        }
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
        val line = if (dialogue.isBlank()) "" else " S1 says aloud: <d>" + dialogue.trim() + "</d>"
        return H3Prompt.build(listOf(
            "subject_definitions:\n" + subject,
            "summary:\n" + kind + " One continuous shot. " + scene.trim(),
            "retention_analysis:\n" + keep,
            "detailed_description:\nThe target video lasts 0 seconds.\n[Shot 1] " +
                listOf(scene.trim(), camera.trim()).filter { it.isNotBlank() }.joinToString(" ") + line,
            "overall_soundscape:\n" + sound.trim().ifBlank { "Natural sounds of the scene." },
            "non_diegetic_music:\nN/A - no score."
        ).joinToString("\n\n"), frames)
    }

    fun workflow(actualSeed: Int): Workflow {
        val recipe = if (input == ClipInput.REFERENCE) h3ReferenceWorkflow() else h3VideoWorkflow(input == ClipInput.FIRST)
        // Deliberately leave the gallery sink out. Save copies this exact, reviewed MP4.
        val nodes = recipe.graph.nodes.filterNot { it.type == "core.output" }.map { node ->
            val params = when (node.type) {
                "core.prompt" -> mapOf("prompt" to prompt())
                "core.image" -> mapOf("uri" to picture)
                H3Node.name -> mapOf("width" to width.toString(), "height" to height.toString(),
                    "seconds" to H3Node.label(frames), "seed" to actualSeed.toString())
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
    var status by mutableStateOf("")
        private set
    var warning by mutableStateOf("")
        private set
    var metrics by mutableStateOf("")
        private set
    var preview by mutableStateOf<File?>(null)
        private set
    var details by mutableStateOf("")
        private set
    private var job: Job? = null
    private val prefs = app.getSharedPreferences("streamcore", 0)
    private fun failedKey(spec: ModelSpec) = "failed-" + spec.id
    fun failedCheck(spec: ModelSpec) = prefs.getBoolean(failedKey(spec), false)

    private fun start(message: String, task: suspend () -> Unit) {
        if (active) return
        active = true
        status = message
        warning = ""
        job = scope.launch {
            try {
                task()
            } catch (e: CancellationException) {
                status = "Stopped."
                throw e
            } catch (e: Exception) {
                status = e.message ?: "Could not finish the job."
            } finally { active = false }
        }
    }

    fun cancel() {
        status = "Stopping…"
        job?.cancel()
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
                prefs.edit().remove(failedKey(spec)).apply()
                status = result
            }
        }
    }

    fun render() {
        val request = draft
        start("Preparing H3…") {
            check(authorized) { "Confirm permission to use H3." }
            check(request.scene.isNotBlank()) { "Describe the scene first." }
            check(request.input == ClipInput.TEXT || request.picture.isNotBlank()) { "Choose a picture." }
            val seed = request.seed.toIntOrNull()?.takeIf { it >= 0 } ?: error("Use a seed from 0 to 2147483647.")
            val actual = if (seed == 0) Random.nextInt(1, Int.MAX_VALUE) else seed
            metrics = ""
            exclusive {
                val spec = request.spec
                PocketPack.runtime(app)
                check(DeviceProbe.caps().ramBytes >= Prefs.RAM_12GB_CLASS_BYTES) { "H3 needs a 12 GB class device." }
                check(!failedCheck(spec) && StreamStorage.ready(app, spec)) { "Check the H3 pack before rendering." }
                check(request.frames in request.lengths()) { "Choose a shorter clip or smaller size." }
                val workflow = request.workflow(actual)
                val engine = ops()
                val session = StreamSession(app, spec.id, request.serial) { metrics = it }
                try {
                    session.run {
                        status = "Loading " + spec.label + "…"
                        check(engine.ensureBackendFor(workflow.graph)) { "H3 could not start. Check the runtime and model files." }
                        val run = engine.runWorkflow(workflow,
                            onStart = { id, _ -> status = "Running " + id },
                            onProgress = { id, step, count -> status = id + " · " + step + " / " + count },
                            onPhase = { _, phase -> if (!phase.isNullOrBlank()) status = phase },
                            onWarn = { _, line -> warning = line },
                            onLog = { _, line -> if ("Encoding" in line || "carrying on" in line) status = line.take(140) })
                        currentCoroutineContext().ensureActive()
                        val clip = run.outputs["video"] as? Value.Video
                            ?: error(run.error ?: run.runs.firstOrNull { it.outcome == Outcome.FAILED }?.detail
                                ?: run.waiting?.second ?: "No video returned.")
                        val source = File(clip.path)
                        val tracks = StreamStorage.inspect(clip)
                        check(clip.frames == request.frames && clip.w == request.width && clip.h == request.height) {
                            "Output dimensions or frame count changed. Export stopped."
                        }
                        currentCoroutineContext().ensureActive()
                        val file = File(app.cacheDir, "streamcore-" + java.util.UUID.randomUUID() + ".mp4")
                        check(source.renameTo(file)) { "Cannot stage this clip." }
                        val previous = preview
                        preview = file
                        previous?.delete()
                        details = clip.w.toString() + " × " + clip.h + " · " + clip.frames + " frames · seed " +
                            actual + "\n" + tracks
                        status = "Clip ready. Review it before saving."
                    }
                } finally {
                    engine.dropNodeCache()
                    engine.images.clear()
                }
            }
        }
    }

    fun save(uri: Uri) {
        val file = preview ?: return
        start("Saving…") {
            withContext(Dispatchers.IO) { StreamStorage.save(app, file, uri) }
            status = "MP4 saved."
        }
    }
}

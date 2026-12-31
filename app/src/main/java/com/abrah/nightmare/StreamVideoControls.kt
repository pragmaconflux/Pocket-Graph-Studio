package com.abrah.nightmare

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.WanParts
import com.abrah.nightmare.npu.WanVideoNode
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun validVideoSize(w: Int, h: Int): Boolean = with(WanVideoNode.H3) {
    w in minSide..maxSide && h in minSide..maxSide &&
        w % grid == 0 && h % grid == 0 && w * h <= maxArea
}

internal data class StreamLength(val frames: Int, val parts: Int, val trimTo: Int? = null, val tail: Int? = null) {
    // Each continuation shares its opening frame with the preceding part.
    val total get() = (frames - 1) * (parts - 1) + (tail ?: frames)
    val seconds get() = (trimTo ?: total) / 24.0
    val label get() = String.format(Locale.ROOT, "%.1f", seconds)
}

internal class StreamLengths(lengths: List<Int>, reference: Boolean) {
    private val count = if (reference) 1 else WanParts.MAX
    private val choices = lengths.flatMap { frames -> (1..count).map { StreamLength(frames, it) } }
    val min = choices.firstOrNull()?.label
    val max = choices.lastOrNull()?.label

    fun plan(text: String): StreamLength? {
        val raw = text.trim().replace(',', '.')
        if (choices.isEmpty() || raw.any { it !in '0'..'9' && it != '.' }) return null
        val target = raw.toDoubleOrNull() ?: return null
        if (target !in min!!.toDouble()..max!!.toDouble()) return null
        // Render enough frames in the fewest parts, then drop only the excess at the end.
        val wanted = (target * 24).roundToInt().coerceIn(choices.first().total, choices.last().total)
        val best = choices.filter { it.total >= wanted }
            .minWith(compareBy<StreamLength> { it.parts }.thenBy { it.total })
        // Only the final section can be shorter. Every join, frame rate and
        // generation step stays intact. Include its shared opening frame.
        val needed = wanted - (best.parts - 1) * (best.frames - 1)
        val last = choices.first { it.parts == 1 && it.frames >= needed }.frames
        val plan = best.copy(tail = last.takeIf { best.parts > 1 && it < best.frames })
        return plan.copy(trimTo = wanted.takeIf { it < plan.total })
    }
}

@Composable
internal fun VideoControls(stream: StreamCore, lengths: List<Int>): Boolean {
    val draft = stream.draft
    val reference = draft.input == ClipInput.REFERENCE
    val current = StreamLength(draft.frames, draft.parts, draft.trimTo, draft.tail)
    val options = remember(lengths, reference) { StreamLengths(lengths, reference) }
    var entered by remember(draft.input) { mutableStateOf<Pair<StreamLength, String>?>(null) }
    val seconds = entered?.takeIf { it.first == current }?.second ?: current.label
    var width by remember(draft.outputWidth, draft.outputHeight, draft.scale != null) { mutableStateOf(draft.outputWidth.toString()) }
    var height by remember(draft.outputWidth, draft.outputHeight, draft.scale != null) { mutableStateOf(draft.outputHeight.toString()) }
    fun nativeSize(w: String, h: String) {
        width = w
        height = h
        val x = w.toIntOrNull() ?: return
        val y = h.toIntOrNull() ?: return
        if (!validVideoSize(x, y) || (draft.scale == null && x == draft.width && y == draft.height)) return
        val next = draft.copy(width = x, height = y, scale = null)
        val allowed = next.lengths()
        if (allowed.isEmpty()) return
        val best = StreamLengths(allowed, reference).plan(seconds)
            ?: StreamLength(allowed.last(), if (reference) 1 else draft.parts)
        entered = best to seconds
        stream.draft = next.copy(frames = best.frames, parts = best.parts, trimTo = best.trimTo, tail = best.tail)
    }

    fun shape(w: Int, h: Int) = "$w × $h"
    val sizes = StreamPicture.sizes.associateBy { shape(it.first, it.second) }
    val presets = mapOf("720p portrait · 10 seconds" to StreamScale.PORTRAIT,
        "720p landscape · 10 seconds" to StreamScale.LANDSCAPE)
    val eligible = draft.input == ClipInput.TEXT && !draft.refWeights && draft.continuation.isBlank() &&
        remember { 243 in StreamDraft().portrait720().lengths() }
    val scaled = draft.scale
    val selected = presets.entries.firstOrNull { it.value == scaled?.target }?.key
    val choices = if (eligible) presets.keys.toList() + sizes.keys else sizes.keys.toList()
    fun applyScale(plan: StreamScale) {
        entered = null
        width = plan.width.toString()
        height = plan.height.toString()
        stream.draft = draft.scaled(plan.keepingProcessing(scaled))
    }
    fun resize(w: String, h: String) {
        if (scaled == null) return nativeSize(w, h)
        width = w
        height = h
        StreamScale.edited(w, h, scaled.quality)?.let(::applyScale)
    }
    StudioChoice("Resolution", selected ?: shape(draft.outputWidth, draft.outputHeight), choices) { name ->
        val preset = presets[name]
        if (preset != null) {
            val quality = scaled?.quality ?: StreamScale.Quality.DETAIL
            applyScale(StreamScale.plan(preset.first, preset.second, quality))
        } else {
            val (w, h) = sizes.getValue(name)
            resize(w.toString(), h.toString())
        }
    }
    // Keep manual inputs and native presets available. This shortcut
    // never starts a render or replaces an existing preview by itself.
    val saved = stream.sceneResizeBase
    if (eligible && saved != null && scaled != null) key(saved.source, saved.quality) {
        val choicesBySize by produceState<Map<String, StreamScale>>(emptyMap()) {
            value = withContext(Dispatchers.Default) {
                saved.resizeChoices().associateBy { shape(it.width, it.height) }
            }
        }
        val currentSize = shape(scaled.width, scaled.height)
        val matches = currentSize in choicesBySize && stream.canReuseScene
        if (choicesBySize.isNotEmpty() && (!matches || choicesBySize.size > 1)) {
            StudioChoice("Quick resize", if (matches) currentSize else "Choose a size",
                choicesBySize.keys.toList()) { label ->
                choicesBySize[label]?.let(::applyScale)
            }
            Note("These sizes reuse your saved scene. Your preview stays until you apply a change.")
        }
    }
    val w = width.toIntOrNull() ?: 0
    val h = height.toIntOrNull() ?: 0
    val aligned = validVideoSize(w, h)
    val fastAvailable = eligible && StreamScale.acceptsOutput(w, h)
    val validSize = (aligned || (scaled != null && fastAvailable)) &&
        w == draft.outputWidth && h == draft.outputHeight && lengths.isNotEmpty()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(width, { resize(it, height) }, Modifier.weight(1f),
            singleLine = true, label = { Text("Width") }, isError = !validSize && !fastAvailable,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedTextField(height, { resize(width, it) }, Modifier.weight(1f),
            singleLine = true, label = { Text("Height") }, isError = !validSize && !fastAvailable,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    val sizeHint = "Use multiples of 32 from 384 to 1344 pixels, up to 768 × 1344 in total." +
        if (eligible) " You can also enter 720 × 1280 or 1280 × 720." else ""
    if (scaled?.canFitTiles == true) {
        StudioChoice("Processing", draft.processing.label, StreamProcessing.entries.map { it.label }) { label ->
            stream.draft = draft.processed(StreamProcessing.entries.single { it.label == label })
        }
        when (draft.processing) {
            StreamProcessing.STANDARD -> Note("Try Faster video and audio to shorten the wait at the same size.")
            StreamProcessing.FRAMES -> Note("Faster video frames can change fine details. Sound uses standard settings.")
            StreamProcessing.AUDIO -> Note("Uses more precise sound calculations. Video uses standard settings.")
            StreamProcessing.BOTH -> Note("Combines faster video frames with high precision audio. Fine details and sound may vary.")
        }
    } else {
        Toggle("High precision audio", draft.preciseAudio,
            "Experimental. Uses more precise audio calculations at any resolution.") {
            stream.draft = draft.copy(preciseAudio = it)
        }
    }
    if (draft.cleanupAvailable) {
        Toggle("Clearer speech", draft.clearSpeech, "Brightens muffled voices and reduces noise. Narrows stereo sound.") {
            stream.draft = draft.copy(clearSpeech = it)
        }
    }
    if (scaled != null) {
        if (!validSize) {
            Note(sizeHint)
            return false
        }
        StudioChoice("Rendering speed", scaled.quality.label, StreamScale.Quality.entries.map { it.label }) { label ->
            val quality = StreamScale.Quality.entries.first { it.label == label }
            applyScale(StreamScale.plan(scaled.width, scaled.height, quality))
        }
        val source = shape(scaled.sourceWidth, scaled.sourceHeight)
        val target = shape(scaled.width, scaled.height)
        Note("One 10-second video at 24 fps. " + if (scaled.source == scaled.target)
            "Generated at $source." else "Generated at $source and upscaled to $target. Fine details may look softer.")
        if (scaled.sourceWidth * scaled.height != scaled.sourceHeight * scaled.width)
            Note("Studio crops the edges slightly to keep the picture in proportion.")
        if (scaled.source != scaled.target) {
            Toggle("Sharper picture", draft.crispPicture, "Keeps edges clearer when enlarging the video.") {
                stream.draft = draft.copy(crispPicture = it)
            }
        }
        val (nw, nh) = scaled.nativeTarget
        val edit = if (selected == null) "Edit native size and length"
            else "Switch to " + shape(nw, nh) + " to edit length"
        Tool(edit) { nativeSize(nw.toString(), nh.toString()) }
        return eligible && 243 in lengths
    }
    when {
        !validSize && fastAvailable -> Note("Select Fast 10-second video to use this output size.")
        !aligned -> Note(sizeHint)
        !validSize -> Note("This size is too large for this phone. Choose a smaller resolution.")
        else -> Note("Pick a preset or type a width and height in pixels, in steps of 32.")
    }
    if (fastAvailable) {
        Tool("Fast 10-second video") {
            val quality = if (aligned) StreamScale.Quality.BALANCED else StreamScale.Quality.DETAIL
            applyScale(StreamScale.plan(w, h, quality))
        }
        Note("Generate once at a smaller size and enlarge to the resolution you chose.")
    }
    val validTime = options.plan(seconds) != null && draft.frames in lengths
    OutlinedTextField(seconds, { raw ->
        val plan = options.plan(raw)
        entered = (plan ?: current) to raw
        if (plan != null) stream.draft = draft.copy(frames = plan.frames, parts = plan.parts, trimTo = plan.trimTo, tail = plan.tail)
    }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Video length (seconds)") },
        isError = validSize && !validTime, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    if (validSize) {
        if (!validTime) Note("Enter " + options.min + " to " + options.max + " seconds for this resolution.")
        else Note("One video, about " + current.label + " seconds long. " +
            if (draft.parts == 1) "Made in one part." else "Studio joins " + draft.parts + " parts automatically.")
        if (!reference) {
            var expanded by remember { mutableStateOf(false) }
            Tool(if (expanded) "Hide part settings" else "Adjust parts") { expanded = !expanded }
            if (expanded) {
                if (draft.tail != null) Note("Studio uses a shorter last part to save time. Changing parts resets the length.")
                else if (draft.trimTo != null) Note("Studio trims the end to fit your time. Changing parts resets the length.")
                Note("More parts extend the video. They can make movement less consistent.")
                StudioChoice("Seconds per part", H3Node.label(draft.frames), lengths.map { H3Node.label(it) }) { label ->
                    entered = null
                    stream.draft = draft.copy(trimTo = null, tail = null, frames = lengths.first { H3Node.label(it) == label })
                }
                StudioChoice("Number of parts", draft.parts.toString(), (1..WanParts.MAX).map { it.toString() }) {
                    entered = null
                    stream.draft = draft.copy(trimTo = null, tail = null, parts = it.toInt())
                }
            }
        }
    }
    return validSize && validTime
}

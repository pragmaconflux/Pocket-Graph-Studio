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
    var width by remember(draft.width, draft.height) { mutableStateOf(draft.width.toString()) }
    var height by remember(draft.width, draft.height) { mutableStateOf(draft.height.toString()) }
    fun resize(w: String, h: String) {
        width = w
        height = h
        val x = w.toIntOrNull() ?: return
        val y = h.toIntOrNull() ?: return
        if (!validVideoSize(x, y) || (x == draft.width && y == draft.height)) return
        val next = draft.copy(width = x, height = y)
        val allowed = next.lengths()
        if (allowed.isEmpty()) return
        val best = StreamLengths(allowed, reference).plan(seconds)
            ?: StreamLength(allowed.last(), if (reference) 1 else draft.parts)
        entered = best to seconds
        stream.draft = next.copy(frames = best.frames, parts = best.parts, trimTo = best.trimTo, tail = best.tail)
    }

    fun shape(w: Int, h: Int) = "$w × $h"
    val sizes = StreamPicture.sizes.associateBy { shape(it.first, it.second) }
    val preset = "720p portrait · 10 seconds"
    val eligible = draft.input == ClipInput.TEXT && !draft.refWeights &&
        remember { 243 in StreamDraft().portrait720().lengths() }
    val choices = if (eligible) listOf(preset) + sizes.keys else sizes.keys.toList()
    StudioChoice("Resolution", if (draft.portraitExport) preset else shape(draft.width, draft.height), choices) {
        if (it == preset) {
            entered = null
            stream.draft = draft.portrait720()
        } else {
            val (w, h) = sizes.getValue(it)
            resize(w.toString(), h.toString())
        }
    }
    if (draft.portraitExport) {
        Note("One 10-second video at 24 fps. Generated at 288 × 512 and upscaled to 720 × 1280. Fine details may look softer.")
        Toggle("Sharper picture", draft.crispPicture, "Keeps edges clearer when enlarging the video.") {
            stream.draft = draft.copy(crispPicture = it)
        }
        Toggle("High precision audio", draft.preciseAudio,
            "Experimental. Keeps more detail in the decoder’s calculations. May affect render time.") {
            stream.draft = draft.copy(preciseAudio = it)
        }
        Toggle("Clearer speech", draft.clearSpeech, "Brightens muffled voices and reduces background noise. Works best for a centered voice. Narrows stereo sound.") {
            stream.draft = draft.copy(clearSpeech = it)
        }
        Note("Choose another resolution to edit the size and length.")
        return eligible && 243 in lengths
    }
    val aligned = validVideoSize(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
    val validSize = aligned && width.toIntOrNull() == draft.width && height.toIntOrNull() == draft.height && lengths.isNotEmpty()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(width, { resize(it, height) }, Modifier.weight(1f),
            singleLine = true, label = { Text("Width") }, isError = !validSize,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedTextField(height, { resize(width, it) }, Modifier.weight(1f),
            singleLine = true, label = { Text("Height") }, isError = !validSize,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    when {
        !aligned -> Note("Use multiples of 32 from 384 to 1344 pixels. Try 832 × 480 or a smaller size.")
        !validSize -> Note("This size is too large for this phone. Choose a smaller resolution.")
        else -> Note("Pick a preset or type a width and height in pixels, in steps of 32.")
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

package com.abrah.nightmare

import kotlin.math.abs
import kotlin.math.roundToInt

/** Divide only user-entered dialogue. Each retained frame belongs to one part. */
internal object StreamDialogue {
    data class Lines(val first: String, val second: String) {
        val silent get() = first.isBlank() && second.isBlank()
        fun spoken() = buildString {
            if (first.isNotBlank()) append(" S1 says aloud: <d>$first</d>")
            if (second.isNotBlank()) append(" S2 then says aloud: <d>$second</d>")
        }
    }

    private val words = Regex("""\S+""")
    private val whitespace = Regex("""\s+""")
    private fun singleLine(s: String) = s.trim().replace(whitespace, " ")

    fun plan(d: StreamDraft): List<Lines> {
        if (!d.autoSpeech || !d.canSplitSpeech) return emptyList()
        val first = words.findAll(d.dialogue).map { it.value }.toList()
        val second = words.findAll(d.reply).map { it.value }.toList()
        val all = first + second
        val end = d.outputFrames
        // Short lines can end early. Don't stretch two words across ten sections.
        val spokenFrames = minOf(end, maxOf(d.frames, all.size * 11))
        var start = 0
        return List(d.parts) { i ->
            val boundary = minOf(end, 1 + (i+1)*(d.frames-1))
            val last = i == d.parts-1 || boundary >= spokenFrames || spokenFrames-boundary < 14
            val stop = if (last || start == all.size) all.size else {
                val ideal = all.size.toDouble()*boundary/spokenFrames
                val center = ideal.roundToInt().coerceIn(start+1, all.size)
                // Prefer a sentence, clause or speaker boundary within one word.
                (maxOf(start+1, center-1)..minOf(all.size, center+1)).minBy { at ->
                    val token = all[at-1].trimEnd('"', '\'', '”', '’')
                    val bonus = when {
                        at == first.size && second.isNotEmpty() -> 1.35
                        token.lastOrNull() in ".?!。！？".toList() -> 1.2
                        token.lastOrNull() in ",;:，".toList() -> 0.8
                        else -> 0.0
                    }
                    abs(at-ideal) - bonus
                }
            }
            val split = first.size.coerceIn(start, stop)
            Lines(all.subList(start, split).joinToString(" "), all.subList(split, stop).joinToString(" "))
                .also { start = stop }
        }
    }

    fun shot(d: StreamDraft, lines: Lines, last: Boolean, planned: Boolean): String {
        val action = listOf(d.scene, d.lighting, d.camera).map(String::trim).filter(String::isNotBlank).joinToString(" ")
        val hands = if (d.steadyHands) " Relaxed hands, small smooth gestures close to the body, fingers moving naturally." else ""
        val speech = if (planned && lines.silent) " Quiet reaction, no speech." else lines.spoken()
        val finish = if (!last || d.ending.isBlank()) "" else " End the shot with " + d.ending.trim()
        val text = action + hands + speech + finish
        // H3 replaces one [Shot 1] line per part. Never leave a second line
        // of the first shot in every continuation.
        return if (planned) singleLine(text) else text
    }
}

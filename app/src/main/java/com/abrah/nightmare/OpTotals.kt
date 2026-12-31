package com.abrah.nightmare

import java.util.Locale

/**
 * ⭐⭐ The engine's per-op NPU times, added up as the lines arrive: what Diagnose's first render puts into its report
 * ([BlankDiagnosis.PICTURE_CONTROL]), so a tester's phone can say where a step goes without a PC (`docs/ENGINE-PERF.md` §1).
 *
 * ⚠ Why not from the log afterwards: one MOSS step prints ~1,400 `profile-op` lines and [BackendProcess] keeps 400. So [take]
 * eats them before that buffer, and they never reach a full log. One instance a launch; the reader thread writes, a report reads.
 *
 * ⚠ The parts are told apart by the engine's own phase lines, which arrive in order with the ops: everything up to
 * `get_learned_condition completed` is the text encoder, up to `sampling completed` the DiT, then the decode.
 */
class OpTotals {
    private enum class Part(val label: String, val end: String) {
        TEXT("text encoder", "get_learned_condition completed"),
        DIT("DiT", "sampling completed"),
        AUDIO("audio decode", "decoding audio latent completed"),
        DECODE("decode", "decode_first_stage completed"),
    }

    private class Sum {
        var usec = 0L
        var n = 0
        var cycles = 0L
        var lo = Double.MAX_VALUE
        var hi = 0.0

        fun add(other: Sum) {
            usec += other.usec
            cycles += other.cycles
            n += other.n
            lo = minOf(lo, other.lo)
            hi = maxOf(hi, other.hi)
        }
    }

    private val sums = Part.entries.associateWith { HashMap<String, Sum>() }
    // H3 may decode audio before video. The first completion marker tells us
    // which decoder ran. Keep these totals separate until that marker arrives.
    private val decoding = HashMap<String, Sum>()
    private val whole = HashMap<Part, Double>()
    private val steps = ArrayList<String>()
    private var part = Part.TEXT
    private var decoded = false

    /** True for a per-op line, which the caller then keeps out of its log. */
    @Synchronized
    fun take(line: String): Boolean {
        val at = line.indexOf(MARK)
        if (at >= 0) {
            op(line.substring(at + MARK.length))
            return true
        }
        if (STEP in line) steps += line.substringAfter(" - ").trim()
        for (p in Part.entries) if (p.end in line) {
            TAKING.find(line)?.let {
                val seconds = it.groupValues[1].toDoubleOrNull() ?: return@let
                whole.merge(p, seconds, Double::plus)
                StudioTiming.listener?.invoke(p.name, seconds)
            }
            // ⚠ A flow with two samplers renders twice in one launch: the next one starts at its text encoder again.
            if (p == Part.AUDIO || p == Part.DECODE) {
                val destination = sums.getValue(p)
                decoding.forEach { (key, sum) -> destination.getOrPut(key) { Sum() }.add(sum) }
                decoding.clear()
            }
            part = when (p) {
                Part.TEXT -> Part.DIT
                Part.DIT, Part.AUDIO -> Part.DECODE
                Part.DECODE -> Part.TEXT
            }
            if (p == Part.DECODE) decoded = true
        }
        return false
    }

    private fun op(rest: String) {
        val f = rest.split('|')
        // ⚠ OPBATCH is the sum of the ops inside it: counting both would double the time.
        if (f[0] == "OPBATCH") return
        val m = TIME.find(f.last()) ?: return
        val usec = m.groupValues[1].toLong()
        val cycles = m.groupValues[2].toLong()
        val destination = if (part == Part.DECODE) decoding else sums.getValue(part)
        val s = destination.getOrPut(key(f)) { Sum() }
        s.usec += usec
        s.n++
        s.cycles += cycles
        // ⚠ A short op's clock is rounding: 7 us reads as anything.
        if (usec >= MHZ_FROM_USEC) {
            val mhz = cycles.toDouble() / usec
            s.lo = minOf(s.lo, mhz)
            s.hi = maxOf(s.hi, mhz)
        }
    }

    /**
     * ⭐ An op's row: its name, what tells its uses apart (a matmul's weight, an attention's keys), its kernel.
     * ⚠ By content, not by position: a fused op puts extra `|` into its names (9 or 11 fields for 7).
     */
    private fun key(f: List<String>): String {
        val dims = f.firstOrNull { DIMS.containsMatchIn(it) }?.substringBefore(" -> ")?.split(" x ").orEmpty()
        val which = when {
            f[0].startsWith("MUL_MAT") -> dims.getOrNull(0)
            f[0].startsWith("FLASH_ATTN") -> dims.getOrNull(1)
            else -> null
        }?.trim()?.split(':')?.take(2)?.joinToString(":")
        val kernel = f.getOrNull(f.size - 2)?.substringBefore(" vtcm")?.trim()?.takeIf { it !in NO_KERNEL }
        return listOfNotNull(f[0], which, kernel).joinToString(" ")
    }

    /** ⭐ The decode's last line is in: nothing of this render is still on its way. */
    @get:Synchronized
    val done: Boolean get() = decoded

    // Aggregate only the operation family, without tensor names, file names or arguments.
    @Synchronized internal fun samplingMicros(): Map<String, Long> {
        val totals = mutableMapOf<String, Long>()
        for ((key, value) in sums.getValue(Part.DIT)) {
            val family = key.substringBefore(' ').takeIf { FAMILY.matches(it) } ?: "OTHER"
            totals[family] = totals.getOrDefault(family, 0L) + value.usec
        }
        return totals
    }

    /** The report's lines, empty when the launch timed nothing (the GPU, the CPU, an engine without it). */
    @Synchronized
    fun lines(): List<String> {
        if (sums.values.all { it.isEmpty() }) return emptyList()
        val out = ArrayList<String>()
        out += "NPU time by op for this launch (matmuls by weight size, attention by its keys)"
        for (p in listOf(Part.DIT, Part.TEXT, Part.DECODE, Part.AUDIO)) {
            val ops = sums.getValue(p).entries.sortedByDescending { it.value.usec }
            if (ops.isEmpty()) continue
            val took = whole[p]?.let { ", %.1f s with the rest of it".format(Locale.ROOT, it) }.orEmpty()
            out += "  ${p.label}: %.2f s on the NPU in %d ops".format(Locale.ROOT, ops.sumOf { it.value.usec } / 1e6, ops.sumOf { it.value.n }) + took
            val top = if (p == Part.DIT) DIT_ROWS else OTHER_ROWS
            ops.take(top).forEach { out += row(it.key, it.value) }
            val rest = ops.drop(top)
            if (rest.isNotEmpty()) out += row("${rest.size} other kinds", Sum().also { s ->
                rest.forEach { (_, r) -> s.usec += r.usec; s.n += r.n; s.cycles += r.cycles }
            })
        }
        if (steps.size > 2 * STEPS_KEPT) {
            steps.take(STEPS_KEPT).forEach { out += "  $it" }
            out += "  (${steps.size - 2 * STEPS_KEPT} more steps)"
            steps.takeLast(STEPS_KEPT).forEach { out += "  $it" }
        } else steps.forEach { out += "  $it" }
        return out
    }

    private fun row(what: String, s: Sum): String {
        val mhz = if (s.hi > 0.0) "  %.0f-%.0f MHz".format(Locale.ROOT, s.lo, s.hi) else ""
        return "    %7.2f s %5dx %7d M cycles%s  ".format(Locale.ROOT, s.usec / 1e6, s.n, s.cycles / 1_000_000, mhz) + what
    }

    companion object {
        /** ⭐ ggml-hexagon's own switch: 1 = one log line an op. It changes no result. */
        const val PROFILE = "GGML_HEXAGON_PROFILE"
        private const val MARK = "profile-op "
        private val FAMILY = Regex("[A-Z][A-Z_0-9]{0,47}")
        private const val STEP = " streamed step "
        private const val MHZ_FROM_USEC = 300L
        private const val DIT_ROWS = 10
        private const val OTHER_ROWS = 2
        private const val STEPS_KEPT = 5
        private val TIME = Regex("""usec (\d+) cycles (\d+)""")
        private val TAKING = Regex("""taking ([\d.]+)s""")
        private val DIMS = Regex("""^\d+:\d+""")
        private val NO_KERNEL = setOf("", "----", "unknown")
    }
}

/** Per-image differences even if the same NPU launch handles several queued images. */
internal class MossSamplingProfile {
    private var launch: OpTotals? = null
    private var previous = emptyMap<String, Long>()
    private val entries = mutableListOf<String>()

    @Synchronized fun record(index: Int, current: OpTotals) {
        val counts = current.samplingMicros()
        val start = if (launch === current) previous else emptyMap()
        previous = counts
        launch = current
        val delta = counts.mapValues { (op, micros) -> micros - start.getOrDefault(op, 0L) }
        if (index !in 1..3 || start.keys.any { it !in counts } || delta.values.any { it < 0 }) return
        for ((op, micros) in delta.entries.sortedByDescending { it.value }) {
            if (micros > 0) entries.add("MOSS sampling $index $op $micros us")
        }
    }

    @Synchronized fun lines(): List<String> = entries.toList()
}

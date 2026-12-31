package com.abrah.nightmare

import com.abrah.nightmare.npu.StreamCheckpoint
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Monotonic within an attempt. Wall time between attempts is never counted as rendering. */
internal class StreamClock(private val wallStart: Long) {
    enum class State { ACTIVE, STOPPED, FINISHED }

    data class Total(val elapsed: Long, val paused: Long, val span: Long?, val partial: Boolean,
                     val state: State = State.ACTIVE) {
        fun label(): String = when {
            partial -> "Recorded time · at least "
            state == State.ACTIVE -> "Time so far · "
            state == State.STOPPED -> "Time before stopping · "
            else -> "Total render time · "
        } +
            StreamProgress.elapsed(elapsed) +
            (if (paused > 0) " (includes " + StreamProgress.elapsed(paused) + " waiting)" else "") +
            (if (partial) "\nEarlier timing is incomplete." else "")

        // "complete" describes timing coverage only on a finished render.
        // Preserve the final report format used by the measurement tools.
        fun report(): String {
            val wall = span?.let { " · wall $it ms" } ?: ""
            val time = "$elapsed ms · waiting $paused ms"
            if (state == State.FINISHED)
                return "Render total $time · " + (if (partial) "partial" else "complete") + wall
            val prefix = if (state == State.ACTIVE) "Render so far " else "Render stopped after "
            return prefix + time + (if (partial) " · earlier timing incomplete" else "") + wall
        }
    }

    // Memory waits between parts and a backend thermal hold may overlap.
    // Count the union once, without changing either pause policy.
    class Waits {
        private var between = false
        private var thermal = false
        private var since = 0L
        private var spent = 0L
        @Synchronized fun update(now: Long, part: Boolean? = null, heat: Boolean? = null) {
            val was = between || thermal
            if (part != null) between = part
            if (heat != null) thermal = heat
            if (!was && (between || thermal)) since = now
            if (was && !between && !thermal) spent += (now-since).coerceAtLeast(0L)
        }
        @Synchronized fun time(now: Long) = spent + if (between || thermal) (now-since).coerceAtLeast(0L) else 0L
    }

    private var marker: File? = null
    private var origin = wallStart
    private var base = Total(0,0,null,false)
    private var lastWrite = 0L
    private val maxTime = 365L * 24 * 3600 * 1000

    /** Called only once the media checkpoint and key have been validated. */
    @Synchronized fun attach(file: File, done: Int) {
        marker = file
        if (done == 0) return
        base = Total(0,0,null,true)
        runCatching {
            val side = File(file.path + ".time")
            require(Files.isRegularFile(side.toPath(), NOFOLLOW_LINKS) && side.length() in 1..160)
            val fields = side.readText().trim().split(' ').map(String::toLong)
            require(fields.size == 6 && fields[0] == file.lastModified() && fields[1] == done.toLong())
            val spent = fields[3]
            val wait = fields[4]
            require(spent in 1..maxTime && wait in 0..spent && fields[5] in 0..1)
            require(fields[2] > 0)
            origin = fields[2]
            base = Total(spent, wait, null, fields[5] == 1L)
        }
    }

    @Synchronized fun total(elapsed: Long, paused: Long, state: State = State.ACTIVE): Total {
        val spent = base.elapsed + elapsed
        val wall = (wallStart-origin+elapsed).takeIf {
            !base.partial && origin > 0 && it in spent..maxTime
        }
        return Total(spent, base.paused + paused.coerceIn(0,elapsed), wall, base.partial, state)
    }

    // An abrupt process loss may omit the last interval. Time records never
    // change a checkpoint's ownership, validity, frames, or audio.
    @Synchronized fun save(elapsed: Long, paused: Long, force: Boolean = false, stopped: Boolean = false) {
        val file = marker ?: return
        if (!force && elapsed-lastWrite < 30_000) return
        lastWrite = elapsed
        runCatching {
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() !in 1..96) return
            val stamp = file.lastModified()
            val done = file.readText().substringBefore(' ').toInt()
            val t = total(elapsed, paused)
            val side = File(file.path + ".time")
            StreamCheckpoint.publish(side, "$stamp $done $origin " + t.elapsed + " " + t.paused +
                " " + if (t.partial || !stopped) "1" else "0")
        }
    }
}

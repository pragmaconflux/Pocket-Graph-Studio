package com.abrah.nightmare

/** A fraction of sampling steps, encoder input frames or export bytes, never an estimate of elapsed render time. */
internal data class StreamProgress private constructor(val step: Int, val count: Int) {
    val fraction get() = step.toFloat() / count
    val label get() = "Sampling · step " + step + " of " + count

    data class Display(val label: String, val progress: StreamProgress? = null)

    companion object {
        fun elapsed(ms: Long): String {
            val seconds = ms.coerceAtLeast(0) / 1000
            val minutes = seconds / 60
            return when {
                minutes >= 60 -> (minutes / 60).toString() + " hr " + minutes % 60 + " min"
                minutes > 0 -> minutes.toString() + " min " + seconds % 60 + " sec"
                else -> seconds.toString() + " sec"
            }
        }

        // Raw engine phases and timings remain available under Show details.
        fun friendly(status: String): String = when {
            status.startsWith("Checking picture") -> "Checking your picture…"
            status.startsWith("Checking saved") -> "Checking your saved video…"
            status.startsWith("Loading ") || status.startsWith("Preparing H3") ||
                status.startsWith("Running ") -> "Getting ready…"
            status.startsWith("Preparing video") -> "Preparing your video…"
            status.startsWith("Decoding cached") -> "Turning your draft into a video…"
            status.startsWith("Adding saved audio") -> "Adding sound…"
            status == "Creating sound…" || status == "Building video frames…" -> status
            status.startsWith("Checking MP4") -> "Checking the finished video…"
            status.startsWith("Encoding") || status.contains("frames in ") -> "Putting the video together…"
            status.startsWith("Clip ready") || status.startsWith("Motion draft ready") ||
                status.startsWith("Draft shown") -> "Finishing up…"
            else -> "Making your video…"
        }

        fun waiting(label: String): String = when {
            label.startsWith("Cooling and") -> "Paused while your phone cools down and frees up memory."
            label.startsWith("Cooling") -> "Paused while your phone cools down."
            else -> "Paused until your phone has enough free memory."
        }

        fun measuredStage(stage: StreamPolicy.Stats.Stage, replay: Boolean = false): Display? = when (stage) {
            // The first tick can take minutes after prompt encoding. Signal work
            // without crediting a step until the native counter actually arrives.
            StreamPolicy.Stats.Stage.PROMPT_READY -> if (replay) null else Display("Making your video…")
            StreamPolicy.Stats.Stage.SOUND -> Display("Creating sound…")
            StreamPolicy.Stats.Stage.FRAMES -> Display("Building video frames…")
            StreamPolicy.Stats.Stage.NONE -> null
        }

        fun display(step: Int, count: Int, replay: Boolean, phase: String?,
                    stage: StreamPolicy.Stats.Stage = StreamPolicy.Stats.Stage.NONE): Display {
            // The server can repeat the last diffusion tick while either
            // decoder is running. Keep the measured phase until it ends.
            if (stage != StreamPolicy.Stats.Stage.PROMPT_READY || (step == 0 && phase.isNullOrBlank())) {
                measuredStage(stage, replay)?.let { return it }
            }
            if (!phase.isNullOrBlank()) return Display(phase)
            if (replay) return Display("Decoding cached draft…")
            // H3 reserves the last tick for decode. It is not a diffusion step.
            if (step == count && count > 0) return Display("Sampling complete · preparing video…")
            if (count <= 1) return Display("Preparing video…")
            val measured = sampling(step, count - 1, false) ?: return Display("Preparing video…")
            return Display(measured.label, measured)
        }

        fun encoding(index: Int, count: Int): Display? {
            if (index !in 0 until count) return null
            // Limit recompositions on long clips. Frame zero also resets software fallback.
            if (index % 8 != 0 && index != count - 1) return null
            return Display("Encoding frame " + (index + 1) + " of " + count, StreamProgress(index + 1, count))
        }

        fun copying(bytes: Long, total: Long): Display {
            require(total > 0 && bytes in 0..total)
            if (bytes == total) return Display("Finishing MP4 save…")
            val percent = (100.0 * bytes / total).toInt().coerceAtMost(99)
            return Display("Copying MP4 · " + percent + "%", StreamProgress(percent, 100))
        }

        fun sampling(step: Int, count: Int, replay: Boolean): StreamProgress? =
            if (replay || count <= 0 || step !in 1..count) null else StreamProgress(step, count)
    }
}

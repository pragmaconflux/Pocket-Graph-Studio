package com.abrah.nightmare

import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.WanVideoNode
import kotlin.math.abs
import kotlin.math.ln

/** Explicit choices only. The two decoders can be tested together or separately. */
internal enum class StreamProcessing(val label: String, val tiles: Boolean, val audio: Boolean) {
    STANDARD("Standard", false, false),
    FRAMES("Faster video frames", true, false),
    AUDIO("High precision audio", false, true),
    BOTH("Faster video and audio", true, true)
}

/** Single-pass FastH3. The output dimensions and source grid have separate limits. */
internal data class StreamScale private constructor(
    val width: Int, val height: Int, val sourceWidth: Int, val sourceHeight: Int, val quality: Quality,
    private val preferFittedTiles: Boolean = false
) {
    enum class Quality(val label: String, val area: Int) {
        DETAIL("More detail", 288 * 512),
        BALANCED("Balanced", 256 * 448),
        FAST("Faster", 224 * 384)
    }

    val target get() = width to height
    val source get() = sourceWidth to sourceHeight

    // At 16 pixels per latent cell, the original 16-cell window already
    // covers a whole side when that side is at most 256 pixels.
    val canFitTiles get() = minOf(sourceWidth, sourceHeight) > 256
    // Keep the user's choice across a smaller intermediate size. Only the
    // effective setting can enter the decoder or a saved-parts key.
    val fitTiles get() = preferFittedTiles && canFitTiles
    fun withFittedTiles(enabled: Boolean) = copy(preferFittedTiles = enabled)
    fun keepingProcessing(previous: StreamScale?) = withFittedTiles(previous?.preferFittedTiles == true)

    // List only sizes whose normal plan samples exactly this scene grid.
    // Calling code applies the current processing preference after selection.
    fun resizeChoices(): List<StreamScale> = outputSizes().mapNotNull { (w, h) ->
        plan(w, h, quality).takeIf { it.source == source }
    }.sortedWith(compareBy<StreamScale> { it.width * it.height }.thenBy { it.width })

    val nativeTarget get() = when (target) {
        PORTRAIT -> 640 to 1152
        LANDSCAPE -> 1152 to 640
        else -> target
    }

    init {
        require(acceptsOutput(width, height))
        require(sourceWidth in 160..width && sourceHeight in 160..height)
        require(sourceWidth % 32 == 0 && sourceHeight % 32 == 0)
        require(sourceWidth.toLong() * sourceHeight <= minOf(quality.area.toLong(), H3Node.LONG_MAX_AREA))
    }

    companion object {
        val PORTRAIT = 720 to 1280
        val LANDSCAPE = 1280 to 720

        // Stable order for device codec checks. The 720p options are
        // delivery formats outside the native generation grid.
        fun outputSizes(): Set<Pair<Int, Int>> = with(WanVideoNode.H3) {
            buildSet {
                for (w in minSide..maxSide step grid) for (h in minSide..maxSide step grid) {
                    if (validVideoSize(w, h)) add(w to h)
                }
                add(PORTRAIT)
                add(LANDSCAPE)
            }
        }

        fun acceptsOutput(w: Int, h: Int) = validVideoSize(w, h) ||
            (w to h) == PORTRAIT || (w to h) == LANDSCAPE

        // Only switch to Fast when explicitly selected. An incomplete edit
        // must never use a previous valid resolution or the internal grid.
        fun edited(width: String, height: String, quality: Quality): StreamScale? {
            val w = width.toIntOrNull() ?: return null
            val h = height.toIntOrNull() ?: return null
            return if (acceptsOutput(w, h)) plan(w, h, quality) else null
        }

        // Prefer the largest aligned source that fits the selected budget.
        // Penalize cropping more heavily than a small loss in source area.
        fun plan(width: Int, height: Int, quality: Quality = Quality.BALANCED): StreamScale {
            require(acceptsOutput(width, height))
            var best = Double.NEGATIVE_INFINITY
            var sw = 0
            var sh = 0
            for (w in 160..width step 32) for (h in 160..height step 32) {
                val area = w * h
                if (area > quality.area || area > H3Node.LONG_MAX_AREA) break
                val score = ln(area.toDouble()) - 4.0 * abs(ln(w.toDouble()*height/(h*width)))
                if (score > best) {
                    best = score
                    sw = w
                    sh = h
                }
            }
            return StreamScale(width, height, sw, sh, quality)
        }
    }
}

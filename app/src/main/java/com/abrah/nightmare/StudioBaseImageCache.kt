package com.abrah.nightmare

import android.graphics.Bitmap

/** One private decoded image for finishing edits on Hexagon v75. */
internal class StudioBaseImageCache {
    data class Key(val plan: StudioPlan, val weights: List<String>, val compact: Boolean,
                   val runOn: RunOn, val hmx: Map<String, String>, val spectrum: Boolean)
    data class Finish(val kind: StudioType, val params: Map<String,String>, val settings: StudioPlan?,
                      val detailSheet: PromptSheet?) {
        // The output title is also copied into every refinement pass by buildPipeline().
        constructor(step: ImageStep) : this(step.node.kind, step.node.params,
            step.settings?.copy(prefix = ""), step.detailSheet)
    }

    companion object {
        private fun isS24Plus(arch: Int, model: String) = arch == 75 && model.startsWith("SM-S926")
        fun supportsFace(arch: Int, model: String) = isS24Plus(arch, model)

        fun supports(arch: Int, pipe: StudioPipeline, model: String = ""): Boolean {
            val p = pipe.first
            // Only a completed, native-confirmed subtraction may reach store(). The key
            // includes the expanded prompts, exact strength, seed and weight identities.
            val supportedConditioning = p.subtraction == 0.0 ||
                (isS24Plus(arch, model) && p.cfg == 1.0 &&
                    p.subtraction > 0.0 && p.subtraction <= 1.0 && p.negative.isNotBlank())
            return arch == 75 && pipe.load == null && pipe.reference == null &&
                pipe.guides.isEmpty() && pipe.continuations.isEmpty() && p.adapters.isEmpty() &&
                p.parts.keys.all { it == "encoder" } && p.layout.isBlank() &&
                supportedConditioning && !p.taper && p.seed > 0
        }
    }

    private data class Entry(val key: Key, val finishing: List<Finish>, val image: Bitmap)
    private var entry: Entry? = null
    private val limit = 8L * 1024 * 1024

    // Only the most recent small diffusion tile is retained. Its lifetime is bounded
    // by the verified base entry, including model files and processor settings.
    data class Face(val plan: StudioPlan, val prompt: String, val strength: Double)
    private data class Tile(val face: Face, val input: Bitmap, val mask: Bitmap, val result: Bitmap) {
        fun release() { input.recycle(); mask.recycle(); result.recycle() }
    }
    private var tile: Tile? = null

    @Synchronized fun findFace(face: Face, input: Bitmap, mask: Bitmap): Bitmap? {
        val saved = tile ?: return null
        if (saved.face != face || saved.input.colorSpace != input.colorSpace ||
            saved.mask.colorSpace != mask.colorSpace || !saved.input.sameAs(input) ||
            !saved.mask.sameAs(mask)) return null
        return try { saved.result.copy(Bitmap.Config.ARGB_8888, false) }
        catch (_: OutOfMemoryError) { clear(); null }
    }

    @Synchronized fun storeFace(face: Face, input: Bitmap, mask: Bitmap, result: Bitmap) {
        if (entry == null) return // memory pressure may have evicted the base mid-pass
        tile?.release()
        tile = null
        if (input.config != Bitmap.Config.ARGB_8888 || mask.config != Bitmap.Config.ARGB_8888 ||
            result.config != Bitmap.Config.ARGB_8888 ||
            input.allocationByteCount.toLong() + mask.allocationByteCount + result.allocationByteCount > limit) return
        var a: Bitmap? = null
        var b: Bitmap? = null
        var c: Bitmap? = null
        try {
            a = input.copy(Bitmap.Config.ARGB_8888, false) ?: return
            b = mask.copy(Bitmap.Config.ARGB_8888, false) ?: return
            c = result.copy(Bitmap.Config.ARGB_8888, false) ?: return
            tile = Tile(face, a, b, c)
        } catch (_: OutOfMemoryError) {
            clear()
        } finally {
            if (tile == null) { a?.recycle(); b?.recycle(); c?.recycle() }
        }
    }

    @Synchronized fun clear() {
        tile?.release()
        tile = null
        entry?.image?.recycle()
        entry = null
    }

    @Synchronized fun take(key: Key, finishing: List<Finish>): Bitmap? {
        val saved = entry ?: return null
        if (saved.key != key) {
            clear()
            return null
        }
        // Generate with the same finishing settings still performs a fresh render.
        if (saved.finishing == finishing) return null
        return try {
            saved.image.copy(Bitmap.Config.ARGB_8888, false)?.also {
                entry = saved.copy(finishing = finishing)
            }
        } catch (_: OutOfMemoryError) {
            clear()
            null
        }
    }

    @Synchronized fun store(key: Key, finishing: List<Finish>, image: Bitmap) {
        clear()
        if (image.config != Bitmap.Config.ARGB_8888 || image.allocationByteCount > limit) return
        try {
            image.copy(Bitmap.Config.ARGB_8888, false)?.let { entry = Entry(key, finishing, it) }
        } catch (_: OutOfMemoryError) {
            // The renderer still owns the original bitmap.
        }
    }
}

package com.abrah.nightmare

import java.io.File
import java.util.UUID

/** Private, short-lived text embeddings for consecutive queued outputs.
 * The backend may unload completely. Keep no model or user prompt on disk.
 */
internal class MossQueueText(private val root: File) {
    private var id: String? = null
    private var owner: Any? = null
    private var expected: StudioPlan? = null
    private var compact = false
    private var varyingGuidance = false

    // When alternating prompts A, B, A we can move one completed slot aside
    // for exactly one job. Keep no extra slot without an explicit return.
    private data class ReturnSlot(val id: String, val suffix: String, val target: StudioPlan)
    private var pending: ReturnSlot? = null
    private fun freshId() = UUID.randomUUID().toString().replace("-", "")

    private fun eligible(pipe: StudioPipeline?, guidance: Boolean): StudioPlan? {
        if (pipe == null || pipe.load != null || pipe.reference != null || pipe.sampler == 0 ||
            pipe.guides.isNotEmpty() || pipe.stages.isNotEmpty() || pipe.continuations.isNotEmpty()) return null
        return pipe.first.takeIf {
            it.parts.isEmpty() && it.adapters.isEmpty() && it.subtraction == 0.0 && it.layout.isBlank()
        }?.let { plan ->
            // Fixed CFG above one uses both text encodings. Its actual
            // weight is applied later, to the two denoiser predictions.
            // Normalize the queue comparison only, never the sampler plan.
            val compareGuidance = guidance && !plan.taper && plan.rescale == 0.0 &&
                plan.cfg > 1.0 && plan.cfg <= 15.0
            plan.copy(seed = 0, cfg = if (compareGuidance) 1.25 else plan.cfg)
        }
    }

    // The pinned MOSS conditioner keys plain text independently of canvas
    // size. Reuse only its unchanged side. Image latents and sampling stay
    // specific to the requested resolution. References and layouts never enter.
    private fun canShare(a: StudioPlan, b: StudioPlan, resize: Boolean): Boolean =
        (a.positive == b.positive || a.negative == b.negative) &&
            a.copy(positive = b.positive, negative = b.negative,
                width = if (resize) b.width else a.width,
                height = if (resize) b.height else a.height) == b

    private fun remove(token: String, suffix: String): Boolean {
        val file = File(root, "plan.moss-$token$suffix")
        val temp = File(root, "plan.moss-$token$suffix.tmp")
        val removed = file.delete() || !file.exists()
        return (temp.delete() || !temp.exists()) && removed
    }

    private fun rotate(token: String, prior: StudioPlan, plan: StudioPlan,
                       next: StudioPlan?, resize: Boolean): Boolean {
        val old = pending
        val suffix = when {
            prior.positive != plan.positive -> ""
            prior.negative != plan.negative -> ".negative"
            else -> null
        }
        val recall = old?.takeIf { it.suffix == suffix && it.target == plan }
        if (old != null && recall == null) {
            if (!remove(old.id, old.suffix)) return false
            pending = null
        }
        if (suffix == null) return true
        val active = File(root, "plan.moss-$token$suffix")
        val stash = if (next != null && canShare(plan, next, resize) &&
            canShare(prior, next, resize) &&
            (if (suffix.isEmpty()) next.positive == prior.positive else next.negative == prior.negative) &&
            active.isFile && active.length() in 1L..(2L * 1024 * 1024 + 48))
            ReturnSlot(freshId(), suffix, next) else null
        if (stash != null && !active.renameTo(File(root, "plan.moss-" + stash.id + suffix))) return false
        val clean = remove(token, suffix)
        if (!clean || (recall != null && !File(root, "plan.moss-" + recall.id + suffix).renameTo(active))) {
            stash?.let { remove(it.id, suffix) }
            return false
        }
        pending = stash
        return true
    }

    fun prepare(pipe: StudioPipeline?, next: StudioPipeline?, pack: Any?, compact: Boolean,
                resize: Boolean = true, alternate: Boolean = true, guidance: Boolean = true): String? {
        val plan = eligible(pipe, guidance)
        if (pack == null || plan == null) {
            clear()
            return null
        }
        val future = eligible(next, guidance)
        val prior = expected
        val token = id
        if (token != null) {
            if (pack !== owner || prior == null || this.compact != compact || varyingGuidance != guidance ||
                !canShare(prior, plan, resize) ||
                (!alternate && pending != null) ||
                !rotate(token, prior, plan, if (alternate) future else null, resize)) clear()
        }
        if (id == null && future?.let { canShare(plan, it, resize) } == true) {
            owner = pack
            this.compact = compact
            varyingGuidance = guidance
            id = freshId()
        }
        expected = if (id == null) null else plan
        return id
    }

    fun clear() {
        pending?.let { remove(it.id, it.suffix) }
        pending = null
        id?.let { token ->
            remove(token, "")
            remove(token, ".negative")
        }
        owner = null
        expected = null
        id = null
    }

    fun clearInterrupted() {
        val stale = Regex("""plan[.]moss-[0-9a-f]{32}([.]negative)?([.]tmp)?""")
        root.listFiles()?.filter { it.name.matches(stale) && it.isFile }?.forEach { it.delete() }
    }
}

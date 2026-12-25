package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A deliberately small bridge. A desktop graph is data, never executable code. */
internal object PocketComfy {
    const val UNET = "moss_image_sft_int8_convrot.safetensors"
    const val CLIP = "qwen3.5_9b_w4a8_gptq.safetensors"
    const val VAE = "flux2-vae_small.safetensors"
    const val SPEED = "moss_sft_4step_rank_64_lora.safetensors"

    data class Plan(val prompt: String, val width: Int = 512, val height: Int = 512, val seed: Int = 42)

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    fun read(json: String): Plan {
        require(json.length <= 4_194_304) { "Choose a workflow under 4 MB." }
        val root = JSONObject(json)
        val nodes = root.optJSONArray("nodes")?.objects()
        fun plan(model: String, text: String, w: Int, h: Int, seed: Long): Plan {
            require(model.substringAfterLast('/').substringAfterLast('\\').startsWith("moss_image_sft", true)) {
                "Choose the ComfyUI MOSS-Image SFT text-to-image template."
            }
            require(text.isNotBlank() && text.length <= StudioPrompt.CHARACTERS) { "Expected a text prompt." }
            require(w > 0 && h > 0) { "Invalid dimensions." }
            fun size(px: Int) = ((px.coerceIn(512, 2048) + 32) / 64) * 64
            // Zero asks the mobile engine for a fresh seed. Keep fixed desktop seeds fixed.
            return Plan(text, size(w), size(h), if (seed <= 0) 0 else ((seed - 1) % Int.MAX_VALUE + 1).toInt())
        }
        if (nodes == null) {
            val api = root.optJSONObject("prompt") ?: root
            val sampler = api.keys().asSequence().mapNotNull { api.optJSONObject(it) }
                .singleOrNull { it.optString("class_type") == "KSampler" }
                ?: error("Expected one MOSS KSampler or the ComfyUI template.")
            fun upstream(n: JSONObject, key: String): JSONObject =
                api.getJSONObject(n.getJSONObject("inputs").getJSONArray(key).getString(0))
            val model = upstream(sampler, "model").let {
                if (it.optString("class_type") == "LoraLoaderModelOnly") upstream(it, "model") else it
            }
            val latent = upstream(sampler, "latent_image").getJSONObject("inputs")
            val text = upstream(sampler, "positive").getJSONObject("inputs").get("text")
            require(text is String) { "Use a literal CLIPTextEncode prompt." }
            return plan(model.getJSONObject("inputs").getString("unet_name"), text,
                latent.getInt("width"), latent.getInt("height"), sampler.getJSONObject("inputs").getLong("seed"))
        }
        val group = nodes.singleOrNull { it.optString("type") == "3301b744-2960-415a-83b0-fe8a89d99fdb" }
        if (group != null) {
            val named = group.optJSONObject("widgets_values_named")
            val a = group.getJSONArray("widgets_values")
            fun field(key: String, index: Int) = named?.opt(key) ?: a.get(index)
            var w = field("width", 4).toString().toInt()
            var h = field("height", 5).toString().toInt()
            val selector = nodes.singleOrNull { it.optString("type") == "ResolutionSelector" }
            if (selector != null && group.optJSONArray("inputs")?.objects()?.any {
                    it.optString("name") == "width" && !it.isNull("link")
                } == true) {
                val s = selector.getJSONArray("widgets_values")
                val ratio = s.getString(0).substringBefore(' ').split(':')
                val r = ratio[0].toDouble() / ratio[1].toDouble()
                val pixels = s.getDouble(1) * 1024 * 1024
                require(r.isFinite() && r > 0 && pixels in 1.0..64e6)
                w = sqrt(pixels * r).roundToInt()
                h = sqrt(pixels / r).roundToInt()
            }
            return plan(field("unet_name", 12).toString(), field("value", 0).toString(), w, h,
                field("seed", 6).toString().toLong())
        }
        val links = root.getJSONArray("links")
        val byId = nodes.associateBy { it.getInt("id") }
        fun parent(n: JSONObject, port: String): JSONObject {
            val id = n.getJSONArray("inputs").objects().single { it.getString("name") == port }.getInt("link")
            val link = (0 until links.length()).map { links.getJSONArray(it) }.single { it.getInt(0) == id }
            return byId.getValue(link.getInt(1))
        }
        val sampler = nodes.singleOrNull { it.optString("type") == "KSampler" }
            ?: error("Choose the MOSS-Image template or a single KSampler workflow.")
        val model = parent(sampler, "model").let {
            if (it.getString("type") == "LoraLoaderModelOnly") parent(it, "model") else it
        }
        val pos = parent(sampler, "positive")
        val latent = parent(sampler, "latent_image")
        require(pos.getString("type") == "CLIPTextEncode" && latent.getString("type") == "EmptyFlux2LatentImage"
            && model.getString("type") == "UNETLoader") { "Unsupported MOSS sampler connections." }
        val size = latent.getJSONArray("widgets_values")
        return plan(model.getJSONArray("widgets_values").getString(0), pos.getJSONArray("widgets_values").getString(0),
            size.getInt(0), size.getInt(1), sampler.getJSONArray("widgets_values").getLong(0))
    }

    /** ComfyUI editor workflow 0.4, with reciprocal socket references. */
    fun write(p: Plan): String {
        val nodes = JSONArray()
        val links = JSONArray()
        fun array(vararg values: Any) = JSONArray().also { a -> values.forEach { a.put(it) } }
        fun node(type: String, x: Int, y: Int, height: Int, widgets: JSONArray, output: String? = null): JSONObject {
            val out = JSONArray()
            if (output != null) out.put(JSONObject().put("name", output).put("type", output)
                .put("slot_index", 0).put("links", JSONArray()))
            return JSONObject().put("id", nodes.length() + 1).put("type", type).put("pos", array(x, y))
                .put("size", array(350, height)).put("flags", JSONObject()).put("order", nodes.length())
                .put("mode", 0).put("widgets_values", widgets).put("inputs", JSONArray()).put("outputs", out)
                .put("properties", JSONObject().put("Node name for S&R", type)).also { nodes.put(it) }
        }
        fun wire(src: JSONObject, dst: JSONObject, name: String) {
            val output = src.getJSONArray("outputs").getJSONObject(0)
            val inputs = dst.getJSONArray("inputs")
            val type = output.getString("type")
            val id = links.length() + 1
            links.put(array(id, src.getInt("id"), 0, dst.getInt("id"), inputs.length(), type))
            inputs.put(JSONObject().put("name", name).put("type", type).put("link", id))
            output.getJSONArray("links").put(id)
        }
        val model = node("UNETLoader", 20, 90, 90, array(UNET, "default"), "MODEL")
        val clip = node("CLIPLoader", 20, 300, 115, array(CLIP, "moss_image", "default"), "CLIP")
        val vae = node("VAELoader", 855, 600, 70, array(VAE), "VAE")
        val lora = node("LoraLoaderModelOnly", 435, 90, 100, array(SPEED, 1.0), "MODEL")
        val pos = node("CLIPTextEncode", 435, 265, 190, array(p.prompt), "CONDITIONING")
        val neg = node("CLIPTextEncode", 435, 535, 110, array(""), "CONDITIONING")
        val latent = node("EmptyFlux2LatentImage", 435, 730, 115, array(p.width, p.height, 1), "LATENT")
        val sample = node("KSampler", 855, 135, 305,
            array(p.seed, if (p.seed == 0) "randomize" else "fixed", 4, 1.25, "euler", "normal", 1.0), "LATENT")
        val decode = node("VAEDecode", 1275, 135, 75, array(), "IMAGE")
        val save = node("SaveImage", 1275, 305, 390, array("PocketGraph"))
        wire(model, lora, "model")
        wire(clip, pos, "clip")
        wire(clip, neg, "clip")
        wire(lora, sample, "model")
        wire(pos, sample, "positive")
        wire(neg, sample, "negative")
        wire(latent, sample, "latent_image")
        wire(sample, decode, "samples")
        wire(vae, decode, "vae")
        wire(decode, save, "images")
        return JSONObject().put("last_node_id", nodes.length()).put("last_link_id", links.length())
            .put("nodes", nodes).put("links", links).put("groups", JSONArray()).put("config", JSONObject())
            .put("extra", JSONObject()).put("version", 0.4).toString(2)
    }
}

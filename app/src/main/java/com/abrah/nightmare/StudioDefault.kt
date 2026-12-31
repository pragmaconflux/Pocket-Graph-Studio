package com.abrah.nightmare

/** What a new tab opens with: a complete 512 × 512 workflow and a short guide. */
internal object StudioDefault {
    const val SHEET="""{"ids":"1","s1.gender":"Male","s1.age":"Adult","s1.race":"Orange tabby cat, a real domestic cat","s1.face":"green eyes, white whiskers, pink nose, alert ears","s1.skin":"lean and athletic, four legs, long striped tail","scene":"Subject 1, an orange tabby cat, is running toward the camera on all four paws, mid-stride, with its front paws off the ground.","environment":"A narrow city alley with brick walls, wet pavement, a few puddles and blurred trash cans in the background.","light":"Warm late afternoon sunlight from behind, with soft shadows and a glowing edge on the fur.","camera":"Low angle at cat height, 85mm lens, fast shutter speed, blurred background.","mood":"Candid wildlife-style photograph, energetic, natural colors.","quality":"Sharp focus on the eyes and face, detailed fur texture."}"""
    const val NEGATIVE="person, human, human face, human hands, clothes, collar, leash, kitten, second cat, multiple animals, extra legs, missing legs, extra paws, extra tail, two tails, fused legs, deformed paws, twisted body, bad anatomy, deformed face, crossed eyes, uneven eyes, sitting, standing still, lying down, gray fur, black fur, cartoon, anime, painting, illustration, 3d render, plastic fur, smooth fur, blurry cat, out of focus face, low quality, noise, jpeg artifacts, oversaturated, text, watermark, logo, border"
    val GUIDE="""
HOW IT WORKS
1. Advanced Prompt is what you want to see. Tap it to edit. Sections left blank or switched off are skipped.
2. The negative Normal Prompt is what to avoid. It works while CFG in KSampler is above 1.
3. Empty Latent Image is the picture size. It starts at 512 × 512. Tap width or height to change it any time. Bigger takes longer.
4. KSampler makes the picture. The speed LoRA is made for 4 steps. The seed is fixed, so nothing changed means the same picture. Set After generation to randomize for a new one each time.
5. Tap Generate. Pictures save to Pictures/PocketGraphStudio. Open Menu → Gallery to see them again.

FACE / HAND / FOOT DETAIL: OPTIONAL, OFF BY DEFAULT
Off: the picture stays exactly as KSampler made it, and finishes sooner.
On: it finds human faces, hands and feet, then redraws them. This can fix small faces and fingers, but can also change how they look, and takes longer. Leave it off for animals.
To turn it on, hold the node and tap Enable. Tap the node's title to read its full description.

ADDING MODELS
First time: copy the MOSS-S24 folder to your phone's Download folder by USB. On the setup screen, tap Use MOSS-S24 in place, or Import a private copy.
More models later: Menu → Models & LoRAs → Manage models → Scan model folder. Or tap a loader node (model, text encoder, VAE or LoRA) and import a file there. LoRAs must be .safetensors made for MOSS-Image.
Models stay on your phone. Nothing is uploaded.

Nodes start locked in place. Hold one and tap Unlock to move it. This note never affects a picture, so edit or delete it freely.
""".trim()

    /** Start from the normal MOSS wiring without the example cat prompt or its negative. */
    fun imageEdit(): StudioGraph {
        val edited = graph.toPhoto()
        return edited.copy(nodes = edited.nodes.filterNot { it.kind == StudioType.LATENT }.map { node ->
            when (node.kind) {
                StudioType.ADVANCED -> node.copy(kind = StudioType.TEXT,
                    params = mapOf("text" to "Keep the subject and composition. Use soft natural light and realistic colours."))
                StudioType.TEXT -> node.copy(params = mapOf("text" to "blurry, distorted, watermark"))
                StudioType.NOTE -> node.copy(params = mapOf("note" to
                    "1. Choose your picture in Load Image.\n2. Describe the edit in the positive prompt.\n" +
                    "3. Open Image to Image to choose Light edit, Balanced or Restyle.\n4. Tap Generate."))
                StudioType.PHOTO -> node.copy(x = -360f, y = 220f)
                StudioType.ENCODE -> node.copy(x = -360f, y = 500f)
                else -> node
            }
        })
    }

    val graph by lazy {
        fun n(id:Int,kind:StudioType,x:Int,y:Int,width:Int,vararg ins:Pair<String,Int>)=
            StudioNode(id,kind,x.toFloat(),y.toFloat(),ins=mapOf(*ins),width=width.toFloat(),pinned=true)
        fun StudioNode.with(vararg values:Pair<String,String>)=copy(params=params+values)
        StudioGraph(listOf(
            n(2,StudioType.CLIP,0,28,308),
            n(1,StudioType.MODEL,0,168,308),
            n(4,StudioType.LORA,0,308,308,"model" to 1),
            n(7,StudioType.LATENT,0,504,308).with("width" to "512","height" to "512"),
            n(3,StudioType.VAE,0,672,308),
            n(6,StudioType.TEXT,336,28,336,"clip" to 2).with("text" to NEGATIVE),
            n(5,StudioType.ADVANCED,336,224,336,"clip" to 2)
                .with("builder" to SHEET,"target0" to "s1","target1" to "s1","target2" to "s1.upper"),
            n(8,StudioType.SAMPLE,336,476,336,"model" to 4,"positive" to 5,"negative" to 6,"latent_image" to 7)
                .with("seed" to "170593567","rescale" to "0.35"),
            n(9,StudioType.DECODE,0,812,336,"samples" to 8,"vae" to 3),
            n(16,StudioType.DETAIL,0,952,336,"image" to 9,"settings" to 8)
                .with("detect" to DETAIL_ALL,"denoise" to "0.30","tile" to "512","target" to "All").copy(skipped=true),
            n(10,StudioType.SAVE,700,28,700,"images" to 16).copy(extra=600f),
            n(11,StudioType.NOTE,700,924,700).with("note" to GUIDE).copy(extra=400f)
        ))
    }
}

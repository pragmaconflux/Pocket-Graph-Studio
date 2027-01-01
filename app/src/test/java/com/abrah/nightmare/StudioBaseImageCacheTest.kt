package com.abrah.nightmare

import android.graphics.Bitmap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioBaseImageCacheTest {
    private val plan = StudioPlan("portrait", "", 896, 1152, 42, 4, 1.0, "euler", 1.0, emptyList(), "")
    private val key = StudioBaseImageCache.Key(plan, listOf("verified weights"), false,
        RunOn.AUTO, mapOf("GGML_HEXAGON_W8A8" to "1"), false)
    private val upscale2 = listOf(StudioBaseImageCache.Finish(StudioType.UPSCALE, mapOf("scale" to "2"), null, null))
    private val upscale3 = listOf(StudioBaseImageCache.Finish(StudioType.UPSCALE, mapOf("scale" to "3"), null, null))

    @Test fun finishingChangeReturnsAnIndependentPixelExactCopy() {
        val cache = StudioBaseImageCache()
        val base = Bitmap.createBitmap(7, 5, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(35) { 0xff000000.toInt() or (it * 4999) }
        base.setPixels(pixels, 0, 7, 0, 0, 7, 5)
        cache.store(key, upscale2, base)
        assertNull(cache.take(key, upscale2))
        base.eraseColor(0)
        val reused = checkNotNull(cache.take(key, upscale3))
        val actual = IntArray(35)
        reused.getPixels(actual, 0, 7, 0, 0, 7, 5)
        assertArrayEquals(pixels, actual)
        assertNull(cache.take(key, upscale3))
        cache.clear()
        assertFalse(reused.isRecycled)
        assertNull(cache.take(key, upscale2))
        reused.recycle()
        base.recycle()
    }

    @Test fun generationChangesInvalidateReuse() {
        val cache = StudioBaseImageCache()
        val base = Bitmap.createBitmap(3, 3, Bitmap.Config.ARGB_8888)
        for (changed in listOf(
            key.copy(plan = plan.copy(seed = 43)),
            key.copy(plan = plan.copy(positive = "different prompt")),
            key.copy(plan = plan.copy(negative = "changed")),
            key.copy(plan = plan.copy(width = 768)),
            key.copy(plan = plan.copy(steps = 8)),
            key.copy(plan = plan.copy(cfg = 1.25)),
            key.copy(plan = plan.copy(parts = mapOf("encoder" to StudioFiles.ENCODER_NAME))),
            key.copy(weights = listOf("changed weights")),
            key.copy(runOn = RunOn.CPU),
            key.copy(hmx = emptyMap()),
            key.copy(spectrum = true),
            key.copy(compact = true)
        )) {
            cache.store(key, upscale2, base)
            assertNull(cache.take(changed, upscale3))
            assertNull(cache.take(key, upscale3))
        }
        base.recycle()
    }

    @Test fun onlyEligibleV75PlansCanReuseTheBase() {
        val root = StudioPipeline(plan, null, emptyList(), true, 8)
        val huihui = root.copy(first = plan.copy(parts = mapOf("encoder" to StudioFiles.ENCODER_NAME)))
        assertTrue(StudioBaseImageCache.supports(75, root))
        assertTrue(StudioBaseImageCache.supports(75, huihui))
        for (arch in listOf(0, 73, 79, 81, 85)) {
            assertFalse(StudioBaseImageCache.supports(arch, root))
            assertFalse(StudioBaseImageCache.supports(arch, huihui))
        }
        val photo = StudioNode(1, StudioType.PHOTO, 0f, 0f)
        for (excluded in listOf(
            root.copy(load = photo),
            root.copy(reference = photo),
            root.copy(guides = listOf(photo)),
            root.copy(continuations = listOf(8 to 0.45)),
            root.copy(first = plan.copy(parts = mapOf("vae" to "custom"))),
            root.copy(first = plan.copy(adapters = listOf("other" to 1.0))),
            root.copy(first = plan.copy(subtraction = 0.5)),
            root.copy(first = plan.copy(taper = true)),
            root.copy(first = plan.copy(seed = 0))
        )) assertFalse(StudioBaseImageCache.supports(75, excluded))
    }

    @Test fun subtractionReusesOnlyAnExactS24PlusBaseForFinishingEdits() {
        val p = plan.copy(negative = "blur, text", subtraction = 0.15)
        val pipe = StudioPipeline(p, null, emptyList(), true, 8)
        fun allowed(candidate: StudioPlan) =
            StudioBaseImageCache.supports(75, pipe.copy(first = candidate), "SM-S926U")
        assertTrue(allowed(p))
        assertTrue(allowed(p.copy(parts = mapOf("encoder" to StudioFiles.ENCODER_NAME))))
        assertFalse(StudioBaseImageCache.supports(81, pipe, "SM-S948U"))
        assertFalse(StudioBaseImageCache.supports(75, pipe, "SM-S928U"))
        assertFalse(allowed(p.copy(cfg = 1.25)))
        assertFalse(allowed(p.copy(negative = " ")))
        assertFalse(allowed(p.copy(subtraction = Double.NaN)))
        assertFalse(allowed(p.copy(subtraction = 1.1)))
        val cache = StudioBaseImageCache()
        val base = Bitmap.createBitmap(3, 3, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff456789.toInt()) }
        val exact = key.copy(plan = p)
        cache.store(exact, upscale2, base)
        assertNull(cache.take(exact, upscale2))
        val copy = checkNotNull(cache.take(exact, upscale3))
        assertTrue(copy.sameAs(base))
        copy.recycle()
        for (changed in listOf(p.copy(seed = 43), p.copy(negative = "text"), p.copy(positive = "new"),
                p.copy(subtraction = 0.16), p.copy(subtraction = 0.0))) {
            cache.store(exact, upscale2, base)
            assertNull(cache.take(key.copy(plan = changed), upscale3))
        }
        cache.clear()
        base.recycle()
    }

    @Test fun sharedDetailKeepsSubtractionOnTheBaseSamplerOnly() {
        val g = StudioGraph.starter(PocketComfy.Plan("portrait", 896, 1152, 42))
        val sampler = g.samplerNode()
        val negative = g.index.getValue(sampler.ins.getValue("negative"))
        val base = g.replace(sampler.copy(params = sampler.params + ("cfg" to "1")))
            .replace(negative.copy(params = mapOf("text" to "blur, text"))).addSubtraction()
        val wired = base.insertImage(StudioType.UPSCALE).insertImage(StudioType.DETAIL)
            .insertImage(StudioType.SHARP)
        val expected = base.compile()
        val pipe = wired.buildPipeline { true }
        assertEquals(0.15, pipe.first.subtraction, 0.0)
        assertEquals(expected, pipe.first)
        assertEquals(listOf(StudioType.UPSCALE, StudioType.DETAIL, StudioType.SHARP),
            pipe.stages.map { it.node.kind })
        val detail = pipe.stages[1]
        assertEquals(sampler.id, detail.node.ins["settings"])
        assertEquals(expected.copy(subtraction = 0.0), detail.settings)
        assertTrue(StudioBaseImageCache.supports(75, pipe, "SM-S926U"))

        fun rejected(graph: StudioGraph, supported: Boolean) {
            val problem = runCatching { graph.buildPipeline { supported } }.exceptionOrNull()
            assertTrue(problem?.message.orEmpty().startsWith("Bypass Negative Subtract"))
        }
        rejected(wired, false)
        rejected(base.insertImage(StudioType.REFINE), true)
        val second = base.samplerNode().copy(id = 82)
        val separate = wired.replace(detail.node.copy(ins = detail.node.ins + ("settings" to second.id)))
        rejected(StudioGraph(separate.nodes + second), true)
        val cfg = base.samplerNode()
        val guided = wired.replace(cfg.copy(params = cfg.params + ("cfg" to "1.5")))
            .buildPipeline { error("Standard CFG must not need a device check") }
        assertEquals(0.0, guided.first.subtraction, 0.0)
        assertEquals(1.5, checkNotNull(guided.stages[1].settings).cfg, 0.0)
    }

    @Test fun renamingAnOutputIsNotAFinishingEdit() {
        val detail = StudioNode(20, StudioType.DETAIL, 0f, 0f)
        val original = StudioBaseImageCache.Finish(ImageStep(detail, plan))
        val renamed = plan.copy(prefix = "another file")
        assertEquals(original, StudioBaseImageCache.Finish(ImageStep(detail, renamed)))
        val edited = detail.copy(params = detail.params + ("denoise" to "0.25"))
        assertNotEquals(original, StudioBaseImageCache.Finish(ImageStep(edited, renamed)))
        assertNotEquals(original, StudioBaseImageCache.Finish(ImageStep(detail, renamed.copy(steps = 8))))
    }

    @Test fun refusesOversizedImagesAndDropsThePreviousEntry() {
        val cache = StudioBaseImageCache()
        val small = Bitmap.createBitmap(7, 5, Bitmap.Config.ARGB_8888)
        val large = Bitmap.createBitmap(2048, 1025, Bitmap.Config.ARGB_8888)
        cache.store(key, upscale2, small)
        cache.store(key, upscale2, large)
        assertNull(cache.take(key, upscale3))
        assertFalse(small.isRecycled)
        assertFalse(large.isRecycled)
        small.recycle()
        large.recycle()
    }

    @Test fun faceChangesRequireBothS24PlusAndV75() {
        assertTrue(StudioBaseImageCache.supportsFace(75, "SM-S926U"))
        assertFalse(StudioBaseImageCache.supportsFace(81, "SM-S926U"))
        assertFalse(StudioBaseImageCache.supportsFace(81, "SM-S948U"))
        assertFalse(StudioBaseImageCache.supportsFace(75, "SM-S928U"))
    }

    @Test fun exactFaceReuseChecksPixelsMaskSettingsAndBaseLifetime() {
        val cache = StudioBaseImageCache()
        val face = StudioBaseImageCache.Face(plan, "same identity", 0.32)
        val input = Bitmap.createBitmap(7, 5, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff556677.toInt()) }
        val mask = Bitmap.createBitmap(7, 5, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff888888.toInt()) }
        val result = Bitmap.createBitmap(7, 5, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff112233.toInt()) }
        cache.storeFace(face,input,mask,result)
        assertNull(cache.findFace(face,input,mask))
        cache.store(key,upscale2,input)
        cache.storeFace(face,input,mask,result)
        result.recycle()
        assertNull(cache.findFace(face.copy(prompt = "new"),input,mask))
        assertNull(cache.findFace(face.copy(strength = 0.4),input,mask))
        assertNull(cache.findFace(face.copy(plan = plan.copy(seed = 99)),input,mask))
        input.setPixel(3,2,0xff556678.toInt())
        assertNull(cache.findFace(face,input,mask))
        input.setPixel(3,2,0xff556677.toInt())
        mask.setPixel(6,4,0xff898989.toInt())
        assertNull(cache.findFace(face,input,mask))
        mask.setPixel(6,4,0xff888888.toInt())
        val edited = checkNotNull(cache.take(key,upscale3))
        val hit = checkNotNull(cache.findFace(face,input,mask))
        assertEquals(0xff112233.toInt(),hit.getPixel(3,2))
        cache.take(key.copy(weights = listOf("replacement")),upscale2)
        assertNull(cache.findFace(face,input,mask))
        assertFalse(hit.isRecycled)
        hit.recycle()
        edited.recycle()
        input.recycle()
        mask.recycle()
    }

    @Test fun faceCheckpointRestoresTheSamePixelsAndCropAsPng() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val recovery = StudioRecovery(app)
        val graph = StudioGraph(listOf(StudioNode(1,StudioType.NOTE,0f,0f)))
        val area = DetailArea("Face",13f,15f,17f,19f,0.82f)
        val cursor = CropCursor(listOf(DetailPick(area,true,1)),listOf(area),0)
        val original = IntArray(47 * 53) { 0xff000000.toInt() or (it * 7663 and 0xffffff) }
        val image = Bitmap.createBitmap(original,47,53,Bitmap.Config.ARGB_8888)
        try {
            for (fast in listOf(false,true)) {
                // AtomicFile uses File.renameTo, which cannot replace an existing file on
                // Windows. Exercise replacement separately on Android in StreamDeviceCheck.
                recovery.clear()
                assertFalse(recovery.available())
                recovery.save(graph,1,cursor,image,fast)
                val file = java.io.File(app.noBackupFilesDir,"studio-recovery.bin")
                java.io.DataInputStream(file.inputStream().buffered()).use { input ->
                    RecoveryHeader.read(input)
                    assertEquals(if (fast) 0x52494646 else 0x89504e47.toInt(),input.readInt())
                }
                assertNull(recovery.read(false).bitmap)
                val restored = recovery.read(true)
                assertEquals(1,restored.stage)
                assertEquals(cursor,restored.crops)
                assertEquals(graph,restored.graph)
                val decoded = checkNotNull(restored.bitmap)
                val actual = IntArray(original.size)
                decoded.getPixels(actual,0,47,0,0,47,53)
                assertArrayEquals(original,actual)
                decoded.recycle()
            }
        } finally {
            recovery.clear()
            image.recycle()
        }
    }
}

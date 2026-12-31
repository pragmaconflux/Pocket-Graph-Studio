package com.abrah.nightmare

import com.abrah.nightmare.npu.H3Node
import org.junit.Assert.*
import org.junit.Test

class StreamDraftTest {
    @Test fun remainingSpaceAccountsForCommittedFramesAndOneTemporaryPart() {
        val d = StreamDraft(width = 1152, height = 640, parts = 10, frames = 124)
        val rgb = 3L * 1152 * 640
        assertEquals((512L shl 20) + rgb * (1231 + 124), d.diskBytes)
        assertEquals(d.diskBytes - 124 * rgb, d.remainingDiskBytes(1))
        assertEquals(d.diskBytes - (1 + 5 * 123) * rgb, d.remainingDiskBytes(5))
        assertEquals(1L shl 30, d.remainingDiskBytes(10))
        d.checkSpace(d.remainingDiskBytes(5), 5)
        val low = runCatching { d.checkSpace(d.remainingDiskBytes(5) - 1, 5) }.exceptionOrNull()
        assertTrue(low?.message?.contains("another 1 MiB") == true)
        assertTrue(low?.message?.contains("saved parts") == true)
        assertTrue(runCatching { d.checkSpace(d.remainingDiskBytes(5), 0) }.isFailure)
        assertTrue(runCatching { d.remainingDiskBytes(11) }.isFailure)
        assertEquals(1L shl 30, d.copy(width = 384, height = 384, parts = 2, frames = 22).diskBytes)
    }

    @Test fun seedValidationDoesNotRewritePastedValues() {
        for (invalid in listOf("", " ", "2147483648", "12345678901", "1.5", "1e7", "-42", "0x12", "1 2")) {
            val d = StreamDraft(seed = invalid)
            assertNull(d.seedNumber)
            assertEquals(invalid, d.seed)
        }
        assertEquals(0, StreamDraft(seed = "0").seedNumber)
        assertEquals(42, StreamDraft(seed = " 0042 ").seedNumber)
        assertEquals(Int.MAX_VALUE, StreamDraft(seed = "2147483647").seedNumber)
    }

    @Test fun storageGuidanceUsesTheActualRenderBudget() {
        val d = StreamDraft(width = 832, height = 480, frames = 124, parts = 10)
        val full = d.diskBytes
        assertTrue(d.spaceHint(full, 0).endsWith("MiB free"))
        assertTrue(d.spaceHint(full - 1, 0).endsWith("free another 1 MiB"))
        assertTrue(d.spaceHint(full - 1048577, 0).endsWith("free another 2 MiB"))
        assertTrue(d.spaceHint(full - 1, 2).startsWith("Resume"))
        assertFalse(d.spaceHint(full - 1, 2).contains("free another"))
        assertEquals("Encoding · allow 1024 MiB of temporary space", d.spaceHint(null, 10))
        assertTrue(d.copy(input = ClipInput.FIRST).spaceHint(null, 0).startsWith("New render"))
    }

    @Test fun chainedVideoRemovesExactlyOneFramePerJoin() {
        val d = StreamDraft(scene = "A wave", frames = 56, parts = 3, continuation = "It breaks\nFoam", lockColour = false)
        val params = d.workflow(42).graph.byId.getValue("video").params
        assertEquals(166, d.totalFrames)
        assertEquals("3", params["parts"])
        assertEquals("It breaks\nFoam", params["part_prompts"])
        assertEquals("false", params["keep_colours"])
        assertFalse(d.canProject)
        assertTrue(d.copy(parts = 1).canProject)
        assertFalse(d.copy(parts = 1, compare = true).canProject)
        assertTrue(runCatching { d.copy(input = ClipInput.REFERENCE).workflow(42) }.isFailure)
        assertTrue(runCatching { d.copy(parts = 11).workflow(42) }.isFailure)
        assertTrue(d.copy(parts = 10, frames = 124, width = 832, height = 480).diskBytes > (1L shl 30))
    }

    @Test fun referencePackCanUseOrdinaryTextOrFirstFrameWithoutChangingOtherNodes() {
        for (mode in listOf(ClipInput.TEXT, ClipInput.FIRST)) {
            val draft = StreamDraft(scene = "A wave", input = mode, refWeights = true)
            val node = draft.workflow(42).graph.byId.getValue("video")
            assertEquals("minimax_h3_ref", H3Node.specFor(node).id)
            assertFalse(draft.canProject)
            assertFalse(H3Node.REFERENCE in node.inputs)
            val normal = draft.copy(refWeights = false).workflow(42).graph.byId.getValue("video")
            assertEquals("minimax_h3_fast", H3Node.specFor(normal).id)
        }
    }

    @Test fun referenceAddonUsesDistinctDiffusionWeightsAndSharedComponents() {
        val fast = StreamStorage.parts(ModelCatalog.MINIMAX_H3).associateBy { it.name }
        val ref = StreamStorage.parts(ModelCatalog.MINIMAX_H3_REF).associateBy { it.name }
        val addon = StreamStorage.parts(ModelCatalog.MINIMAX_H3_REF, true)
        assertEquals(3, addon.size)
        assertEquals(14356553832L, addon.sumOf { it.bytes })
        assertNotEquals(fast.getValue("dit.gguf").sha256, ref.getValue("dit.gguf").sha256)
        for ((name, part) in fast) if (name != "dit.gguf") assertEquals(part.sha256, ref.getValue(name).sha256)
        assertTrue(ref.values.all { it.sha256.matches(Regex("[a-f0-9]{64}")) })
    }

    @Test fun shapeSuggestionKeepsTimingAndHonoursDeviceLimits() {
        val draft = StreamDraft(input = ClipInput.FIRST, scene = "Sailboat", frames = 56,
            width = 672, height = 384, parts = 3)
        fun choice(w: Int, h: Int, original: StreamDraft = draft) =
            StreamPicture.suggest(w, h, original) { trial ->
                assertEquals(original.copy(width = trial.width, height = trial.height), trial)
                trial.width * trial.height <= 832 * 480
            }
        assertEquals(384 to 672, choice(1080, 1920))
        assertEquals(672 to 384, choice(1920, 1080, draft.copy(width = 384, height = 672)))
        assertEquals(384 to 384, choice(500, 500))
        assertNull(choice(1920, 1080))
        assertNull(choice(1080, 1920, draft.copy(input = ClipInput.REFERENCE)))
        assertNull(StreamPicture.suggest(1080, 1920, draft) { false })
    }

    @Test fun onlyFirstFrameUsesProportionalCropWithDistinctCacheKey() {
        val wan = com.abrah.nightmare.npu.WanVideoNode
        for (mode in ClipInput.entries) {
            val node = StreamDraft(input = mode, scene = "Boat").workflow(42).graph.byId.getValue("video")
            assertEquals(mode == ClipInput.FIRST, node.params[wan.STREAM_CROP] == "true")
        }
        assertEquals(listOf(.25f, 0f, .5f, 1f), wan.centredFrame(1024, 512, 384, 384))
        assertEquals(listOf(0f, .25f, 1f, .5f), wan.centredFrame(512, 1024, 384, 384))
        assertEquals(listOf(0f, 0f, 1f, 1f), wan.centredFrame(1024, 1024, 384, 384))
        assertEquals("frame=,,,", wan.framingKey(emptyMap(), false))
        assertNotEquals(wan.framingKey(emptyMap(), false), wan.framingKey(emptyMap(), true))
    }

    @Test fun onlyH3AndNoPublishBeforeReview() {
        for (input in ClipInput.entries) {
            val draft = StreamDraft(input = input, scene = "A dancer turns", picture = "content://photo/42")
            val graph = draft.workflow(12345).graph
            val video = graph.byId.getValue("video")
            assertNull(PocketVideoPolicy.graphError(graph))
            assertFalse(graph.nodes.any { it.type == "core.output" })
            assertEquals("h3.sample", video.type)
            assertEquals(input == ClipInput.FIRST, "image" in video.inputs)
            assertEquals(input == ClipInput.REFERENCE, H3Node.REFERENCE in video.inputs)
            assertEquals(input != ClipInput.TEXT, "image" in graph.byId)
            assertEquals("12345", video.params["seed"])
            assertEquals(draft.frames, H3Node.framesOf(video.params))
            assertEquals(draft.prompt(), graph.byId.getValue("prompt").params["prompt"])
            assertEquals(if (input == ClipInput.REFERENCE) "minimax_h3_ref" else "minimax_h3_fast", draft.spec.id)
        }
    }

    @Test fun extendedDirectionAndSchedulingAreIndependent() {
        val draft = StreamDraft(scene = "Two musicians meet", lighting = "Sunrise", ending = "a smile",
            dialogue = "Hi", secondVoice = "Soft", reply = "Hello", frames = 22)
        val prompt = draft.prompt()
        for (part in listOf("Sunrise", "a smile", "S2: Soft", "S2 then says aloud: <d>Hello</d>"))
            assertTrue(part, part in prompt)
        assertEquals(prompt, draft.copy(serial = true, compare = true).prompt())
        assertEquals(22, H3Node.framesOf(draft.workflow(123).graph.byId.getValue("video").params))
        assertFalse("S2:" in draft.copy(reply = "").prompt())
    }

    @Test fun studioMicChangesOnlyGeneratedSoundDirections() {
        val plain = StreamDraft(scene = "Walking", dialogue = "Héllo!", reply = "Hi.", sound = "Footsteps.")
        val mic = plain.copy(studioMic = true)
        val prompt = mic.prompt()
        val direction = "Close-miked studio dialogue"
        assertTrue(direction in prompt)
        assertTrue("Footsteps." in prompt)
        assertTrue("<d>Héllo!</d>" in prompt && "<d>Hi.</d>" in prompt)
        assertEquals(plain.prompt(), prompt.replaceRange(prompt.indexOf(direction), prompt.indexOf("Footsteps."), ""))
        assertEquals(prompt, mic.workflow(42).graph.nodes.single { it.type == "core.prompt" }.params["prompt"])
        assertTrue(direction in com.abrah.nightmare.npu.H3Prompt.forPart(prompt, "She turns.", 22))
        assertEquals(mic.portrait720().prompt(), mic.portrait720().copy(clearSpeech = true).prompt())
        val silent = mic.copy(dialogue = "", reply = "")
        assertEquals(silent.copy(studioMic = false).prompt(), silent.prompt())
        val full = "integrated_multimodal_description: old radio"
        assertEquals(full, mic.copy(scene = full).prompt())
    }

    @Test fun durationAndSoundFollowRequest() {
        val draft = StreamDraft(input = ClipInput.FIRST, scene = "A wave", frames = 56,
            voice = "Quiet", dialogue = "Hello", sound = "Birds", camera = "Pan left")
        val prompt = draft.prompt()
        for (part in listOf("2.33 seconds", "supplied frame", "S1: Quiet", "<d>Hello</d>", "Birds", "Pan left"))
            assertTrue(part, part in prompt)
        val full = "integrated_multimodal_description: evening light"
        assertEquals(full, draft.copy(scene = full).prompt())
        assertTrue("Picture 1" in draft.copy(input = ClipInput.REFERENCE).prompt())
    }

    @Test fun preparedImageWorkflowDoesNotMutateDefault() {
        val edited = StudioDefault.imageEdit()
        val sampler = edited.samplerNode()
        val encode = edited.index.getValue(sampler.ins.getValue("latent_image"))
        assertEquals(StudioType.ENCODE, encode.kind)
        assertEquals(StudioType.PHOTO, edited.index.getValue(encode.ins.getValue("pixels")).kind)
        assertEquals("0.45", encode.value("denoise"))
        assertTrue(StudioDefault.graph.nodes.any { it.kind == StudioType.LATENT })
        assertFalse(StudioDefault.graph.nodes.any { it.kind == StudioType.ENCODE })
    }
}

package com.abrah.nightmare

import com.abrah.nightmare.npu.H3Node
import org.junit.Assert.*
import org.junit.Test

class StreamDraftTest {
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

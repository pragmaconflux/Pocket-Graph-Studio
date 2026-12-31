package com.abrah.nightmare

import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.T2V
import com.abrah.nightmare.canvas.I2V
import com.abrah.nightmare.canvas.H3REF
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.VideoPrompts
import org.junit.Assert.*
import org.junit.Test

class PocketVideoPolicyTest {
    @Test fun onlyH3VideoRecipesAreRecommended() {
        val recipes = RECIPES.filter { it.section == com.abrah.nightmare.canvas.VIDEO }
        assertEquals(setOf(T2V, I2V, H3REF), recipes.map { it.id }.toSet())
        for (recipe in recipes) {
            val graph = recipe.build().graph
            assertNull(PocketVideoPolicy.graphError(graph))
            val video = graph.byId.getValue("video")
            assertEquals(H3Node.name, video.type)
            assertEquals("video", graph.byId.getValue("output").inputs.getValue("media").port)
            assertEquals(recipe.id == I2V, video.inputs.containsKey("image"))
            assertEquals(recipe.id == H3REF, video.inputs.containsKey(H3Node.REFERENCE))
            if (recipe.id != H3REF) assertEquals(VideoPrompts.forType(H3Node.name, recipe.id == I2V),
                graph.byId.getValue("prompt").params["prompt"])
        }
    }

    @Test fun preservesLegacyParsingButRejectsExecution() {
        for (type in listOf("wan.sample", "wanfun.sample", "wan14.sample", "wan13.sample", "nd.sample", "face.animate")) {
            assertTrue(NODE_TYPES.containsKey(type))
            assertNotNull(PocketVideoPolicy.graphError(Graph(listOf(Node("legacy", type)))))
        }
        assertNull(PocketVideoPolicy.graphError(Graph(listOf(Node("video", H3Node.name)))))
        assertNull(PocketVideoPolicy.graphError(Graph(listOf(Node("photo", "core.image")))))
    }

    @Test fun catalogAllowsOnlyH3VideoWeights() {
        assertEquals(setOf("minimax_h3_fast", "minimax_h3_ref"),
            ModelCatalog.video.filter { PocketVideoPolicy.allowsVideoModel(it.id) }.map { it.id }.toSet())
    }
}

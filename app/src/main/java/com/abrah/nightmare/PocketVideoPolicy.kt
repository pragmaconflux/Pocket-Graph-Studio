package com.abrah.nightmare

/**
 * Pocket Graph's product policy, separate from the inherited node registry.
 * Keep legacy node definitions so old saved graphs can still be opened and edited,
 * but never offer or execute their retired video generators.
 */
internal object PocketVideoPolicy {
    const val H3_NODE = "h3.sample"
    private val retired = setOf("wan.sample", "wanfun.sample", "wan14.sample", "wan13.sample", "face.animate")
    private val retiredRecipes = setOf("t2v14", "motion", "animate_portrait")
    private val videoModels = setOf("minimax_h3_fast", "minimax_h3_ref")

    fun allowsNode(type: String): Boolean = type !in retired && !type.startsWith("nd.")
    fun allowsRecipe(id: String): Boolean = id !in retiredRecipes
    fun allowsVideoModel(id: String): Boolean = id in videoModels
    fun graphError(graph: Graph): String? = graph.nodes.firstOrNull { !allowsNode(it.type) }?.let {
        "Node \"${it.id}\" uses a retired video generator. Pocket Graph uses MiniMax H3 for video; replace the node with MiniMax H3 to run this workflow."
    }
}

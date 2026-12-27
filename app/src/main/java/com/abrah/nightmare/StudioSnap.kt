package com.abrah.nightmare

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/** World units, independent of pan, display density and the grid's zoom-level thinning. */
internal const val NODE_GRID = 28f
private const val LIMIT = 50000f

internal fun snapCoordinate(position:Float) = round(position / NODE_GRID) * NODE_GRID

/** Keep one anchor for a whole gesture, including a mixed selection of pinned and movable nodes. */
internal class StudioMove(graph:StudioGraph, private val anchor:StudioNode, selection:Set<Int>) {
    private val members = graph.nodes.filter { node ->
        !anchor.pinned && !node.pinned && when {
            anchor.id in selection -> node.id in selection
            anchor.group.isNotBlank() -> anchor.group == node.group
            else -> node.id == anchor.id
        }
    }
    private val ids = members.mapTo(hashSetOf()) { it.id }
    private val left = -LIMIT + (anchor.x - (members.minOfOrNull { it.x } ?: anchor.x))
    private val right = LIMIT - ((members.maxOfOrNull { it.x } ?: anchor.x) - anchor.x)
    private val top = -LIMIT + (anchor.y - (members.minOfOrNull { it.y } ?: anchor.y))
    private val bottom = LIMIT - ((members.maxOfOrNull { it.y } ?: anchor.y) - anchor.y)

    private fun bounded(value:Float, low:Float, high:Float, snap:Boolean):Float {
        if(low>=high) return low
        if(snap){
            val minLine=ceil(low/NODE_GRID)*NODE_GRID
            val maxLine=floor(high/NODE_GRID)*NODE_GRID
            if(minLine<=maxLine)return snapCoordinate(value).coerceIn(minLine,maxLine)
        }
        return value.coerceIn(low,high)
    }
    fun drag(dx:Float,dy:Float,snap:Boolean):StudioNode =
        anchor.at(bounded(anchor.x+dx,left,right,snap),bounded(anchor.y+dy,top,bottom,snap))

    // Arrow keys step to the next line on the requested axis only.
    fun nudge(x:Int,y:Int,snap:Boolean):StudioNode {
        fun next(value:Float,d:Int)=when{
            !snap -> value+10f*d
            d>0 -> (floor(value/NODE_GRID)+1)*NODE_GRID
            d<0 -> (ceil(value/NODE_GRID)-1)*NODE_GRID
            else -> value
        }
        return anchor.at(bounded(next(anchor.x,x),left,right,snap && x!=0),
                         bounded(next(anchor.y,y),top,bottom,snap && y!=0))
    }
    fun apply(node:StudioNode,target:StudioNode):StudioNode = when {
        node.id !in ids || node.pinned -> node
        node.id==anchor.id -> target
        else -> node.at((node.x+(target.x-anchor.x)).coerceIn(-LIMIT,LIMIT),
                        (node.y+(target.y-anchor.y)).coerceIn(-LIMIT,LIMIT))
    }
}

internal val NODE_WIDTHS = 260f..700f
internal val NODE_EXTRAS = 0f..600f

/** The resized node, plus the cards whose width or height it currently matches. */
internal class SizeMatch(val node:StudioNode,val widths:Set<Int>,val heights:Set<Int>)

/** Width and height snap separately to other cards. Heights a node type cannot reach are never offered. */
internal class StudioResize(graph:StudioGraph,private val anchor:StudioNode) {
    private val others = graph.nodes.filter { it.id!=anchor.id }
    private val tall = others.filter { !it.collapsed }
    private val base = anchor.height-anchor.extra

    private fun nearest(value:Float,sizes:List<Float>,range:ClosedFloatingPointRange<Float>,reach:Float) =
        sizes.filter { it in range && abs(it-value)<=reach }.minByOrNull { abs(it-value) }

    /** Movement and reach use world units. A reach of zero or less resizes freely. */
    fun drag(dx:Float,dy:Float,reach:Float):SizeMatch {
        val width=(anchor.width+dx).coerceIn(NODE_WIDTHS)
        val extra=(anchor.extra+dy).coerceIn(NODE_EXTRAS)
        if(reach<=0f)return SizeMatch(anchor.copy(width=width,extra=extra),emptySet(),emptySet())
        val w=nearest(width,others.map{it.width},NODE_WIDTHS,reach)
        val h=nearest(extra,tall.map{it.height-base},NODE_EXTRAS,reach)
        fun same(a:Float,b:Float)=abs(a-b)<.01f
        return SizeMatch(anchor.copy(width=w?:width,extra=h?:extra),
            if(w==null)emptySet() else others.filter{same(it.width,w)}.mapTo(hashSetOf()){it.id},
            if(h==null)emptySet() else tall.filter{same(it.height-base,h)}.mapTo(hashSetOf()){it.id})
    }
}

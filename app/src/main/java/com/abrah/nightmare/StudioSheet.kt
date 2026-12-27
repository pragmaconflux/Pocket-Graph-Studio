package com.abrah.nightmare

import android.graphics.*
import java.io.Closeable
import kotlin.math.*

internal class StudioSheet(private val jobs:List<StudioGraph>,private val labels:List<String>,cols:Int):Closeable{
    private val columns=if(cols==1)ceil(sqrt(jobs.size.toDouble())).toInt() else cols
    private val rows=(jobs.size+columns-1)/columns
    private val cell=min(480,3200/max(columns,rows))
    private var sheet:Bitmap?=null
    private val received=mutableSetOf<Int>()
    fun accepts(g:StudioGraph)=jobs.any{it===g}
    fun done()=received.size==jobs.size
    fun bitmap()=checkNotNull(sheet)
    fun add(g:StudioGraph,image:Bitmap){
        val i=jobs.indexOfFirst{it===g}
        require(i>=0 && received.add(i))
        if(sheet==null)sheet=Bitmap.createBitmap(columns*cell,rows*(cell+42),Bitmap.Config.ARGB_8888).apply{eraseColor(Color.rgb(20,22,27))}
        val c=Canvas(bitmap())
        val left=(i%columns)*cell;val top=(i/columns)*(cell+42)
        val scale=(cell-6f)/max(image.width,image.height)
        val x=(cell-image.width*scale)/2;val y=(cell-image.height*scale)/2
        c.drawBitmap(image,null,RectF(left+x,top+y,left+cell-x,top+cell-y),Paint(Paint.FILTER_BITMAP_FLAG))
        val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.WHITE;textSize=22f;textAlign=Paint.Align.CENTER}
        val label=labels[i]
        p.textSize*=minOf(1f,(cell-12f)/p.measureText(label).coerceAtLeast(1f))
        c.drawText(label,left+cell/2f,top+cell+26f,p)
    }
    override fun close(){sheet?.recycle();sheet=null}
}

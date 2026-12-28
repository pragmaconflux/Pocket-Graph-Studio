package com.abrah.nightmare

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas

private data class Mark(val x:Float,val y:Float,val width:Float)
private data class Line(val color:Int,val points:List<Mark>)

private fun drawSketch(canvas:android.graphics.Canvas,lines:List<Line>){
    val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND}
    for(line in lines){
        pen.color=line.color
        var prev=line.points.first()
        for(p in line.points){
            pen.strokeWidth=p.width
            if(prev==p)canvas.drawCircle(p.x,p.y,p.width/2,pen)
            else canvas.drawLine(prev.x,prev.y,p.x,p.y,pen)
            prev=p
        }
    }
}

@Composable internal fun SketchPad(vm:StudioEngine){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    val lines=remember{mutableStateListOf<Line>()}
    var current by remember{mutableStateOf<Line?>(null)}
    var shade by remember{mutableStateOf(Color.Black)}
    var penOnly by remember{mutableStateOf(false)}
    var width by remember{mutableFloatStateOf(12f)}
    var making by remember{mutableStateOf(false)}
    var prompt by remember{mutableStateOf("")}
    Note("Sketch the composition, then describe the finished image. S Pen pressure controls line width.")
    Toggle("Pen only",penOnly,"Ignore finger strokes while drawing."){penOnly=it}
    Canvas(Modifier.fillMaxWidth().heightIn(max=420.dp).aspectRatio(1f).background(Color.White)
        .pointerInput(width,shade,penOnly,making){
            awaitEachGesture{
                val first=awaitFirstDown()
                val stylus=first.type==PointerType.Stylus || first.type==PointerType.Eraser
                if(making || penOnly && !stylus)return@awaitEachGesture
                first.consume()
                fun mark(p:PointerInputChange)=Mark(p.position.x*768f/size.width,p.position.y*768f/size.height,
                    width*if(stylus)(p.pressure*1.5f).coerceIn(.25f,1.75f) else 1f)
                val color=if(first.type==PointerType.Eraser)Color.White else shade
                val path=mutableStateListOf(mark(first))
                current=Line(color.toArgb(),path)
                try{
                    while(true){
                        val p=awaitPointerEvent().changes.firstOrNull{it.id==first.id}?:break
                        if(!p.pressed)break
                        p.consume()
                        path.add(mark(p))
                    }
                    current?.let{lines.add(it)}
                }finally{current=null}
            }
        }){
        drawIntoCanvas{surface->
            val canvas=surface.nativeCanvas
            canvas.save()
            canvas.clipRect(0f,0f,size.width,size.height)
            canvas.scale(size.width/768f,size.height/768f)
            drawSketch(canvas,lines)
            current?.let{drawSketch(canvas,listOf(it))}
            canvas.restore()
        }
    }
    Tools{
        for((name,color) in listOf("Ink" to Color.Black,"Slate" to Color.Gray,"Blue" to Color(0xff4188de),
            "Red" to Color(0xffdc553c),"Leaf" to Color(0xff27a974),"Gold" to Color(0xffffbc32),"Erase" to Color.White)){
            Tool(name,on=shade==color){shade=color}
        }
        Tool("Undo",enabled=lines.isNotEmpty()){lines.removeAt(lines.lastIndex)}
        Tool("Clear"){lines.clear()}
    }
    Level("Width",width.toInt().toString()){Slider(width,{width=it},it,valueRange=2f..90f)}
    OutlinedTextField(prompt,{prompt=it.take(4096)},Modifier.fillMaxWidth(),label={Text("Describe the image")})
    Tool("Use sketch in a new workflow",on=true,enabled=lines.isNotEmpty() && !making){
        making=true
        val snapshot=lines.toList()
        val description=prompt.trim()
        scope.launch{
            try{
                val key=withContext(Dispatchers.IO){
                    val bitmap=Bitmap.createBitmap(768,768,Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    try{drawSketch(android.graphics.Canvas(bitmap),snapshot);storePhoto(c,bitmap)}
                    finally{bitmap.recycle()}
                }
                val g=StudioTemplate.PHOTO.create(key)
                vm.openBranch(StudioGraph(g.nodes.map{n->when{
                    n.kind==StudioType.ENCODE->n.copy(params=n.params+("denoise" to "0.72"))
                    n.kind==StudioType.ADVANCED && description.isNotEmpty()->n.copy(params=n.params+("builder" to PromptSheet.read("").set("scene",description).json()))
                    else->n
                }}),"Sketch")
            }catch(e:Exception){vm.notice=e.message?:"Could not open sketch."}finally{making=false}
        }
    }
}

@Composable internal fun ExpandDirection(side:String,change:(String)->Unit){
    Heading("Extend canvas")
    for(row in listOf(listOf("Top left","Top","Top right"),listOf("Left","All","Right"),listOf("Bottom left","Bottom","Bottom right"))){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            for(label in row)Tool(label,Modifier.weight(1f),side==label){change(label)}
        }
    }
    Tools{for(label in listOf("Horizontal","Vertical"))Tool(label,on=side==label){change(label)}}
    Note("Use Create & manage → Extend canvas on the result to continue in another direction. Each pass supports up to 9 MP.")
}

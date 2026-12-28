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

import androidx.compose.foundation.gestures.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import org.json.JSONObject
import kotlin.math.*

@Composable internal fun Completion(vm:StudioEngine,text:String,apply:(String)->Unit){
    val chat=vm.chat
    var proposed by remember(text){mutableStateOf("")}
    var requested by remember(text){mutableStateOf(false)}
    Tools{
        Tool("Complete locally",enabled=text.isNotBlank() && !chat.running && !vm.busy && !vm.importing){
            requested=true;proposed=""
            chat.send(text){proposed=it}
        }
        if(requested && chat.running)Tool("Stop"){chat.cancel()}
    }
    if(requested && proposed.isBlank())Note(chat.status)
    if(proposed.isNotBlank()){
        Note(proposed,StudioChrome.mint)
        Tools{
            Tool("Append",on=true){apply(text.trimEnd().trimEnd(',')+", "+proposed)}
            Tool("Dismiss"){proposed="";requested=false}
        }
    }
}

@Composable internal fun CreativeTools(sheet:PromptSheet,update:(PromptSheet)->Unit){
    var tool by remember{mutableStateOf("")}
    Tools{
        for(label in listOf("Lighting","Camera","Styles"))
            Tool(label,on=tool==label){tool=if(tool==label)"" else label}
    }
    if(tool.isBlank())return
    Surface(color=StudioChrome.well,shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp)){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(tool=="Styles")StyleShelf(sheet,update) else{
                val light=tool=="Lighting"
                val field=if(light)"light" else "camera"
                val phrase=if(light)LightControl() else CameraControl()
                Note(phrase,StudioChrome.mint)
                val value=sheet.get(field)
                if(value.isNotBlank())Note("Current · "+value.take(240))
                Tools{
                    Tool(if(value.isBlank())"Use $tool" else "Replace $tool",on=true){
                        update(sheet.set(field,phrase).set("off:$field",""))
                        tool=""
                    }
                    if(value.isNotBlank())Tool("Append"){
                        update(sheet.set(field,value.trimEnd()+". "+phrase).set("off:$field",""))
                        tool=""
                    }
                }
            }
        }
    }
}

@Composable private fun LightControl():String{
    var pos by remember{mutableStateOf(Offset(.22f,.22f))}
    var intensity by remember{mutableFloatStateOf(.68f)}
    var soft by remember{mutableFloatStateOf(.65f)}
    var tone by remember{mutableStateOf("Warm")}
    Note("Drag the light around the subject. Top is behind the subject, bottom faces the camera.")
    Canvas(Modifier.fillMaxWidth().height(164.dp).background(StudioChrome.background).pointerInput(Unit){
        awaitEachGesture{
            val start=awaitFirstDown()
            fun put(p:Offset){pos=Offset((p.x/size.width).coerceIn(.05f,.95f),(p.y/size.height).coerceIn(.08f,.92f))}
            start.consume();put(start.position)
            while(true){
                val m=awaitPointerEvent().changes.firstOrNull{it.id==start.id}?:break
                if(!m.pressed)break
                m.consume();put(m.position)
            }
        }
    }){
        val p=Offset(pos.x*size.width,pos.y*size.height)
        val color=when(tone){"Warm"->Color(0xffffc677);"Cool"->Color(0xff88dafa);else->Color.White}
        val r=size.minDimension*.19f
        clipRect{
            drawLine(color.copy(.48f),p,center,2.dp.toPx())
            drawCircle(Brush.radialGradient(listOf(color.copy(.8f*intensity),Color.Transparent),p,r*(1+soft*2)),r*(1+soft*2),p)
            drawCircle(color,9.dp.toPx(),p)
            drawCircle(Brush.radialGradient(listOf(color.copy(.45f+intensity*.55f),StudioChrome.divider),center+(p-center)*.17f,r*(1+soft)),r)
        }
    }
    Tools{for(t in listOf("Warm","Neutral","Cool"))Tool(t,on=tone==t){tone=t}}
    Level("Intensity",(intensity*100).roundToInt().toString()+"%"){Slider(intensity,{intensity=it},it)}
    Level("Softness",(soft*100).roundToInt().toString()+"%"){Slider(soft,{soft=it},it)}
    val power=when{intensity<.3f->"dim";intensity<.7f->"moderate";else->"bright"}
    val side=when{pos.x<.37f->"left";pos.x>.63f->"right";else->"center"}
    val angle=when{pos.y<.37f->"back";pos.y>.63f->"front";else->if(side=="center")"overhead" else "side"}
    val shadows=when{soft<.33f->"hard-edged";soft<.67f->"gentle";else->"soft, diffuse"}
    return "$tone, $power $angle lighting from the $side with $shadows shadows"
}

@Composable private fun CameraControl():String{
    val lenses=listOf(16,24,35,50,85,105,135,200)
    val stops=listOf("1.4","2","2.8","4","5.6","8","11","16")
    val angles=listOf("Worm’s-eye","Low","Eye-level","High","Overhead")
    var lens by remember{mutableIntStateOf(3)}
    var stop by remember{mutableIntStateOf(2)}
    var angle by remember{mutableIntStateOf(2)}
    var distance by remember{mutableFloatStateOf(3f)}
    val framing=lenses[lens]/distance
    Canvas(Modifier.fillMaxWidth().height(166.dp).background(StudioChrome.background)){
        clipRect{
            val y=size.height*(.5f-(angle-2)*.2f)
            drawLine(StudioChrome.secondary,Offset(0f,y),Offset(size.width,y),1.dp.toPx())
            for(i in 1..6)drawCircle(StudioChrome.mint.copy(.18f+stop*.045f),(12-stop).dp.toPx(),
                Offset(i*size.width/7f,y-16.dp.toPx()))
            val r=size.height*(framing/115f).coerceIn(.025f,.55f)
            drawCircle(StudioChrome.secondary,r,center-Offset(0f,r*.6f))
            drawCircle(StudioChrome.secondary,r*1.85f,center+Offset(0f,r*2.35f))
            for(i in 1..2){
                drawLine(Color.White.copy(.24f),Offset(size.width*i/3,0f),Offset(size.width*i/3,size.height))
                drawLine(Color.White.copy(.24f),Offset(0f,size.height*i/3),Offset(size.width,size.height*i/3))
            }
        }
    }
    Level("Lens",lenses[lens].toString()+" mm"){Slider(lens.toFloat(),{lens=it.roundToInt()},it,valueRange=0f..7f,steps=6)}
    Level("Angle",angles[angle]){Slider(angle.toFloat(),{angle=it.roundToInt()},it,valueRange=0f..4f,steps=3)}
    val meters="%.1f".format(java.util.Locale.US,distance)
    Level("Distance","$meters m"){Slider(distance,{distance=it},it,valueRange=.5f..12f)}
    Level("Aperture","f/"+stops[stop]){Slider(stop.toFloat(),{stop=it.roundToInt()},it,valueRange=0f..7f,steps=6)}
    val shot=when{framing<10->"wide shot";framing<25->"medium shot";else->"close-up"}
    val depth=when{stop<=2->"shallow focus with soft bokeh";stop<=4->"moderate depth of field";else->"deep focus"}
    return angles[angle]+" "+shot+", "+lenses[lens]+" mm lens at $meters m, f/"+stops[stop]+", "+depth
}

@Composable private fun StyleShelf(sheet:PromptSheet,update:(PromptSheet)->Unit){
    val c=LocalContext.current
    val prefs=remember{c.getSharedPreferences("studio-looks",0)}
    var names by remember{mutableStateOf(prefs.all.keys.sorted())}
    val fields=listOf("light","camera","mood","quality")
    var name by remember{mutableStateOf("")}
    var remove by remember{mutableStateOf("")}
    Note("Save or replace lighting, camera, mood and quality together. Subjects and scene stay intact.")
    OutlinedTextField(name,{name=it.take(48)},Modifier.fillMaxWidth(),singleLine=true,label={Text("New style")})
    val label=name.trim()
    Tool("Save style",enabled=label.isNotBlank() && label !in names && fields.any{sheet.get(it).isNotBlank()}){
        val obj=JSONObject()
        for(field in fields)for(k in listOf(field,"w:$field","off:$field"))obj.put(k,sheet.get(k))
        prefs.edit().putString(label,obj.toString()).apply()
        names=prefs.all.keys.sorted();name=""
    }
    for(item in names)Tools{
        Tool("Use $item"){
            val obj=JSONObject(prefs.getString(item,"{}").orEmpty())
            update(obj.keys().asSequence().fold(sheet){s,k->s.set(k,obj.optString(k))})
        }
        Tool(if(remove==item)"Confirm deletion" else "Remove"){
            if(remove!=item)remove=item else{prefs.edit().remove(item).apply();names=names-item;remove=""}
        }
    }
}

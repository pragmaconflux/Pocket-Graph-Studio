package com.abrah.nightmare

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared spacing for the node editor and menu panels. */
private val ink=StudioChrome.button
private val active=Color(0xff21433c)
private val dim=StudioChrome.secondary
private val link=StudioChrome.mint

/** Material reserves 48 dp around each control. Panels stack many of them, so use 40 dp. */
@Composable internal fun Tight(content:@Composable ()->Unit)=
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp,content=content)

/** SafeDialog keeps the bottom row above the gesture bar and keyboard. */
@Composable internal fun PopupCard(close:()->Unit,width:Int=560,color:Color=StudioChrome.panel,content:@Composable ColumnScope.()->Unit)=
    SafeDialog(close){
        val side=androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp>=900
        Box(Modifier.fillMaxSize(),contentAlignment=if(side)Alignment.CenterEnd else Alignment.BottomCenter){
            val shape=if(side)RoundedCornerShape(topStart=20.dp,bottomStart=20.dp) else RoundedCornerShape(topStart=24.dp,topEnd=24.dp)
            Surface(Modifier.widthIn(max=width.dp).fillMaxWidth().then(if(side)Modifier.fillMaxHeight() else Modifier.padding(top=8.dp)),
                shape=shape,color=color,contentColor=MaterialTheme.colorScheme.onSurface){
                Tight{Column(Modifier.padding(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if(!side)Surface(Modifier.size(36.dp,4.dp).align(Alignment.CenterHorizontally),color=StudioChrome.divider,shape=RoundedCornerShape(2.dp)){}
                    content()
                }}
            }
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun Tools(modifier:Modifier=Modifier,content:@Composable ()->Unit)=FlowRow(
    modifier.fillMaxWidth(),
    horizontalArrangement=Arrangement.spacedBy(6.dp),
    verticalArrangement=Arrangement.spacedBy(6.dp),
){content()}

@Composable internal fun Tool(text:String,modifier:Modifier=Modifier,on:Boolean=false,enabled:Boolean=true,click:()->Unit)=Surface(
    onClick=click,enabled=enabled,modifier=modifier.heightIn(min=40.dp),shape=RoundedCornerShape(10.dp),
    color=if(on)active else ink,
    contentColor=when{!enabled->dim.copy(alpha=.45f);on->Color.White;else->link}
){
    Box(Modifier.padding(horizontal=12.dp,vertical=8.dp),contentAlignment=Alignment.Center){
        Text(text,fontSize=13.sp,fontWeight=FontWeight.Medium)
    }
}

/** Label and value share a line, with the slider directly below. */
@Composable internal fun Level(label:String,value:String,slider:@Composable (Modifier)->Unit)=Column{
    Row(verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f),fontSize=14.sp)
        Text(value,fontSize=14.sp,color=link)
    }
    slider(Modifier.fillMaxWidth().height(34.dp).semantics{contentDescription=label})
}

@Composable internal fun Toggle(label:String,on:Boolean,note:String="",enabled:Boolean=true,change:(Boolean)->Unit)=Row(
    Modifier.fillMaxWidth().toggleable(on,enabled,Role.Switch,onValueChange=change).heightIn(min=40.dp),
    verticalAlignment=Alignment.CenterVertically
){
    Column(Modifier.weight(1f).padding(end=10.dp)){
        Text(label,fontSize=14.sp)
        if(note.isNotEmpty())Note(note)
    }
    Switch(on,null,enabled=enabled)
}

@Composable internal fun Note(text:String,color:Color=dim)=Text(text,fontSize=12.sp,lineHeight=16.sp,color=color)

/** Long guidance takes two lines until it is opened. */
@Composable internal fun Hint(text:String,color:Color=dim){
    var open by remember(text){mutableStateOf(false)}
    var cut by remember(text){mutableStateOf(false)}
    Column(Modifier.fillMaxWidth().clickable(enabled=cut||open){open=!open}){
        Text(text,fontSize=12.sp,lineHeight=16.sp,color=color,maxLines=if(open)Int.MAX_VALUE else 2,overflow=TextOverflow.Ellipsis,
            onTextLayout={if(!open)cut=it.hasVisualOverflow})
        if(cut||open)Text(if(open)"Less" else "More",fontSize=12.sp,lineHeight=16.sp,color=link)
    }
}

@Composable internal fun Heading(text:String)=
    Text(text,Modifier.padding(top=4.dp),fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=dim)

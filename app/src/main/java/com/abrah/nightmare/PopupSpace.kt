package com.abrah.nightmare

import android.view.WindowManager
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/** Keeps a popup inside the part of the screen that can be seen and tapped. */
internal object PopupSpace {
    /**
     * Space to leave before and after the content, in pixels.
     * [start] and [length] place the popup on screen. [first] and [last] bound the screen area clear of system bars.
     * [end] is where the popup's own window stops, or 0 while unknown. [keyboard] is measured up from there.
     */
    fun edges(start:Int,length:Int,first:Int,last:Int,end:Int=0,keyboard:Int=0):IntArray {
        val limit=if(end<=first) last else minOf(last,end-keyboard)
        val before=(first-start).coerceIn(0,maxOf(0,length))
        return intArrayOf(before,(start+length-limit).coerceIn(0,maxOf(0,length-before)))
    }
}

/**
 * Compose sizes a full-width dialog to the whole screen even when Android gives its window less room.
 * The overflow used to hide the bottom buttons, so this measures the position that was really granted.
 */
@Composable internal fun SafeDialog(close:()->Unit,content:@Composable ()->Unit) {
    val manager=LocalContext.current.getSystemService(WindowManager::class.java)
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        val view=LocalView.current
        val density=LocalDensity.current
        val dismiss by rememberUpdatedState(close)
        // Left, top, width and height of the content, then the bottom of its window.
        var placed by remember { mutableStateOf<List<Int>?>(null) }
        val keyboard=WindowInsets.ime.getBottom(density)
        val screen=manager.currentWindowMetrics
        val bars=screen.windowInsets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
        val area=screen.bounds
        val now=placed ?: listOf(area.left,area.top,area.width(),area.height(),area.bottom)
        val x=PopupSpace.edges(now[0],now[2],area.left+bars.left,area.right-bars.right)
        val y=PopupSpace.edges(now[1],now[3],area.top+bars.top,area.bottom-bars.bottom,now[4],keyboard)
        Box(Modifier.fillMaxSize().onGloballyPositioned { box ->
            val at=IntArray(2)
            view.getLocationOnScreen(at)
            val decor=(view.parent as? DialogWindowProvider)?.window?.decorView
            val root=IntArray(2)
            decor?.getLocationOnScreen(root)
            placed=listOf(at[0],at[1],box.size.width,box.size.height,if(decor==null) 0 else root[1]+decor.height)
        }) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            with(density) {
                Box(Modifier.fillMaxSize().padding(x[0].toDp(),y[0].toDp(),x[1].toDp(),y[1].toDp()),contentAlignment=Alignment.Center) { content() }
            }
        }
    }
}

/** The last row of every popup. Delete sits left. Cancel, then the main action, sit right. */
@Composable internal fun Footer(left:(@Composable ()->Unit)?=null,right:@Composable RowScope.()->Unit)=
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        left?.invoke()
        Spacer(Modifier.weight(1f))
        right()
    }

internal val dangerText=Color(0xffffa6a6)

/** Question, notice or short form. The middle scrolls and the buttons stay in view. */
@Composable internal fun PopupAlert(onDismissRequest:()->Unit,title:@Composable ()->Unit,text:@Composable ()->Unit,
                                    confirmButton:@Composable ()->Unit,dismissButton:(@Composable ()->Unit)?=null,
                                    deleteButton:(@Composable ()->Unit)?=null)=PopupCard(onDismissRequest,440) {
    ProvideTextStyle(TextStyle(fontSize=18.sp,lineHeight=23.sp,fontWeight=FontWeight.SemiBold)) { title() }
    Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState())) {
        ProvideTextStyle(TextStyle(fontSize=14.sp,lineHeight=20.sp)) { text() }
    }
    Footer(deleteButton) {
        dismissButton?.invoke()
        confirmButton()
    }
}

package com.abrah.nightmare

import android.view.KeyEvent.*

internal object StudioKeys {
    const val guide = "Wheel zooms at the pointer. Middle-drag or hold Space and drag to pan. Click a title to select, double-click to edit. Right-click a node for actions or empty space to add.\n\n[ / ]   Previous / next node\nEnter   Edit selected node\nArrows   Move node · Shift pans\nDelete   Remove · B   Fold · Ctrl+B   Bypass\nCtrl+C / V / D   Copy / paste / duplicate\nA   Add node · F   Fit · + / −   Zoom\nCtrl+Z / Y   Undo / redo\nCtrl+O / S   Import / export\nCtrl+Enter   Queue · Shift+Esc   Stop\nCtrl+Tab   Switch tab · Ctrl+T / W   New / close tab\nCtrl+Shift+N   Create & manage · Ctrl+Shift+H   Versions\nCtrl+K   Find node · Ctrl+M   Models\nCtrl+G   History · Ctrl+Q   Queue panel\nEsc   Deselect · F1   Shortcuts"

    fun repeatable(action:String) = action in listOf("left","right","up","down","panLeft","panRight","panUp","panDown","zoomIn","zoomOut")
    fun command(key:Int,ctrl:Boolean,shift:Boolean,alt:Boolean):String? {
        if(alt) return null
        if(ctrl) return when(key) {
            KEYCODE_ENTER,KEYCODE_NUMPAD_ENTER -> "queue"
            KEYCODE_TAB -> if(shift)"backTab" else "nextTab"
            KEYCODE_T -> "newTab"
            KEYCODE_W -> "closeTab"
            KEYCODE_N -> if(shift)"create" else null
            KEYCODE_H -> if(shift)"versions" else null
            KEYCODE_M -> "models"
            KEYCODE_G -> "gallery"
            KEYCODE_Q -> "queuePanel"
            KEYCODE_K -> "add"
            KEYCODE_Z -> if(shift)"redo" else "undo"
            KEYCODE_Y -> "redo"
            KEYCODE_O -> "open"
            KEYCODE_S -> "save"
            KEYCODE_C -> "copy"
            KEYCODE_V -> "paste"
            KEYCODE_D -> "duplicate"
            KEYCODE_B -> "bypass"
            KEYCODE_0 -> "fit"
            KEYCODE_EQUALS,KEYCODE_PLUS,KEYCODE_NUMPAD_ADD -> "zoomIn"
            KEYCODE_MINUS,KEYCODE_NUMPAD_SUBTRACT -> "zoomOut"
            else -> null
        }
        return when(key) {
            KEYCODE_F1 -> "help"
            KEYCODE_A -> "add"
            KEYCODE_B -> "fold"
            KEYCODE_F,KEYCODE_0 -> "fit"
            KEYCODE_T -> "tools"
            KEYCODE_F10 -> if(shift) "actions" else null
            KEYCODE_SPACE -> "space"
            KEYCODE_LEFT_BRACKET -> "prev"
            KEYCODE_RIGHT_BRACKET -> "next"
            KEYCODE_ENTER,KEYCODE_NUMPAD_ENTER -> "edit"
            KEYCODE_ESCAPE -> if(shift)"stop" else "clear"
            KEYCODE_FORWARD_DEL,KEYCODE_DEL -> "delete"
            KEYCODE_DPAD_UP -> if(shift)"panUp" else "up"
            KEYCODE_DPAD_DOWN -> if(shift)"panDown" else "down"
            KEYCODE_DPAD_LEFT -> if(shift)"panLeft" else "left"
            KEYCODE_DPAD_RIGHT -> if(shift)"panRight" else "right"
            KEYCODE_EQUALS,KEYCODE_PLUS,KEYCODE_NUMPAD_ADD -> "zoomIn"
            KEYCODE_MINUS,KEYCODE_NUMPAD_SUBTRACT -> "zoomOut"
            else -> null
        }
    }
}

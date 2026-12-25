package com.abrah.nightmare

import java.text.SimpleDateFormat
import java.util.Locale

/** Entries are named for the moment they were saved, such as 20260102-150405-123.json. */
internal fun savedAt(name:String):String = runCatching {
    val date=checkNotNull(SimpleDateFormat("yyyyMMdd-HHmmss",Locale.US).apply{isLenient=false}.parse(name.take(15)))
    SimpleDateFormat("MMM d, h:mm a",Locale.US).format(date)
}.getOrDefault("")

/** The settings worth comparing. Parts that cannot be read are left out. */
internal fun pictureFacts(g:StudioGraph):String {
    val size=runCatching{g.compile().let{"${it.width} × ${it.height}"}}.getOrNull()
    val n=runCatching{g.samplerNode()}.getOrNull()
    return listOfNotNull(size,n?.let{"${it.value("steps")} steps"},n?.let{"CFG ${it.value("cfg")}"},n?.let{"seed ${it.value("seed")}"}).joinToString("  ·  ")
}

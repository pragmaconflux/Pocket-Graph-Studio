package com.abrah.nightmare

/** The text editing limit and the native MOSS token context use different units. */
internal object StudioPrompt {
    const val CHARACTERS=65_536
    const val TOKENS=8192
    const val EXTENDED_AFTER=4096
    const val TOO_LONG="Prompt exceeds 65,536 characters. Shorten the text and try again."
    fun warning(count:Int):String = when {
        count>TOKENS -> "MOSS will cut off tokens beyond 8,192, including any template tokens."
        count>EXTENDED_AFTER -> "Extended context · Higher RAM use and slower generation. If it stops, try fewer tokens or a smaller image."
        else -> ""
    }
}

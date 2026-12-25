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

internal const val TRIGGER_LIMIT=1000

/** The trigger phrase a LoRA file states in its own header, or blank. Most files state none. */
internal fun statedTrigger(file:java.io.File):String =
    (LoraClean.readHeader(file)?.second?.optJSONObject("__metadata__")?.opt("modelspec.trigger_phrase") as? String)
        .orEmpty().trim().takeIf{it.length<=TRIGGER_LIMIT}.orEmpty()

/** Puts LoRA trigger words in front of a prompt. Words found in the prompt or in [regions] are not repeated. */
internal fun withTriggers(prompt:String,triggers:List<String>,regions:String=""):String{
    val added=mutableListOf<String>()
    for(trigger in triggers){
        val phrase=trigger.trim().replace(Regex("\\s+")," ").trim(',',' ')
        // A weighted group such as (red coat, hat:1.2) has to stay in one piece.
        for(part in if('(' in phrase)listOf(phrase) else phrase.split(',').map{it.trim()}){
            if(part.isEmpty())continue
            val whole=Regex("(?<![\\p{L}\\p{N}_])"+Regex.escape(part)+"(?![\\p{L}\\p{N}_])",RegexOption.IGNORE_CASE)
            if((listOf(prompt,regions)+added).none{whole.containsMatchIn(it)})added.add(part)
        }
    }
    return (added+prompt).joinToString(", ")
}

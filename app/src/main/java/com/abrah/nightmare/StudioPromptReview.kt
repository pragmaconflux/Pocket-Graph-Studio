package com.abrah.nightmare

internal fun PromptSheet.subjectColumns():String{
    val subjects=ids.filter{active("s$it")}
    require(subjects.size in 2..4){"Fill in 2–4 active subjects or turn off subject regions in Scene tools."}
    return MossLayout.write(MossLayout.Layout(subjects.mapIndexed{i,id->
        val fields=traits.mapNotNull{(key,label)->
            phrase("s$id.$key").takeIf{it.isNotBlank()}?.let{"$label – $it"}
        }
        require(fields.isNotEmpty()){"Add a description to Subject $id or turn it off."}
        val caption="Subject $id — "+fields.joinToString(", ")
        require(caption.length<=2048){"Shorten Subject $id to use subject regions."}
        MossLayout.Box(caption=caption,x1=i.toDouble()/subjects.size,y1=0.0,
            x2=(i+1.0)/subjects.size,y2=1.0)
    }))
}

internal fun promptReview(p:StudioPlan):List<String> = buildList{
    if(p.negative.isNotBlank() && p.cfg==1.0 && p.subtraction==0.0)
        add("At CFG 1 this negative prompt has no effect. Connect Negative Subtract or raise CFG.")
    if(p.subtraction>0.0)add("Negative embedding subtraction is active at CFG 1. This is an approximation.")
    if(p.cfg>=2.0 && p.speed>0 && p.rescale==0.0)
        add("The four-step LoRA can clip highlights at higher CFG. Try a small rescale value.")
    if(p.cfg>1.0 && p.negative.isNotBlank())add("Using standard negative guidance. Negative Subtract is inactive.")
    val positive=p.positive.lowercase()
    for((a,b) in listOf("close-up" to "full body","close-up" to "head to toe","sunny" to "overcast",
        "nighttime" to "midday","shallow depth of field" to "everything in focus")){
        if(a in positive && b in positive)add("Check framing or lighting · “$a” and “$b” are both present.")
    }
    if(p.cfg>1.0 || p.subtraction>0.0){
        val words=Regex("""[\p{L}\p{N}]+""").findAll(positive).map{it.value}.toSet()
        val overlap=p.negative.lowercase().split(',', '\n').asSequence().map{it.trim()}.filter{
            it.length>=4 && it in words
        }.distinct().take(5).toList()
        if(overlap.isNotEmpty())add("In both prompts · "+overlap.joinToString())
    }
    if(Regex(""":(?:1\.[6-9]|2(?:\.0)?)\)""").containsMatchIn(positive))
        add("Strong field weights can overpower nearby traits. Try 1.1–1.3 for a lighter effect.")
}


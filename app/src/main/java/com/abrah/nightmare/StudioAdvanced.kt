package com.abrah.nightmare

import org.json.JSONObject

// Optional free text, in the same order in the editor and compiled prompt.
internal val subjectBasics = linkedMapOf("age" to "Age", "gender" to "Gender", "race" to "Race")
internal val traits = subjectBasics + linkedMapOf(
    "face" to "Facial features","height" to "Height","body" to "Body type",
    "chest" to "Breast size","butt" to "Butt size","skin" to "Skin","hands" to "Hands","feet" to "Feet",
    "color" to "Hair color","length" to "Hair length","style" to "Hairstyle",
    "headwear" to "Headwear","upper" to "Upper body","lower" to "Lower body")
internal val sharedFields = linkedMapOf("scene" to "Scene and action","environment" to "Environment and setting",
    "light" to "Lighting","camera" to "Camera and lens","mood" to "Mood and photography style","quality" to "Image quality")
// Words describe these better than a photo, so they offer no image. Older workflows that attached one still work.
private val textOnly=setOf("age","gender","race","height","chest","butt","light","camera","mood","quality")
internal fun takesImage(k:String)=k.substringAfter('.') !in textOnly
internal val subjectPattern=Regex("""\bSubject\s+([0-9]+)\b""",RegexOption.IGNORE_CASE)
internal fun sectionOf(k:String)=when(k.substringAfter('.')){
    "age","gender","race" -> k.substringBefore('.')+".basics"
    "face","height","body","chest","butt","skin","hands","feet" -> k.substringBefore('.')+".appearance"
    "color","length","style" -> k.substringBefore('.')+".hair"
    "headwear","upper","lower" -> k.substringBefore('.')+".clothes"
    else -> k
}
// IDs survive removals so a sentence about Subject 3 never silently changes its owner.
internal data class PromptSheet(val data:Map<String,String> = mapOf("ids" to "1")){
    val ids=data.getValue("ids").also{require(it.length<=80)}.let{raw->
        if(raw.isEmpty())emptyList() else raw.split(',').map{it.toInt()}
    }.also{ids->
        require((data["next"]?:"1").toIntOrNull() in 1..10000 && ids.size<=16 && ids.all{it in 1..9999} && ids.distinct()==ids){"Check subject numbers."}
    }
    fun get(k:String)=data[k].orEmpty()
    fun set(k:String,v:String)=PromptSheet(if(k!="ids" && v.isEmpty())data-k else data+(k to v))
    fun json()=JSONObject(data).toString()
    fun active(k:String)=listOf(k,k.substringBefore('.'),sectionOf(k)).none{get("off:$it")=="1"}
    fun targets()=buildMap<String,String>{
        for(i in ids){
            put("s$i","Subject $i")
            for((k,label) in traits){
                if(k=="color")put("s$i.hair","Subject $i · Hair")
                if(k=="headwear")put("s$i.clothes","Subject $i · Clothing")
                put("s$i.$k","Subject $i · $label")
            }
        }
        putAll(sharedFields)
    }
    fun subject(i:Int)=data.filterKeys{it.substringAfter(':').startsWith("s$i.")}.mapKeys{it.key.replace("s$i.","")}
    fun applySubject(i:Int,values:Map<String,String>):PromptSheet{
        val clean=data.filterKeys{!it.substringAfter(':').startsWith("s$i.")}
        val mapped=values.mapKeys{(k,_)->k.substringBefore(':',"").let{a->(if(a.isEmpty())"" else "$a:")+"s$i."+k.substringAfter(':')}}
        return PromptSheet(clean+mapped)
    }
    // Keep existing IDs stable. Older workflows may have a stale "next" counter.
    private val nextSubjectId get()=(ids.maxOrNull() ?: 0)+1
    val canAdd get()=ids.size<16 && nextSubjectId<=9999
    private fun withIds(updated:List<Int>)=PromptSheet((data-"next")+("ids" to updated.joinToString(",")))
    fun add(copyFrom:Int?=null):PromptSheet{
        require(canAdd){"Reached the subject limit."}
        val newId=nextSubjectId
        val sheet=withIds(ids+newId)
        return if(copyFrom==null)sheet else sheet.applySubject(newId,subject(copyFrom))
    }
    fun remove(i:Int):PromptSheet{
        val clean=applySubject(i,emptyMap()).set("off:s$i","")
        return clean.withIds(ids-i)
    }
    fun phrase(k:String):String{
            if(!active(k))return ""
            val v=get(k).trim()
            val w=get("w:$k").ifEmpty{"1"}.toDoubleOrNull()
            require(w!=null && w in .1..2.0){"Select a weight between 0.1 and 2."}
            return if(v.isEmpty()||w==1.0)v else "($v:$w)"
        }
    fun compile(labels:List<Pair<Int,String>>):String{
        val lines=mutableListOf<String>()
        val descriptions=mutableMapOf<Int,String>()
        for(i in ids.filter{active("s$it")}){
            val fields=traits.mapNotNull{(key,title)->
                val value=phrase("s$i.$key")
                if(value.isEmpty())null else "${title.lowercase()} – $value"
            }
            if(fields.isNotEmpty()){
                val desc=fields.joinToString(", ")
                descriptions[i]=desc
                lines.add("Subject $i — $desc")
            }
        }
        for((key,_) in sharedFields){
            var text=phrase(key)
            if(key=="scene"){
                var budget=StudioPrompt.CHARACTERS-text.length
                text=subjectPattern.replace(text){m->
                    val id=m.groupValues[1].toIntOrNull()
                    require(id!=null && id in ids && active("s$id")){"${m.value} is missing or off. Edit Scene and action."}
                    val desc=descriptions[id]
                    if(get("expand")=="1" && desc!=null){
                        budget-=desc.length+6
                        require(budget>=0){StudioPrompt.TOO_LONG}
                        "${m.value} [$desc]"
                    }else m.value
                }
            }
            if(text.isNotBlank())lines.add(text)
        }
        val names=targets()
        for((i,key) in labels)lines.add("Use image $i for ${names.getValue(key)} only.")
        return lines.joinToString("\n").also{require(it.length<=StudioPrompt.CHARACTERS){StudioPrompt.TOO_LONG}}
    }
    companion object{
        fun read(raw:String):PromptSheet{
            if(raw.isBlank())return PromptSheet()
            require(raw.length<=131072){"Shorten the advanced prompt."}
            val o=JSONObject(raw)
            return PromptSheet(o.keys().asSequence().associateWith{o.getString(it)})
        }
    }
}

internal data class AttachedReference(val node:StudioNode,val slot:Int)
/** The Image Reference node and image slot for one field. Reuses the field's own node, then an empty one, before adding another. */
internal fun StudioGraph.attachReference(n:StudioNode,key:String):AttachedReference{
    val slot=referencePorts.indices.firstOrNull{n.params["target$it"]==key && referencePorts[it] in n.ins}
        ?:referencePorts.indices.firstOrNull{referencePorts[it] !in n.ins}
        ?:referencePorts.indices.firstOrNull{i->index[n.ins[referencePorts[i]]]?.let{
            it.kind==StudioType.REFERENCE && it.value("photo").isBlank() && it.value("locked")!="on"
        }==true}
    require(slot!=null){"All three images are in use. Disconnect one first."}
    val old=index[n.ins[referencePorts[slot]]]
    require(old?.params?.get("locked")!="on"){"Unlock the reference before replacing it."}
    val reusable=old?.takeIf{it.kind==StudioType.REFERENCE &&
        nodes.filter{it.id!=n.id}.none{other->it.id in other.ins.values} && n.ins.values.count{v->v==it.id}==1}
    return AttachedReference(reusable?:add(StudioType.REFERENCE,
        ((nodes.minOfOrNull{it.x}?:0f)-340f).coerceAtLeast(-49999f),n.y).nodes.last(),slot)
}

internal data class SubjectRemoval(val draft:StudioNode,val disconnected:Set<Int>,val optional:Set<Int>,val mentions:Boolean)

// Only detach ports owned by this exact subject. Direct, unused Image Reference
// cards can be removed explicitly. Never follow a reroute or delete a shared source.
internal fun StudioGraph.planSubjectRemoval(draft:StudioNode,id:Int):SubjectRemoval{
    val sheet=requireNotNull(draft.sheet)
    require(id in sheet.ids)
    val next=sheet.remove(id)
    val fallback=next.ids.firstOrNull()?.let{"s$it"}?:"environment"
    var links=draft.ins
    var fields=draft.params+("builder" to next.json())
    val detached=mutableSetOf<Int>()
    for((slot,port) in referencePorts.withIndex()){
        val key="target$slot"
        if(fields[key]?.substringBefore('.')!="s$id")continue
        links[port]?.let{detached.add(it)}
        links=links-port
        fields=fields+(key to fallback)
    }
    val eligible=detached.filterTo(mutableSetOf()){ref->
        index[ref]?.kind==StudioType.REFERENCE && ref !in links.values &&
            nodes.none{it.id!=draft.id && ref in it.ins.values}
    }
    val mentions=subjectPattern.findAll(sheet.get("scene")).any{it.groupValues[1].toIntOrNull()==id}
    return SubjectRemoval(draft.copy(params=fields,ins=links),detached,eligible,mentions)
}

internal fun PromptSheet.clearMissingMentions()=set("scene",subjectPattern.replace(get("scene")){m->
    if(m.groupValues[1].toIntOrNull() in ids)m.value else ""
}.trim())

// Recheck the complete edited graph at Apply. Cancel never changes the graph.
internal fun StudioGraph.dropUnusedReferences(ids:Set<Int>):StudioGraph{
    if(ids.isEmpty())return this
    val used=nodes.flatMapTo(mutableSetOf()){it.ins.values}
    return StudioGraph(nodes.filterNot{it.kind==StudioType.REFERENCE && it.id in ids && it.id !in used})
}

internal data class CompiledAdvanced(val text:String,val images:List<StudioNode>)
internal fun StudioGraph.resolveAdvanced(n:StudioNode):CompiledAdvanced {
    val sheet=PromptSheet.read(n.value("builder"))
    val refs=mutableListOf<StudioNode>()
    val labels=mutableListOf<Pair<Int,String>>()
    for((i,port) in referencePorts.withIndex()){
        val src=index[n.ins[port]]?:continue
        if(src.kind==StudioType.REFERENCE && src.bypassed)continue
        val key=n.value("target$i")
        require(key in sheet.targets()){"Pick a target for image socket ${i+1} in Advanced Prompt #${n.id}."}
        if(!sheet.active(key))continue
        require(src.kind in listOf(StudioType.REFERENCE,StudioType.PHOTO)){"Wire Image Reference or Load Image to $port."}
        if(src.kind==StudioType.REFERENCE){
            validateReference(src.params)
            if(src.value("influence").toFloat()==0f || src.value("photo").isBlank())continue
        }
        require(src.value("photo").matches(Regex("[0-9a-f]{64}"))){"Choose an image on #${src.id}."}
        if(refs.none{it.id==src.id})refs.add(src)
        labels.add((refs.indexOfFirst{it.id==src.id}+1) to key)
    }
    val hints=refs.mapIndexedNotNull{i,ref->
        if(ref.params["preserveRef"]=="on")"Preserve the requested details of image ${i+1}." else null
    }
    val text=(listOf(sheet.compile(labels))+hints).joinToString("\n")
    require(text.length<=StudioPrompt.CHARACTERS){StudioPrompt.TOO_LONG}
    return CompiledAdvanced(text,refs)
}

internal fun cropBounds(v:String):List<Int>{
    val a=v.split(',').map{it.toInt()}
    require(a.size==4 && a.all{it in 0..100} && a[2]-a[0]>=5 && a[3]-a[1]>=5){"Reset the reference crop."}
    return a
}
internal fun validateReference(p:Map<String,String>){
    cropBounds(p.getValue("crop"))
    StudioGraph.validateField("influence",p.getValue("influence"))
    val mask=p.getValue("isolate")
    require(mask.length<=30000 && mask.all{it in "0123456789-,;RO"}){"Clear and repaint the reference mask."}
    require(p.getValue("photo").isBlank() || p.getValue("photo").matches(Regex("[0-9a-f]{64}"))){"Select a local reference image."}
}

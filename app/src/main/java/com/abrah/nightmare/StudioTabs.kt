package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject

/** One open workflow. [saved] is the copy it was last saved or loaded as, or null when there is none. */
internal data class WorkTab(
    val id:Int,
    val graph:StudioGraph,
    val saved:StudioGraph?,
    val name:String,
    /** True while [name] is a workflow in the on-phone library. */
    val library:Boolean=false,
    val undo:List<StudioGraph> =emptyList(),
    val redo:List<StudioGraph> =emptyList(),
) {
    val dirty get()=graph!=saved
}

internal object StudioTabs {
    const val LIMIT=8
    const val BLANK="Untitled"
    const val FULL="Eight workflows are open. Close a tab first."

    fun label(raw:String)=raw.filterNot{it.isISOControl()}.trim().take(64).ifBlank{BLANK}

    /** Library names are unique already. Other tabs get a number when the name is taken. */
    fun unique(raw:String,taken:Collection<String>):String{
        val name=label(raw)
        return if(name !in taken)name else generateSequence(2){it+1}.map{"$name $it"}.first{it !in taken}
    }

    /** An untouched starter tab gives way to the workflow being opened. */
    fun unused(t:WorkTab)=!t.library && t.undo.isEmpty() && t.redo.isEmpty() && t.graph==StudioGraph.starter()

    /** Where an opened workflow goes: the active tab, a new one at the end, or -1 when all are taken. */
    fun place(tabs:List<WorkTab>,active:Int)=when{
        tabs.getOrNull(active)?.let(::unused)==true->active
        tabs.size<LIMIT->tabs.size
        else->-1
    }

    /** The tab to show after closing [closing]. [count] is the number of tabs before it closes. */
    fun afterClose(count:Int,active:Int,closing:Int)=
        (if(closing<active)active-1 else active).coerceIn(0,maxOf(0,count-2))

    private fun detach(t:WorkTab,others:List<WorkTab>)=
        t.copy(library=false,saved=null,name=unique(t.name,others.map{it.name}))

    /** Tab [id] now holds [name]. Another tab showing the replaced copy becomes an unsaved workflow. */
    fun saved(tabs:List<WorkTab>,id:Int,name:String,graph:StudioGraph):List<WorkTab>{
        val claimed=tabs.map{if(it.id==id)it.copy(name=name,library=true,saved=graph) else it}
        return claimed.map{if(it.id!=id && it.library && it.name==name)detach(it,claimed) else it}
    }
    fun renamed(tabs:List<WorkTab>,from:String,to:String)=
        tabs.map{if(it.library && it.name==from)it.copy(name=to) else it}
    fun deleted(tabs:List<WorkTab>,name:String)=
        tabs.map{if(it.library && it.name==name)it.copy(library=false,saved=null) else it}

    fun write(tabs:List<WorkTab>,active:Int)=JSONObject().put("current",active)
        .put("graphs",JSONArray(tabs.map{it.graph.json()}))
        .put("dirty",JSONArray(tabs.map{it.dirty}))
        .put("names",JSONArray(tabs.map{it.name}))
        .put("library",JSONArray(tabs.map{it.library})).toString()

    /** Files from before 0.8.9 have no names. */
    fun read(text:String):Pair<List<WorkTab>,Int>{
        val state=JSONObject(text)
        val list=state.getJSONArray("graphs")
        require(list.length() in 1..LIMIT)
        val active=state.getInt("current")
        require(active in 0 until list.length())
        val flags=state.getJSONArray("dirty")
        val names=state.optJSONArray("names")
        val library=state.optJSONArray("library")
        val tabs=mutableListOf<WorkTab>()
        for(i in 0 until list.length()){
            val g=StudioGraph.read(list.getString(i))
            val stored=library?.optBoolean(i)==true
            val name=names?.optString(i).orEmpty()
            tabs+=WorkTab(i+1,g,g.takeUnless{flags.optBoolean(i,true)},
                if(stored)name else unique(name,tabs.map{it.name}),stored)
        }
        return tabs to active
    }
}

/** What an image is called in the gallery and in its file name. */
internal object ImageTitle {
    const val LIMIT=48
    const val HELP="Use 1–48 letters, numbers, spaces or _ - . , ' ! & ( ) in the image title."
    fun valid(s:String)=s.length in 1..LIMIT && s.any{it.isLetterOrDigit()} && !s.startsWith(".") &&
        s.all{it.isLetterOrDigit() || it in " _-.,'!&()"}

    private val stamp=Regex("""-\d{8}-\d{6}(?: ?\(\d+\))?\.png$""")
    fun file(title:String)=title.map{if(it.isLetterOrDigit() || it in "._-")it else '_'}.joinToString("")
    /** Keeps the date and time from the current file name. */
    fun renamed(current:String,title:String)=file(title)+(stamp.find(current)?.value?.replace(Regex(""" ?\(\d+\)"""),"") ?: ".png")
}

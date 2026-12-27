package com.abrah.nightmare

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray

// Separate from diagnostics, workflow metadata and prompt fragments.
internal object StudioHistory {
    private fun store(c:Context)=c.getSharedPreferences("studio-history",Context.MODE_PRIVATE)
    fun enabled(c:Context)=store(c).getBoolean("enabled",false)
    @Synchronized fun enable(c:Context,on:Boolean){
        val editor=store(c).edit().putBoolean("enabled",on)
        if(!on)editor.remove("recent")
        editor.apply()
    }
    fun read(c:Context,key:String):List<String>{
        val data=runCatching{JSONArray(store(c).getString(key,"[]"))}.getOrNull()?:return emptyList()
        return List(minOf(20,data.length())){data.optString(it)}
    }
    private fun save(c:Context,key:String,items:List<String>){
        var size=0
        val recent=items.distinct().take(20).takeWhile{size+=it.length;size<=300000}
        store(c).edit().putString(key,JSONArray(recent).toString()).apply()
    }
    @Synchronized fun record(c:Context,vararg prompts:String){
        if(enabled(c))save(c,"recent",prompts.filter{it.isNotBlank()}+read(c,"recent"))
    }
    fun star(c:Context,text:String){
        val old=read(c,"stars")
        if(text in old)save(c,"stars",old-text)
        else if(text.isNotBlank() && old.size<20 && old.sumOf{it.length}+text.length<=300000)save(c,"stars",listOf(text)+old)
    }
}

@Composable internal fun PromptHistory(text:String,choose:(String)->Unit){
    val c=LocalContext.current
    var tick by remember{mutableIntStateOf(0)}
    val enabled=remember(tick){StudioHistory.enabled(c)}
    val stars=remember(tick){StudioHistory.read(c,"stars")}
    val full=stars.size>=20 || stars.sumOf{it.length}+text.length>300000
    Toggle("Keep recent prompts",enabled,"Stored on this device. Turning this off clears recents."){StudioHistory.enable(c,it);tick++}
    Tool(if(text in stars)"★ Remove favorite" else if(full)"Favorites full · remove one first" else "☆ Favorite current prompt",
        enabled=text.isNotBlank() && (!full||text in stars)){StudioHistory.star(c,text);tick++}
    val recents=remember(tick){StudioHistory.read(c,"recent")}
    val entries=(stars+recents).distinct()
    if(entries.isEmpty())Note("No saved prompts yet.")
    Column(Modifier.fillMaxWidth().heightIn(max=260.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
        for(entry in entries){
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                Surface(onClick={choose(entry)},modifier=Modifier.weight(1f).heightIn(min=40.dp),color=androidx.compose.ui.graphics.Color(0xff16171a),
                    shape=androidx.compose.foundation.shape.RoundedCornerShape(10.dp)){
                    Text(entry.take(152),Modifier.padding(horizontal=10.dp,vertical=8.dp),maxLines=3,fontSize=13.sp,lineHeight=17.sp)
                }
                if(entry in stars)Tool("Unstar"){StudioHistory.star(c,entry);tick++}
            }
        }
    }
}

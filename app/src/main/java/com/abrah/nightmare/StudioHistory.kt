package com.abrah.nightmare

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
    var show by remember{mutableStateOf(false)}
    var tick by remember{mutableIntStateOf(0)}
    TextButton(onClick={show=!show}){Text(if(show)"Hide saved prompts" else "History & favorites")}
    if(!show)return
    val enabled=remember(tick){StudioHistory.enabled(c)}
    val stars=remember(tick){StudioHistory.read(c,"stars")}
    Row{
        Checkbox(enabled,{StudioHistory.enable(c,it);tick++})
        Text("Keep recent prompts on this device. Turning this off clears recents.",Modifier.padding(top=8.dp))
    }
    val full=stars.size>=20 || stars.sumOf{it.length}+text.length>300000
    TextButton(enabled=text.isNotBlank() && (!full||text in stars),onClick={StudioHistory.star(c,text);tick++}){
        Text(if(text in stars)"★ Remove favorite" else if(full)"Favorites full · remove one first" else "☆ Favorite current prompt")
    }
    val recents=remember(tick){StudioHistory.read(c,"recent")}
    Column(Modifier.fillMaxWidth().heightIn(max=260.dp).verticalScroll(rememberScrollState())){
        for(entry in (stars+recents).distinct()){
            Row{
                TextButton(onClick={choose(entry);show=false},modifier=Modifier.weight(1f)){Text(entry.take(152),maxLines=3)}
                if(entry in stars)TextButton(onClick={StudioHistory.star(c,entry);tick++}){Text("Unstar")}
            }
        }
    }
}

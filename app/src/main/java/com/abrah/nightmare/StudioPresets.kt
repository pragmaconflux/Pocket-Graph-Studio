package com.abrah.nightmare

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun PromptPresets(text:String, applyText:(String)->Unit) {
    val ctx=LocalContext.current
    val prefs=remember { ctx.getSharedPreferences("studio-prompt-presets",0) }
    var open by remember { mutableStateOf(false) }
    var names by remember { mutableStateOf(prefs.all.keys.sorted()) }
    var name by remember { mutableStateOf("") }
    var delete by remember { mutableStateOf<String?>(null) }
    Tool("Presets"){open=true}
    if(!open)return
    val key=name.trim()
    AlertDialog(onDismissRequest={open=false},title={ Text("Prompt presets") },text={Tight{
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Note("Save this text on the phone, or load a preset into the editor. Tap Apply to update the node.")
            OutlinedTextField(name,{name=it.take(48)},Modifier.fillMaxWidth(),singleLine=true,label={Text("New preset name")})
            Tool("Save current text",on=true,enabled=text.isNotBlank() && key.isNotEmpty() && key !in names && names.size<60){
                prefs.edit().putString(key,text).apply()
                names=(names+key).sorted()
                name=""
            }
            for(item in names) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Tool(item,Modifier.weight(1f)){
                        applyText(prefs.getString(item,null) ?: text)
                        open=false
                    }
                    Tool(if(delete==item)"Confirm" else "Delete"){
                        if(delete==item) {
                            prefs.edit().remove(item).apply()
                            names=names-item
                            delete=null
                        } else delete=item
                    }
                }
            }
        }
    }},confirmButton={TextButton(onClick={open=false}){Text("Close")}})
}

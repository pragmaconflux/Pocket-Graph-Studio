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
    OutlinedButton(onClick={open=true}) { Text("Prompt presets") }
    if(!open)return
    val key=name.trim()
    AlertDialog(onDismissRequest={open=false},title={ Text("Prompt presets") },text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text("Save this text on the phone, or load a preset into the editor. Tap Apply to update the node.")
            OutlinedTextField(name,{name=it.take(48)},singleLine=true,label={Text("New preset name")})
            Button(enabled=text.isNotBlank() && key.isNotEmpty() && key !in names && names.size<60,onClick={
                prefs.edit().putString(key,text).apply()
                names=(names+key).sorted()
                name=""
            }) { Text("Save current text") }
            for(item in names) {
                Row(Modifier.fillMaxWidth()) {
                    TextButton(modifier=Modifier.weight(1f),onClick={
                        applyText(prefs.getString(item,null) ?: text)
                        open=false
                    }) { Text(item) }
                    TextButton(onClick={
                        if(delete==item) {
                            prefs.edit().remove(item).apply()
                            names=names-item
                            delete=null
                        } else delete=item
                    }) { Text(if(delete==item)"Confirm" else "Delete") }
                }
            }
        }
    },confirmButton={TextButton(onClick={open=false}){Text("Close")}})
}

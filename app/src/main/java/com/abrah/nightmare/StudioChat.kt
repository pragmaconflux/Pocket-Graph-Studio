package com.abrah.nightmare

import android.content.Context
import android.util.AtomicFile
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File

internal object PocketChatNative {
    init { System.loadLibrary("pocketchat") }
    @Volatile var sink:((ByteArray)->Boolean)?=null
    @Suppress("unused") fun receive(bytes:ByteArray)=sink?.invoke(bytes)?:false
    external fun generate(fd:Int,prompt:ByteArray,context:Int,threads:Int,temp:Float):Int
    external fun stop()
}

internal object ChatFormat{
    private fun clean(s:String)=s.replace("<|","< |").replace("<think>","").replace("</think>","")
    fun prompt(system:String,history:List<Pair<String,String>>,question:String,think:Boolean)=buildString{
        fun turn(role:String,text:String){append("<|im_start|>$role\n"+clean(text)+"<|im_end|>\n")}
        if(system.isNotBlank())turn("system",system)
        history.forEach{(q,a)->turn("user",q);turn("assistant",a)}
        turn("user",question)
        append("<|im_start|>assistant\n<think>\n")
        if(!think)append("\n</think>\n\n")
    }
    fun answer(raw:String,think:Boolean):String{
        if(think && "</think>" !in raw)return ""
        return raw.substringAfterLast("</think>").substringBefore("<think>").substringBefore("<|im_").trim()
    }
}

internal class StudioChat(private val c:Context,private val scope:CoroutineScope,
                          private val exclusive:suspend (()->Unit)->Unit){
    private val history=AtomicFile(File(c.noBackupFilesDir,"huihui.json"))
    var turns by mutableStateOf(runCatching{
        val a=JSONArray(history.openRead().bufferedReader().use{it.readText()})
        List(a.length()){i->a.getJSONArray(i).let{it.getString(0) to it.getString(1)}}
    }.getOrDefault(emptyList()))
        private set
    var question by mutableStateOf("")
    var system by mutableStateOf("You help write concise visual prompts for image generation. Return only the requested text, without headings.")
    var think by mutableStateOf(false)
    var temperature by mutableStateOf("0.7")
    var context by mutableStateOf("2048")
    var running by mutableStateOf(false)
    var status by mutableStateOf("")
    var answer by mutableStateOf("")
    @Volatile private var cancelled=false
    @Volatile private var nativeReady=false
    fun cancel(){
        cancelled=true
        if(nativeReady)PocketChatNative.stop()
    }
    fun clear(){if(!running){history.delete();turns=emptyList();answer="";question="";status=""}}
    fun send(completion:String?=null,videoSeconds:String?=null,accept:((String)->Unit)?=null){
        val q=completion?.takeLast(900)?:question.trim()
        if(running || q.isBlank())return
        val limit=context.toInt()
        val thinking=completion==null && think
        val past=if(completion==null)turns else emptyList()
        val systemText=if(completion==null)system else if(videoSeconds!=null)
            "Add one concise direction for a single $videoSeconds second video shot. Describe concrete motion, camera, light and one matching sound. Preserve the subjects, intent and language. No extra dialogue or new characters. Return only the added direction on one line."
        else
            "Continue this image prompt with one new short visual phrase in the same language. Match the existing intent. Only return the additional words."
        val temp=temperature.toFloat()
        running=true;cancelled=false;answer="";status="Opening local Huihui encoder…"
        scope.launch{
            try{
                val file=StudioFiles(c).chatModel()
                var response=""
                var clipped=false
                exclusive{
                    check(StudioStats.read(c).mb>=1800){"Free more RAM before starting chat."}
                    StudioFiles.openWeight(c,file).use{fd->
                        if(cancelled)return@use
                        val tokens=ByteArrayOutputStream()
                        var last=0L
                        try{
                            PocketChatNative.sink={bytes->
                                tokens.write(bytes)
                                val now=android.os.SystemClock.elapsedRealtime()
                                if(now-last>=90){
                                    last=now
                                    val partial=ChatFormat.answer(tokens.toString("UTF-8"),thinking)
                                    status=if(partial.isEmpty() && thinking)"Thinking…" else "Writing…"
                                    if(completion==null)answer=partial
                                }
                                !cancelled
                            }
                            nativeReady=true
                            if(cancelled)return@use
                            val prompt=ChatFormat.prompt(systemText,past.takeLast(3),q,thinking)
                            val result=PocketChatNative.generate(fd.fd,prompt.toByteArray(),limit,EngineTuning.threads(c),temp)
                            if(cancelled)return@use
                            check(result>=0){when(result){
                                -1->"Could not open Huihui. Try a private import."
                                -2->"Context full. Clear history, shorten your message or raise the context limit."
                                -3->"Cannot allocate chat memory. Try 1024 tokens."
                                else->"Local decoding stopped. Try a shorter prompt."
                            }}
                            clipped=result==1
                            response=ChatFormat.answer(tokens.toString("UTF-8"),thinking)
                        }finally{nativeReady=false;PocketChatNative.sink=null}
                    }
                }
                answer=""
                if(cancelled)status="Stopped · model released"
                else if(response.isBlank())status="No answer. Turn off thinking or increase context."
                else if(accept!=null){
                    val phrase=response.removePrefix(q).trim().trimStart(',', ' ').lineSequence().first().take(280)
                    status=if(phrase.isBlank())"No additional words suggested." else "Suggestion ready"
                    accept(phrase)
                }else{
                    turns=(past+(q to response)).takeLast(20)
                    question=""
                    status=if(clipped)"Token limit reached · model released" else "Model released"
                    val data=JSONArray().apply{turns.forEach{put(JSONArray(listOf(it.first,it.second)))}}.toString()
                    withContext(Dispatchers.IO){
                        val stream=history.startWrite()
                        try{stream.write(data.toByteArray());history.finishWrite(stream)}
                        catch(t:Throwable){history.failWrite(stream);throw t}
                    }
                }
            }catch(e:OutOfMemoryError){status="Not enough RAM for chat. Try 1024 tokens and close other apps."}
            catch(e:LinkageError){status="This APK is missing a compatible chat runtime."}
            catch(e:Exception){status=if(cancelled)"Stopped" else e.message?:"Chat unavailable"}
            finally{running=false;answer=""}
        }
    }
}

@Composable internal fun ChatPanel(vm:StudioEngine){
    val chat=vm.chat
    val enabled=!chat.running && !vm.busy && !vm.releasing && !vm.importing
    Note("Huihui Qwen3.5 9B · offline CPU. Import or link Huihui under Models. The last 20 exchanges stay on this device. Each reply uses up to three previous exchanges.")
    var settings by remember{mutableStateOf(false)}
    Tools{
        Tool("Settings",on=settings){settings=!settings}
        Tool("Clear chat",enabled=enabled){chat.clear()}
    }
    if(settings){
        OutlinedTextField(chat.system,{chat.system=it.take(4096)},Modifier.fillMaxWidth(),enabled=enabled,label={Text("System prompt")})
        StudioChoice("Context",chat.context,listOf("1024","2048","4096")){if(enabled)chat.context=it}
        StudioChoice("Temperature",chat.temperature,listOf("0","0.3","0.7","1.0")){if(enabled)chat.temperature=it}
        Toggle("Thinking",chat.think,"Uses part of the reply budget.",enabled){chat.think=it}
    }
    var earlier by remember{mutableStateOf(false)}
    if(chat.turns.size>1)Tool(if(earlier)"Hide earlier messages" else "Earlier messages"){earlier=!earlier}
    for((q,a) in chat.turns.takeLast(if(earlier)20 else 1)){
        Note("You · "+q)
        SelectionContainer{Text(a)}
    }
    if(chat.status.isNotEmpty())Note(chat.status)
    if(chat.answer.isNotEmpty())SelectionContainer{Text(chat.answer)}
    OutlinedTextField(chat.question,{chat.question=it.take(8192)},Modifier.fillMaxWidth(),enabled=enabled,
        minLines=2,maxLines=6,label={Text("Ask Huihui")})
    Tools{
        if(chat.running)Tool("Stop"){chat.cancel()}
        else Tool("Send",on=true,enabled=enabled && chat.question.isNotBlank()){chat.send()}
    }
    if(chat.turns.isEmpty() || !enabled)return
    val targets=buildMap<String,Pair<StudioNode,String>>{
        for(n in vm.graph.nodes){
            if(n.kind==StudioType.TEXT)put("#"+n.id+" · Normal Prompt",n to "text")
            if(n.kind==StudioType.ADVANCED)n.sheet?.targets()?.forEach{(key,label)->
                if(key in sharedFields || key.substringAfter('.') in traits)put("#"+n.id+" · "+label,n to key)
            }
        }
    }
    if(targets.isEmpty())return
    var field by remember(vm.graph){mutableStateOf(targets.keys.firstOrNull{it.endsWith("Scene and action")}?:targets.keys.first())}
    StudioChoice("Replace field",field,targets.keys.toList()){field=it}
    val (node,key)=targets.getValue(field)
    val value=chat.turns.last().second
    fun useReply(run:Boolean){
        runCatching{
            val pair=if(key=="text")"text" to value else "builder" to requireNotNull(node.sheet).set(key,value).json()
            StudioGraph.validateField(pair.first,pair.second)
            val updated=vm.graph.replace(node.copy(params=node.params+pair))
            if(run)updated.pipeline()
            vm.change(updated);vm.panel=""
            if(run)vm.submit()
        }.onFailure{chat.status=it.message?:"Could not update this field."}
    }
    Tools{Tool("Apply reply"){useReply(false)};Tool("Apply & generate"){useReply(true)}}
}


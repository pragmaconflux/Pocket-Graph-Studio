package com.abrah.nightmare

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.system.Os
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject

class StudioActivity : ComponentActivity() {
    var graphKeys: ((android.view.KeyEvent) -> Boolean)? = null
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (hasWindowFocus() && currentFocus !is android.widget.EditText && graphKeys?.invoke(event)==true) return true
        return super.dispatchKeyEvent(event)
    }
    private var activeStudio:StudioEngine?=null
    override fun onTrimMemory(level:Int){
        super.onTrimMemory(level)
        activeStudio?.trimCache()
    }
    override fun onStart() { super.onStart(); BackendIdle.visible() }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) BackendIdle.hidden() }
    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) BackendIdle.exited("Studio closed")
        super.onDestroy()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CrashReport.installHandler(this)
        Lab.attach(this)
        DitRoute.load(this)
        SelectedModel.load(this)
        DeviceProbe.loadHmxVerdict(this)
        com.abrah.nightmare.canvas.RunProgress.load(this)
        UpscalerCatalog.refresh(this)
        ModelCatalog.refreshInstalled(this)
        MaskDefaults.load(this)
        Prefs.load(this)
        DitEngine.refresh(this)
        setContent {
            val setup: PocketSetup = viewModel()
            if (!setup.canvas) PocketInstaller(setup)
            else {
                val engine=viewModel<StudioEngine>()
                androidx.compose.runtime.SideEffect{activeStudio=engine}
                StudioScreen(setup,engine,this@StudioActivity)
            }
        }
    }
}

internal class StudioEngine(private val app: Application) : AndroidViewModel(app) {
    companion object {
        // The engine has one native render at a time. Set only for a submitted snapshot.
        @Volatile var speed = 1.0
            private set
    }
    private val draft = File(app.filesDir, "studio.json")
    private val backup = File(app.filesDir,"studio.previous.json")
    private val marker = File(app.filesDir,"studio-render.pending")
    private val queueText = MossQueueText(File(app.cacheDir,"studio-native"))
    internal var benchmarkFixedSizeText = false
    internal var benchmarkAdjacentTextOnly = false
    internal var benchmarkFixedGuidanceText = false
    private fun recover() = StudioJobs.recover(draft,backup)
    private val prefs = app.getSharedPreferences("studio",0)
    val recovery=StudioRecovery(app)
    var canResume by mutableStateOf(recovery.available())
    private var pendingResume:StudioGraph?=null
    override fun onCleared(){stopImageTest=true;trimCache();chat.cancel();super.onCleared()}
    val chat=StudioChat(app,viewModelScope){job->exclusive { job() }}
    val stream by lazy {
        StreamCore(app, viewModelScope, { ops }) { task ->
            exclusive {
                stageCache.clear()
                task()
            }
        }
    }
    private suspend fun exclusive(job: suspend () -> Unit){
        check(!busy && !importing && !releasing && !LabEdit.running && !LabShared.working.get()){"Wait for the active job."}
        baseImageCache.clear()
        releasing=true
        try{
            withContext(Dispatchers.IO){
                check(RunLock.tryAcquire("studio-local")){"Another engine is running."}
                try{
                    synchronized(BackendIdle){
                        check(!BackendIdle.inUse()){"Another engine is running."}
                        BackendProcess.stop()
                        clearAlternate()
                        if(opsHolder.isInitialized()){ops.dropNodeCache();ops.images.clear()}
                    }
                    job()
                }finally{RunLock.release("studio-local")}
            }
        }finally{releasing=false}
    }
    var calibration by mutableStateOf(prefs.getString("calibration","").orEmpty())
    var trialReport by mutableStateOf(prefs.getString("trialReport","").orEmpty())
    private var probeJobs=emptyList<StudioGraph>()
    @Volatile internal var samplingProfile: MossSamplingProfile? = null
    fun probeEngine(){
        if(busy || importing || releasing)return
        val seed=kotlin.random.Random.nextInt(1,Int.MAX_VALUE-1)
        val jobs=probeGraphs(seed)
        probeJobs=jobs
        submit(jobs)
        if(busy){
            trialReport="512 px MOSS · two seeds"
            panel=""
        }else probeJobs=emptyList()
    }
    fun benchmarkEngine(edge:Int=1024,resize:Boolean=false,alternate:Boolean=false,guidance:Boolean=false)=viewModelScope.launch{
        try{
            exclusive { /* discard previous images and restart once before timing */ }
            val jobs=probeSeries(170593567,edge,resize,alternate,guidance)
            trialReport=if(guidance)"MOSS 512 guidance 1.25 / 1.50 / 1.75" else if(alternate)"MOSS 512 brass / silver / brass" else if(resize)"MOSS size change 512 / 1024 / 512" else if(edge==512)"512 px · cold / warm" else "1024 px · cold / warm / changed prompt"
            probeJobs=jobs
            submit(jobs)
            if(busy)panel="" else probeJobs=emptyList()
        }catch(e:Exception){notice=e.message}
    }
    fun setRetention(enabled:Boolean)=viewModelScope.launch{
        try{
            exclusive{prefs.edit().putBoolean("keepMoss81",enabled).apply()}
        }catch(e:Exception){notice=e.message}
    }
    var testingImages by mutableStateOf(false)
        private set
    var imageProgress by mutableStateOf("")
        private set
    @Volatile private var stopImageTest=false
    fun cancelImageTest(){stopImageTest=true;imageProgress="Stopping after the current call…"}
    fun benchmarkImages()=viewModelScope.launch{
        if(testingImages || busy || importing || releasing)return@launch
        stopImageTest=false
        testingImages=true
        imageProgress="Preparing image models…"
        try{
            exclusive{StudioHardware.benchmark(app,{stopImageTest}){imageProgress=it}}
            imageProgress="Image benchmark complete"
        }catch(e:Exception){
            imageProgress=when{
                stopImageTest->"Stopped. Completed measurements are saved."
                !StudioHardware.ready(app)->"Let the device cool or free some RAM before testing."
                else->"Benchmark stopped · "+e.javaClass.simpleName
            }
        }catch(e:OutOfMemoryError){imageProgress="Insufficient RAM. Try smaller tiles."}
        finally{testingImages=false}
    }
    fun calibrate()=viewModelScope.launch{
        try{exclusive{calibration=StudioCalibration.run(app){calibration=it}}}
        catch(e:Exception){calibration="Calibration stopped · "+if(e.message?.startsWith("Device is hot")==true)e.message else e.javaClass.simpleName}
        catch(e:OutOfMemoryError){calibration="Calibration ran out of RAM. Use smaller tiles."}
    }
    fun discardRecovery(){
        if(busy)return
        recovery.clear();canResume=false
    }
    fun resumeSaved(){
        if(busy || releasing || importing)return
        val job=runCatching{recovery.read(false).graph}.getOrElse{notice="Cannot read recovery file.";return}
        pendingResume=job
        submit(listOf(job))
        if(!busy)pendingResume=null else panel=""
    }
    private fun stageMarker(stage:String){
        runCatching{marker.writeText(stage.take(96))}
        stats(stage)
    }
    private val power by lazy{app.getSystemService(android.os.PowerManager::class.java)!!}
    // Runs only on the rendering worker at safe boundaries between native calls.
    private fun optionalPause(){
        check(!stopped){"cancelled"}
        if(!EngineTuning.needsCooling(power.currentThermalStatus,false,0))return
        val begin=android.os.SystemClock.elapsedRealtime()
        var lastSevere=begin
        val previous=status
        trimCache()
        try{
            while(true){
                check(!stopped){"cancelled"}
                val level=power.currentThermalStatus
                val now=android.os.SystemClock.elapsedRealtime()
                if(!EngineTuning.needsCooling(level,true,now-lastSevere))break
                if(level>=android.os.PowerManager.THERMAL_STATUS_SEVERE)lastSevere=now
                status="Cooling · ${(now-begin)/1000}s · Stop to cancel"
                Thread.sleep(350)
            }
        }finally{
            val spent=android.os.SystemClock.elapsedRealtime()-begin
            StudioMetrics.current?.waitFor("COOLING",spent)
            waitedMs+=spent
            startedAt+=spent
            if(!stopped)status=previous
        }
    }
    var embed by mutableStateOf(prefs.getBoolean("embed",false))
    fun toggleEmbed() { embed=!embed; prefs.edit().putBoolean("embed",embed).apply() }
    private val redoStack=ArrayDeque<StudioGraph>()
    var canRedo by mutableStateOf(false)
    var dirty by mutableStateOf(prefs.getBoolean("dirty",false))
    private fun mark(value:Boolean) { dirty=value; prefs.edit().putBoolean("dirty",value).apply() }
    var lit by mutableStateOf(emptySet<StudioType>())
    var etaMs by mutableLongStateOf(0)
    private fun stats(tag:String) {
        runCatching { track("$tag "+StudioStats.read(app).line()+" · app native heap "+android.os.Debug.getNativeHeapAllocatedSize()/1048576+" MiB") }
    }
    @Volatile private var stopped = false
    internal var picker by mutableStateOf<DetailQuestion?>(null)
        private set
    @Volatile private var autoPick=false
    internal fun pickAll(picks:List<DetailPick>) { autoPick=true;picker?.answer?.complete(picks) }
    /** Runs on the render thread. Time spent choosing is left out of the timings and the estimate. */
    private fun choose(source:android.graphics.Bitmap,picks:List<DetailPick>,subjects:List<Int>):List<DetailPick> {
        if(autoPick)return picks.filter{it.on}
        val began=android.os.SystemClock.elapsedRealtime()
        val ratio=minOf(1f,1280f/maxOf(source.width,source.height))
        val small=if(ratio==1f)source.copy(android.graphics.Bitmap.Config.ARGB_8888,false)
            else android.graphics.Bitmap.createScaledBitmap(source,maxOf(1,(source.width*ratio).toInt()),maxOf(1,(source.height*ratio).toInt()),true)
        val ask=DetailQuestion(small,source.width,source.height,picks,subjects,waiting>0)
        val before=status
        status="Waiting for you to choose detail areas"
        picker=ask
        try {
            return runBlocking {
                var result:List<DetailPick>?=null
                while(result==null) {
                    check(!stopped){"cancelled"}
                    result=withTimeoutOrNull(200){ask.answer.await()}
                }
                result
            }
        } finally {
            picker=null
            status=before
            val spent=android.os.SystemClock.elapsedRealtime()-began
            StudioMetrics.current?.waitFor("PICKER",spent)
            waitedMs+=spent
            startedAt+=spent
        }
    }
    @Volatile private var waitedMs=0L
    private fun monitor() = viewModelScope.launch(Dispatchers.IO) {
        var samples = 0
        while (isActive) {
            val m=StudioMetrics.current
            val fast=m?.nativePreview==true && (live || LabRuntime.monitorOpen) && !stopped && !Prefs.contentFilter
            if(!fast || samples%2==0)runCatching {
                val stats=StudioStats.read(app)
                StudioMetrics.current?.sample(stats)
                if(stats.mb<2000 || stats.thermalLevel>=3)trimCache()
            }
            if (samples++ % (if(fast)20 else 10) == 0) stats("During")
            if(fast)runCatching{
                StudioNative.nextPreview(app)?.let{frame->
                    if(!stopped && !Prefs.contentFilter && m?.nativePreview==true){
                        if(live)liveImage=frame
                        if(LabRuntime.monitorOpen && Prefs.ditLivePreview)LabRuntime.frame=frame
                        if(m.shownFrames++==0)m.firstPreviewMs=android.os.SystemClock.elapsedRealtime()-startedAt
                    }
                }
            }
            if (stopped) engine.cancel()
            delay(if(fast)250 else 500)
        }
    }
    fun undo() { if(history.isNotEmpty()) { redoStack.addLast(graph); change(history.removeLast(),false) } }
    fun redo() { if(redoStack.isNotEmpty()) { history.addLast(graph); change(redoStack.removeLast(),false) } }
    fun restorePrevious() {
        val g=runCatching { StudioGraph.read(backup.readText()) }.getOrNull()
        if(g==null) notice="No previous draft available." else openTab(g,"Previous draft",null)
    }
    private val last = File(app.filesDir, "last.png")
    private val history = ArrayDeque<StudioGraph>()
    val weights=StudioFiles(app)
    val queue = mutableStateListOf<StudioGraph>()
    private data class Submission(val time:Long,val size:Pair<Int,Int>?)
    private val submissions=java.util.IdentityHashMap<StudioGraph,Submission>()
    var paused by mutableStateOf(false)
    var panel by mutableStateOf("")
    var lastSaved by mutableStateOf(true)
    /** The gallery file for the last saved image. */
    data class SavedImage(val uri:String,val title:String,val entry:String)
    var savedImage by mutableStateOf(prefs.getString("savedUri",null)?.let{
        SavedImage(it,prefs.getString("savedTitle","").orEmpty(),prefs.getString("savedEntry","").orEmpty())
    })
        private set
    private var stagedImage:SavedImage?=null
    /** Stored with last.png, which is the picture shown after a restart. */
    private fun storeImage(image:SavedImage){
        if(image.entry.isNotBlank())Lab.prefs().edit().putString("original-"+image.entry,image.uri).apply()
        prefs.edit().putString("savedUri",image.uri).putString("savedTitle",image.title).putString("savedEntry",image.entry).apply()
    }
    fun renameImage(title:String) {
        val image=savedImage?:return
        viewModelScope.launch {
            try {
                require(ImageTitle.valid(title)) { ImageTitle.HELP }
                withContext(Dispatchers.IO) { ImageSaver.rename(app,Uri.parse(image.uri),title) }
                Lab.retitle(image.entry,title)
                // A newer image may have finished in the meantime.
                val renamed=image.copy(title=title)
                if(savedImage?.uri==image.uri) savedImage=renamed
                if(prefs.getString("savedUri",null)==image.uri) storeImage(renamed)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { notice="Could not rename the image. "+e.message }
        }
    }
    var pausedBetween by mutableStateOf(false)
    fun moveJob(i:Int,delta:Int) {
        if(i !in queue.indices)return
        if(delta==0) submissions.remove(queue.removeAt(i)) else if(i+delta in queue.indices)queue.add(i+delta,queue.removeAt(i))
        waiting=queue.size
    }
    val options=app.getSharedPreferences("studio-display",0)
    var showStats by mutableStateOf(options.getBoolean("stats",true))
    var showDock by mutableStateOf(options.getBoolean("dock",true))
    var previewDp by mutableFloatStateOf(options.getFloat("previewDp",132f))
    var compact by mutableStateOf(options.getBoolean("compact",false))
    var before by mutableStateOf<android.graphics.Bitmap?>(null)
    private val stagedPasses=mutableListOf<Pair<String,android.graphics.Bitmap>>()
    private var stagedBefore:android.graphics.Bitmap?=null
    var breakdown by mutableStateOf("")
    var theme by mutableIntStateOf(options.getInt("theme",0))
    var alpha by mutableFloatStateOf(options.getFloat("alpha",1f))
    var snapNodes by mutableStateOf(options.getBoolean("snapNodes",true))
        private set
    fun toggleNodeSnap(){
        snapNodes=!snapNodes
        options.edit().putBoolean("snapNodes",snapNodes).apply()
    }
    var snapSizes by mutableStateOf(options.getBoolean("snapSizes",true))
        private set
    fun toggleSizeSnap(){
        snapSizes=!snapSizes
        options.edit().putBoolean("snapSizes",snapSizes).apply()
    }
    var grid by mutableIntStateOf(options.getInt("grid",1))
    var mini by mutableStateOf(options.getBoolean("mini",false))
    var wiring by mutableIntStateOf(options.getInt("wires",0))
    var corner by mutableFloatStateOf(options.getFloat("corner",11f))
    var accent by mutableIntStateOf(options.getInt("accent",0))
    var selectMode by mutableStateOf(false)
    var selectedIds by mutableStateOf(setOf<Int>())
    fun saveStyle()=options.edit().putBoolean("dock",showDock).putBoolean("stats",showStats).putFloat("previewDp",previewDp).putBoolean("compact",compact).putInt("wires",wiring).putFloat("corner",corner).putInt("accent",accent).putInt("theme",theme).putFloat("alpha",alpha).putInt("grid",grid).putBoolean("mini",mini).apply()
    /** Every open workflow. The entry at [tab] is refreshed from the live graph by [park]. */
    val tabs=mutableStateListOf<WorkTab>()
    var tab by mutableIntStateOf(0)
        private set
    private val workbench=android.util.AtomicFile(File(app.filesDir,"studio-tabs.json"))
    private var lastId=0
    /** Ids are not reused, so a save that finishes late cannot reach another tab. */
    private fun nextId():Int{lastId=maxOf(lastId,tabs.maxOfOrNull{it.id}?:0)+1;return lastId}
    private fun park(){
        if(tab in tabs.indices)tabs[tab]=tabs[tab].copy(graph=graph,saved=savedGraph,undo=history.toList(),redo=redoStack.toList())
    }
    private fun storeTabs(){
        if(tabs.isEmpty())return
        park()
        runCatching{
            val stream=workbench.startWrite()
            try{stream.write(StudioTabs.write(tabs,tab).toByteArray());workbench.finishWrite(stream)}
            catch(e:Exception){workbench.failWrite(stream);throw e}
        }.onFailure{notice="Could not save all tabs. Export important workflows."}
    }
    private fun restoreTabs(){
        if(workbench.baseFile.exists())runCatching{
            val (loaded,active)=StudioTabs.read(workbench.readFully().toString(Charsets.UTF_8))
            tabs.addAll(loaded);tab=active
            graph=tabs[tab].graph;savedGraph=tabs[tab].saved;mark(savedGraph==null)
        }.onFailure{
            // The next change rewrites this file, so keep what could not be read.
            runCatching{workbench.baseFile.copyTo(File(app.filesDir,"studio-tabs.unreadable.json"),overwrite=true)}
            notice="Restored the active draft. Other tabs could not be read."
        }
        if(tabs.isEmpty()){tab=0;tabs.add(WorkTab(1,graph,savedGraph,StudioTabs.BLANK))}
    }
    /** Shows tab [i]. Park the current tab first unless it is being replaced. */
    private fun show(i:Int){
        tab=i
        val t=tabs[i]
        savedGraph=t.saved
        graph=t.graph
        history.clear();history.addAll(t.undo)
        redoStack.clear();redoStack.addAll(t.redo)
        canUndo=history.isNotEmpty();canRedo=redoStack.isNotEmpty()
        mark(graph!=savedGraph)
        selectMode=false;selectedIds=emptySet();foldedGroups=emptySet();reset++
        writeDraft()
    }
    fun switchTab(i:Int) {
        if(i !in tabs.indices || i==tab || importing)return
        park();show(i)
    }
    fun newTab() {
        if(importing)return
        if(tabs.size>=StudioTabs.LIMIT){notice=StudioTabs.FULL;return}
        val g=StudioGraph.starter()
        park()
        tabs.add(WorkTab(nextId(),g,g,StudioTabs.unique(StudioTabs.BLANK,tabs.map{it.name})))
        show(tabs.lastIndex)
    }
    /** Opens [g] beside the other workflows. Returns false, changing nothing, when there is no room. */
    fun openTab(g:StudioGraph,name:String,saved:StudioGraph?,library:Boolean=false):Boolean {
        if(importing){notice="Wait for the import to finish.";return false}
        park()
        val i=StudioTabs.place(tabs,tab)
        if(i<0){notice=StudioTabs.FULL;return false}
        val others=tabs.filterIndexed{n,_->n!=i}.map{it.name}
        val t=WorkTab(nextId(),g,saved,if(library)name else StudioTabs.unique(name,others),library)
        if(i<tabs.size)tabs[i]=t else tabs.add(t)
        show(i)
        return true
    }
    fun closeTab(id:Int) {
        val i=tabs.indexOfFirst{it.id==id}
        if(i<0 || importing)return
        park()
        if(tabs.size==1){
            val g=StudioGraph.starter()
            tabs[0]=WorkTab(nextId(),g,g,StudioTabs.BLANK)
            show(0)
            return
        }
        lastId=maxOf(lastId,id)
        val next=StudioTabs.afterClose(tabs.size,tab,i)
        val current=i==tab
        tabs.removeAt(i)
        if(current)show(next) else {tab=next;storeTabs()}
    }
    private fun updateTabs(next:List<WorkTab>) {
        next.forEachIndexed{i,t->if(tabs[i]!=t)tabs[i]=t}
        savedGraph=tabs[tab].saved
        mark(graph!=savedGraph)
        storeTabs()
    }
    fun renameWorkflow(from:String,to:String){library.rename(from,to);park();updateTabs(StudioTabs.renamed(tabs,from,to))}
    fun deleteWorkflow(name:String){library.delete(name);park();updateTabs(StudioTabs.deleted(tabs,name))}
    var liveImage by mutableStateOf<android.graphics.Bitmap?>(null)
    var live by mutableStateOf(prefs.getBoolean("live",true))
    fun checkPrompt()=viewModelScope.launch {
        try {
            val p=graph.pipeline().first
            require(!StudioNative.classic(p.parts["model"])){"Counts are available for MOSS text encoders."}
            val text=MossLayout.forRender(p.layout,p.positive,p.width,p.height)?:p.positive
            val (pos,neg)=withContext(Dispatchers.IO){
                StudioNative.count(app,text) to if(p.negative.isNotBlank() && (p.cfg>1 || p.subtraction>0))StudioNative.count(app,p.negative) else 0
            }
            val warning=StudioPrompt.warning(maxOf(pos,neg))
            notice="MOSS · first pass including template\nPositive $pos / ${StudioPrompt.TOKENS} tokens\nNegative "+(if(neg==0)"empty or inactive" else "$neg / ${StudioPrompt.TOKENS} tokens")+
                (if(warning.isBlank())"" else "\n$warning")
        }catch(e:Exception){notice=(e as? IllegalArgumentException)?.message?:"Check the workflow and local Qwen tokenizer."}
    }
    fun toggleLive(){live=!live;if(!live)liveImage=null;prefs.edit().putBoolean("live",live).apply()}
    fun exportBench(uri:Uri)=viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) {
                val f=File(app.filesDir,"bench.csv")
                require(f.exists()){"Run a generation before exporting a benchmark."}
                checkNotNull(app.contentResolver.openOutputStream(uri,"wt")).use { dest->f.inputStream().use{it.copyTo(dest)} }
            }
            notice="Benchmark saved. Timing and settings only."
        }catch(e:Exception){notice=e.message}
    }
    val groups = StudioLibrary(File(app.filesDir,"studio/groups"))
    val versions = StudioVersions(File(app.filesDir,"studio/versions"))
    var foldedGroups by mutableStateOf(emptySet<String>())
    var stageImages by mutableStateOf(emptyList<Pair<String,android.graphics.Bitmap>>())
    var measurements by mutableStateOf(emptyList<String>())
    private val stageCache = StudioStageCache()
    private val baseImageCache = StudioBaseImageCache()
    val library = StudioLibrary(File(app.filesDir, "studio/workflows"))
    var graph by mutableStateOf(recover())
        private set
    private var savedGraph: StudioGraph? = graph.takeUnless { dirty }
    var notice by mutableStateOf<String?>(null)
    var preview by mutableStateOf(if (last.isFile) BitmapFactory.decodeFile(last.path) else null)
    var status by mutableStateOf("Ready")
    var fraction by mutableFloatStateOf(0f)
    var waiting by mutableIntStateOf(0)
    /** Images begun since the queue last emptied, including the one being made. */
    var started by mutableIntStateOf(0)
        private set
    var busy by mutableStateOf(false)
    var startedAt by mutableLongStateOf(0L)
    var releasing by mutableStateOf(false)
        private set
    var importing by mutableStateOf(false)
    var encoderPart by mutableIntStateOf(0)
        private set
    var canUndo by mutableStateOf(false)
    var reset by mutableIntStateOf(0)
    @Volatile private var lastIssue = ""
    private val opsHolder = lazy { HarnessOps(app, object: HarnessOps.Sink {
        override fun say(text: String, bad: Boolean) { if (bad) lastIssue = StudioStartup.record(lastIssue,text) }
    }) }
    private val ops by opsHolder
    private val engine by lazy { ApiCore(app, ops, "studio") }

    fun trimCache(){
        stageCache.clear()
        baseImageCache.clear()
    }
    fun release(clear: Boolean) {
        if (busy || releasing || importing || LabEdit.running) return
        if(clear)trimCache()
        releasing = true
        status = "Unloading…"
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    stats("Before unload")
                    check(RunLock.tryAcquire("studio-release")) { "Wait for generation to finish." }
                    try {
                        synchronized(BackendIdle) {
                            check(!BackendIdle.inUse()) { "A render is still using the model." }
                            BackendProcess.stop()
                            if (clear && opsHolder.isInitialized()) {
                                ops.dropNodeCache()
                                ops.images.clear()
                            }
                        }
                        stats("After unload")
                        track(if (clear) "Model unloaded and render cache cleared" else "Model unloaded")
                    } finally { RunLock.release("studio-release") }
                }
                status = if (clear) "Unloaded · cache cleared" else "Model unloaded"
            } catch (e: Exception) {
                notice = e.message ?: "Could not unload the model."
                track("Release failed: ${failureKind(e)}")
                status = "Release failed"
            } finally { releasing = false }
        }
    }

    fun saveNamed(name: String, overwrite: Boolean) {
        val snapshot = graph
        val id = tabs[tab].id
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if(overwrite && name in library.names()) versions.remember(name,library.open(name))
                    library.save(name,snapshot,overwrite)
                }
                Lab.backup(name,snapshot)
                park()
                updateTabs(StudioTabs.saved(tabs,id,name,snapshot))
                notice = "Saved “$name” in Workflows on this phone."
            } catch (e: Exception) { notice = "Could not save workflow. " + e.message }
        }
    }
    fun openNamed(name: String) = viewModelScope.launch {
        try {
            val open=tabs.indexOfFirst{it.library && it.name==name}
            if(open>=0) {
                switchTab(open)
                if(tab==open && dirty) notice="“$name” is already open with unsaved changes. Close its tab first to load the saved copy."
                return@launch
            }
            val saved = withContext(Dispatchers.IO) { library.open(name) }
            openTab(saved,name,saved,true)
        } catch (e: Exception) { notice = "Could not open workflow. " + e.message }
    }

    fun change(g: StudioGraph, remember: Boolean = true) {
        if (graph == g) return
        if (remember) {
            redoStack.clear()
            history.addLast(graph)
            if (history.size > 30) history.removeFirst()
        }
        graph = g
        mark(g!=savedGraph)
        canRedo=redoStack.isNotEmpty()
        canUndo = history.isNotEmpty()
        writeDraft()
    }
    private fun writeDraft() {
        runCatching {
            val content=graph.json()
            val tmp = File(app.filesDir, "studio.tmp")
            require(content.length<=4194304) { "Draft too large." }
            tmp.outputStream().use { it.write(content.toByteArray()); it.fd.sync() }
            if(draft.exists()) draft.copyTo(backup,overwrite=true)
            check(tmp.renameTo(draft))
            storeTabs()
        }.onFailure { notice = "Could not save the draft. " + it.message }
    }

    fun weightOptions(key:String) = weights.options(key)
    suspend fun statedTrigger(lora:String)=withContext(Dispatchers.IO){weights.statedTrigger(lora)}
    fun adapters() = weightOptions("lora")
    fun read(uri: Uri) = viewModelScope.launch {
        try {
            val (g, converted) = withContext(Dispatchers.IO) {
                val raw = checkNotNull(app.contentResolver.openInputStream(uri)).buffered().use { source ->
                    source.mark(8)
                    val png=source.read()==137 && source.read()==80 && source.read()==78 && source.read()==71
                    source.reset()
                    if(png) return@use PngInfo.read(source)["workflow"] ?: error("This PNG has no embedded workflow.")
                    val input=source.bufferedReader()
                    val b = CharArray(8192)
                    val text = StringBuilder()
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        require(text.length + n <= 4194304) { "Choose a workflow smaller than 4 MB." }
                        text.append(b, 0, n)
                    }
                    text.toString()
                }
                StudioGraph.read(raw).upgradeLayout() to (JSONObject(raw).optJSONObject("extra")?.optInt("pocketStudio") != 1)
            }
            val title=withContext(Dispatchers.IO) { displayName(uri) }
            if (openTab(g,title,g.takeUnless{converted}) && converted) notice = "Converted MOSS to the phone layout. Review both prompts, LoRAs and sampler settings. Unsupported nodes are omitted and templates use phone defaults. Your other workflows are still open in their tabs."
        } catch (e: Exception) { notice = "Cannot open this MOSS workflow. " + e.message }
    }
    private fun displayName(uri:Uri)=runCatching{
        app.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
            if(it.moveToFirst())it.getString(0) else null
        }
    }.getOrNull().orEmpty().substringBeforeLast('.').ifBlank{"Imported"}
    fun export(uri: Uri, text: String) = viewModelScope.launch {
        val id=tabs[tab].id
        try {
            withContext(Dispatchers.IO) {
                checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
            }
            park()
            updateTabs(tabs.map{if(it.id==id && it.graph.json()==text)it.copy(saved=it.graph) else it})
            notice = if ("NegativeEmbeddingSubtraction" in text || "StudioMossLayout" in text) "Workflow saved with Studio-specific nodes."
                else "Workflow saved. Desktop ComfyUI needs the corresponding desktop weights."
        } catch (e: Exception) { notice = "Export failed. " + e.message }
    }
    fun linkWeight(key:String,uri:Uri,done:(String)->Unit)=viewModelScope.launch {
        if(importing || busy || releasing || LabEdit.running)return@launch
        importing=true
        try {
            val name=withContext(Dispatchers.IO){weights.link(key,uri)}
            track("Verified shared $key by SHA-256")
            done(name)
        }catch(e:CancellationException){throw e}
        catch(e:Exception){track("Link failed $key "+e.javaClass.simpleName);notice=if(e is IllegalArgumentException)e.message else "Cannot keep read access. Choose a local file or import a copy."}
        finally{importing=false}
    }
    fun installPack(files:List<Pair<PackItem,Uri>>,done:()->Unit)=viewModelScope.launch {
        if(importing||busy||releasing||LabEdit.running){notice="Finish the current job first.";return@launch}
        importing=true
        var installed=0
        try{
            for((item,uri) in files){
                withContext(Dispatchers.IO){weights.import(item.role,uri,expected=item.hash)}
                installed++
            }
            track("Pack verified count=$installed")
            notice="Verified $installed model files. Select them in their loader nodes."
        }catch(e:CancellationException){throw e}
        catch(e:Exception){notice="Pack stopped after $installed verified files. "+(e.message?:"Check the selected files.")}
        finally{importing=false;done()}
    }

    fun importWeights(key:String, uri:Uri, parts:List<Uri>?=null, done:(String)->Unit) = viewModelScope.launch {
        if (importing || busy || releasing || LabEdit.running) { notice="Wait for the current job to finish."; return@launch }
        importing=true
        try {
            val label=withContext(Dispatchers.IO) {
                weights.import(key,uri,parts) { i -> encoderPart=i }
            }
            done(label)
            track("Validated $key import")
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            val reason=if(e is StudioEncoder.Invalid) e.diagnostic else e.javaClass.simpleName
            val source=if(parts==null) "single" else "split"
            track("Import failed $key source=$source section=$encoderPart $reason")
            notice=e.message ?: "Could not import $key."
        }
        finally { importing=false; encoderPart=0 }
    }

    // Only structured events. Do not write prompts, filenames, paths, hardware IDs or raw engine output.
    // The phone's model name is fine: it is the same for every phone of that model.
    private val report = File(app.filesDir, "studio-events.txt")
    @Synchronized private fun track(event: String) {
        runCatching {
            if (report.length() > 96_000) report.writeText(report.readLines().takeLast(700).joinToString("\n", postfix="\n"))
            report.appendText("${java.time.Instant.now()}  $event\n")
        }
    }
    private val runs = File(app.filesDir, "studio-runs.txt")
    /** Adds one row to the results table, for finished and failed runs alike. */
    private fun record(m:StudioMetrics,plan:StudioPlan,photo:Boolean,out:android.graphics.Bitmap?,result:String,elapsed:Long=android.os.SystemClock.elapsedRealtime()-startedAt+m.pausedMs) {
        runCatching {
            StudioEvidence.add(runs,m.evidence(plan,photo,elapsed,out?.width?:0,out?.height?:0,result))
        }.onFailure{track("Could not record results: ${it.javaClass.simpleName}")}
    }
    fun exportResults(uri:Uri)=viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) {
                require(runs.isFile){"Run a generation before exporting results."}
                checkNotNull(app.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write("# Pocket Graph Studio test results\n\n"+StudioEvidence.table(runs))}
            }
            notice="Results saved. Settings and measurements only."
        }catch(e:Exception){notice=e.message}
    }
    fun exportDiagnostics(uri: Uri) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) {
                val text = buildString {
                    appendLine("Pocket Graph Studio " + BuildConfig.VERSION_NAME)
                    appendLine("Phone " + android.os.Build.MODEL + "  |  Android " + android.os.Build.VERSION.RELEASE)
                    appendLine("Android API " + android.os.Build.VERSION.SDK_INT)
                    appendLine("Hexagon v" + DeviceProbe.caps().arch + "  |  S24+ MOSS profile")
                    appendLine("Storage mode " + if(LabShared.active==null) "private / unlinked" else if(LabShared.active?.direct==true) "shared / handles" else "shared / links")
                    appendLine("Last setup " + LabShared.settings(app).getString("diagnostic","no attempt"))
                    appendLine(LabMoss.summary)
                    appendLine(LabMoss.timing)
                    appendLine("Profile "+EngineTuning.read(app))
                    if(calibration.isNotBlank())appendLine(calibration)
                    if(trialReport.isNotBlank())appendLine(trialReport)
                    appendLine("Pack present: " + PocketPack.ready(app))
                    appendLine("Time in UTC. Prompts, media, paths and identifiers omitted.")
                    if(runs.isFile)appendLine("\nRESULTS · one row per run\n"+StudioEvidence.table(runs))
                    val csv=File(app.filesDir,"bench.csv")
                    if(csv.isFile){
                        appendLine("BENCHMARKS · elapsed includes picker and cooling. Subphases overlap stage totals.")
                        appendLine(csv.readText())
                    }
                    appendLine("EVENTS")
                    synchronized(this@StudioEngine) {
                        if (report.isFile) append(report.readText())
                    }
                }
                checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
            }
            notice = "Log saved. You can review the text file before sharing."
        } catch (e: Exception) { notice = "Could not save diagnostics. " + e.message }
    }

    init {
        restoreTabs()
        File(app.filesDir,"last.pending.png").delete()
        StudioNative.clear(app)
        queueText.clearInterrupted()
        if(marker.exists()) {
            if(prefs.getBoolean("keepMoss81",false)){
                prefs.edit().putBoolean("keepMoss81",false).apply()
                track("Restoring streamed MOSS after interrupted run")
            }
            val stage=runCatching{marker.readText().take(96)}.getOrDefault("render")
            val reason=exitReport(app,marker.lastModified())
            notice="Interrupted during $stage. $reason. "+if(canResume)"Open Menu → Performance & recovery to resume the saved image." else "Restored the editable draft."
            track("Interrupted during $stage · $reason")
            marker.delete()
        }
    }
    private var gridSheet:StudioSheet?=null
    fun submitSheet(jobs:List<StudioGraph>,labels:List<String>,columns:Int){
        require(!busy && !importing && !releasing){"Wait for the current job first."}
        require(jobs.all{it.saveNode()!=null}){"Connect Save Image to save a comparison sheet."}
        gridSheet=StudioSheet(jobs,labels,columns)
        submit(jobs)
        if(!busy){gridSheet?.close();gridSheet=null}
    }
    fun submit(test:List<StudioGraph>?=null) {
        if (releasing || importing || !LabRuntime.allowStart()) return
        try {
            check(!busy || !stopped) { "Wait for the current render to stop." }

            val (jobs,next)=if(test==null)graph.batch() else test to graph
            val sizes=mutableMapOf<String,Pair<Int,Int>>()
            val packReady by lazy{PocketPack.ready(app)}
            val inventory=mutableMapOf<String,Set<String>>()
            fun available(key:String)=inventory.getOrPut(key){weightOptions(key).toSet()}
            val submitted=android.os.SystemClock.elapsedRealtime()
            val dimensions=preflight(jobs,pendingResume){it.sourceSize(app,sizes)}
            for(job in jobs){
                val pipe=job.pipeline()
                if(!pipe.needsDiffusion)continue
                check(packReady){"Choose the MOSS-S24 folder before running."}
                for(p in listOf(pipe.first)+pipe.stages.mapNotNull{it.settings}){
                    for((key,name) in p.parts)require(name in available(key)){"Missing $key · $name. Open Models → Manage models and import or link it."}
                    for((name,_) in p.adapters) require(name in available("lora")){"Missing LoRA · $name. Import it or bypass its node."}
                    require(p.scheduler in ModelCatalog.schedulersFor(Family.MOSS)) { "Unsupported scheduler." }
                }
            }
            require(queue.size+jobs.size<=16) { "Only ${16-queue.size} queue slots left." }
            jobs.forEachIndexed{i,job->submissions[job]=Submission(submitted,dimensions[i])}
            queue.addAll(jobs)
            change(next)
            waiting = queue.size
        } catch (e: Exception) {
            val reason=when {
                e.message=="Unsupported scheduler." || e.message=="Unsupported sampling settings." -> "sampler or schedule"
                e.message.orEmpty().contains("LoRA") -> "adapter selection"
                e.message.orEmpty().contains("CFG") -> "guidance"
                e.message.orEmpty().contains("positive prompt") -> "empty prompt"
                e.message.orEmpty().contains("queue slots") -> "queue full"
                e.message.orEmpty().contains("image title") -> "output prefix"
                e.message.orEmpty().contains("MOSS-S24") -> "pack unavailable"
                else -> "workflow validation"
            }
            track("Queue rejected before render ($reason): ${failureKind(e)} ${e.javaClass.simpleName}, nodes=${graph.nodes.size}, waiting=$waiting")
            notice = e.message
            return
        }
        if (busy) return
        stopped = false
        autoPick=false
        busy = true
        LabRuntime.busy(true)
        viewModelScope.launch {
            // Set while a run is under way, so a failure is recorded with its settings.
            var failed:((String)->Unit)?=null
            try {
                while (queue.isNotEmpty() && !stopped) {
                    if(paused) {
                        pausedBetween=true;status="Queue paused";startedAt=0
                        while(paused && !stopped && queue.isNotEmpty())delay(180)
                        pausedBetween=false
                        if(stopped || queue.isEmpty())break
                    }
                    if(EngineTuning.read(app).cool){
                        var cooling=false
                        var lastSevere=0L
                        while(!stopped && queue.isNotEmpty()){
                            val now=android.os.SystemClock.elapsedRealtime()
                            val level=power.currentThermalStatus
                            if(!EngineTuning.needsCooling(level,cooling,now-lastSevere))break
                            if(level>=android.os.PowerManager.THERMAL_STATUS_SEVERE)lastSevere=now
                            cooling=true
                            status="Cooling · waiting for device";startedAt=0
                            delay(1000)
                        }
                        if(stopped || queue.isEmpty())break
                        if(paused)continue
                    }
                    val snapshot = queue.removeAt(0)
                    waiting = queue.size
                    started++
                    fraction = 0f
                    status = "Starting engine"
                    startedAt = android.os.SystemClock.elapsedRealtime()
                    val plan=snapshot.compile()
                    val wallStart=startedAt
                    val metrics=StudioMetrics()
                    submissions.remove(snapshot)?.let{metrics.queueMs=wallStart-it.time;metrics.inputSize=it.size}
                    StudioMetrics.current=metrics
                    metrics.sample(StudioStats.read(app))
                    val chain=snapshot.pipeline()
                    metrics.hasSampler=chain.sampler!=0
                    failed={record(metrics,plan,chain.load!=null,null,it)}
                    val timing=chain.stages.map { it.node.kind.name+it.settings?.let{p->listOf(p.steps,p.cfg,p.scheduler,p.speed,p.adapters,p.positive.length/2048)}+it.node.params.filterKeys{k->k in listOf("filter","scale","tile","denoise","detect","target","hands","feet","confidence","sharpen","pixels","device","blend","keepOriginal","preserve")} }
                    val route=prefs.getBoolean("keepMoss81",false) to BackendProcess.isRunning
                    val key="v10-$route-${metrics.inputSize}-${chain.save}-$live-${chain.continuations.map{it.second}.hashCode()}-${EngineTuning.read(app).hashCode()}-$compact-${chain.guides.size}-${plan.positive.length/2048}-${plan.scheduler}-${timing.hashCode()}-${plan.parts.hashCode()}-${plan.adapters.hashCode()}-${plan.width}-${plan.height}-${plan.steps}-${plan.cfg}-${plan.taper}-${plan.speed}-${plan.subtraction}"
                    val count=prefs.getInt(key+"count",0)
                    val mean=prefs.getLong(key,0)
                    etaMs=if (count>=2) mean else 0L
                    val resuming=pendingResume===snapshot
                    pendingResume=null
                    if(resuming)etaMs=0
                    stageMarker(when{resuming->"Restoring checkpoint";chain.load!=null->"Load image";else->"MOSS"})
                    liveImage=null
                    measurements=emptyList()
                    stagedPasses.clear()
                    val watcher=monitor()
                    val next = queue.firstOrNull()
                    val png = try { withContext(Dispatchers.IO) { render(snapshot,resuming,next) } }
                    finally {
                        withContext(NonCancellable) { watcher.cancelAndJoin() }
                        StudioNative.clear(app,waiting>0 && !stopped && chain.guides.isNotEmpty());liveImage=null
                        stats("After MOSS")
                        marker.delete()
                    }
                    check(!stopped) { "cancelled" }
                    val duration=android.os.SystemClock.elapsedRealtime()-wallStart
                    val activeMs=(duration-metrics.pausedMs).coerceAtLeast(0)
                    metrics.outputSize=png.width to png.height
                    val probe=probeJobs.indexOfFirst{it===snapshot}
                    if(probe>=0){
                        samplingProfile?.record(probe+1, BackendProcess.opTotals)
                        val npu=BackendProcess.engineNpu["arch"]?.let{"Hexagon $it initialized"}?:"No confirmed Hexagon record"
                        val cache=when{
                            metrics.cached->"image reused"
                            metrics.queuedTextHits.get()>0->"text cache hit · queued embeddings reused "+metrics.queuedTextHits.get()
                            metrics.textHit->"text cache hit"
                            else->"no text hit reported"
                        }
                        val timing=metrics.times.filterKeys{it in listOf("TEXT","DIT","DECODE")}.entries.joinToString(" "){it.key+" %.2fs".format(it.value)}
                        trialReport+="\nRun "+(probe+1)+" · "+duration/1000.0+" s · "+cache+" · "+npu+" · retention "+metrics.retentionMode+
                            (if(metrics.projectionHits.get()>0)" · reused text projection in "+metrics.projectionHits.get()+" graphs" else "")+
                            (if(metrics.projectionStages.isNotEmpty())" · text projection "+metrics.projectionStages.sorted().joinToString(",") else "")+
                            "\n"+timing+" · min free "+metrics.low+" MiB · app PSS "+metrics.peak+" MiB"+
                            " · seed "+plan.seed+" · "+(if(metrics.directFrame)"preview from memory" else "PNG preview")
                        prefs.edit().putString("trialReport",trialReport).apply()
                        track("Probe "+(probe+1)+" · $cache · $npu")
                    }
                    StudioMetrics.current=null
                    failed=null
                    withContext(Dispatchers.IO){
                        runCatching { track(metrics.finish(app.filesDir,plan,duration)) }
                        record(metrics,plan,chain.load!=null,png,"Done",duration)
                    }
                    if(!resuming && probe<0 && metrics.retentionMode!="fallback" && !metrics.cached && metrics.reusedNodes==0 && activeMs>1000) prefs.edit()
                        .putLong(key,if(count==0)activeMs else (mean*2+activeMs)/3).putInt(key+"count",minOf(6,count+1)).apply()
                    if(!resuming && !metrics.cached && metrics.peak>0)options.edit().putInt(chain.memoryKey(),metrics.peak).apply()
                    measurements=measurements+metrics.imageDevices+metrics.times.filterKeys{it in setOf("TEXT","DIT","DECODE")}.map{(phase,time)->
                        val label=when(phase){
                            "TEXT"->"Text encoding"
                            "DIT"->if(chain.continuations.isEmpty())"KSampler #"+chain.sampler else "KSampler chain"
                            else->"VAE Decode"
                        }
                        "$label · "+(time*1000).toLong()+" ms"
                    }
                    breakdown=metrics.times.filterKeys{it in StudioMetrics.imageStages}.entries.joinToString("  ·  "){"${it.key.lowercase().replaceFirstChar{ch->ch.uppercase()}} %.1fs".format(it.value)}
                    if("Text embeddings reused" in metrics.signals || "Native text cache hit" in metrics.signals)
                        breakdown+="  ·  Text reused"
                    val previous = preview
                    val identical = previous != null && withContext(Dispatchers.Default) {
                        !previous.isRecycled && previous.sameAs(png)
                    }
                    val seedInfo = if (chain.sampler == 0) "" else {
                        val seeds = listOf(plan.seed) + chain.continuations.map { it.first }
                        "Seed " + seeds.joinToString(" → ")
                    }
                    val reuse = if (metrics.cached) "Base image cached" else ""
                    val match = if (identical) "Matches previous image" else ""
                    breakdown = listOf(seedInfo, reuse, match, breakdown).filter { it.isNotBlank() }.joinToString("  ·  ")
                    track("Result ${png.width}x${png.height} previous=" + when {
                        previous == null -> "none"
                        identical -> "identical"
                        else -> "different"
                    })
                    track(breakdown)
                    if(probe<0 && chain.sampler!=0)withContext(Dispatchers.IO){StudioHistory.record(app,plan.positive,plan.negative)}
                    before=stagedBefore
                    stageImages=stagedPasses.toList()
                    stagedBefore=null;stagedPasses.clear()
                    preview = png
                    lastSaved=stagedImage!=null
                    stagedImage?.let{savedImage=it}
                    val elapsed = duration / 1000.0
                    status = (if(lastSaved)"Saved" else "Preview") + when {
                        identical -> " · Repeat"
                        metrics.cached -> " · Cached"
                        else -> ""
                    } + " · %.1f s".format(elapsed)
                    fraction = 1f
                }
            } catch (e:OutOfMemoryError) {
                trimCache()
                status="Stopped";notice="Out of memory. Try 512 px tiles or a lower scale."
                failed?.invoke("Failed: memory")
                track("Stopped due to memory pressure.")
            } catch (e: Exception) {
                baseImageCache.clear()
                failed?.invoke(if(stopped || failureKind(e)=="cancelled")"Stopped by user" else "Failed: ${failureKind(e)}")
                track("Stopped at $status · ${failureKind(e)}")
                status = "Stopped"
                if (!stopped && e.message != "cancelled") notice = e.message ?: "Render failed."
                track("Queue stopped · $status · remaining=${queue.size}")
            } finally {
                StudioMetrics.current=null
                stagedBefore=null;stagedPasses.clear()
                StudioNative.kQuant=false
                gridSheet?.close();gridSheet=null
                probeJobs=emptyList()
                paused=false;pausedBetween=false
                withContext(NonCancellable+Dispatchers.IO) {
                    checkedFiles.clear()
                    queueText.clear()
                    runCatching { StudioNative.clear(app) }
                    runCatching { clearAlternate() }
                }
                lit=emptySet()
                busy = false
                LabRuntime.busy(false)
                queue.clear();submissions.clear()
                waiting = 0
                started = 0
            }
        }
    }
    fun stop() {
        queue.clear();submissions.clear()
        waiting = 0
        started = 0
        if (busy) {
            stopped = true
            status = "Stopping"
            engine.cancel()
        }
    }
    private val checkedFiles=mutableSetOf<StudioFiles.Validated>()
    private var alternate:Map<String,File> = emptyMap()
    private fun clearAlternate() {
        if(alternate.isEmpty())return
        try { BackendProcess.stop() } finally {
            alternate=emptyMap();LabShared.clearSelection();ops.dropNodeCache()
        }
    }
    private val tileProgress=Regex("""(\d+)\s*/\s*(\d+)""")
    private fun baseImageKey(pipe: StudioPipeline, overrides: Map<String,File>): StudioBaseImageCache.Key? {
        val p = pipe.first
        // Keep experimental routes and input files outside the pinned MOSS pack out of this cache.
        val caps = DeviceProbe.caps()
        if (!StudioBaseImageCache.supports(caps.arch, pipe, android.os.Build.MODEL) || !caps.qualcomm || Prefs.contentFilter ||
            BackendProcess.diagnosing || BackendProcess.diagnosticEnv.isNotEmpty()) return null
        return runCatching {
            if (StudioStats.read(app).let { it.mb < 2000 || it.thermalLevel >= 3 }) return null
            val model = ModelCatalog.byId(PocketPack.MODEL) ?: return null
            if (DitRoute.gpu(model, caps) || DitRoute.hexAnima(model, caps)) return null
            val stock = model.ownDir(app)
            val shared = LabShared.active
            shared?.check()
            // Each queue recreates the selected model view, including its tokenizer copy.
            // Use the source files and verified descriptors so those copies cannot invalidate a hit.
            val stamps = LabShared.NAMES.mapIndexed { i, name ->
                val override = overrides[name]
                if (override == null && shared != null && name != "tokenizer.json") shared.info(i)
                else {
                    val stat = if (override != null) StudioFiles.openWeight(app, override).use { Os.fstat(it.fileDescriptor) }
                    else Os.stat((shared?.tokenizer ?: File(stock, name)).path)
                    StudioFileCheck.Stamp(stat.st_dev,stat.st_ino,stat.st_size,stat.st_mtime,stat.st_ctime).key()
                }
            }
            StudioBaseImageCache.Key(p.copy(prefix = ""), stamps, compact, DitRoute.effective(model, caps),
                BackendProcess.hmxEnv(model, caps), Prefs.ditSpectrum)
        }.getOrNull()
    }
    private fun saveExtra(bitmap:android.graphics.Bitmap,prefix:String){
        val tmp=File.createTempFile("studio-extra-", ".png",app.cacheDir)
        try{
            tmp.outputStream().use{check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
            check(!stopped){"cancelled"}
            ImageSaver.savePngFile(app,tmp,prefix,null)
        }finally{tmp.delete()}
    }
    private fun render(snapshot: StudioGraph,resuming:Boolean,next:StudioGraph?):android.graphics.Bitmap {
        val pipe=snapshot.pipeline()
        val p=pipe.first
        val classic=StudioNative.classic(p.parts["model"])
        val kQuant=p.parts["model"] in StudioNative.quants
        if(pipe.load!=null || resuming || classic){
            queueText.clear()
            StudioNative.clear(app)
        }
        val setupStart=android.os.SystemClock.elapsedRealtime()
        if((pipe.load!=null || resuming) && BackendProcess.isRunning && BackendProcess.launchedKeptBytes>0L)BackendProcess.stop()
        val resolved=if(pipe.needsDiffusion)weights.resolve(p,checkedFiles) else emptyMap()
        val overrides=if(classic)emptyMap() else resolved
        StudioNative.kQuant=kQuant
        pipe.stages.mapNotNull { it.settings }.forEach { weights.resolve(it,checkedFiles) }
        if(overrides!=alternate) {
            clearAlternate()
            if(overrides.isNotEmpty()) {
                BackendProcess.stop()
                ops.dropNodeCache()
                LabShared.select(app,ModelCatalog.byId(PocketPack.MODEL)!!.ownDir(app),overrides)
                alternate=overrides
            }
        }
        val start=android.os.SystemClock.elapsedRealtime()
        StudioMetrics.current?.time("SETUP",(start-setupStart)/1000.0)
        val label=if(!pipe.needsDiffusion)"local image tools" else "model="+(when{classic->"SD CPU";kQuant->"SFT K CPU";"model" in p.parts->"Base";else->"SFT"})+" encoder="+(if("encoder" in p.parts)"Huihui" else "Qwen")+" vae="+(if("vae" in p.parts)"custom" else "stock")
        track("Validated "+label)
        val tuning=EngineTuning.read(app)
        val cursor=if(resuming)recovery.read(true) else null
        val post=pipe.stages.drop(pipe.continuations.size)
        if(cursor!=null){
            check(cursor.graph==snapshot && cursor.stage in 0..post.size){"Recovery workflow changed."}
            track("Resuming after "+cursor.stage+" post-processing stages")
        }
        var checkpointOwned=resuming
        var canWrite=pipe.save && tuning.checkpoints
        val faceFast = StudioBaseImageCache.supportsFace(DeviceProbe.caps().arch, android.os.Build.MODEL)
        fun faceStage(stage: Int): Boolean {
            val node = post.getOrNull(stage)?.node ?: return false
            return node.kind == StudioType.DETAIL && node.value("detect") == "Face"
        }
        fun checkpoint(stage:Int,crops:CropCursor?,pixels:android.graphics.Bitmap){
            if(!canWrite)return
            try{
                val began=android.os.SystemClock.elapsedRealtime()
                val faceCheckpoint = faceFast && (faceStage(stage) || faceStage(stage - 1))
                val bytes=recovery.save(snapshot,stage,crops,pixels,faceCheckpoint)
                StudioMetrics.current?.apply{checkpoints++;checkpointBytes+=bytes;elapsed("CHECKPOINT",began)}
                checkpointOwned=true;canResume=true
            }catch(e:Exception){canWrite=false;track("Checkpoint unavailable · "+e.javaClass.simpleName)}
        }
        val baseKey = if (!resuming && started == 1 && next == null && probeJobs.isEmpty())
            baseImageKey(pipe, overrides) else null
        val finishing = if (baseKey == null) emptyList() else post.map { StudioBaseImageCache.Finish(it) }
        if (baseKey == null) baseImageCache.clear()
        val reusedBase = baseKey?.let { baseImageCache.take(it, finishing) }
        var image=when{
            cursor!=null->requireNotNull(cursor.bitmap)
            pipe.load!=null->readPhoto(app,pipe.load)
            reusedBase!=null->{
                StudioMetrics.current?.cached=true
                track("Reused exact decoded v75 base for finishing edits")
                reusedBase
            }
            classic->{
                check(!Prefs.contentFilter){"The active content filter is unavailable on experimental checkpoints."}
                check(RunLock.tryAcquire("studio-cpu")){"Wait for the current render."}
                try{
                    BackendProcess.stop();ops.dropNodeCache()
                    val file=resolved.getValue("dit.gguf")
                    status=StudioNative.family(file)+" · CPU";track(status)
                    StudioNative.classicImage(app,file,p,pipe.reference){stopped}
                }finally{RunLock.release("studio-cpu")}
            }
            else->{
                if(kQuant)track("Experimental GGUF · CPU diffusion")
                val preparing=android.os.SystemClock.elapsedRealtime()
                val compactNow=compact
                val textId=queueText.prepare(pipe,runCatching{next?.pipeline()}.getOrNull(),LabShared.active,compactNow,
                    resize = !benchmarkFixedSizeText || probeJobs.none { it === snapshot },
                    alternate = !benchmarkAdjacentTextOnly || probeJobs.none { it === snapshot },
                    guidance = !benchmarkFixedGuidanceText || probeJobs.none { it === snapshot })
                StudioNative.prepare(app,p,pipe.guides,pipe.continuations,live,compactNow,textId){stopped}
                StudioMetrics.current?.elapsed("REFERENCES",preparing)
                try{renderWithPolicy(snapshot,pipe)}finally{StudioNative.clear(app,waiting>0 && !stopped && pipe.guides.isNotEmpty())}
            }
        }
        if (reusedBase == null && baseKey != null) {
            if (baseKey == baseImageKey(pipe, overrides)) baseImageCache.store(baseKey, finishing, image)
            else baseImageCache.clear()
        }
        stagedBefore=null
        val startMs=android.os.SystemClock.elapsedRealtime()-start
        measurements=listOf(when{
            resuming->"Restore checkpoint · $startMs ms"
            pipe.load!=null->"#"+pipe.load.id+" Load image · $startMs ms"
            else->"Base image · $startMs ms"+if(StudioMetrics.current?.cached==true)" · cached" else ""
        })
        StudioMetrics.current?.apply{
            if(pipe.load!=null || resuming)inputSize=image.width to image.height
            time(when{resuming->"RESTORE";pipe.load!=null->"LOAD";else->"GENERATION"},startMs/1000.0)
        }
        if(!resuming && pipe.load==null && reusedBase==null)track("Native image returned for "+label)
        if(pipe.stages.isNotEmpty()){
            check(RunLock.tryAcquire("studio-chain")){"Wait for the model to become idle."}
            BackendIdle.begin()
            try {
                if(pipe.needsDiffusion)SelectedModel.set(app,PocketPack.MODEL)
                if(cursor==null && post.isNotEmpty())checkpoint(0,null,image)
                for((stage,step) in post.withIndex()){
                    if(stage<(cursor?.stage?:0))continue
                    stageMarker("Stage "+(stage+1)+" "+step.node.kind.name)
                    if(step.node.kind==StudioType.UPSCALE && post.drop(stage).none{it.settings!=null} &&
                        (StudioStats.read(app).mb<2200 || (tuning.unload && waiting==0))){
                        BackendProcess.stop()
                        // The CPU-side graph cache may still reuse its file-backed base image.
                        if(StudioStats.read(app).mb<1600)ops.dropNodeCache()
                        stats("Released diffusion backend before upscale")
                    }
                    if(tuning.cool)optionalPause()
                    check(!stopped){"cancelled"}
                    val began=android.os.SystemClock.elapsedRealtime()
                    waitedMs=0
                    val n=step.node
                    status=n.title
                    lit=setOf(n.kind)
                    var committedNextStage=false
                    val finishedCrops=cursor?.crops?.let{cursor.stage==stage && it.next==it.jobs.size}==true
                    if(step.settings!=null && !finishedCrops) {
                        check(!Prefs.contentFilter){"Image refinement is unavailable with the active filter."}
                        check(runBlocking {ops.ensureBackend()}){"Cannot start image refinement. Try the stock MOSS workflow."}
                        check(!BackendProcess.launchedHexAnima){"Image refinement needs the standard GGUF route."}
                    }
                    if(options.getBoolean("compareStages",true)){
                        val edge=when{post.size<=3->640;post.size<=16->384;else->192}
                        val scale=minOf(1f,edge.toFloat()/maxOf(image.width,image.height))
                        val thumb=if(scale==1f)image.copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                            else android.graphics.Bitmap.createScaledBitmap(image,maxOf(1,(image.width*scale).toInt()),maxOf(1,(image.height*scale).toInt()),true)
                        stagedPasses.add("#"+n.id+" "+n.title to thumb)
                        if(stagedBefore==null)stagedBefore=thumb
                    }else if(stagedBefore==null && n.kind in setOf(StudioType.UPSCALE,StudioType.REFINE,StudioType.DETAIL,StudioType.SHARP)){
                        val scale=minOf(1f,1024f/maxOf(image.width,image.height))
                        stagedBefore=if(scale==1f)image.copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                            else android.graphics.Bitmap.createScaledBitmap(image,maxOf(1,(image.width*scale).toInt()),maxOf(1,(image.height*scale).toInt()),true)
                    }
                    if(pipe.save && n.params["keepOriginal"]=="on" && !(cursor?.stage==stage && cursor.crops!=null)){
                        status="Saving original"
                        saveExtra(image,p.prefix.take(42)+"_before_"+n.id)
                        track("Saved original before #${n.id}")
                    }
                    if(live && !Prefs.contentFilter && stagedPasses.isNotEmpty())liveImage=stagedPasses.last().second
                    else if(live && !Prefs.contentFilter){
                        val ratio=minOf(1f,384f/maxOf(image.width,image.height))
                        liveImage=if(ratio==1f)image.copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                            else android.graphics.Bitmap.createScaledBitmap(image,maxOf(1,(image.width*ratio).toInt()),maxOf(1,(image.height*ratio).toInt()),true)
                    }
                    val previousImage=image
                    val inW=image.width
                    val inH=image.height
                    fraction=0f
                    var lastDraft=0L
                    val reuse=stageCache.find(n,image)
                    image=reuse?:applyImageStep(app,step,image,{detail->
                        if(n.kind==StudioType.DETAIL && detail.startsWith("Detailer "))track(detail)
                        status="${stage+1}/${post.size} · $detail"
                        tileProgress.find(detail)?.let{m->
                            val count=m.groupValues[2].toInt().coerceAtLeast(1)
                            fraction=((m.groupValues[1].toInt()-1).toFloat()/count).coerceIn(0f,1f)
                        }
                    },{stopped},if(tuning.cool)::optionalPause else null,::choose,CropProgress(cursor?.takeIf{it.stage==stage}?.crops,
                        {pixels,progress->
                            // The last merged crop already is the next stage's input.
                            // Commit the new cursor once, before leaving the crop loop.
                            if(progress.next==progress.jobs.size && stage+1<post.size){
                                checkpoint(stage+1,null,pixels)
                                committedNextStage=true
                            }else checkpoint(stage,progress,pixels)
                        },
                        {label->stageMarker(label);if(tuning.cool)optionalPause()},
                        if (faceFast && baseKey != null && faceStage(stage) && step.settings?.adapters?.isEmpty() == true)
                            baseImageCache else null)){partial,completed->
                        val now=android.os.SystemClock.elapsedRealtime()
                        if(live && !Prefs.contentFilter && !stopped && now-lastDraft>=800L){
                            lastDraft=now
                            val ratio=minOf(1f,384f/maxOf(partial.width,partial.height))
                            val w=maxOf(1,(partial.width*ratio).toInt())
                            val h=maxOf(1,(partial.height*ratio).toInt())
                            val thumb=android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888)
                            val canvas=android.graphics.Canvas(thumb)
                            val bounds=android.graphics.Rect(0,0,w,h)
                            val paint=android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                            canvas.drawBitmap(previousImage,null,bounds,paint)
                            val line=completed*h/partial.height
                            canvas.drawBitmap(partial,android.graphics.Rect(0,0,partial.width,completed),android.graphics.Rect(0,0,w,line),paint)
                            if(line in 1 until h){
                                paint.color=0xff86e4c8.toInt();paint.strokeWidth=2f
                                canvas.drawLine(0f,line.toFloat(),w.toFloat(),line.toFloat(),paint)
                            }
                            liveImage=thumb
                        }
                    }
                    if(reuse==null && stageCache.eligible(n) && !stopped) {
                        val stats=StudioStats.read(app)
                        if(stats.mb>2300 && stats.thermalLevel<3)stageCache.store(n,previousImage,image)
                        else stageCache.clear()
                    }
                    if(previousImage!==image)previousImage.recycle()
                    if(stage+1<post.size && !committedNextStage)checkpoint(stage+1,null,image)
                    fraction=0f
                    val took=android.os.SystemClock.elapsedRealtime()-began-waitedMs
                    StudioMetrics.current?.time(n.kind.name,took/1000.0)
                    measurements=measurements+("#"+n.id+" "+n.title+" · "+took+" ms"+if(reuse!=null)" · cached" else "")
                    val done=StudioEvidence.node(n.kind.name,n.params,inW,inH,image.width,image.height,took)
                    StudioMetrics.current?.apply{
                        if(reuse!=null)reusedNodes++
                        nodes.add(done+if(reuse!=null)" cached" else "")
                    }
                    track("Node #${n.id} $done $took ms · "+runCatching{StudioStats.read(app).line()}.getOrDefault("no reading"))
                }
            }finally { BackendIdle.end(); RunLock.release("studio-chain") }
        }
        check(!stopped){"cancelled"}
        stagedImage=null
        if(pipe.save) {
            val saveStart=android.os.SystemClock.elapsedRealtime()
            stageMarker("Saving PNG")
            status="Saving PNG"
            // Publish a complete PNG, then promote it in the same directory without
            // another full file copy. Leave last.png untouched if gallery saving fails.
            val temp=File(app.filesDir,"last.pending.png")
            val saved:String
            try {
                val encoding=android.os.SystemClock.elapsedRealtime()
                temp.outputStream().use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) }
                StudioMetrics.current?.elapsed("PNG",encoding)
                check(!stopped){"cancelled"}
                saved=ImageSaver.savePngFile(app,temp,p.prefix,if(embed) PngInfo.Info("","",snapshot.json()) else null)
                if(checkpointOwned){recovery.clear();canResume=false}
                if(!temp.renameTo(last))temp.copyTo(last,overwrite=true)
            }finally{ temp.delete() }
            gridSheet?.takeIf{it.accepts(snapshot)}?.let{sheet->
                runCatching{
                    sheet.add(snapshot,image)
                    if(sheet.done()){
                        saveExtra(sheet.bitmap(),"Studio_Grid")
                        track("Saved comparison sheet")
                        sheet.close();gridSheet=null
                    }
                }.onFailure{sheet.close();gridSheet=null;track("Comparison sheet failed");notice="Individual images saved. Could not write the comparison sheet."}
            }
            val entry=Lab.record(snapshot,image,android.os.SystemClock.elapsedRealtime()-start)
            stagedImage=SavedImage(saved,p.prefix,entry.orEmpty()).also(::storeImage)
            StudioMetrics.current?.elapsed("SAVE",saveStart)
            track("Saved PNG after ${android.os.SystemClock.elapsedRealtime()-start} ms")
        }else track("Preview complete. No gallery output.")
        return image
    }
    private fun renderWithPolicy(snapshot:StudioGraph,pipe:StudioPipeline):android.graphics.Bitmap{
        val p=pipe.first
        val m=checkNotNull(StudioMetrics.current)
        val held=BackendProcess.isRunning && BackendProcess.launchedKeptBytes>0L
        val trial=prefs.getBoolean("keepMoss81",false) && DeviceProbe.caps().arch==81 &&
            p.parts.isEmpty() && p.adapters.isEmpty() && p.subtraction==0.0 && p.layout.isBlank() &&
            pipe.guides.isEmpty() && pipe.stages.isEmpty() && p.width<=1024 && p.height<=1024 &&
            DeviceProbe.ditMapCapFor(PocketPack.MODEL)==null
        val eligible=trial && StudioStats.read(app).let{it.thermalLevel<2 && it.mb>=if(held)3072 else 8192}
        if(held && !eligible)BackendProcess.stop()
        m.requestRetention=eligible
        m.attemptedRetention=held && eligible
        try{
            return try{
                renderSelected(snapshot,p).also{
                    m.retentionMode=when{
                        !eligible->"off"
                        !m.attemptedRetention->"streamed"
                        held->"warm-request"
                        else->"cold-request"
                    }
                }
            }catch(e:Exception){
                if(!m.attemptedRetention || stopped || e is CancellationException || failureKind(e)=="cancelled")throw e
                // Only retry the base render. No image nodes or gallery writes have run.
                prefs.edit().putBoolean("keepMoss81",false).apply()
                BackendProcess.stop()
                ops.dropNodeCache()
                m.requestRetention=false
                m.retentionMode="fallback"
                track("Retained MOSS failed · retrying once with streaming")
                status="Retrying with streamed MOSS"
                check(!stopped){"cancelled"}
                StudioNative.prepare(app,p,pipe.guides,pipe.continuations,live,compact){stopped}
                renderSelected(snapshot,p)
            }
        }finally{
            m.requestRetention=false
            if(m.attemptedRetention && (stopped || m.retentionMode=="off" ||
                StudioStats.read(app).let{it.mb<2400 || it.thermalLevel>=3}))BackendProcess.stop()
        }
    }
    private fun renderSelected(snapshot:StudioGraph,p:StudioPlan):android.graphics.Bitmap {
        if (p.subtraction == 0.0) return renderImage(snapshot,p,null)
        status = "Preparing Negative Subtract"
        track("Negative Subtract requested amount=${p.subtraction}")
        BackendProcess.stop()
        ops.dropNodeCache()
        val session = StudioSubtract.begin(app,p.subtraction)
        return try {
            renderImage(snapshot,p,session)
        } finally {
            StudioSubtract.end()
            BackendProcess.stop()
            ops.dropNodeCache()
        }
    }

    private fun renderImage(snapshot: StudioGraph, p: StudioPlan, session: StudioSubtract.Session?): android.graphics.Bitmap {
        val started = android.os.SystemClock.elapsedRealtime()
        if(p.speed!=0.0)track("Requested SFT 4-step schedule. Guidance "+if(p.cfg>1)"standard" else if(p.subtraction>0)"subtraction" else "single pass")
        track("MOSS ${p.width}x${p.height} steps=${p.steps} cfg=${p.cfg} seed=${p.seed} sampler=${p.scheduler} speed=${p.speed} adapters=${p.adapters.size}")
        if(p.adapters.isNotEmpty()) track("LoRA strengths "+p.adapters.joinToString(", ") { it.second.toString() })
        lastIssue = ""
        SelectedModel.set(app, PocketPack.MODEL)
        val base = defaultWorkflow()
        val nodes = base.graph.nodes.map { n ->
            val settings = when (n.id) {
                "prompt" -> mapOf("prompt" to p.positive, "negative" to p.negative)
                "generate" -> mapOf("model" to PocketPack.MODEL, "width" to p.width.toString(), "height" to p.height.toString(),
                    "seed" to p.seed.toString(), "cfg" to p.cfg.toString(), "steps" to p.steps.toString(), "scheduler" to p.scheduler,
                    // Include the separately dispatched speed multiplier in the generator cache key.
                    "studioSpeed" to p.speed.toString(),
                    "studioPlan" to snapshot.pipeline().let{it.continuations.toString()+"/"+it.guides.map{r->r.params}.toString()+"/"+compact+"/"+"${p.rescale}/${p.taper}"},
                    MossLayout.PARAM to p.layout,
                    SdSampler.LORAS to p.adapters.joinToString(", ") { (name,w) -> "$name@$w" })
                else -> emptyMap()
            }
            n.copy(params = n.params + settings)
        }
        val native = base.copy(graph = base.graph.copy(nodes = nodes))
        val job = ApiCore.Prepared("s" + System.currentTimeMillis(), native)
        speed = p.speed
        stats("Before MOSS")
        var previous=-1
        val encoderDone=java.util.concurrent.atomic.AtomicBoolean()
        var cached=false
        StudioTiming.listener={ stage,seconds ->
            StudioMetrics.current?.time(stage,seconds)
            track("Native $stage ${seconds}s")
            if(stage=="TEXT") {
                encoderDone.set(true)
                status="Sampling 1 / ${p.steps}"
                lit=setOf(StudioType.SAMPLE)
            } else if(stage=="DIT") {
                status="Decoding"
                lit=setOf(StudioType.DECODE,StudioType.VAE)
            }
        }
        try {
            check(!stopped) { "cancelled" }
            val (answer, direct) = engine.runStudioImage(job) { event, data ->
                when (event) {
                    "node" -> {
                        status = when(data.optString("node")) {
                            "generate" -> "Encoding prompt"
                            "prompt" -> "Preparing"
                            else -> "Preparing output"
                        }
                        lit=when(data.optString("node")) {
                            "generate" -> if (session == null) setOf(StudioType.CLIP,StudioType.ADVANCED,StudioType.REFERENCE,StudioType.TEXT)
                                    else setOf(StudioType.CLIP,StudioType.ADVANCED,StudioType.REFERENCE,StudioType.TEXT,StudioType.SUBTRACT)
                            "prompt" -> setOf(StudioType.TEXT,StudioType.ADVANCED)
                            else -> setOf(StudioType.SAVE)
                        }
                        track("$status at ${android.os.SystemClock.elapsedRealtime()-started} ms")
                    }
                    "progress" -> {
                        val step = data.optInt("step")
                        val total = data.optInt("total", p.steps).coerceAtLeast(1)
                        if(step!=previous) {
                            previous=step
                            val decode=total==p.steps+1 && step>=p.steps
                            val shown=step.coerceIn(0,p.steps)
                            fraction=(step.toFloat()/total).coerceIn(0f,1f)
                            status=when {
                                decode -> "Decoding"
                                step==0 && !encoderDone.get() -> "Encoding prompt"
                                step==0 -> "Sampling 1 / ${p.steps}"
                                else -> "Sampling $shown / ${p.steps}"
                            }
                            lit=when {
                                decode -> setOf(StudioType.DECODE,StudioType.VAE)
                                step==0 && !encoderDone.get() -> if (session == null) setOf(StudioType.CLIP,StudioType.ADVANCED,StudioType.REFERENCE,StudioType.TEXT)
                                    else setOf(StudioType.CLIP,StudioType.ADVANCED,StudioType.REFERENCE,StudioType.TEXT,StudioType.SUBTRACT)
                                else -> setOf(StudioType.SAMPLE)
                            }
                            track("$status at ${android.os.SystemClock.elapsedRealtime()-started} ms")
                            if(step==1 || decode) stats("Stage")
                        }
                    }
                    "done_node" -> {
                        val outcome = data.optString("outcome")
                        if (data.optString("node")=="generate" && outcome=="cached") cached=true
                        if (outcome == "failed") lastIssue = data.optString("detail")
                        track("$status · $outcome in ${data.optLong("ms")} ms")
                    }
                }
            }
            check(!stopped) { "cancelled" }
            if (answer.has("error")) {
                val problem=answer.getString("error")
                if(problem=="the backend did not start for this flow") {
                    val issue=lastIssue
                    val launched=StudioStartup.hasProcess(issue)
                    val (detail,summary)=StudioStartup.describe(issue,
                        if(launched)BackendProcess.failureReason() else null,
                        if(launched)BackendProcess.newestLaunch() else emptyList())
                    val mode=when(LabShared.active?.direct){true->"handles";false->"links";null->"private"}
                    track("Backend startup · "+mode+" · "+summary)
                    error("Backend could not start ("+mode+").\n"+detail+"\n\nMenu → Studio settings → Export logs saves the startup diagnosis.")
                }
                error(problem + if (lastIssue.isBlank()) "" else "\n$lastIssue")
            }
            if (session != null) track("Negative Subtract ${session.confirmation()} amount=${session.amount}")
            val bitmap = direct ?: run {
                val output = answer.getJSONArray("results").optJSONObject(0) ?: error(lastIssue.ifBlank { "No image returned." })
                val file = engine.resultFileOf(output.getString("url"))
                checkNotNull(BitmapFactory.decodeFile(file.path)) { "Cannot decode result." }
            }
            if(!cached)StudioNative.confirm(app)
            StudioMetrics.current?.let { it.cached=cached; it.directFrame=direct!=null }
            if (direct != null) track("MOSS frame received in memory")
            check(!stopped) { "cancelled" }
            return bitmap
        } catch (e: Exception) {
            val category=failureKind(e)
            track("Failure: $category, ${e.javaClass.simpleName}, stage=$status")
            throw e
        } finally { StudioTiming.listener=null; speed = 1.0 }
    }
}

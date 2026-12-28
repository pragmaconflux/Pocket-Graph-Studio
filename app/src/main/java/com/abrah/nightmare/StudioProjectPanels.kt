package com.abrah.nightmare

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal fun StudioEngine.openBranch(g:StudioGraph,title:String){
    if(openTab(g,title,null))panel=""
}

@Composable internal fun RunSummary(vm:StudioEngine){
    val plan=remember(vm.graph){runCatching{vm.graph.pipeline()}}
    plan.onSuccess{p->
        val ctx=LocalContext.current
        val estimate by produceState("",p){
            value=withContext(Dispatchers.IO){
                runCatching{
                    val source=p.load
                    val est=if(source==null)p.estimate(p.first.width,p.first.height) else{
                        val info=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                        android.graphics.BitmapFactory.decodeFile(imageFile(ctx,source.value("photo")).path,info)
                        p.estimate(info.outWidth,info.outHeight)
                    }
                    val last=vm.options.getInt(p.memoryKey(),0)
                    val free=StudioStats.read(ctx).mb
                    val peak=if(last>0)" · previous app peak $last MiB" else ""
                    ""+est.width+" × "+est.height+" · estimated pixel buffers "+est.mib+" MiB · $free MiB free"+peak
                }.getOrElse{it.message?:"Estimate unavailable"}
            }
        }
        Note(estimate)
        Note("Pixel estimate excludes model weights and driver allocations.")
        if(p.guides.isNotEmpty())Note("KSampler #"+p.sampler+" · guides "+p.guides.joinToString{"#"+it.id},StudioChrome.mint)
    }.onFailure{Note(it.message?:"Check workflow connections.")}
    if(vm.busy && vm.live)vm.liveImage?.let{Image(it.asImageBitmap(),"Current draft",Modifier.fillMaxWidth().heightIn(max=280.dp))}
}

@Composable internal fun ProjectPanel(vm:StudioEngine){
    val scope=rememberCoroutineScope()
    val ctx=LocalContext.current
    var pending by remember{mutableStateOf(false)}
    fun run(action: suspend ()->Unit){
        if(pending)return
        pending=true
        scope.launch{
            try{action()}catch(e:CancellationException){throw e}
            catch(e:Exception){vm.notice=e.message?:"Could not open this item."}
            finally{pending=false}
        }
    }
    val title=vm.tabs[vm.tab].name
    when(vm.panel){
        "Create & manage"->{
            StudioSection("Create"){
                StudioRow("Workflow templates",StudioIcon.GRAPH){vm.panel="Templates"}
                StudioRow("Sketch to image",StudioIcon.PLUS){vm.panel="Sketch"}
                StudioRow("Batch & variations",StudioIcon.QUEUE){vm.panel="Batch & variations"}
                StudioRow("Parameter comparison",StudioIcon.GRID){vm.panel="Test grid"}
            }
            vm.preview?.let{b->
                StudioSection("Branch from last result"){
                    listOf(StudioTemplate.PAINT,StudioTemplate.EXTEND,StudioTemplate.PHOTO).forEach{t->
                        StudioRow(t.label,StudioIcon.PICTURE,enabled=!pending && !vm.busy){
                            if(t==StudioTemplate.EXTEND)vm.panel="Extend canvas"
                            else run{
                                val g=withContext(Dispatchers.IO){t.create(storePhoto(ctx,b))}
                                vm.openBranch(g,t.label)
                            }
                        }
                    }
                }
                Note("Keeps the original. Branches use a working copy up to 2,048 px on the long side.")
            }
            StudioSection("Organize"){
                for(label in listOf("Node groups","Workflow versions","Generation timeline"))
                    StudioRow(label,StudioIcon.FOLDER){vm.panel=label}
            }
        }
        "Extend canvas"->vm.preview?.let{b->
            var side by remember{mutableStateOf("Right")}
            var pixels by remember{mutableIntStateOf(128)}
            var words by remember{mutableStateOf("")}
            val scale=minOf(1.0,2048.0/maxOf(b.width,b.height))
            val width=maxOf(1,(b.width*scale).toInt())
            val height=maxOf(1,(b.height*scale).toInt())
            val params=StudioType.EXTEND.defaults+mapOf("side" to side,"pixels" to pixels.toString())
            val op=StudioNode(1,StudioType.EXTEND,0f,0f,params=params)
            val w=width+op.border("Left")+op.border("Right")
            val h=height+op.border("Top")+op.border("Bottom")
            Canvas(Modifier.fillMaxWidth().height(212.dp).background(StudioChrome.background)){
                val ratio=minOf(size.width/w,size.height/h)
                val x=(size.width-w*ratio)/2
                val y=(size.height-h*ratio)/2
                drawRect(StudioChrome.mint.copy(.28f),androidx.compose.ui.geometry.Offset(x,y),androidx.compose.ui.geometry.Size(w*ratio,h*ratio))
                drawImage(b.asImageBitmap(),
                    dstOffset=androidx.compose.ui.unit.IntOffset((x+op.border("Left")*ratio).toInt(),(y+op.border("Top")*ratio).toInt()),
                    dstSize=androidx.compose.ui.unit.IntSize(maxOf(1,(width*ratio).toInt()),maxOf(1,(height*ratio).toInt())))
            }
            Note("Green marks the new area · $w × $h px")
            Level("Border","$pixels px"){Slider(pixels.toFloat(),{pixels=it.toInt()},it,valueRange=32f..512f,steps=14)}
            ExpandDirection(side){side=it}
            OutlinedTextField(words,{words=it.take(4096)},Modifier.fillMaxWidth(),label={Text("Describe the new area")})
            if(w*h>9437184)Note("Reduce the border or choose fewer sides.",MaterialTheme.colorScheme.error)
            Tool("Open expanded workflow",on=true,enabled=w*h<=9437184 && !pending && !vm.busy){run{
                val g=withContext(Dispatchers.IO){StudioTemplate.EXTEND.create(storePhoto(ctx,b))}
                val extend=g.nodes.single{it.kind==StudioType.EXTEND}
                vm.openBranch(g.replace(extend.copy(params=params)).withPromptSuffix(words),"Extend "+side)
            }}
        }
        "Sketch"->SketchPad(vm)
        "Templates"->{
            Note("Opens a new workflow. Select a local photo in Load Image for image edits.")
            StudioTemplate.entries.forEach{t->
                Tool(t.label,Modifier.fillMaxWidth()){run{vm.openBranch(t.create(),t.label)}}
                Note(t.hint)
            }
        }
        "Batch & variations"->{
            RunSummary(vm)
            var count by remember{mutableIntStateOf(4)}
            var increment by remember{mutableStateOf(false)}
            var compare by remember{mutableStateOf(vm.graph.saveNode()!=null)}
            var lines by remember{mutableStateOf("")}
            OutlinedTextField(lines,{lines=it.take(8192)},Modifier.fillMaxWidth(),minLines=2,maxLines=6,
                label={Text("Optional prompt additions · one per line")})
            val variants=lines.lines().map{it.trim()}.filter{it.isNotEmpty()}.ifEmpty{listOf("")}
            val total=variants.size*count
            Level("Seeds per prompt","$count"){Slider(count.toFloat(),{count=it.toInt()},it,valueRange=1f..16f,steps=14)}
            Toggle("Sequential seeds",increment,"Starts at the sampler seed. Zero picks a random starting seed."){increment=it}
            Toggle("Save comparison sheet",compare,enabled=vm.graph.saveNode()!=null){compare=it}
            Note("For variations of a photo, start with Image to image. The queue holds 16 jobs.")
            if(total>16)Note("Reduce seeds or lines to fit the 16-job queue.",MaterialTheme.colorScheme.error)
            Tool("Queue $total",on=true,enabled=!vm.busy && total<=16){run{
                val base=vm.graph.variations(count,increment)
                val jobs=variants.flatMap{suffix->base.map{it.withPromptSuffix(suffix)}}
                val labels=jobs.mapIndexed{i,g->"P"+(i/count+1)+" · Seed "+g.pipeline().first.seed}
                if(compare)vm.submitSheet(jobs,labels,if(variants.size>1)count else minOf(4,count))
                else vm.submit(jobs)
                vm.panel=""
            }}
        }
        "Node groups"->{
            Note("Select nodes on the canvas and choose Group to save a reusable copy. Tap a collapsed header to expand it.")
            vm.graph.nodes.map{it.group}.distinct().filter{it.isNotBlank()}.forEach{name->
                val folded=name in vm.foldedGroups
                Tool((if(folded)"Expand " else "Collapse ")+name){
                    vm.foldedGroups=if(folded)vm.foldedGroups-name else vm.foldedGroups+name
                    vm.selectedIds=emptySet();vm.reset++;vm.panel=""
                }
            }
            Heading("Saved groups")
            var names by remember{mutableStateOf(vm.groups.names())}
            var remove by remember{mutableStateOf("")}
            for(name in names)Tools{
                Tool("Insert $name"){run{
                    val f=withContext(Dispatchers.IO){vm.groups.open(name)}
                    vm.change(vm.graph.insertGroup(f,name));vm.reset++;vm.panel=""
                }}
                Tool(if(remove==name)"Confirm deletion" else "Remove"){if(remove!=name)remove=name else run{
                    withContext(Dispatchers.IO){vm.groups.delete(name)};names=names-name
                }}
            }
        }
        "Workflow versions"->{
            var files by remember(title){mutableStateOf(vm.versions.entries(title))}
            Note("Last 12 revisions of $title. Open any revision as a separate branch.")
            Tool("Save checkpoint",enabled=!pending){run{
                val g=vm.graph
                files=withContext(Dispatchers.IO){vm.versions.remember(title,g);vm.versions.entries(title)}
            }}
            files.forEach{f->
                Tool(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(f.lastModified()))){run{
                    vm.openBranch(withContext(Dispatchers.IO){StudioGraph.read(f.readText())},"Branch $title")
                }}
            }
        }
    }
}

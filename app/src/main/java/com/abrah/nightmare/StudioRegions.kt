package com.abrah.nightmare

internal fun StudioGraph.appendRegion():StudioGraph{
    val sampler=samplerNode()
    val owner=index[sampler.ins["positive"]]?.takeIf{it.kind==StudioType.SUBTRACT}?:sampler
    val prev=owner.ins["positive"]?:error("Connect a positive prompt first.")
    val next=add(StudioType.REGION,owner.x+owner.width+72f,owner.y)
    val n=next.nodes.last()
    val side=if(nodes.count{it.kind==StudioType.REGION}%2==0)"Left" else "Right"
    return next.replace(n.copy(params=n.params+("placement" to side))).connect(prev,n.id,"positive").connect(n.id,owner.id,"positive").arrangeByDepth()
}

internal fun StudioGraph.withRegions():StudioGraph{
    if(nodes.none{it.kind==StudioType.REGION})return this
    val resolved=mutableMapOf<Int,StudioNode>()
    fun flatten(n:StudioNode):StudioNode{
        resolved[n.id]?.let{return it}
        val boxes=mutableListOf<MossLayout.Box>()
        var part=n
        var layout=MossLayout.Layout()
        var steps=0
        while(part.kind in listOf(StudioType.REGION,StudioType.LAYOUT)){
            require(++steps<=64){"Regional prompt loop."}
            if(part.kind==StudioType.REGION){
                part.params.forEach{(k,v)->StudioGraph.validateField(k,v)}
                val text=part.value("phrase").trim()
                require(text.isNotEmpty()){"Describe the subject in Regional Prompt #${part.id}."}
                val coords=when(part.value("placement")){
                    "Left"->listOf(0,0,50,100)
                    "Right"->listOf(50,0,50,100)
                    "Top"->listOf(0,0,100,50)
                    "Bottom"->listOf(0,50,100,50)
                    "Center"->listOf(25,20,50,60)
                    else->listOf("x","y","regionWidth","regionHeight").map{part.value(it).toInt()}
                }
                val (x,y,w,h)=coords
                require(x+w<=100&&y+h<=100){"The region extends past the canvas. Reduce its size."}
                boxes.add(MossLayout.Box(caption=text,x1=x/100.0,y1=y/100.0,x2=(x+w)/100.0,y2=(y+h)/100.0))
            }else{
                val old=MossLayout.read(part.value("layout"))
                layout=old.copy(boxes=old.boxes+layout.boxes,meta=old.meta+layout.meta)
            }
            part=index[part.ins["positive"]]?:error("Connect the regional prompt to a positive prompt.")
        }
        require(part.kind==StudioType.TEXT){"Place regions after the positive prompt and before subtraction."}
        val json=MossLayout.write(layout.copy(boxes=layout.boxes+boxes.reversed()))
        return n.copy(kind=StudioType.LAYOUT,params=mapOf("layout" to json),ins=mapOf("positive" to part.id)).also{resolved[n.id]=it}
    }
    for(n in nodes.filter{it.kind==StudioType.SAMPLE}){
        val owner=index[n.ins["positive"]]?.takeIf{it.kind==StudioType.SUBTRACT}?:n
        val p=index[owner.ins["positive"]]?:continue
        if(p.kind in listOf(StudioType.REGION,StudioType.LAYOUT))flatten(p)
    }
    return StudioGraph(nodes.map{resolved[it.id]?:it})
}

internal fun alignRegions(value:String,width:Int,height:Int,mode:String):String{
    val layout=MossLayout.read(value)
    val boxes=layout.boxes.ifEmpty { List(2){MossLayout.Box(x1=it/2.0,y1=0.0,x2=(it+1)/2.0,y2=1.0)} }
    fun grid(a:Double,b:Double,size:Int):Pair<Double,Double>{
        val units=maxOf(1,size/16)
        val lo=kotlin.math.round(a*units).toInt().coerceIn(0,units-1)
        val hi=kotlin.math.round(b*units).toInt().coerceIn(lo+1,units)
        return lo.toDouble()/units to hi.toDouble()/units
    }
    return MossLayout.write(layout.copy(boxes=boxes.mapIndexed{i,b->
        val lo=i.toDouble()/boxes.size
        val hi=(i+1.0)/boxes.size
        when(mode){
            "Rows"->b.copy(x1=0.0,x2=1.0,y1=lo,y2=hi)
            "Columns"->b.copy(x1=lo,x2=hi,y1=0.0,y2=1.0)
            else->{
                val x=grid(b.x1,b.x2,width)
                val y=grid(b.y1,b.y2,height)
                b.copy(x1=x.first,x2=x.second,y1=y.first,y2=y.second)
            }
        }
    }))
}

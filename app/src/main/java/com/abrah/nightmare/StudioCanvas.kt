package com.abrah.nightmare

import android.content.Context
import android.graphics.*
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.*

/** The same world coordinates drive drawing, hit testing and saved node positions. */
internal class StudioCanvas(ctx: Context) : View(ctx) {
    companion object {
        const val W = 260f
        private const val SOCKET = 54f
        private const val STEP = 27f
        private const val SIZE_REACH_DP = 12f
        fun color(type: String) = when (type) {
            "MODEL" -> 0xffbc91ee
            "CLIP" -> 0xffffd167
            "VAE" -> 0xffff7b7b
            "CONDITIONING" -> 0xffffa368
            "LATENT" -> 0xffee90ba
            "IMAGE" -> 0xff79c6f6
            else -> 0xff8be0b6
        }.toInt()
    }
    var thumbnails: Map<String, Bitmap> = emptyMap()
    lateinit var vm: StudioEngine
    var edit: (Int) -> Unit = {}
    var quickEdit: (Int, String, Float, Float) -> Unit = { _,_,_,_ -> }
    var showImage: () -> Unit = {}
    var tip: (String?) -> Unit = {}
    var zoomChanged: (Int) -> Unit = {}
    var actions: (Int) -> Unit = {}
    var addMenu: () -> Unit = {}
    private var panButton = false
    private var contextButton = false
    private var spacePan = false
    private var previousClick = 0L
    private var previousNode = 0
    init { isFocusable = true; isFocusableInTouchMode = true }
    fun space(down: Boolean) { spacePan = down }
    override fun onWindowFocusChanged(hasWindowFocus:Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            spacePan=false
            panButton=false
            contextButton=false
            removeCallbacks(hold)
            draft=null
        }
    }
    private fun select(id:Int) {
        val node=vm.graph.index[id] ?: return
        if(node.group in vm.foldedGroups)vm.foldedGroups=vm.foldedGroups-node.group
        active=id
        if (node.x*scale+dx<0 || (node.x+node.width)*scale+dx>width ||
            node.y*scale+dy<0 || (node.y+node.height)*scale+dy>height) {
            dx=width/2f-(node.x+node.width/2)*scale
            dy=height/2f-(node.y+node.height/2)*scale
        }
        invalidate()
    }
    fun shortcut(command:String):Boolean {
        if(draft!=null)return false
        val n=vm.graph.index[active]
        val g=vm.graph
        try {
            when(command) {
                "fit" -> fit()
                "zoomIn" -> zoom(1.18f)
                "zoomOut" -> zoom(1/1.18f)
                "clear" -> { clearCable(); active=0 }
                "next","prev" -> if(g.nodes.isNotEmpty()) {
                    val i=g.nodes.indexOfFirst { it.id==active }
                    val index=if(command=="next") (i+1)%g.nodes.size else if(i<=0) g.nodes.lastIndex else i-1
                    requestFocus()
                    select(g.nodes[index].id)
                }
                "paste" -> {
                    if(Lab.clip.isEmpty()) { vm.notice="Copy a node first."; return true }
                    require(g.nodes.size+Lab.clip.size<=64) { "The canvas supports up to 64 nodes." }
                    val pasted=StudioGraph(LabGraph.paste(g.nodes,Lab.clip))
                    vm.change(pasted)
                    select(pasted.nodes.last().id)
                }
                "panLeft" -> dx+=48*dpi
                "panRight" -> dx-=48*dpi
                "panUp" -> dy+=48*dpi
                "panDown" -> dy-=48*dpi
                else -> {
                    if(n==null) return false
                    when(command) {
                        "edit" -> edit(active)
                        "actions" -> actions(active)
                        "bypass" -> vm.change(g.toggleBypass(n.id))
                        "fold" -> vm.change(g.replace(n.copy(collapsed=!n.collapsed)))
                        "copy" -> { Lab.clip.clear(); Lab.clip.add(n); Lab.note("Node copied") }
                        "delete" -> { vm.change(g.remove(active));active=0;clearCable() }
                        "duplicate" -> { val next=g.duplicate(active); vm.change(next); select(next.nodes.last().id) }
                        "left","right","up","down" -> {
                            if(n.pinned){tip("Position locked · long-press to unlock");return true}
                            val mx=when(command){"left"->-1;"right"->1;else->0}
                            val my=when(command){"up"->-1;"down"->1;else->0}
                            val move=StudioMove(g,n,vm.selectedIds)
                            val target=move.nudge(mx,my,vm.snapNodes)
                            vm.change(g.copy(nodes=g.nodes.map{move.apply(it,target)}))
                            select(active)
                        }
                        else -> return false
                    }
                }
            }
        } catch(e:Exception) { vm.notice=e.message }
        invalidate()
        return true
    }
    override fun onGenericMotionEvent(event:MotionEvent):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_SCROLL) {
            val v=event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val h=event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if((event.metaState and android.view.KeyEvent.META_SHIFT_ON)!=0) dx+=(v+h)*48*dpi
            else {
                dx+=h*48*dpi
                if(v!=0f) zoom(1.16f.pow(v.coerceIn(-8f,8f)),event.x,event.y)
            }
            invalidate()
            return true
        }
        return super.onGenericMotionEvent(event)
    }
    override fun onResolvePointerIcon(event:MotionEvent,pointerIndex:Int):android.view.PointerIcon {
        val pos=world(event.x,event.y)
        val n=hit(pos)
        val icon=when {
            n==null || n.pinned -> android.view.PointerIcon.TYPE_GRAB
            !n.collapsed && pos.x>n.x+n.width-23 && pos.y>n.y+n.height-23 -> android.view.PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
            n.fieldAt(pos.y-n.y)=="text" -> android.view.PointerIcon.TYPE_TEXT
            else -> android.view.PointerIcon.TYPE_HAND
        }
        return android.view.PointerIcon.getSystemIcon(context,icon)
    }
    private var appearanceKey:List<Any> = emptyList()
    fun appearance(theme:Int,grid:Int,mini:Boolean,alpha:Float,box:Boolean,selected:Set<Int>) {
        val key=listOf(theme,grid,mini,alpha,box,selected,vm.wiring,vm.corner,vm.accent)
        if(key!=appearanceKey){appearanceKey=key;invalidate()}
    }
    private var marquee:RectF?=null
    private var moving:StudioMove?=null
    private fun moved(n:StudioNode):StudioNode {
        if(n.pinned)return n
        val d=draft?:return n
        if(resizing)return if(n.id==d.id)d else n
        return moving?.apply(n,d)?:n
    }
    private var resizing = false
    private var sizing:StudioResize?=null
    private var sizeMatch:SizeMatch?=null
    private val hold = Runnable {
        if (!drag && !pinch && active != 0 && cable == 0) {
            pinch = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            actions(active)
        }
    }
    private var revision = -1
    private val dpi = resources.displayMetrics.density
    private var scale = dpi
    private var dx = 0f
    private var dy = 0f
    private var active = 0
    private var cable = 0
    private var draft: StudioNode? = null
    private var drag = false
    private var pinch = false
    private var from = PointF()
    private var origin = PointF()
    private var cursor = PointF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val promptPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f }
    private val thin = Typeface.create("sans-serif", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    fun sync(rev: Int) {
        if (rev != revision) { revision = rev; cable = 0; active = 0; draft = null; post { fit() } }
        if (cable != 0 && cable !in vm.graph.index) clearCable()
        invalidate()
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (oldw != w || oldh == 0) post { fit() }
    }
    private fun displayed():List<StudioNode> = vm.graph.visibleNodes(vm.foldedGroups)
    fun fit() {
        if (!::vm.isInitialized || width == 0 || height == 0) return
        val all = displayed()
        val x = all.minOfOrNull { it.x } ?: 0f
        val y = all.minOfOrNull { it.y } ?: 0f
        val w = (all.maxOfOrNull { it.x + it.width } ?: W) - x
        val h = (all.maxOfOrNull { it.y + it.height } ?: W) - y
        scale = min(width / (w + 104f), height / (h + 74f)).coerceIn(dpi * .1f, dpi * 1.5f)
        dx = width / 2f - (x + w/2) * scale
        dy = height / 2f - (y + h/2) * scale
        zoomChanged((scale / dpi * 100).roundToInt())
        invalidate()
    }
    fun zoom(factor: Float, x: Float = width / 2f, y: Float = height / 2f) {
        val next = (scale * factor).coerceIn(dpi * .1f, dpi * 2.8f)
        dx = x - (x - dx) * next / scale
        dy = y - (y - dy) * next / scale
        scale = next
        zoomChanged((scale / dpi * 100).roundToInt())
        invalidate()
    }
    fun add(type: StudioType,custom:Map<String,String>?=null) {
        val base = if(type in edits || type in listOf(StudioType.UPSCALE,StudioType.SHARP,StudioType.CUTOUT,StudioType.BACKDROP)) vm.graph.insertImage(type)
        else if(type==StudioType.PREVIEW && vm.graph.nodes.any{it.kind==StudioType.SAVE}) {
            val save=vm.graph.nodes.first { it.kind==StudioType.SAVE }
            val next=vm.graph.add(type,save.x+save.width+60f,save.y)
            next.replace(next.nodes.last().copy(ins=save.ins))
        } else if (type==StudioType.REGION) vm.graph.appendRegion() else if (type == StudioType.LAYOUT) vm.graph.addLayout() else if (type == StudioType.SUBTRACT) vm.graph.addSubtraction() else if (type == StudioType.LORA) vm.graph.insertLora((width/2f-dx)/scale,(height/2f-dy)/scale) else {
            fun place(v:Float)=if(vm.snapNodes)snapCoordinate(v) else v
            val added=vm.graph.add(type,place((width/2f-dx)/scale-W/2),place((height/2f-dy)/scale-65f))
            if(type==StudioType.TEXT)added.connectPromptEncoder() else added
        }
        val g=if(custom==null)base else base.replace(base.nodes.last().copy(params=custom))
        vm.change(g)
        active = g.nodes.last().id
        if (type==StudioType.REFERENCE || type in edits || type==StudioType.UPSCALE || type==StudioType.PREVIEW || type == StudioType.SUBTRACT || type == StudioType.LAYOUT || type == StudioType.LORA) vm.reset++ else if (scale < dpi * .7f) zoom(dpi * .87f / scale)
        edit(active)
    }
    private fun world(x: Float, y: Float) = PointF((x-dx)/scale, (y-dy)/scale)
    private val detector = ScaleGestureDetector(ctx, object: ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoom(d.scaleFactor, d.focusX, d.focusY); return true }
    }).apply { isQuickScaleEnabled = false }
    private var dragPort:Pair<StudioNode,String>?=null
    private fun clearCable() { cable = 0;dragPort=null; tip(null) }
    private fun outputAt(p:PointF)=displayed().asReversed().firstOrNull{
        it.socketOutput.isNotEmpty() && !it.collapsed && abs(it.x+it.width-p.x)<30 && abs(it.y+SOCKET-p.y)<STEP/2
    }
    private fun reroute(original:Pair<StudioNode,String>,dest:Pair<StudioNode,String>?){
        val (n,key)=original
        val src=outputAt(cursor)
        try {
            when{
                src!=null->vm.change(vm.graph.connect(src.id,n.id,key))
                dest!=null && key in n.ins && dest!=original->{
                    val detached=vm.graph.replace(n.copy(ins=n.ins-key))
                    vm.change(detached.connect(n.ins.getValue(key),dest.first.id,dest.second))
                }
                else->tip("Release on a matching socket. Tap a connected input to unplug.")
            }
        }catch(e:Exception){vm.notice=e.message}
        clearCable()
    }
    private fun hit(p: PointF): StudioNode? = displayed().asReversed().firstOrNull {
        p.x in (it.x-15f)..(it.x+it.width+15f) && p.y in it.y..(it.y+it.height)
    }
    private fun input(p: PointF): Pair<StudioNode, String>? {
        for (n in displayed().asReversed()) for ((i, port) in n.visibleInputs.withIndex()) {
            if (!n.collapsed && abs(n.x-p.x) < 30f && abs(n.y+SOCKET+i*STEP-p.y) <= STEP/2) return n to port.first
        }
        return null
    }
    private fun attach(node: StudioNode, key: String) {
        try {
            vm.change(if (cable == 0) node.copy(ins = node.ins - key).let(vm.graph::replace)
                else vm.graph.connect(cable, node.id, key))
        } catch (e: Exception) { vm.notice = e.message }
        clearCable()
    }
    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_MOVE) removeCallbacks(hold)
        val mouse=e.isFromSource(android.view.InputDevice.SOURCE_MOUSE)
        if(e.actionMasked==MotionEvent.ACTION_DOWN) {
            requestFocus()
            panButton=spacePan || e.isButtonPressed(MotionEvent.BUTTON_TERTIARY)
            contextButton=e.isButtonPressed(MotionEvent.BUTTON_SECONDARY)
            if(panButton || contextButton){ draft=null;clearCable() }
            if(contextButton) {
                val node=hit(world(e.x,e.y))
                active=node?.id ?: 0
                invalidate()
                if(node==null)addMenu() else actions(node.id)
            }
        }
        if(contextButton)return true
        if(panButton) {
            when(e.actionMasked) {
                MotionEvent.ACTION_DOWN->{from=PointF(e.x,e.y);origin=PointF(dx,dy)}
                MotionEvent.ACTION_MOVE->{dx=origin.x+e.x-from.x;dy=origin.y+e.y-from.y;invalidate()}
                MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->panButton=false
            }
            return true
        }
        if(e.actionMasked==MotionEvent.ACTION_DOWN){
            val group=hit(world(e.x,e.y))?.group
            if(group!=null && group in vm.foldedGroups){
                vm.foldedGroups=vm.foldedGroups-group
                clearCable();active=0;pinch=true;invalidate();return true
            }
        }
        detector.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                pinch = false
                drag = false
                from = PointF(e.x,e.y)
                origin = PointF(dx,dy)
                cursor = world(e.x,e.y)
                val n = hit(cursor)
                if(vm.selectMode || (e.metaState and android.view.KeyEvent.META_SHIFT_ON)!=0){
                    marquee=RectF(cursor.x,cursor.y,cursor.x,cursor.y)
                    clearCable();active=0;return true
                }
                dragPort=if(cable==0)input(cursor) else null
                active = n?.id ?: 0
                if(active !in vm.selectedIds)vm.selectedIds=emptySet()
                moving=n?.takeUnless{it.pinned}?.let{StudioMove(vm.graph,it,vm.selectedIds)}
                resizing = n != null && !n.pinned && !n.collapsed && cursor.x > n.x+n.width-23 && cursor.y > n.y+n.height-23
                sizing=if(resizing && n!=null)StudioResize(vm.graph,n) else null
                sizeMatch=null
                if (n != null && !mouse && dragPort==null) postDelayed(hold,ViewConfiguration.getLongPressTimeout().toLong())
                if (n != null && !n.collapsed && n.socketOutput.isNotEmpty() && abs(n.x+n.width-cursor.x)<30 && abs(n.y+SOCKET-cursor.y)<24) {
                    cable = n.id
                    tip("Connect " + n.kind.output + "  ·  tap a matching input")
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> { pinch = true; draft = null; marquee=null; clearCable() }
            MotionEvent.ACTION_MOVE -> if (!pinch) {
                val mx = e.x - from.x
                val my = e.y - from.y
                cursor = world(e.x,e.y)
                if (hypot(mx,my) > slop) drag = true
                if(marquee!=null){marquee=RectF(world(from.x,from.y).x,world(from.x,from.y).y,cursor.x,cursor.y).apply{sort()};invalidate();return true}
                if (drag && cable == 0 && dragPort==null) {
                    val n = vm.graph.index[active]
                    if (n == null || n.pinned) { dx = origin.x+mx; dy = origin.y+my }
                    else if (resizing) {
                        sizeMatch=sizing?.drag(mx/scale,my/scale,if(vm.snapSizes)SIZE_REACH_DP*dpi/scale else 0f)
                        draft=sizeMatch?.node
                    }
                    else draft = moving?.drag(mx/scale,my/scale,vm.snapNodes)
                }
            }
            MotionEvent.ACTION_UP -> if (!pinch) {
                cursor = world(e.x,e.y)
                val n = vm.graph.index[active]
                val port = input(cursor)
                when {
                    marquee!=null -> {
                        val rect=marquee!!
                        vm.selectedIds=vm.graph.nodes.filter{it.group !in vm.foldedGroups && rect.intersects(it.x,it.y,it.x+it.width,it.y+it.height)}.map{it.id}.toSet()
                        marquee=null;vm.selectMode=false
                    }
                    drag && dragPort!=null -> reroute(checkNotNull(dragPort),port)
                    draft != null -> vm.change(vm.graph.copy(nodes=vm.graph.nodes.map(::moved)))
                    port != null && (cable != 0 || port.second in port.first.ins) -> attach(port.first,port.second)
                    cable != 0 -> if (drag || active != cable) clearCable()
                    !drag && n!=null && (n.collapsed || (cursor.y-n.y<36 && cursor.x-n.x<31)) ->
                        vm.change(vm.graph.replace(n.copy(collapsed=!n.collapsed)))
                    !drag && n != null -> {
                        performClick()
                        val key = n.fieldAt(cursor.y-n.y)
                        if (n.kind in listOf(StudioType.MODEL,StudioType.CLIP,StudioType.VAE,StudioType.ADVANCED,StudioType.REFERENCE) || key in listOf("photo","mask","text","phrase","trigger","note")) edit(n.id)
                        else if (key=="enabled" && n.kind==StudioType.LORA) vm.change(vm.graph.replace(n.toggleLora()))
                        else if (key=="lora") edit(n.id)
                        else if (key != null && key != "layout" && cursor.x-n.x in 8f..(n.width-8f)) {
                            quickEdit(n.id, key, dx + (n.x+n.width/2)*scale, e.y)
                        } else if (n.kind in sinks && cursor.y > n.y + 110 && vm.preview != null) showImage()
                        else if (mouse) {
                            if(previousNode==n.id && e.eventTime-previousClick<=ViewConfiguration.getDoubleTapTimeout()) {
                                previousNode=0; edit(n.id)
                            } else {previousNode=n.id;previousClick=e.eventTime}
                        } else edit(n.id)
                    }
                }
                draft = null
                dragPort=null
            }
            MotionEvent.ACTION_CANCEL -> { marquee=null; draft = null; clearCable() }
        }
        invalidate()
        return true
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, col: Int, size: Float = 15f, strong: Boolean = false, right: Boolean = false) {
        paint.style = Paint.Style.FILL; paint.color = col; paint.textSize = size
        paint.typeface = if (strong) bold else thin
        paint.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        c.drawText(s,x,y,paint)
    }
    /** Shortens a bold title so it stays clear of the pin and node number. */
    private fun fit(s: String, room: Float, size: Float): String {
        paint.textSize = size; paint.typeface = bold
        if (paint.measureText(s) <= room) return s
        return s.take(paint.breakText(s,true,(room-paint.measureText("…")).coerceAtLeast(0f),null)).trimEnd()+"…"
    }
    private fun wire(c: Canvas, x: Float, y: Float, tx: Float, ty: Float, col: Int,
                     target: StudioNode? = null, key: String = "", nodes: List<StudioNode> = emptyList()) {
        val bend = (abs(tx-x)*.46f).coerceIn(38f,155f)
        val path = Path()
        path.moveTo(x, y)
        val blockers=if(tx>x+50 && target!=null && vm.wiring!=1)nodes.filter{
            it.id!=target.id && it.x>x+5 && it.x+it.width<tx-5 &&
            it.y<max(y,ty)+8 && it.y+it.height>min(y,ty)-8
        }else emptyList()
        if(blockers.isNotEmpty()){
            val top=blockers.minOf{it.y}-20
            val bottom=blockers.maxOf{it.y+it.height}+20
            val route=if(abs(top-y)+abs(top-ty)<abs(bottom-y)+abs(bottom-ty))top else bottom
            val left=(blockers.minOf{it.x}+x)/2
            val right=(blockers.maxOf{it.x+it.width}+tx)/2
            path.lineTo(left,y);path.lineTo(left,route);path.lineTo(right,route);path.lineTo(right,ty);path.lineTo(tx,ty)
        }else if(vm.wiring==2 && tx>x){
            val lane=(tx+x)/2
            path.lineTo(lane,y);path.lineTo(lane,ty);path.lineTo(tx,ty)
        }else if (vm.wiring!=1 && target != null && tx < x - 90 && target.y > y + 35) {
            // Use the actual free space above the destination, independent of its input slot.
            val bottom = nodes.filter { it.y+it.height <= target.y && it.x+it.width > tx && it.x < x }
                .maxOfOrNull { it.y+it.height } ?: y
            val gap = (target.y-bottom).coerceIn(18f,64f)
            val lane = when(key) { "positive" -> .30f; "negative" -> .64f; else -> .46f }
            val mid = target.y-gap*lane
            val rail = when(key) { "positive" -> 37f; "negative" -> 18f; else -> 25f }
            val right = max(x,nodes.filter { it.y < mid && it.y+it.height>y && it.x>=tx-12 }.maxOfOrNull { it.x+it.width } ?: x) + rail
            val left = tx - when(key) { "positive" -> 18f; "negative" -> 37f; else -> rail }
            val r = min(16f, (mid-y).coerceAtLeast(2f)/2)
            path.quadTo(right,y,right,y+r)
            path.lineTo(right,mid-r)
            path.quadTo(right,mid,right-r,mid)
            path.lineTo(left+r,mid)
            path.quadTo(left,mid,left,mid+r)
            path.lineTo(left,ty-r)
            path.quadTo(left,ty,tx,ty)
        } else path.cubicTo(x+bend,y,tx-bend,ty,tx,ty)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 6f; paint.color = 0xff121316.toInt()
        c.drawPath(path,paint)
        paint.strokeWidth = 3f; paint.color = col; c.drawPath(path,paint)
        paint.style = Paint.Style.FILL
    }
    override fun onDraw(c: Canvas) {
        if (!::vm.isInitialized) return
        val viewport = c.save()
        c.clipRect(0,0,width,height)
        paint.style = Paint.Style.FILL
        paint.color = intArrayOf(0xff101319.toInt(),0xff101d1c.toInt(),0xff1b1721.toInt(),0xff060709.toInt())[vm.theme]
        c.drawRect(0f,0f,width.toFloat(),height.toFloat(),paint)
        paint.color = 0xff36383d.toInt()
        paint.style = Paint.Style.FILL
        var grid = NODE_GRID * scale
        while (grid < 12*dpi) grid *= 2
        var gx = dx % grid
        if(vm.grid==2){
            var gy=dy%grid
            paint.strokeWidth=dpi*.5f
            while(gy<=height){c.drawLine(0f,gy,width.toFloat(),gy,paint);gy+=grid}
        }
        while (gx <= width && vm.grid!=0) {
            if(vm.grid==2){ c.drawLine(gx,0f,gx,height.toFloat(),paint);gx+=grid;continue }
            var gy = dy % grid
            while (gy <= height) { c.drawCircle(gx, gy, dpi*.75f, paint); gy += grid }
            gx += grid
        }
        c.save()
        c.translate(dx,dy); c.scale(scale, scale)
        val graph = vm.graph
        // A crosshair stays visible even when small dots are hidden at low zoom.
        if(vm.snapNodes && !resizing)draft?.let{d->
            paint.color=0x887ac3ff.toInt()
            paint.strokeWidth=dpi/scale
            c.drawLine(-dx/scale,d.y,(width-dx)/scale,d.y,paint)
            c.drawLine(d.x,-dy/scale,d.x,(height-dy)/scale,paint)
        }
        val nodes = displayed().map(::moved).sortedBy { it.id == active }
        for((name,group) in nodes.filter{it.group.isNotBlank() && it.group !in vm.foldedGroups}.groupBy{it.group}) {
            val x=group.minOf{it.x}-15; val y=group.minOf{it.y}-44
            val tint=studioColors[group.first().tint]
            paint.color=tint;paint.alpha=27
            c.drawRoundRect(x,y,group.maxOf{it.x+it.width}+15,group.maxOf{it.y+it.height}+15,15f,15f,paint)
            text(c,name,x+14,y+27,tint,17f,true)
        }
        val map = nodes.associateBy { it.id }
        val representatives=nodes.filter{it.group in vm.foldedGroups}.associateBy{it.group}
        fun proxy(id:Int?):StudioNode?=map[id]?:graph.index[id]?.let{representatives[it.group]}
        for (original in graph.nodes) original.visibleInputs.forEachIndexed { i, (key,t) ->
            val n=proxy(original.id)?:return@forEachIndexed
            val src=proxy(original.ins[key])?:return@forEachIndexed
            if(src.id!=n.id)wire(c,src.x+src.width,src.y+(if(src.collapsed)18f else SOCKET),n.x,n.y+(if(n.collapsed)18f else SOCKET+i*STEP),color(t),n,key,nodes)
        }
        val sampler = nodes.firstOrNull { it.kind == StudioType.SAMPLE }
        val prompts = map[sampler?.ins?.get("positive")]?.takeIf { it.kind == StudioType.SUBTRACT } ?: sampler
        for (n in nodes) {
            c.save()
            c.translate(n.x,n.y)
            if(n.group in vm.foldedGroups){
                paint.color=Color.rgb(40,50,59)
                c.drawRoundRect(0f,0f,n.width,36f,10f,10f,paint)
                text(c,fit("▸  "+n.group+" · "+graph.nodes.count{it.group==n.group},n.width-24f,15f),12f,24f,studioColors[n.tint],15f,true)
                c.restore()
                continue
            }
            val out = n.socketOutput
            val positive = n.kind == StudioType.TEXT && (map[prompts?.ins?.get("positive")]?.takeIf { it.kind == StudioType.LAYOUT } ?: prompts)?.ins?.get("positive") == n.id
            val negative = prompts?.ins?.get("negative") == n.id
            val accent = if(n.bypassed)0xffffbf78.toInt() else if(vm.accent!=0)studioColors[vm.accent] else if (positive) 0xff8bd7a5.toInt() else if (negative) 0xfff29b99.toInt() else color(out)
            val title = when { positive -> "Normal Prompt · Positive"; negative && n.kind==StudioType.TEXT -> "Normal Prompt · Negative"; else -> graph.name(n) }
            val W = n.width
            val card = RectF(0f,0f,W,n.height)
            paint.color = 0x66000000
            c.drawRoundRect(1f,5f,W+2,n.height+6f,12f,12f,paint)
            paint.color = 0xff292b30.toInt();paint.alpha=(255*vm.alpha).toInt()
            c.drawRoundRect(card,vm.corner,vm.corner,paint)
            paint.color = Color.rgb(39+Color.red(accent)/7,40+Color.green(accent)/7,44+Color.blue(accent)/7)
            c.drawRoundRect(0f,0f,W,36f,vm.corner,vm.corner,paint); c.drawRect(0f,20f,W,36f,paint)
            paint.color = accent
            text(c,if(n.collapsed) "▸" else "▾",9f,24f,accent,18f,true)
            if(n.bypassed){
                val brief=if(n.kind==StudioType.REFERENCE)graph.name(n).removeSuffix(" · Off") else n.kind.title
                text(c,"OFF",29f,24f,accent,14f,true)
                c.save()
                c.clipRect(64f,0f,W-56f,36f)
                text(c,brief,65f,24f,0xffe0d6c8.toInt(),14f,true)
                c.restore()
            }else text(c,if(n.kind==StudioType.REFERENCE)fit(title,W-87f,16f) else title,29f,24f,Color.WHITE,16f,true)
            text(c,"#"+n.id,W-11,23f,0xffb2b5c0.toInt(),12f,right=true)
            if(n.pinned){
                val x=W-21f-paint.measureText("#"+n.id)
                paint.color=0xffffcd76.toInt()
                paint.style=Paint.Style.STROKE
                paint.strokeWidth=1.8f
                c.drawRoundRect(x-9,10f,x-1,21f,4f,4f,paint)
                paint.style=Paint.Style.FILL
                c.drawRoundRect(x-12,16f,x+2,26f,2f,2f,paint)
            }
            if (n.collapsed) {
                if (n.visibleInputs.isNotEmpty()) c.drawCircle(0f,18f,5f,paint)
                if (out.isNotEmpty()) c.drawCircle(W,18f,5f,paint)
            } else {
            val light = 0xffe1e2e5.toInt()
            if (out.isNotEmpty()) {
                text(c,out,W-14,SOCKET+5,light,13f,right=true)
                paint.color = color(out)
                c.drawCircle(W,SOCKET,if (n.id==cable) 11f else 7f,paint)
            }
            n.visibleInputs.forEachIndexed { i, (key,t) ->
                val y = SOCKET+i*STEP
                val label=key
                text(c,label.take(28),14f,y+5,light,15f)
                paint.color = color(t)
                c.drawCircle(0f,y,if (map[cable]?.kind?.output == t) 10f else 7f,paint)
                if (key !in n.ins) { paint.color = 0xff222327.toInt(); c.drawCircle(0f,y,4f,paint) }
            }
            val top = n.fieldTop
            if (n.kind == StudioType.TEXT || n.kind == StudioType.NOTE) {
                paint.color = 0xff1e2024.toInt()
                c.drawRoundRect(10f,top,W-10,n.height-10,6f,6f,paint)
                val notes = n.kind == StudioType.NOTE
                val prompt = n.value(if (notes) "note" else "text")
                val label = prompt.ifBlank { if (notes) "Tap to write a note" else if (negative) "CFG > 1 or Negative Subtract" else "Tap to enter a prompt" }
                promptPaint.color = if (prompt.isBlank()) 0xffa3acbb.toInt() else light
                val layout = StaticLayout.Builder.obtain(label,0,label.length,promptPaint,(W-36).toInt())
                    .setIncludePad(false).setMaxLines(if (notes) ((n.height-top-20)/16.5f).toInt() else 4+(n.extra/19).toInt()).setEllipsize(TextUtils.TruncateAt.END).build()
                c.save()
                c.clipRect(18f,top+5,W-18,n.height-12)
                c.translate(18f,top+8)
                layout.draw(c)
                c.restore()
            } else if(n.kind==StudioType.ADVANCED || n.kind==StudioType.REFERENCE){
                val overview=if(n.kind==StudioType.ADVANCED)listOf(
                    "Subjects" to n.sheet?.ids?.size.toString(),
                    "Scene" to n.sheet?.get("scene").orEmpty().ifBlank{"Tap to edit"}
                ) else listOf("Strength" to n.value("influence"), "Enabled" to if(n.bypassed)"Off" else "On")
                if (n.kind == StudioType.REFERENCE) {
                    val thumb = thumbnails[n.value("photo")]
                    if (thumb == null) text(c, if (n.value("photo").isBlank()) "Choose photo" else "Local photo", 18f, 117f, light)
                    else {
                        val scale = min((W - 28f) / thumb.width, 96f / thumb.height)
                        val x = (W - thumb.width * scale) / 2
                        c.drawBitmap(thumb, null, RectF(x, 71f, W-x, 71f+thumb.height*scale), null)
                    }
                }
                overview.forEachIndexed{i,(k,v)->
                    val y=(if(n.kind==StudioType.REFERENCE)174f else top)+i*34
                    paint.color=0xff191b1f.toInt()
                    c.drawRoundRect(10f,y,W-10,y+29,12f,12f,paint)
                    text(c,k,20f,y+20,0xffb8bcc4.toInt(),14f)
                    text(c,v.replace('\n',' ').let{if(it.length>16)it.take(15)+"…" else it},W-20,y+20,light,14f,true,true)
                }
            } else for ((i,field) in n.shown.entries.withIndex()) {
                val y = top+i*34
                paint.color = 0xff191b1f.toInt()
                c.drawRoundRect(10f,y,W-10,y+29,13f,13f,paint)
                text(c,if(n.kind==StudioType.DETAIL && field.key=="denoise" && n.params["detect"]==DETAIL_ALL)"face" else if(field.key=="prefix")"title" else field.key,21f,y+20,0xffb8bcc4.toInt(),14f)
                val value = if(field.key=="lora" && field.value==PocketComfy.SPEED) "SFT · 4-step 60K" else if(field.key=="photo") (if(field.value.isBlank()) "Choose photo…" else "Photo selected")
                    else if(field.key=="mask") (if(field.value.isBlank()) "Paint mask…" else "Edit mask…")
                    else if(field.key=="layout") (if(field.value.isBlank()) "Draw boxes" else "Edit boxes") else field.value.removeSuffix(".safetensors").let { if (it.length > 19) it.take(17)+"…" else it }
                text(c,value,W-21,y+20,if (field.key=="enabled") (if(n.bypassed) 0xffffbf78.toInt() else 0xff8ae3b0.toInt()) else Color.WHITE,14f,true,true)
            }
            if (n.kind in sinks) {
                val bmp = vm.preview
                if (bmp == null) text(c,"Preview after generation",W/2+78,189f,0xff9da4b1.toInt(),14f,right=true)
                else {
                    val r = min((W-35f)/bmp.width,(142f+n.extra)/bmp.height)
                    val x = (W-bmp.width*r)/2
                    c.drawBitmap(bmp,null,RectF(x,111f,W-x,111f+bmp.height*r),null)
                }
            }
            paint.color = 0xffa1a9b5.toInt()
            paint.strokeWidth=1.6f
            if(!n.pinned)for (d in listOf(6f,11f)) c.drawLine(W-5-d,n.height-5,W-5,n.height-5-d,paint)
            }
            if(n.bypassed && !n.collapsed){
                paint.color=0x590d1014
                c.drawRect(0f,36f,W,n.height,paint)
            }
            val lit=n.kind in vm.lit && !n.bypassed
            if (n.id == active || n.id in vm.selectedIds || lit) {
                paint.color = if (lit) 0xff89e490.toInt() else Color.WHITE
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f; c.drawRoundRect(card,vm.corner,vm.corner,paint)
                paint.style = Paint.Style.FILL
            }
            c.restore()
        }
        if(drag)dragPort?.let{(n,key)->
            val i=n.visibleInputs.indexOfFirst{it.first==key}
            wire(c,cursor.x,cursor.y,n.x,n.y+SOCKET+i*STEP,color(n.visibleInputs[i].second))
        }
        map[cable]?.let { wire(c,it.x+it.width,it.y+SOCKET,cursor.x,cursor.y,color(it.kind.output)) }
        if(vm.snapNodes && !resizing)draft?.let{d->
            paint.style=Paint.Style.FILL
            paint.color=0xff91caff.toInt()
            c.drawCircle(d.x,d.y,3.5f*dpi/scale,paint)
        }
        if(resizing)draft?.let{d->sizeMatch?.let{m->
            // Mark the bottom edge of equal widths and the right edge of equal heights.
            paint.style=Paint.Style.FILL
            paint.color=0xff91caff.toInt()
            val t=3f*dpi/scale
            for(n in nodes){
                if(n.id in m.widths || (n.id==d.id && m.widths.isNotEmpty()))
                    c.drawRect(n.x,n.y+n.height+t,n.x+n.width,n.y+n.height+2*t,paint)
                if(n.id in m.heights || (n.id==d.id && m.heights.isNotEmpty()))
                    c.drawRect(n.x+n.width+t,n.y,n.x+n.width+2*t,n.y+n.height,paint)
            }
        }}
        marquee?.let { paint.color=studioColors[vm.theme];paint.alpha=70;c.drawRect(it,paint) }
        c.restoreToCount(viewport)
        if(vm.mini && nodes.isNotEmpty()) {
            val l=nodes.minOf{it.x};val t=nodes.minOf{it.y}
            val factor=minOf(108*dpi/(nodes.maxOf{it.x+it.width}-l),80*dpi/(nodes.maxOf{it.y+it.height}-t))
            c.save();c.translate(width-124*dpi,height-96*dpi)
            paint.color=0xde101217.toInt()
            c.drawRoundRect(-6*dpi,-6*dpi,114*dpi,86*dpi,7*dpi,7*dpi,paint)
            c.clipRect(0f,0f,108*dpi,80*dpi)
            c.scale(factor,factor);c.translate(-l,-t)
            for(n in nodes){paint.color=color(n.kind.output);paint.alpha=160;c.drawRect(n.x,n.y,n.x+n.width,n.y+n.height,paint)}
            paint.style=Paint.Style.STROKE;paint.strokeWidth=dpi/factor;paint.color=Color.WHITE
            c.drawRect(-dx/scale,-dy/scale,(width-dx)/scale,(height-dy)/scale,paint)
            c.restore()
        }
    }
}

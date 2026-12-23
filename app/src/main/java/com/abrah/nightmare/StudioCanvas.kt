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
                        "fold" -> vm.change(g.replace(n.copy(collapsed=!n.collapsed)))
                        "copy" -> { Lab.clip.clear(); Lab.clip.add(n); Lab.note("Node copied") }
                        "delete" -> { vm.change(g.remove(active));active=0;clearCable() }
                        "duplicate" -> { val next=g.duplicate(active); vm.change(next); select(next.nodes.last().id) }
                        "left","right","up","down" -> {
                            val mx=when(command){"left"->-10f;"right"->10f;else->0f}
                            val my=when(command){"up"->-10f;"down"->10f;else->0f}
                            vm.change(g.replace(n.copy(x=(n.x+mx).coerceIn(-49999f,49999f),y=(n.y+my).coerceIn(-49999f,49999f))))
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
            n==null -> android.view.PointerIcon.TYPE_GRAB
            !n.collapsed && pos.x>n.x+n.width-23 && pos.y>n.y+n.height-23 -> android.view.PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
            n.fieldAt(pos.y-n.y)=="text" -> android.view.PointerIcon.TYPE_TEXT
            else -> android.view.PointerIcon.TYPE_HAND
        }
        return android.view.PointerIcon.getSystemIcon(context,icon)
    }
    private var resizing = false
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
    fun fit() {
        if (!::vm.isInitialized || width == 0 || height == 0) return
        val all = vm.graph.nodes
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
    fun add(type: StudioType) {
        val g = if (type == StudioType.LAYOUT) vm.graph.addLayout() else if (type == StudioType.SUBTRACT) vm.graph.addSubtraction() else vm.graph.add(type, (width / 2f - dx) / scale - W/2, (height / 2f - dy) / scale - 65f)
        vm.change(g)
        active = g.nodes.last().id
        if (type == StudioType.SUBTRACT || type == StudioType.LAYOUT) vm.reset++ else if (scale < dpi * .7f) zoom(dpi * .87f / scale)
        edit(active)
    }
    private fun world(x: Float, y: Float) = PointF((x-dx)/scale, (y-dy)/scale)
    private val detector = ScaleGestureDetector(ctx, object: ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoom(d.scaleFactor, d.focusX, d.focusY); return true }
    }).apply { isQuickScaleEnabled = false }
    private fun clearCable() { cable = 0; tip(null) }
    private fun hit(p: PointF): StudioNode? = vm.graph.nodes.asReversed().firstOrNull {
        p.x in (it.x-15f)..(it.x+it.width+15f) && p.y in it.y..(it.y+it.height)
    }
    private fun input(p: PointF): Pair<StudioNode, String>? {
        for (n in vm.graph.nodes.asReversed()) for ((i, port) in n.kind.inputs.withIndex()) {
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
                active = n?.id ?: 0
                resizing = n != null && !n.collapsed && cursor.x > n.x+n.width-23 && cursor.y > n.y+n.height-23
                if (n != null && !mouse) postDelayed(hold,ViewConfiguration.getLongPressTimeout().toLong())
                if (n != null && !n.collapsed && n.kind.output.isNotEmpty() && abs(n.x+n.width-cursor.x)<30 && abs(n.y+SOCKET-cursor.y)<24) {
                    cable = n.id
                    tip("Connect " + n.kind.output + "  ·  tap a matching input")
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> { pinch = true; draft = null; clearCable() }
            MotionEvent.ACTION_MOVE -> if (!pinch) {
                val mx = e.x - from.x
                val my = e.y - from.y
                cursor = world(e.x,e.y)
                if (hypot(mx,my) > slop) drag = true
                if (drag && cable == 0) {
                    val n = vm.graph.index[active]
                    if (n == null) { dx = origin.x+mx; dy = origin.y+my }
                    else if (resizing) draft = n.copy(width=(n.width+mx/scale).coerceIn(260f,700f),
                        extra=(n.extra+my/scale).coerceIn(0f,600f))
                    else draft = n.copy(x = (n.x+mx/scale).coerceIn(-49000f,49000f), y = (n.y+my/scale).coerceIn(-49000f,49000f))
                }
            }
            MotionEvent.ACTION_UP -> if (!pinch) {
                cursor = world(e.x,e.y)
                val n = vm.graph.index[active]
                val port = input(cursor)
                when {
                    draft != null -> vm.change(vm.graph.replace(draft!!))
                    port != null && (cable != 0 || port.second in port.first.ins) -> attach(port.first,port.second)
                    cable != 0 -> if (drag || active != cable) clearCable()
                    !drag && n!=null && (n.collapsed || (cursor.y-n.y<36 && cursor.x-n.x<31)) ->
                        vm.change(vm.graph.replace(n.copy(collapsed=!n.collapsed)))
                    !drag && n != null -> {
                        performClick()
                        val key = n.fieldAt(cursor.y-n.y)
                        if (key != null && key != "layout" && cursor.x-n.x in 8f..(n.width-8f)) {
                            quickEdit(n.id, key, dx + (n.x+n.width/2)*scale, e.y)
                        } else if (n.kind == StudioType.SAVE && cursor.y > n.y + 110 && vm.preview != null) showImage()
                        else if (mouse) {
                            if(previousNode==n.id && e.eventTime-previousClick<=ViewConfiguration.getDoubleTapTimeout()) {
                                previousNode=0; edit(n.id)
                            } else {previousNode=n.id;previousClick=e.eventTime}
                        } else edit(n.id)
                    }
                }
                draft = null
            }
            MotionEvent.ACTION_CANCEL -> { draft = null; clearCable() }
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
    private fun wire(c: Canvas, x: Float, y: Float, tx: Float, ty: Float, col: Int,
                     target: StudioNode? = null, key: String = "", nodes: List<StudioNode> = emptyList()) {
        val bend = (abs(tx-x)*.46f).coerceIn(38f,155f)
        val path = Path()
        path.moveTo(x, y)
        if (target != null && tx < x - 90 && target.y > y + 35) {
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
        paint.color = 0xff151619.toInt()
        c.drawRect(0f,0f,width.toFloat(),height.toFloat(),paint)
        paint.color = 0xff36383d.toInt()
        paint.style = Paint.Style.FILL
        var grid = 28f * scale
        while (grid < 12*dpi) grid *= 2
        var gx = dx % grid
        while (gx <= width) {
            var gy = dy % grid
            while (gy <= height) { c.drawCircle(gx, gy, dpi*.75f, paint); gy += grid }
            gx += grid
        }
        c.save()
        c.translate(dx,dy); c.scale(scale, scale)
        val graph = vm.graph
        val nodes = graph.nodes.map { if (it.id == draft?.id) draft!! else it }.sortedBy { it.id == active }
        val map = nodes.associateBy { it.id }
        for (n in nodes) n.kind.inputs.forEachIndexed { i, (key,t) ->
            map[n.ins[key]]?.let { src -> wire(c,src.x+src.width,src.y+(if(src.collapsed)18f else SOCKET),n.x,n.y+(if(n.collapsed)18f else SOCKET+i*STEP),color(t),n,key,nodes) }
        }
        val sampler = nodes.firstOrNull { it.kind == StudioType.SAMPLE }
        val prompts = map[sampler?.ins?.get("positive")]?.takeIf { it.kind == StudioType.SUBTRACT } ?: sampler
        for (n in nodes) {
            c.save()
            c.translate(n.x,n.y)
            val out = n.kind.output
            val positive = n.kind == StudioType.TEXT && (map[prompts?.ins?.get("positive")]?.takeIf { it.kind == StudioType.LAYOUT } ?: prompts)?.ins?.get("positive") == n.id
            val negative = prompts?.ins?.get("negative") == n.id
            val accent = if (positive) 0xff8bd7a5.toInt() else if (negative) 0xfff29b99.toInt() else color(out)
            val title = when { positive -> "Text Encode · Positive"; negative -> "Text Encode · Negative"; else -> n.title }
            val W = n.width
            val card = RectF(0f,0f,W,n.height)
            paint.color = 0x66000000
            c.drawRoundRect(1f,5f,W+2,n.height+6f,12f,12f,paint)
            paint.color = 0xff292b30.toInt()
            c.drawRoundRect(card,11f,11f,paint)
            paint.color = Color.rgb(39+Color.red(accent)/7,40+Color.green(accent)/7,44+Color.blue(accent)/7)
            c.drawRoundRect(0f,0f,W,36f,10f,10f,paint); c.drawRect(0f,20f,W,36f,paint)
            paint.color = accent
            text(c,if(n.collapsed) "▸" else "▾",9f,24f,accent,18f,true)
            text(c,title,29f,24f,Color.WHITE,16f,true)
            text(c,"#"+n.id,W-11,23f,0xffb2b5c0.toInt(),12f,right=true)
            if (n.collapsed) {
                if (n.kind.inputs.isNotEmpty()) c.drawCircle(0f,18f,5f,paint)
                if (out.isNotEmpty()) c.drawCircle(W,18f,5f,paint)
            } else {
            val light = 0xffe1e2e5.toInt()
            if (out.isNotEmpty()) {
                text(c,out,W-14,SOCKET+5,light,13f,right=true)
                paint.color = color(out)
                c.drawCircle(W,SOCKET,if (n.id==cable) 11f else 7f,paint)
            }
            n.kind.inputs.forEachIndexed { i, (key,t) ->
                val y = SOCKET+i*STEP
                text(c,key,14f,y+5,light,15f)
                paint.color = color(t)
                c.drawCircle(0f,y,if (map[cable]?.kind?.output == t) 10f else 7f,paint)
                if (key !in n.ins) { paint.color = 0xff222327.toInt(); c.drawCircle(0f,y,4f,paint) }
            }
            val top = n.fieldTop
            if (n.kind == StudioType.TEXT) {
                paint.color = 0xff1e2024.toInt()
                c.drawRoundRect(10f,top,W-10,n.height-10,6f,6f,paint)
                val prompt = n.value("text")
                val label = prompt.ifBlank { if (negative) "CFG > 1 or Negative Subtract" else "Tap to enter a prompt" }
                promptPaint.color = if (prompt.isBlank()) 0xffa3acbb.toInt() else light
                val layout = StaticLayout.Builder.obtain(label,0,label.length,promptPaint,(W-36).toInt())
                    .setIncludePad(false).setMaxLines(4+(n.extra/19).toInt()).setEllipsize(TextUtils.TruncateAt.END).build()
                c.save()
                c.clipRect(18f,top+5,W-18,n.height-12)
                c.translate(18f,top+8)
                layout.draw(c)
                c.restore()
            } else for ((i,field) in n.params.entries.withIndex()) {
                val y = top+i*34
                paint.color = 0xff191b1f.toInt()
                c.drawRoundRect(10f,y,W-10,y+29,13f,13f,paint)
                text(c,field.key,21f,y+20,0xffb8bcc4.toInt(),14f)
                val value = if(field.key=="layout") (if(field.value.isBlank()) "Draw boxes" else "Edit boxes") else field.value.removeSuffix(".safetensors").let { if (it.length > 19) it.take(17)+"…" else it }
                text(c,value,W-21,y+20,Color.WHITE,14f,true,true)
            }
            if (n.kind == StudioType.SAVE) {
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
            for (d in listOf(6f,11f)) c.drawLine(W-5-d,n.height-5,W-5,n.height-5-d,paint)
            }
            if (n.id == active || n.kind in vm.lit) {
                paint.color = if (n.kind in vm.lit) 0xff89e490.toInt() else Color.WHITE
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f; c.drawRoundRect(card,11f,11f,paint)
                paint.style = Paint.Style.FILL
            }
            c.restore()
        }
        map[cable]?.let { wire(c,it.x+it.width,it.y+SOCKET,cursor.x,cursor.y,color(it.kind.output)) }
        c.restoreToCount(viewport)
    }
}

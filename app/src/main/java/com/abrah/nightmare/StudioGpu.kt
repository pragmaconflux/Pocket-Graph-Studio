package com.abrah.nightmare

import android.content.Context
import android.opengl.EGL14 as E
import android.opengl.GLES31 as G
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.Closeable

/** Private surfaceless worker lifetime, one render thread. The caller owns CPU fallback. */
internal class StudioGpu:Closeable{
    private val display=E.eglGetDisplay(E.EGL_DEFAULT_DISPLAY)
    private var ctx=E.EGL_NO_CONTEXT
    private var surface=E.EGL_NO_SURFACE
    private val buffers=IntArray(3)
    private var program=0
    private var active=false
    private fun bytes(n:Int)=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
    private val input=bytes(224*224*16).asFloatBuffer()
    private val out=FloatArray(672*672)
    private fun checkGl(){check(G.glGetError()==G.GL_NO_ERROR){"GPU operation failed"}}
    private var edge=224
    private var mode="sr"
    private var result:FloatArray?=null
    fun open(c:Context,name:String="sr",size:Int=224):String{
        require(name in listOf("sr","realesr","photo2","anime2") && size in 96..224 && size%8==0)
        edge=size;mode=name
        check(display!=E.EGL_NO_DISPLAY && E.eglGetCurrentContext()==E.EGL_NO_CONTEXT)
        val v=IntArray(2)
        check(E.eglInitialize(display,v,0,v,1))
        val configs=arrayOfNulls<android.opengl.EGLConfig>(1)
        val attrs=intArrayOf(E.EGL_SURFACE_TYPE,E.EGL_PBUFFER_BIT,E.EGL_RENDERABLE_TYPE,64,E.EGL_NONE)
        check(E.eglChooseConfig(display,attrs,0,configs,0,1,v,0) && v[0]>0)
        ctx=E.eglCreateContext(display,configs[0],E.EGL_NO_CONTEXT,intArrayOf(E.EGL_CONTEXT_CLIENT_VERSION,3,E.EGL_NONE),0)
        surface=E.eglCreatePbufferSurface(display,configs[0],intArrayOf(E.EGL_WIDTH,1,E.EGL_HEIGHT,1,E.EGL_NONE),0)
        check(ctx!=E.EGL_NO_CONTEXT && surface!=E.EGL_NO_SURFACE && E.eglMakeCurrent(display,surface,surface,ctx))
        active=true
        val shader=G.glCreateShader(G.GL_COMPUTE_SHADER)
        G.glShaderSource(shader,c.assets.open("studio70/sr.comp").bufferedReader().use{it.readText()})
        G.glCompileShader(shader)
        G.glGetShaderiv(shader,G.GL_COMPILE_STATUS,v,0);check(v[0]!=0)
        program=G.glCreateProgram()
        G.glAttachShader(program,shader);G.glLinkProgram(program);G.glDeleteShader(shader)
        G.glGetProgramiv(program,G.GL_LINK_STATUS,v,0);check(v[0]!=0)
        G.glUseProgram(program)
        G.glUniform1i(G.glGetUniformLocation(program,"edge"),edge)
        G.glUniform1i(G.glGetUniformLocation(program,"rgb"),if(name=="sr")0 else 1)
        G.glGenBuffers(3,buffers,0)
        for(i in 0..1){
            G.glBindBuffer(G.GL_SHADER_STORAGE_BUFFER,buffers[i])
            G.glBufferData(G.GL_SHADER_STORAGE_BUFFER,edge*edge*(if(name.endsWith("2"))256 else 64)*4,null,G.GL_DYNAMIC_COPY)
        }
        val coeff=c.assets.open(if(name=="sr")"studio70/sr-gpu.bin" else "studio94/$name.bin").use{it.readBytes()}
        val data=bytes(coeff.size);data.put(coeff).rewind()
        G.glBindBuffer(G.GL_SHADER_STORAGE_BUFFER,buffers[2])
        G.glBufferData(G.GL_SHADER_STORAGE_BUFFER,coeff.size,data,G.GL_STATIC_DRAW)
        G.glBindBufferBase(G.GL_SHADER_STORAGE_BUFFER,2,buffers[2])
        checkGl()
        return G.glGetString(G.GL_RENDERER).orEmpty().take(60)
    }
    fun run(luma:FloatArray):FloatArray{
        for(i in luma.indices)input.put(i*4,luma[i])
        G.glBindBuffer(G.GL_SHADER_STORAGE_BUFFER,buffers[0])
        G.glBufferSubData(G.GL_SHADER_STORAGE_BUFFER,0,input.capacity()*4,input)
        var offset=0
        val groups=intArrayOf(1,16,16,8,3)
        for(i in 0..3){
            val radius=if(i==0)2 else 1
            val a=groups[i];val b=groups[i+1]
            G.glBindBufferBase(G.GL_SHADER_STORAGE_BUFFER,0,buffers[i%2])
            G.glBindBufferBase(G.GL_SHADER_STORAGE_BUFFER,1,buffers[1-i%2])
            fun uniform(k:String,x:Int)=G.glUniform1i(G.glGetUniformLocation(program,k),x)
            uniform("offset4",offset);uniform("inputs4",a);uniform("outputs4",b);uniform("radius",radius)
            G.glDispatchCompute(28,28,b)
            G.glMemoryBarrier(G.GL_SHADER_STORAGE_BARRIER_BIT or G.GL_BUFFER_UPDATE_BARRIER_BIT)
            offset+=b+b*a*4*(2*radius+1)*(2*radius+1)
            checkGl()
        }
        G.glBindBuffer(G.GL_SHADER_STORAGE_BUFFER,buffers[0])
        val map=G.glMapBufferRange(G.GL_SHADER_STORAGE_BUFFER,0,224*224*12*4,G.GL_MAP_READ_BIT) as ByteBuffer
        try{
            val f=map.order(ByteOrder.nativeOrder()).asFloatBuffer()
            for(y in 0..223)for(x in 0..223)for(j in 0..8){
                val value=f.get((y*224+x)*12+j)
                check(value.isFinite())
                out[(y*3+j/3)*672+x*3+j%3]=value
            }
        }finally{check(G.glUnmapBuffer(G.GL_SHADER_STORAGE_BUFFER))}
        return out
    }
    // Packed vec4 convolution with PReLU, then channel-first pixel shuffle.
    fun runRgb(planar:FloatArray,stop:()->Boolean):FloatArray{
        val n=edge
        val pixels=n*n
        val real=mode=="realesr"
        val scale=if(real)4 else 2
        val groups=if(real)IntArray(35){when(it){0->1;34->12;else->16}}
            else intArrayOf(1,4,8,16,32,32,64,3)
        require(planar.size==3*pixels && mode!="sr")
        input.clear()
        for(i in 0 until pixels)input.put(planar[i]).put(planar[i+pixels]).put(planar[i+2*pixels]).put(0f)
        input.flip()
        G.glBindBuffer(G.GL_SHADER_STORAGE_BUFFER,buffers[0])
        G.glBufferSubData(G.GL_SHADER_STORAGE_BUFFER,0,pixels*16,input)
        var offset=0
        for(i in 0 until groups.lastIndex){
            check(!stop()){"cancelled"}
            val a=groups[i];val b=groups[i+1]
            G.glBindBufferBase(G.GL_SHADER_STORAGE_BUFFER,0,buffers[i%2])
            G.glBindBufferBase(G.GL_SHADER_STORAGE_BUFFER,1,buffers[1-i%2])
            fun uniform(k:String,x:Int)=G.glUniform1i(G.glGetUniformLocation(program,k),x)
            uniform("offset4",offset);uniform("inputs4",a);uniform("outputs4",b);uniform("radius",1)
            G.glDispatchCompute(n/8,n/8,b)
            G.glMemoryBarrier(G.GL_SHADER_STORAGE_BARRIER_BIT or G.GL_BUFFER_UPDATE_BARRIER_BIT)
            offset+=2*b+b*a*36
            checkGl()
        }
        val count=scale*scale
        val values=result?:FloatArray(3*count*pixels).also{result=it}
        G.glBindBuffer(G.GL_SHADER_STORAGE_BUFFER,buffers[groups.lastIndex%2])
        val map=G.glMapBufferRange(G.GL_SHADER_STORAGE_BUFFER,0,values.size*4,G.GL_MAP_READ_BIT) as ByteBuffer
        try{
            val f=map.order(ByteOrder.nativeOrder()).asFloatBuffer()
            for(i in 0 until pixels)for(ch in 0..2){
                val skip=if(real)planar[ch*pixels+i] else 0f
                val start=ch*pixels*count+(i/n)*n*count+i%n*scale
                for(j in 0 until count){
                    val v=f.get((i*3+ch)*count+j)+skip
                    check(v.isFinite())
                    values[start+(j/scale)*n*scale+j%scale]=v
                }
            }
        }finally{check(G.glUnmapBuffer(G.GL_SHADER_STORAGE_BUFFER))}
        return values
    }
    override fun close(){
        if(active){
            G.glDeleteBuffers(3,buffers,0)
            if(program!=0)G.glDeleteProgram(program)
            E.eglMakeCurrent(display,E.EGL_NO_SURFACE,E.EGL_NO_SURFACE,E.EGL_NO_CONTEXT)
        }
        if(surface!=E.EGL_NO_SURFACE)E.eglDestroySurface(display,surface)
        if(ctx!=E.EGL_NO_CONTEXT)E.eglDestroyContext(display,ctx)
        // Android shares EGL_DEFAULT_DISPLAY with the UI. Do not terminate the process display.
    }
}

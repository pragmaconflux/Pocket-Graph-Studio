package com.abrah.nightmare

import android.app.ActivityManager
import android.content.*
import android.os.*

internal object StudioTiming {
    @Volatile var listener: ((String,Double)->Unit)? = null
}

internal data class StudioStats(val mb:Long,val temperature:String,val thermal:String,val engine:String,
                               val thermalLevel:Int, val batteryTenths:Int?, val charging:Boolean?=null) {
    fun line() = "available=${mb}MiB battery=$temperature thermal=$thermal power=$power backend=$engine"
    val power get()=when(charging){true->"Charging";false->"Battery";null->"Unknown"}
    companion object {
        fun read(app:Context):StudioStats {
            val info=ActivityManager.MemoryInfo()
            app.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
            val battery=app.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val temp=battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Int.MIN_VALUE)
            val state=app.getSystemService(PowerManager::class.java).currentThermalStatus
            val engine=when {
                !BackendProcess.isRunning -> "Unloaded"
                BackendProcess.launchedKey?.model==PocketPack.MODEL -> "MOSS loaded"
                else -> "Engine active"
            }
            return StudioStats(info.availMem shr 20,if(temp==null || temp==Int.MIN_VALUE) "—" else "${temp/10f}°C",
                listOf("Normal","Light","Moderate","Severe","Critical","Emergency","Shutdown").getOrNull(state)?:"Unknown",engine,state,
                temp?.takeUnless { it == Int.MIN_VALUE },
                battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1)?.takeIf{it>=0}?.let{it>0})
        }
    }
}

internal fun failureKind(e:Throwable):String {
    val message=e.message.orEmpty().lowercase()
    return when {
        "cancel" in message -> "cancelled"
        e is OutOfMemoryError || "memory" in message || "alloc" in message -> "memory"
        "lora" in message -> "adapter"
        "space" in message || e is java.io.IOException -> "storage"
        "backend" in message -> "engine"
        "decode" in message -> "decode"
        "missing" in message -> "missing input"
        else -> "execution"
    }
}

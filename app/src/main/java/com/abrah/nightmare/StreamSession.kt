package com.abrah.nightmare

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.*
import java.util.Locale

/** One native process at a time, under Studio's RunLock. Never change a live map. */
internal class StreamSession(
    private val app: Context,
    val model: String,
    private val serial: Boolean,
    private val report: (String) -> Unit
) {
    companion object {
        @Volatile var active: StreamSession? = null
            private set
        fun forModel(id: String) = active?.takeIf { it.model == id }
    }

    val stats = StreamPolicy.Stats()
    private val am = checkNotNull(app.getSystemService(ActivityManager::class.java))
    private val power = checkNotNull(app.getSystemService(PowerManager::class.java))
    private val prefs = app.getSharedPreferences("streamcore", Context.MODE_PRIVATE)
    private val key = "pressure-" + DeviceProbe.caps().arch + "-" + model
    private val recovering = prefs.getBoolean(key, false)
    private val start = SystemClock.elapsedRealtime()
    private var minFree = Long.MAX_VALUE
    private var peakHeat = 0.0
    private var peakThermal = 0
    private var pressure = false
    private var mode = "Preparing"

    @Synchronized private fun sample(budget: String?): StreamPolicy.Mode {
        val memory = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val heat = BatteryHeat.celsius(app)
        val thermal = power.currentThermalStatus
        minFree = minOf(minFree, memory.availMem)
        peakThermal = maxOf(peakThermal, thermal)
        if (heat != null) peakHeat = maxOf(heat, peakHeat)
        pressure = pressure || memory.lowMemory || memory.availMem - memory.threshold < 512L * StreamPolicy.MIB ||
            thermal >= PowerManager.THERMAL_STATUS_SEVERE || peakHeat >= BatteryHeat.PAUSE_AT
        val mapBytes = ((budget?.toDoubleOrNull() ?: 0.0) * (1L shl 30)).toLong()
        if (heat != null && heat >= BatteryHeat.PAUSE_AT) return StreamPolicy.Mode.WAIT
        return StreamPolicy.decide(memory.availMem, memory.threshold, memory.lowMemory, thermal, mapBytes,
            serial || recovering || (heat != null && heat >= BatteryHeat.WARN_AT))
    }

    @Synchronized fun preload(budget: String?): String {
        val decision = sample(budget)
        check(decision != StreamPolicy.Mode.WAIT) { "Let the phone cool or free memory before rendering." }
        val overlap = decision == StreamPolicy.Mode.OVERLAP
        mode = (if (overlap) "Prefetch" else "Sequential") +
            (budget?.let { " · map budget " + it + " GiB" } ?: "")
        return if (overlap) "1" else "0"
    }

    @Synchronized private fun update() {
        sample(null)
        val elapsed = (SystemClock.elapsedRealtime() - start) / 1000
        report(mode + " · " + elapsed + " s · min available " + minFree / StreamPolicy.MIB +
            " MiB · thermal " + peakThermal +
            (if (peakHeat > 0) String.format(Locale.ROOT, " · peak battery %.1f °C", peakHeat) else "") +
            "\n" + stats.summary())
    }

    suspend fun <T> run(block: suspend () -> T): T = coroutineScope {
        check(active == null)
        check(sample(null) != StreamPolicy.Mode.WAIT) { "Free memory or let the phone cool before starting." }
        check(app.cacheDir.usableSpace >= (1L shl 30)) { "Free 1 GiB for the clip and audio first." }
        active = this@StreamSession
        val owner = currentCoroutineContext().job
        val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                while (isActive) {
                    update()
                    if (peakThermal >= PowerManager.THERMAL_STATUS_CRITICAL) {
                        Backend.abortInFlight()
                        error("Android reports critical heat. Let the phone cool before trying again.")
                    }
                    delay(2500)
                }
            } finally {
                // The render may be waiting in a blocking SSE read. The lock remains held until we join.
                if (!owner.isActive && active === this@StreamSession) Backend.abortInFlight()
            }
        }
        var completed = false
        try {
            block().also { completed = true }
        } finally {
            withContext(NonCancellable) {
                watcher.cancelAndJoin()
                try {
                    BackendProcess.stop()
                    update()
                    if (pressure || completed) prefs.edit().putBoolean(key, pressure).apply()
                } finally { active = null }
            }
        }
    }
}

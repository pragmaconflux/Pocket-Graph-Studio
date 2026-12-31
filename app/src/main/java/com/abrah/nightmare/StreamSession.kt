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
    private val compare: Boolean,
    private val latent: java.io.File?,
    private val replay: Boolean,
    private val renderJob: Job,
    val previewFrame: ((android.graphics.Bitmap) -> Unit)?,
    private val recipe: StreamDraft,
    val encodeProgress: (StreamProgress.Display) -> Unit,
    private val partStatus: (String, Boolean) -> Unit,
    private val report: (String) -> Unit
) {
    companion object {
        @Volatile var active: StreamSession? = null
            private set
        fun forModel(id: String) = active?.takeIf { it.model == id }
    }

    private var pending: Pair<String, com.abrah.nightmare.npu.StreamCheckpoint>? = null

    fun retain(key: String, source: com.abrah.nightmare.npu.StreamCheckpoint) {
        pending = key to source
    }

    val savedTracks get() = pending?.second

    fun releaseAfterStaging() {
        val (key, source) = pending ?: return
        source.release()
        checkpoint(key, true)
        pending = null
    }

    fun checkpoint(key: String, finished: Boolean, complete: Boolean = false) {
        if (recipe.input != ClipInput.TEXT || recipe.parts < 2) return
        try {
            if (finished) StreamRecovery.forget(app.cacheDir, key)
            else StreamRecovery.remember(app.cacheDir, key, recipe, complete)
        } catch (_: Exception) {
            // The optional shortcut must never invalidate a committed checkpoint.
            android.util.Log.w("StreamCore", "Unable to update the recovery shortcut")
        }
    }

    val portraitExport get() = recipe.portraitExport
    val crispPicture get() = portraitExport && recipe.crispPicture
    val clearSpeech get() = portraitExport && recipe.clearSpeech
    val tail get() = recipe.tail
    val stats = StreamPolicy.Stats()
    private val am = checkNotNull(app.getSystemService(ActivityManager::class.java))
    private val power = checkNotNull(app.getSystemService(PowerManager::class.java))
    private val prefs = app.getSharedPreferences("streamcore", Context.MODE_PRIVATE)
    private val arch = DeviceProbe.caps().arch
    private val key = "pressure-" + arch + "-" + model
    private val recovering = prefs.getBoolean(key, false)
    private val start = SystemClock.elapsedRealtime()
    private var readyAt = 0L
    private var encodeAt = 0L
    private var serverMs = 0L
    private var finishAt = 0L
    private var peakHeap = 0L
    private var peakNative = 0L
    var fingerprint: Pair<String, String>? = null
        private set

    fun preview(encoded: String) {
        val send = previewFrame ?: return
        StreamLiveFrame.deliver(encoded, { active === this && renderJob.isActive }, send)
    }

    @Synchronized fun encodingSavedParts() {
        mode = "v$arch · Encoding saved parts"
        completedParts(recipe.parts)
    }

    @Synchronized fun backendReady() { readyAt = SystemClock.elapsedRealtime() }

    private var comparedVideo: String? = null
    val videoDigest: ((String) -> Unit)? = if (compare) ({ comparedVideo = it }) else null
    val audioDigest: ((String) -> Unit)? = if (compare) ({ sound ->
        fingerprint = comparedVideo?.let { it to sound }
    }) else null

    suspend fun beforeEncode(ms: Long) {
        synchronized(this) { serverMs = ms }
        // Release NPU maps before MediaCodec starts. Compare inline as each encoder reads its input.
        BackendProcess.stop()
        currentCoroutineContext().ensureActive()
        synchronized(this) { encodeAt = SystemClock.elapsedRealtime() }
    }

    @Synchronized fun encoded() { finishAt = SystemClock.elapsedRealtime() }

    private var depth = 0
    private var minFree = Long.MAX_VALUE
    private var peakHeat = 0.0
    private var peakThermal = 0
    private var pressure = false
    private var mode = "Preparing"
    private var launchInfo = ""
    @Volatile private var pauseLabel = ""
    @Volatile private var cooledMs = 0L
    @Volatile private var resumed = 0
    @Volatile private var elapsedMs = 0L

    fun startingParts(done: Int) {
        resumed = done
        completedParts(done)
    }

    val timing get() = Timing(elapsedMs, resumed, cooledMs)

    data class Timing(val elapsedMs: Long, val resumed: Int = 0, val pausedMs: Long = 0L) {
        fun comparedWith(previous: Timing): String {
            if (resumed > 0 || previous.resumed > 0)
                return "Timing comparison skipped because a run reused saved parts."
            if (pausedMs > 0 || previous.pausedMs > 0)
                return "Timing comparison skipped because a run paused between parts."
            if (elapsedMs <= 0 || previous.elapsedMs <= 0) return "Elapsed time unavailable."
            val delta = elapsedMs - previous.elapsedMs
            if (kotlin.math.abs(delta) < 5) return "Elapsed times matched within 0.01 s."
            val seconds = String.format(Locale.ROOT, "%.2f", kotlin.math.abs(delta) / 1000.0)
            return "Latest run took " + seconds + if (delta > 0) " s longer." else " s less."
        }
    }

    fun checkSpace(done: Int) = recipe.checkSpace(app.cacheDir.usableSpace, done)

    fun completedParts(done: Int) {
        partStatus(StreamPolicy.partLabel(recipe.parts, done, false), false)
    }

    suspend fun beforePart(number: Int) {
        val limit = minOf(BatteryHeat.WARN_AT, Prefs.heatPauseAt.toDouble())
        val began = SystemClock.elapsedRealtime()
        try {
            StreamPartWait.await(recipe.parts, number, limit, sample = {
                val memory = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                StreamPartWait.Sample(power.currentThermalStatus, BatteryHeat.celsius(app),
                    memory.lowMemory, memory.availMem - memory.threshold)
            }, status = { label, low ->
                if (low) synchronized(this) { pressure = true }
                pauseLabel = label
                partStatus(label, true)
            })
        } finally {
            if (pauseLabel.isNotEmpty()) cooledMs += SystemClock.elapsedRealtime() - began
            pauseLabel = ""
        }
        completedParts(number - 1)
    }

    @Synchronized private fun sample(budget: String?): StreamPolicy.Mode {
        val memory = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val heat = BatteryHeat.celsius(app)
        val thermal = power.currentThermalStatus
        val runtime = java.lang.Runtime.getRuntime()
        peakHeap = maxOf(peakHeap, runtime.totalMemory() - runtime.freeMemory())
        peakNative = maxOf(peakNative, android.os.Debug.getNativeHeapAllocatedSize())
        minFree = minOf(minFree, memory.availMem)
        peakThermal = maxOf(peakThermal, thermal)
        if (heat != null) peakHeat = maxOf(heat, peakHeat)
        pressure = pressure || memory.lowMemory || memory.availMem - memory.threshold < 512L * StreamPolicy.MIB ||
            thermal >= PowerManager.THERMAL_STATUS_SEVERE || peakHeat >= BatteryHeat.PAUSE_AT
        val mapBytes = StreamPolicy.mapBytes(budget)
        if (heat != null && heat >= BatteryHeat.PAUSE_AT) return StreamPolicy.Mode.WAIT
        val decision = StreamPolicy.deviceMode(arch, memory.availMem, memory.threshold, memory.lowMemory, thermal, mapBytes,
            serial || recovering || (heat != null && heat >= BatteryHeat.WARN_AT))
        if (budget != null) {
            val headroom = memory.availMem - memory.threshold
            depth = StreamPolicy.depth(decision, arch, headroom, thermal, mapBytes)
            val reason = StreamPolicy.prefetchReason(arch, headroom, mapBytes, thermal,
                heat != null && heat >= BatteryHeat.WARN_AT, serial, recovering)
            launchInfo = "\nLaunch headroom " + headroom / StreamPolicy.MIB + " MiB" +
                if (replay) "" else " · prefetch " + reason
        }
        return decision
    }

    @Synchronized fun launchEnvironment(budget: String?): Map<String, String> {
        val decision = sample(budget)
        check(decision != StreamPolicy.Mode.WAIT) { "Let the phone cool or free memory before rendering." }
        val overlap = decision == StreamPolicy.Mode.OVERLAP
        mode = "v$arch · " + when {
            replay -> "Decoding cached draft"
            overlap -> "Prefetch · depth $depth"
            serial -> "Sequential (forced)"
            recovering -> "Sequential (previous pressure)"
            else -> "Sequential (device or headroom)"
        } +
            (budget?.let { " · map budget " + it + " GiB" } ?: "")
        if (!overlap) depth = 0
        return buildMap {
            put("NM_SEG_PRELOAD", if (overlap) "1" else "0")
            put("PG_STREAM_DEPTH", depth.toString())
            if (portraitExport && recipe.preciseAudio) put("PG_H3_AUDIO_F32", "1")
            if (recipe.parts > 1 && !recipe.useReference) put("PG_REPEAT_TEXT", "1")
            if (latent != null) {
                if (replay) put("PG_AV_READ", latent.absolutePath)
                else {
                    put("PG_AV_WRITE", latent.absolutePath)
                    put("PG_AV_DRAFT", "1")
                }
            }
        }
    }

    @Synchronized private fun update() {
        sample(null)
        elapsedMs = SystemClock.elapsedRealtime() - start
        val elapsed = String.format(Locale.ROOT, "%.2f", elapsedMs / 1000.0)
        report(mode + " · " + elapsed + " s · min available " + minFree / StreamPolicy.MIB +
            " MiB · thermal " + peakThermal +
            (if (peakHeat > 0) String.format(Locale.ROOT, " · peak battery %.1f °C", peakHeat) else "") +
            launchInfo +
            (if (resumed > 0) "\nReused saved parts " + resumed else "") +
            (if (pauseLabel.isNotEmpty()) "\n$pauseLabel · checkpoint saved" else "") +
            (if (cooledMs > 0) "\nTime paused between parts " + cooledMs / 1000 + " s" else "") +
            "\nSampled app heap peaks " + peakHeap / StreamPolicy.MIB + " MiB Java / " +
            peakNative / StreamPolicy.MIB + " MiB native" +
            (if (readyAt > 0) "\nBackend ready " + (readyAt - start) + " ms" else "") +
            (if (serverMs > 0) " · generation $serverMs ms" else "") +
            (if (finishAt > encodeAt && encodeAt > 0)
                (if (readyAt > 0 || serverMs > 0) " · encode " else "\nEncode ") + (finishAt - encodeAt) + " ms"
             else "") +
            "\n" + stats.summary() + stats.phases())
    }

    suspend fun <T> run(block: suspend () -> T): T = coroutineScope {
        check(active == null)
        check(sample(null) != StreamPolicy.Mode.WAIT) { "Free memory or let the phone cool before starting." }
        // The part runner validates the actual key and files before granting credit.
        // First-frame jobs lack a recipe shortcut, so defer their full estimate until then.
        when {
            recipe.parts == 1 -> checkSpace(0)
            recipe.input == ClipInput.FIRST -> checkSpace(recipe.parts)
            else -> checkSpace(StreamRecovery.find(app.cacheDir, recipe)?.done ?: 0)
        }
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
                    if (pressure || (completed && readyAt > 0)) prefs.edit().putBoolean(key, pressure).apply()
                } finally { active = null }
            }
        }
    }
}

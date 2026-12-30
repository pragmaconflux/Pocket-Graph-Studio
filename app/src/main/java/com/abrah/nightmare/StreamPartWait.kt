package com.abrah.nightmare

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Between committed parts only. No inference or model reload while the device needs a pause. */
internal object StreamPartWait {
    data class Sample(val thermal: Int, val battery: Double?, val low: Boolean, val headroom: Long)

    suspend fun await(parts: Int, next: Int, limit: Double, sample: () -> Sample,
                      status: (String, Boolean) -> Unit,
                      now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
                      sleep: suspend () -> Unit = { delay(2500) }) {
        val began = now()
        var hot = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val reading = sample()
            hot = StreamPolicy.cooling(hot, reading.thermal, reading.battery, limit)
            val low = reading.low || reading.headroom < 512L * StreamPolicy.MIB
            if (!hot && !low) return
            val elapsed = now() - began
            val reason = when {
                hot && low -> "Cooling and waiting for memory"
                hot -> "Cooling"
                else -> "Waiting for memory"
            }
            val part = StreamPolicy.partLabel(parts, next - 1, true).removePrefix("Cooling ")
            status("$reason $part · " + elapsed / 1000 + " s", low)
            check(elapsed < 15 * 60_000L) {
                "Your checkpoint is saved. " + when {
                    hot && low -> "Let the phone cool and free memory before resuming."
                    hot -> "Let the phone cool before resuming."
                    else -> "Free memory before resuming with the same settings."
                }
            }
            sleep()
        }
    }
}

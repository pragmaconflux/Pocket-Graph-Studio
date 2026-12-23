package com.abrah.nightmare

import android.content.Context
import java.io.File


/** One isolated native process per experiment. Never swap the installed engine. */
internal object StudioSubtract {
    data class Session(val dir: File, val amount: Double, val ack: File) {
        fun confirmation(): String {
            check(ack.isFile && ack.length() in 1..256L) { "The engine did not confirm negative subtraction. No image was saved." }
            return ack.readText().also { check(it.startsWith("applied width=")) { "Invalid subtraction confirmation." } }
        }
    }
    @Volatile var active: Session? = null
        private set

    fun begin(ctx: Context, amount: Double): Session {
        require(amount > 0 && amount <= 1 && active == null)
        val dir = File(ctx.filesDir,"studio-subtract")
        check(dir.isDirectory || dir.mkdirs()) { "Cannot prepare subtraction engine." }
        val ack = File(dir,"applied")
        check(!ack.exists() || ack.delete()) { "Cannot reset subtraction confirmation." }
        return Session(dir,amount,ack).also { active=it }
    }

    fun end() {
        val prior = active
        active = null
        prior?.ack?.delete()
    }
}

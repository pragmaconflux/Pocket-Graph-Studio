package com.abrah.nightmare

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream

/** One isolated native process per experiment. Never swap the installed engine. */
internal object StudioSubtract {
    const val SHA = "98e6cd41dc2b4dbeaa5fcd9d73ce5f5d6bb3fa242db909141e43df6a6cd9724c"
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
        val lib = File(dir,BackendProcess.DIT_ENGINE)
        fun valid(file: File) = file.isFile && file.inputStream().use { PocketPack.digest(it) } == SHA
        if (!valid(lib)) {
            val temp = File(dir,"engine.install")
            try {
                ZipInputStream(ctx.assets.open("pocket-runtime/negative.zip").buffered()).use { zip ->
                    check(zip.nextEntry?.name == lib.name)
                    temp.outputStream().use { zip.copyTo(it, 262144) }
                    check(zip.nextEntry == null && valid(temp)) { "Subtraction engine verification failed." }
                }
                check(temp.setExecutable(true) && temp.renameTo(lib)) { "Cannot install subtraction engine." }
            } finally { temp.delete() }
        }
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

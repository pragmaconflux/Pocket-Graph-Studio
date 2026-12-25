package com.abrah.nightmare

/** The harness replays its tail newest first. Keep the explicit launch failure
 * separate from that replay and inspect only this process's output. */
internal object StudioStartup {
    private val files = listOf("dit.gguf","llm.gguf","vae.safetensors","tokenizer.json",
        "moss_sft_4step_rank_64_lora.safetensors","libdit_engine.so","liblabmoss.so","libQnnHtp.so")
    private val exit = Regex("""^\[exited (-?\d{1,6})]""")
    private val code = Regex("""(?i)\b(?:errno|error code)[:= ]+(-?\d{1,6})\b""")
    private val path = Regex("""(?:content://|/)[^\s'"]+""")
    private val trouble = Regex("(?i)cannot open|permission denied|not found|cannot link|failed to |dlopen failed|unable to |fatal|exception|shared moss: E|aborted|invalid file|could not open|error:")
    fun record(current:String, text:String):String =
        if(text.trimStart().startsWith("|"))current else text
    fun hasProcess(message:String) = message.startsWith("the backend exited before serving") ||
        message.startsWith("no /health")
    fun describe(message:String, reason:String?, output:List<String>):Pair<String,String> {
        val process=hasProcess(message)
        val lines=if(process)output else emptyList()
        val status=lines.exitCode()
        val primary=if(process) reason?.takeIf { it.isNotBlank() }
            ?: lines.firstOrNull { !it.startsWith("exec:") && trouble.containsMatchIn(it) }
            ?: message.substringBefore(". Its output").substringBefore(". Backend output")
            else message.removePrefix("start failed. ").ifBlank { "Backend startup failed" }
        val safe=primary.replace(path,"[path]").replace(Regex("""\s+""")," ").take(260)
        // Export only recognized categories and numbers, never raw native lines.
        val causes=(listOf(primary)+lines).filterNot { it.startsWith("exec:") }
        val t=causes.joinToString("\n").lowercase()
        val kind=when {
            "permission denied" in t || "errno 13" in t -> "permission denied"
            "cannot link" in t || "dlopen failed" in t || "cannot locate symbol" in t -> "library load"
            "no such file" in t || "file not found" in t -> "file missing"
            "cannot open" in t || "failed to open" in t || "could not open" in t -> "file open"
            "shared moss:" in t || "bridgefailure" in t -> "model handoff"
            "map failed" in t || "failed to map" in t -> "mapping"
            "out of memory" in t || "cannot allocate" in t -> "memory"
            "failed its self-test" in t -> "self-test"
            "no /health" in t -> "health timeout"
            "tokenizer" in primary.lowercase() -> "tokenizer"
            "gguf" in primary.lowercase() -> "GGUF"
            process -> "process exited"
            else -> "launch refused"
        }
        val name=files.firstOrNull { primary.contains(it,true) }
        val number=code.find(primary)?.groupValues?.get(1)
        val summary=listOfNotNull(kind,name,number?.let{"code="+it},status?.let{"exit="+it}).joinToString(" · ")
        return (safe + (status?.let { " (exit "+it+")" } ?: "")) to summary
    }
    private fun List<String>.exitCode() =
        asReversed().firstNotNullOfOrNull { exit.find(it)?.groupValues?.get(1) }
}

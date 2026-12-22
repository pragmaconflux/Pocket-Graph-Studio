package com.abrah.nightmare

import java.io.File

internal object StudioJobs {
    fun recover(draft:File,backup:File) = listOf(draft,backup).firstNotNullOfOrNull { file ->
        runCatching { StudioGraph.read(file.readText()).upgradeLayout() }.getOrNull()
    } ?: StudioGraph.starter()
}

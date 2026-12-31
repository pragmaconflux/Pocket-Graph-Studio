package com.abrah.nightmare

import com.abrah.nightmare.npu.AudioMux
import com.abrah.nightmare.npu.VideoWriter
import com.abrah.nightmare.npu.WanVideoNode
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

/** Called under Studio's exclusive run lock. Never issues an inference request. */
internal object StreamRetry {
    private const val CHANGED = "Saved tracks changed or expired. Review the clip settings and retry."

    suspend fun resize(cache: File, d: StreamDraft, tracks: StreamFrameCache.Tracks,
                       expected: Pair<String, String>, destination: File, session: StreamSession): String {
        val context = currentCoroutineContext()
        context.ensureActive()
        session.encodingSavedScene()
        session.beforeEncode(0L)
        val cancelled = VideoWriter.cancelledWith(context.job)
        val mp4 = File.createTempFile("streamcore-work-resize-", ".mp4", cache)
        try {
            session.encodeProgress(StreamProgress.Display("Resizing saved frames..."))
            WanVideoNode.encodeRetained(tracks.video, mp4, cancelled, session)
            context.ensureActive()
            session.encodeProgress(StreamProgress.Display("Adding saved audio..."))
            check(AudioMux.muxPcm(mp4, tracks.audio, cancelled, session.audioDigest,
                speech = session.clearSpeech) {}) { "Unable to add saved audio." }
            check(session.fingerprint == expected) { CHANGED }
            session.encoded()
            context.ensureActive()
            val clip = Value.Video(mp4.path, d.totalFrames, d.outputWidth, d.outputHeight, "resized")
            return StreamStorage.stage(clip, d, destination) {}
        } finally {
            mp4.delete()
        }
    }

    suspend fun stage(cache: File, saved: StreamRecovery.Saved, destination: File,
                      beforeEncode: suspend (File, String) -> Unit, status: (StreamProgress.Display) -> Unit): String {
        val context = currentCoroutineContext()
        context.ensureActive()
        val d = saved.draft
        val tracks = checkNotNull(StreamRecovery.completedTracks(cache, saved)) { CHANGED }
        val mp4 = File.createTempFile("streamcore-work-retry-", ".mp4", cache)
        try {
            beforeEncode(tracks.raw, tracks.audio.absolutePath)
            context.ensureActive()
            status(StreamProgress.Display("Encoding saved frames…"))
            WanVideoNode.encodeSaved(tracks.raw, mp4, VideoWriter.cancelledWith(context.job), status)
            context.ensureActive()
            status(StreamProgress.Display("Adding saved audio…"))
            check(AudioMux.muxParts(mp4, tracks.audio, tracks.format, VideoWriter.cancelledWith(context.job),
                speech = d.cleanupAvailable && d.clearSpeech, joins = d.audioJoins()) {}) { "Audio encoding failed. Saved parts are still available." }
            context.ensureActive()
            status(StreamProgress.Display("Checking MP4…"))
            check(StreamRecovery.completedTracks(cache, saved) != null) { CHANGED }
            val clip = Value.Video(mp4.path, d.totalFrames, d.width, d.height, "recovered")
            return StreamStorage.stage(clip, d, destination) {
                tracks.release()
                runCatching { StreamRecovery.forget(cache, saved.key) }
            }
        } finally {
            mp4.delete()
        }
    }
}

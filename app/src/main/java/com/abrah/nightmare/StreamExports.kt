package com.abrah.nightmare

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

internal enum class StreamPicker(val guidance: String) {
    PLAYER("Could not open the movie. Check Movies/PocketGraphStudio in Gallery or Files."),
    PICTURE("Could not open the image picker. Check that Android Files is enabled."),
    FOLDER("Could not open the folder picker. Check that Android Files is enabled."),
    REPORT("Could not open the report picker. You can still select and copy the measurements."),
    MP4("Could not open the MP4 picker. Try Save to Movies.")
}

/** A result from the Android picker belongs to the preview visible at launch. */
internal class StreamExports<T : Any> {
    private data class Preview(val bytes: Long, val stamp: StreamPreviews.Stamp?)
    @Volatile private var previews = emptyMap<File, Preview>()

    fun staged(file: File, bytes: Long, previous: File?) {
        val selected = Preview(bytes, StreamPreviews.stamp(file, bytes))
        previews = previews.filterKeys { it == previous } + (file to selected)
    }

    fun playable(file: File?): Boolean {
        if (file == null) return false
        val original = previews[file]?.stamp ?: return false
        return StreamPreviews.stamp(file, original.bytes) == original
    }

    fun renderStopped(before: File?, current: File?, selected: File?, ready: String): String = when {
        current != before && playable(current) -> ready
        playable(selected) -> "Stopped. Your previous preview is still available."
        else -> "Stopped."
    }

    fun expected(file: File): Long = checkNotNull(previews[file]?.bytes) { "Preview expired." }

    fun source(file: File): StreamPreviews.Stamp = checkNotNull(previews[file]?.stamp) { "Preview expired." }

    private var pickerSource: File? = null
    private var movies by mutableStateOf(emptyMap<File, T>())

    private var documents by mutableStateOf(emptySet<File>())

    fun recordDocument(file: File, current: File?, previous: File?) {
        documents = (documents + file).filterTo(mutableSetOf()) { it == current || it == previous }
    }

    fun saveHint(file: File?, expired: Boolean): String {
        val movie = published(file) != null
        val document = file in documents
        val destination = when {
            movie && document -> "Saved to " + StreamStorage.MOVIES + " and your chosen location."
            movie -> "Saved to " + StreamStorage.MOVIES
            document -> "MP4 saved to your chosen location."
            expired -> return "Temporary preview expired. Generate a new clip or use an available draft."
            else -> return "Temporary preview. Save to keep this clip."
        }
        return if (expired) "Preview expired. " + destination else destination
    }

    fun launch(kind: StreamPicker, open: () -> Unit): String? {
        try {
            open()
            return null
        } catch (e: RuntimeException) {
            if (kind == StreamPicker.MP4) pickerSource = null
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (e !is android.content.ActivityNotFoundException && e !is SecurityException &&
                e !is IllegalArgumentException && e !is IllegalStateException) throw e
            return kind.guidance
        }
    }

    fun requestPicker(file: File?, projected: Boolean): Boolean {
        if (projected || !playable(file) || pickerSource != null) return false
        pickerSource = file
        return true
    }

    fun finishPicker(accepted: Boolean, current: File?, previous: File?): File? {
        val source = pickerSource ?: return null
        pickerSource = null
        return source.takeIf { accepted && (it == current || it == previous) && playable(it) }
    }

    fun published(file: File?): T? = file?.let { movies[it] }

    // A failed query says nothing about whether a second save would duplicate a movie.
    suspend fun refreshMovie(file: File, exists: suspend (T) -> Boolean?): Boolean {
        val uri = published(file) ?: return false
        val found = try {
            exists(uri)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null
        }
        if (found != false || published(file) != uri) return false
        movies = movies - file
        return true
    }

    fun movieSource(file: File?, projected: Boolean): File? =
        file?.takeUnless { projected || published(it) != null || !playable(it) }

    fun record(file: File, uri: T, current: File?, previous: File?) {
        movies = (movies + (file to uri)).filterKeys { it == current || it == previous }
    }
}

internal enum class StreamDestination { MOVIES, MP4, REPORT }

/** Keep the completion fact across cancellation at the IO-to-UI dispatcher boundary. */
internal class StreamExportAttempt(private val destination: StreamDestination) {
    @Volatile private var opened = false
    @Volatile private var completed = false

    fun opened() { opened = true }
    fun completed() { completed = true }
    fun success() = when (destination) {
        StreamDestination.MOVIES -> "Saved to " + StreamStorage.MOVIES
        StreamDestination.MP4 -> "MP4 saved."
        StreamDestination.REPORT -> "Measurements saved."
    }

    fun result(failure: Exception? = null): String {
        if (completed) return success()
        val reason = when (failure) {
            null, is kotlinx.coroutines.CancellationException -> "Save stopped."
            is SecurityException -> "Storage access expired. Choose a writable location."
            is java.io.FileNotFoundException, is UnsupportedOperationException,
            is IllegalArgumentException -> "Cannot write here. Choose another folder."
            is java.io.IOException -> if (destination == StreamDestination.REPORT)
                "Report save failed. Check free space and try again."
                else "MP4 save failed. Check free space and try again."
            else -> if (destination == StreamDestination.REPORT) "Could not save measurements. Try a different folder."
                else "Could not save this MP4. Check the preview and try again."
        }
        return if (opened && destination != StreamDestination.MOVIES) reason + " The chosen file may be incomplete." else reason
    }
}

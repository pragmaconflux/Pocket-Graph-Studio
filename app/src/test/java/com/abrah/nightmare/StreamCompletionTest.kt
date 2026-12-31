package com.abrah.nightmare

import com.abrah.nightmare.npu.WanVideoNode
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StreamCompletionTest {
    @get:Rule val dir = TemporaryFolder()
    private val cache get() = dir.root
    private val key = "1234567890abcdef"
    private fun part(ext: String) = File(cache, "video/wan_" + key + ext)
    private val d = StreamDraft(width = 384, height = 384, parts = 2, frames = 22, seed = "45", scene = "Boat")

    private fun prepare() {
        dir.newFolder("video")
        part(".parts").writeText("2 43")
        part(".audio.fmt").writeText("32000 2 57333")
        RandomAccessFile(part(".audio"), "rw").use { it.setLength(57333L * 8) }
        RandomAccessFile(part(".nmv"), "rw").use {
            it.write(WanVideoNode.nmvHeader(384, 384, 43, 24))
            it.setLength(20 + 43L * 384 * 384 * 3)
        }
    }

    @Test fun recoveryKeepsDecoderAndSplitOptionsButOldScriptsStayManual() {
        prepare()
        val current = d.copy(dialogue = "Thanks for joining me.", preciseAudio = true, packedGate = true,
            steadyHands = true, clearSpeech = true)
        StreamRecovery.remember(cache,key,current,true)
        assertEquals(current,requireNotNull(StreamRecovery.find(cache)).draft)
        val original = d.copy(dialogue = current.dialogue,autoSpeech = false)
        StreamRecovery.remember(cache,key,original,true)
        val file = File(cache,"stream-resume.json")
        assertFalse("splitSpeech" in file.readText())
        assertEquals(original,requireNotNull(StreamRecovery.find(cache)).draft)
        assertNull(StreamRecovery.find(cache,original.copy(autoSpeech=true)))
    }

    @Test fun recoveryKeepsStudioMicAndRejectsDifferentSoundDirection() {
        prepare()
        val speech = d.copy(dialogue = "Look!", studioMic = true)
        StreamRecovery.remember(cache, key, speech, true)
        assertEquals(speech, requireNotNull(StreamRecovery.find(cache)).draft)
        assertNull(StreamRecovery.find(cache, speech.copy(studioMic = false)))
    }

    @Test fun recoveryKeepsReducedLastSectionAndExactTrim() {
        prepare()
        val planned = d.copy(frames = 39, tail = 22, trimTo = 58)
        part(".parts").writeText("2 60")
        part(".audio.fmt").writeText("32000 2 80000")
        RandomAccessFile(part(".audio"), "rw").use { it.setLength(80000L * 8) }
        RandomAccessFile(part(".nmv"), "rw").use {
            it.write(WanVideoNode.nmvHeader(384, 384, 60, 24))
            it.setLength(20 + 60L * 384 * 384 * 3)
        }
        StreamRecovery.remember(cache, key, planned, true)
        val saved = requireNotNull(StreamRecovery.find(cache))
        assertEquals(planned, saved.draft)
        assertEquals(58, saved.draft.outputFrames)
        assertNotNull(StreamRecovery.completedTracks(cache, saved))
        assertNull(StreamRecovery.find(cache, planned.copy(tail = null)))
        assertNull(StreamRecovery.find(cache, planned.copy(trimTo = 57)))
    }

    @Test fun multipleScenesKeepIndependentTracksAndCompletionProofs() {
        prepare()
        StreamRecovery.remember(cache, key, d, true)
        val first = requireNotNull(StreamRecovery.find(cache))
        val other = "aaaaaaaaaaaaaaaa"
        val video = File(cache, "video")
        val second = d.copy(seed = "53", scene = "Tree")
        fun next(ext: String) = File(video, "wan_" + other + ext)
        next(".parts").writeText("1 22")
        next(".audio.fmt").writeText("32000 2 29333")
        RandomAccessFile(next(".audio"), "rw").use { it.setLength(29333L * 8) }
        RandomAccessFile(next(".nmv"), "rw").use { it.setLength(20 + 22L * 384 * 384 * 3) }
        val sizes = video.listFiles()!!.associate { it.name to it.length() }
        StreamRecovery.remember(cache, other, second)
        val jobs = StreamRecovery.findAll(cache)
        assertEquals(listOf(second, d), jobs.map { it.draft })
        assertEquals(first, jobs.last())
        assertEquals(first, StreamRecovery.find(cache, d))
        assertEquals(jobs.first(), StreamRecovery.find(cache, second))
        assertNull(StreamRecovery.find(cache, d.copy(seed = "97")))
        assertEquals(part(".nmv"), StreamRecovery.completedTracks(cache, first)?.raw)
        assertEquals(sizes, video.listFiles()!!.associate { it.name to it.length() })
        val wrong = File(cache, "stream-resume-bbbbbbbbbbbbbbbb.json")
        wrong.writeText(File(cache, "stream-resume-$key.json").readText())
        assertEquals(jobs, StreamRecovery.findAll(cache))
        StreamRecovery.remember(cache, key, d, true)
        assertEquals(listOf(first, jobs.first()), StreamRecovery.findAll(cache))
        File(cache, "stream-resume.json").writeText("{")
        assertEquals(jobs.first(), StreamRecovery.find(cache))
        assertEquals(jobs.first(), StreamRecovery.find(cache, second))
        assertNull(StreamRecovery.find(cache, d))
        StreamRecovery.forget(cache, other)
        assertTrue(StreamRecovery.findAll(cache).isEmpty())
        assertTrue(wrong.exists())
        assertEquals(sizes, video.listFiles()!!.associate { it.name to it.length() })
    }

    @Test fun discardRechecksEverySourceAndLeavesOtherVideosAlone() {
        prepare()
        StreamRecovery.remember(cache, key, d)
        val saved = requireNotNull(StreamRecovery.find(cache))
        val files = listOf(".nmv", ".audio", ".parts", ".audio.fmt").map(::part)
        assertEquals(files.sumOf { it.length() }, saved.bytes)
        val unrelated = File(cache, "video/wan_aaaaaaaaaaaaaaaa.nmv").apply { writeText("other") }
        val preview = StreamPreviews.destination(cache).apply { writeText("review") }
        for (stale in listOf(saved.copy(key = "../"), saved.copy(done = 1), saved.copy(bytes = 1))) {
            assertThrows(IllegalStateException::class.java) { StreamRecovery.discard(cache, stale) }
        }
        for (file in files) {
            val prior = requireNotNull(StreamRecovery.find(cache))
            assertTrue(file.setLastModified(file.lastModified() - 60_000))
            assertThrows(IllegalStateException::class.java) { StreamRecovery.discard(cache, prior) }
            assertTrue(files.all { it.exists() })
        }
        StreamRecovery.discard(cache, requireNotNull(StreamRecovery.find(cache)))
        assertTrue(files.none { it.exists() })
        assertFalse(File(cache, "stream-resume.json").exists())
        assertEquals("other", unrelated.readText())
        assertEquals("review", preview.readText())
    }

    @Test fun onlyVerifiedResidualTracksCountTowardCleanup() {
        prepare()
        StreamRecovery.remember(cache, key, d, true)
        fun remaining() = StreamRecovery.inventory(cache).remnants[key]
        assertNull(remaining())
        val audio = File(cache, "held")
        assertTrue(part(".audio").renameTo(audio))
        val unrelated = File(cache, "video/wan_aaaaaaaaaaaaaaaa.nmv").apply { writeText("other") }
        val leftover = requireNotNull(remaining())
        assertEquals(3, leftover.slots.size)
        assertEquals(listOf(".nmv", ".audio.fmt", ".parts").sumOf { part(it).length() }, leftover.bytes)
        val record = File(cache, "stream-resume.json")
        val text = record.readText()
        record.writeText(text.replace("Boat", "Tree"))
        assertNull(remaining())
        record.writeText(org.json.JSONObject(text).apply { remove("files") }.toString())
        assertNull(remaining())
        record.writeText(text)
        assertEquals(leftover, remaining())
        val raw = part(".nmv")
        assertTrue(raw.setLastModified(raw.lastModified() - 60000))
        assertNull(remaining())
        assertEquals("other", unrelated.readText())
        assertTrue(raw.isFile && audio.isFile)
    }

    @Test fun confirmedCleanupRechecksTheArchiveAndLeavesRecipesAndMoviesIntact() {
        prepare()
        StreamRecovery.remember(cache, key, d, true)
        val other = "aaaaaaaaaaaaaaaa"
        StreamRecovery.remember(cache, other, d.copy(seed = "11"))
        val primary = File(cache, "stream-resume.json")
        val prior = primary.readText()
        val audio = File(cache, "held")
        val clip = StreamPreviews.destination(cache).apply { writeText("keep") }
        assertTrue(part(".audio").renameTo(audio))
        val selected = StreamRecovery.inventory(cache).remnants.getValue(key)
        for (changed in listOf(selected.copy(bytes = 7), selected.copy(slots = mapOf(55 to "bad")),
                selected.copy(settings = selected.settings.copy(key = other)))) {
            assertThrows(IllegalStateException::class.java) { StreamRecovery.clearLeftovers(cache, changed) }
            assertTrue(part(".nmv").exists())
        }
        assertTrue(audio.renameTo(part(".audio")))
        assertThrows(IllegalStateException::class.java) { StreamRecovery.clearLeftovers(cache, selected) }
        assertTrue(part(".audio").renameTo(audio))
        StreamRecovery.clearLeftovers(cache, selected)
        assertTrue(listOf(".parts", ".nmv", ".audio.fmt").none { part(it).exists() })
        assertEquals("keep", clip.readText())
        assertTrue(audio.isFile)
        assertEquals(prior, primary.readText())
        assertEquals(setOf(key, other), StreamRecovery.inventory(cache).missing.map { it.key }.toSet())
        assertThrows(IllegalStateException::class.java) { StreamRecovery.clearLeftovers(cache, selected) }
    }

    @Test fun changingAnySurvivorStopsCleanupBeforeTheFirstDeletion() {
        prepare()
        StreamRecovery.remember(cache, key, d)
        assertTrue(part(".audio").delete())
        val selected = StreamRecovery.inventory(cache).remnants.getValue(key)
        part(".audio.fmt").appendText(" ")
        assertThrows(IllegalStateException::class.java) { StreamRecovery.clearLeftovers(cache, selected) }
        assertTrue(part(".nmv").isFile && part(".parts").isFile && part(".audio.fmt").isFile)
    }

    @Test fun missingAudioKeepsTheRecipeWithoutOfferingResume() {
        prepare()
        StreamRecovery.remember(cache, key, d, true)
        val original = requireNotNull(StreamRecovery.find(cache))
        val held = File(cache, "audio-away")
        assertTrue(part(".audio").renameTo(held))
        val list = StreamRecovery.inventory(cache)
        assertTrue(list.jobs.isEmpty())
        assertNull(StreamRecovery.find(cache, d))
        assertEquals(listOf(StreamRecovery.Settings(key, d)), list.missing)
        assertNull(StreamRecovery.completedTracks(cache, original))
        assertTrue(held.renameTo(part(".audio")))
        assertTrue(StreamRecovery.inventory(cache).missing.isEmpty())
        assertThrows(IllegalStateException::class.java) { StreamRecovery.forgetMissing(cache, list.missing.single()) }
        assertEquals(d, StreamRecovery.find(cache)?.draft)
        assertTrue(part(".audio").renameTo(held))
        StreamRecovery.forgetMissing(cache, list.missing.single())
        assertFalse(File(cache, "stream-resume.json").exists())
        assertTrue(held.isFile && part(".parts").isFile && part(".nmv").isFile && part(".audio.fmt").isFile)
        File(cache, "stream-resume.json").writeText("{")
        assertEquals(StreamRecovery.Inventory(), StreamRecovery.inventory(cache))
    }

    @Test fun newCheckpointKeepsPreviousFieldsEvenWhenTheirTracksWereEvicted() {
        prepare()
        val original = d.copy(scene = "Older scene", seed = "99")
        val olderKey = "bbbbbbbbbbbbbbbb"
        StreamRecovery.remember(cache, olderKey, original)
        StreamRecovery.remember(cache, key, d, true)
        val inventory = StreamRecovery.inventory(cache)
        val saved = inventory.jobs.single()
        assertEquals(d, saved.draft)
        assertEquals(original, inventory.missing.single().draft)
        val selected = inventory.missing.single()
        for (changed in listOf(selected.copy(key = "../"), selected.copy(key = key),
                selected.copy(draft = original.copy(scene = "Replacement")))) {
            assertThrows(IllegalStateException::class.java) { StreamRecovery.forgetMissing(cache, changed) }
        }
        assertEquals(inventory, StreamRecovery.inventory(cache))
        StreamRecovery.forgetMissing(cache, inventory.missing.single())
        assertEquals(saved, StreamRecovery.find(cache))
        assertEquals(part(".nmv"), StreamRecovery.completedTracks(cache, saved)?.raw)
        assertTrue(StreamRecovery.inventory(cache).missing.isEmpty())
    }

    @Test fun completionRequiresMatchingRecipeAndTracks() {
        prepare()
        StreamRecovery.remember(cache, key, d)
        assertNull(requireNotNull(StreamRecovery.find(cache)).completion)
        StreamRecovery.remember(cache, key, d, true)
        val saved = requireNotNull(StreamRecovery.find(cache))
        assertNotNull(saved.completion)
        assertEquals(part(".nmv"), StreamRecovery.completedTracks(cache, saved)?.raw)
        assertNull(StreamRecovery.completedTracks(cache, saved.copy(key = "ffffffffffffffff")))
        val recipe = File(cache, "stream-resume.json")
        val text = recipe.readText()
        recipe.writeText(text.replace("Boat", "Tree"))
        assertNull(requireNotNull(StreamRecovery.find(cache)).completion)
        recipe.writeText(text)
        val audio = part(".audio")
        assertTrue(audio.setLastModified(audio.lastModified() - 60000))
        assertNull(StreamRecovery.completedTracks(cache, saved))
        assertNull(requireNotNull(StreamRecovery.find(cache)).completion)
        assertTrue(part(".nmv").exists())
    }

    @Test fun invalidHeaderAndPartialJobNeverEnableDirectEncoding() {
        prepare()
        RandomAccessFile(part(".nmv"), "rw").use { it.write(WanVideoNode.nmvHeader(384, 384, 43, 30)) }
        StreamRecovery.remember(cache, key, d, true)
        assertNull(requireNotNull(StreamRecovery.find(cache)).completion)
        part(".parts").writeText("1 22")
        StreamRecovery.remember(cache, key, d, true)
        assertEquals(1, StreamRecovery.find(cache)?.done)
        assertNull(requireNotNull(StreamRecovery.find(cache)).completion)
    }
}

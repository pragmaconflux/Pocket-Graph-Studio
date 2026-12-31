package com.abrah.nightmare

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamSceneCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val draft = StreamDraft(scene = "walking", seed = "42", dialogue = "Hello.").portrait720()
    private val detail = StreamScale.Quality.DETAIL

    private fun sample(salt: Int) = ByteBuffer.allocate(104).order(ByteOrder.LITTLE_ENDIAN)
        .putLong(0x5047534341563031L).putLong(2).putInt(salt).array()

    @Test fun retainedFramesMoveOnceMatchTheDecoderAndStayPrivate() {
        val cache = StreamSceneCache(folder.root)
        val scratch = folder.newFolder("video")
        val raw = File(scratch, "wan_example.nmv")
        val pcm = File(scratch, "example.nma")
        val size = 20L + 3L*draft.width*draft.height*draft.frames
        java.io.RandomAccessFile(raw,"rw").use { it.setLength(size) }
        pcm.writeBytes(ByteArray(48) { it.toByte() })
        fun hash(file: File): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(65536)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    digest.update(buf,0,read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        val hashes = hash(raw) to hash(pcm)
        cache.keepFrames(raw, pcm, draft, hashes)
        assertTrue(raw.exists() && pcm.exists())
        cache.prepare().writeBytes(sample(9))
        cache.keepFrames(raw, pcm, draft, hashes)
        assertFalse(raw.exists() || pcm.exists())
        val scene = requireNotNull(cache.publish(draft))
        assertEquals(size+48, scene.decoded?.bytes)
        assertTrue(scene.canUseFrames(draft.copy(clearSpeech = !draft.clearSpeech, crispPicture = false)))
        assertFalse(scene.canUseFrames(draft.copy(preciseAudio = !draft.preciseAudio)))
        val plan = requireNotNull(draft.scale)
        assertFalse(scene.canUseFrames(draft.scaled(plan.withFittedTiles(!plan.fitTiles))))
        assertNull(cache.decoded(scene, draft.copy(seed = "56")))
        assertNull(StreamSceneCache(folder.root).decoded(scene, draft))
        val tracks = requireNotNull(cache.decoded(scene, draft))
        tracks.audio.writeBytes(ByteArray(48))
        assertNull(cache.decoded(scene, draft))
        assertNotNull(cache.read(scene, draft))
        cache.clear()
        assertFalse(tracks.audio.exists() || tracks.video.exists())
        assertFalse(File(folder.root, "streamcore-last-scene").exists())
    }

    @Test fun interruptedFrameWriteOnlyRemovesOwnedStagingFiles() {
        val cache = StreamSceneCache(folder.root)
        val dir = checkNotNull(cache.prepare().parentFile)
        val v = File(dir, "incoming.nmv").apply { writeText("partial") }
        val a = File(dir, "incoming.nma").apply { writeText("partial") }
        val unrelated = File(dir, "movie.mp4").apply { writeText("keep") }
        StreamSceneCache(folder.root).pruneAbandoned()
        assertTrue(v.exists() && a.exists())
        cache.discardPending()
        assertFalse(v.exists() || a.exists())
        val abandoned = File(dir, "decoded.nmv").apply { writeText("stale") }
        cache.pruneAbandoned()
        assertFalse(abandoned.exists())
        assertEquals("keep", unrelated.readText())
    }

    @Test fun reusesOnlyTheOriginalSamplingInputs() {
        val scene = StreamSceneCache.Scene(draft, "hash")
        for (output in listOf(544 to 960, 720 to 1280, 768 to 1344)) {
            val plan = StreamScale.plan(output.first, output.second, detail).withFittedTiles(true)
            val changed = draft.scaled(plan).copy(crispPicture = false, preciseAudio = true, clearSpeech = true)
            assertTrue(scene.accepts(changed))
        }
        val wrong = listOf(draft.copy(seed = "0"), draft.copy(seed = "43"), draft.copy(scene = "running"),
            draft.copy(dialogue = "Bye."), draft.copy(voice = "soft"), draft.copy(packedGate = true),
            draft.copy(studioMic = true), draft.copy(input = ClipInput.REFERENCE), draft.copy(input = ClipInput.FIRST),
            draft.copy(refWeights = true), draft.copy(scale = null), draft.copy(parts = 2),
            draft.copy(trimTo = 220), draft.copy(frames = 22), draft.copy(continuation = "cut"),
            draft.copy(width = 512), draft.scaled(StreamScale.plan(1280, 720, detail)),
            draft.scaled(StreamScale.plan(720, 1280, StreamScale.Quality.BALANCED)))
        for (other in wrong) assertFalse(scene.accepts(other))
        assertFalse(StreamSceneCache.Scene(draft.copy(seed = "0"), "hash").accepts(draft.copy(seed = "0")))
    }

    @Test fun changingSizeAloneCanRestoreAccessWithoutChangingOtherFields() {
        val scene = StreamSceneCache.Scene(draft, "hash")
        val alternate = draft.scaled(StreamScale.plan(1280, 720, StreamScale.Quality.BALANCED))
            .copy(clearSpeech = true, preciseAudio = true, crispPicture = false)
        assertFalse(scene.accepts(alternate))
        val saved = requireNotNull(scene.resizeBase(alternate))
        assertEquals(draft.scale, saved)
        val choices = saved.resizeChoices()
        assertEquals(37, choices.size)
        val targets = choices.map { it.target }
        assertTrue(targets.containsAll(listOf(544 to 960, 720 to 1280, 768 to 1344)))
        assertFalse(targets.contains(1280 to 720))
        assertFalse(targets.contains(608 to 1344))
        for (mode in StreamProcessing.entries) {
            // Balanced landscape has one side of 256 pixels. Choose the
            // mode on the original grid before switching, as the UI does.
            val selected = draft.processed(mode)
            val request = alternate.copy(preciseAudio = selected.preciseAudio)
                .scaled(requireNotNull(alternate.scale).keepingProcessing(selected.scale))
            assertFalse(request.processing.tiles)
            assertEquals(saved, scene.resizeBase(request))
            for (choice in choices) {
                val restored = request.scaled(choice.keepingProcessing(request.scale))
                assertTrue(scene.accepts(restored))
                assertEquals(mode, restored.processing)
                assertTrue(restored.clearSpeech)
                assertFalse(restored.crispPicture)
                assertEquals(draft.seed, restored.seed)
                assertEquals(240, restored.outputFrames)
            }
        }
        for (changed in listOf(alternate.copy(scene = "new"), alternate.copy(seed = "0"),
            alternate.copy(seed = "7"), alternate.copy(dialogue = "Different"), alternate.copy(scale = null),
            alternate.copy(parts = 2), alternate.copy(trimTo = 220), alternate.copy(input = ClipInput.REFERENCE),
            alternate.copy(voice = "new"), alternate.copy(packedGate = true))) {
            assertNull(scene.resizeBase(changed))
        }
    }

    @Test fun everyResizeListIsExactForItsSourceAndSpeed() {
        val sizes = StreamScale.outputSizes().toList()
        assertEquals(754, sizes.size)
        assertEquals(listOf(StreamScale.PORTRAIT, StreamScale.LANDSCAPE), sizes.takeLast(2))
        assertEquals(sizes.dropLast(2).sortedWith(compareBy({ it.first }, { it.second })), sizes.dropLast(2))
        for (quality in StreamScale.Quality.entries) {
            val plans = sizes.map { (w, h) -> StreamScale.plan(w, h, quality) }
            for ((source, group) in plans.groupBy { it.source }) {
                val first = group.first()
                val scene = StreamSceneCache.Scene(draft.scaled(first), "hash")
                val choices = first.withFittedTiles(true).resizeChoices()
                assertEquals(group.size, choices.size)
                assertEquals(group.toSet(), choices.toSet())
                assertTrue(choices.zipWithNext().all { (a,b) -> a.width*a.height <= b.width*b.height })
                for (choice in choices) {
                    assertEquals(source, choice.source)
                    assertEquals(quality, choice.quality)
                    assertTrue(scene.accepts(draft.scaled(choice)))
                }
            }
        }
    }

    @Test fun interruptedCaptureAndCorruptionCannotReplaceThePreviousScene() {
        val cache = StreamSceneCache(folder.root)
        val motion = StreamLatents.file(folder.root).apply { writeBytes(sample(77)) }
        cache.prepare().writeBytes(sample(42))
        val first = requireNotNull(cache.publish(draft))
        val saved = requireNotNull(cache.read(first, draft))
        val next = cache.prepare()
        val staging = File(next.path + ".part").apply { writeBytes(sample(32)) }
        next.writeBytes(byteArrayOf(1))
        assertNull(cache.publish(draft))
        cache.discardPending()
        assertFalse(next.exists() || staging.exists())
        assertEquals(saved, cache.read(first, draft))
        saved.writeBytes(sample(12))
        assertNull(cache.read(first, draft))
        cache.prepare().writeBytes(sample(13))
        val latest = requireNotNull(cache.publish(draft))
        assertNotNull(cache.read(latest, draft))
        assertNull(cache.read(first, draft))
        cache.clear()
        assertNull(cache.read(latest, draft))
        assertArrayEquals(sample(77), motion.readBytes())
    }

    @Test fun staleOwnerCannotRemoveASuccessorEvenIfTheBytesAreIdentical() {
        val first = StreamSceneCache(folder.root)
        val second = StreamSceneCache(folder.root)
        first.prepare().writeBytes(sample(42))
        val old = requireNotNull(first.publish(draft))
        val next = second.prepare().apply { writeBytes(sample(42)) }
        first.discardPending()
        first.pruneAbandoned()
        assertTrue(next.exists())
        assertNull(first.tryPrepare())
        assertNull(first.publish(draft))
        assertNotNull(first.read(old, draft))
        val latest = requireNotNull(second.publish(draft))
        first.clear()
        first.pruneAbandoned()
        assertNull(first.read(old, draft))
        assertNotNull(second.read(latest, draft))
        second.clear()
    }

    @Test fun abandonedFilesAreCollectedWithoutTouchingADraftOrLiveWriter() {
        val root = folder.newFolder("streamcore-last-scene")
        val live = StreamSceneCache(folder.root)
        val orphan = StreamLatents.file(root).apply { writeBytes(sample(7)) }
        val next = StreamLatents.prepare(root).apply { writeBytes(sample(8)) }
        val partial = File(next.path + ".part").apply { writeText("incomplete") }
        val motion = StreamLatents.file(folder.root).apply { writeBytes(sample(9)) }
        val movie = File(root,"clip.mp4").apply { writeText("movie") }
        live.pruneAbandoned()
        assertFalse(orphan.exists() || next.exists() || partial.exists())
        assertEquals("movie", movie.readText())
        assertArrayEquals(sample(9), motion.readBytes())
        val stage = requireNotNull(live.tryPrepare()).apply { writeBytes(sample(11)) }
        StreamSceneCache(folder.root).pruneAbandoned()
        assertTrue(stage.exists())
        live.clear()
        assertFalse(stage.exists())
    }

    @Test fun optionalCacheCollisionLeavesTheFileIntact() {
        val conflict = folder.newFile("streamcore-last-scene").apply { writeText("other") }
        val cache = StreamSceneCache(folder.root)
        assertNull(cache.tryPrepare())
        assertNull(cache.publish(draft))
        cache.pruneAbandoned()
        cache.clear()
        assertEquals("other", conflict.readText())
    }

    @Test fun missingOrMismatchedCacheDoesNotReadUnrelatedMedia() {
        val cache = StreamSceneCache(folder.root)
        cache.prepare().writeBytes(sample(32))
        val first = requireNotNull(cache.publish(draft))
        val file = requireNotNull(cache.read(first,draft))
        val keep = File(file.parentFile, "clip.mp4").apply { writeText("unrelated") }
        assertNull(cache.read(first, draft.copy(seed = "43")))
        assertTrue(file.delete())
        assertNull(cache.read(first,draft))
        cache.clear()
        assertEquals("unrelated", keep.readText())
    }
}

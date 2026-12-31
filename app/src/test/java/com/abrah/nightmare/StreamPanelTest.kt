package com.abrah.nightmare

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-xxhdpi")
class StreamPanelTest {
    @get:Rule val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    @Test fun fastVideoEditsOutputPixelsAndKeepsTheSpeedSetting() {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
        try {
            val studio = StreamCore(RuntimeEnvironment.getApplication(), scope,
                { error("Unexpected engine launch") }, { error("Unexpected lock acquisition") })
            val quality = StreamScale.Quality.FAST
            studio.draft = StreamDraft().scaled(StreamScale.plan(544, 960, quality))
            rule.setContent {
                Column(Modifier.verticalScroll(rememberScrollState())) { VideoControls(studio, listOf(243)) }
            }
            val fields = rule.onAllNodes(hasSetTextAction())
            fields[0].assertTextContains("544")
            fields[1].assertTextContains("960")
            fields[0].performTextReplacement("64")
            rule.onNodeWithText("Use multiples of 32", substring = true).assertExists()
            rule.onNodeWithText("Generated at", substring = true).assertDoesNotExist()
            fields[0].performTextReplacement("640")
            fields[1].performTextReplacement("1152")
            rule.runOnIdle {
                assertEquals(StreamScale.plan(640,1152,quality), studio.draft.scale)
                assertEquals(240, studio.draft.outputFrames)
            }
            rule.onNodeWithText("upscaled to 640 × 1152", substring = true).assertExists()
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    @Test fun progressShowsThePartAndKeepsDiagnosticsOptional() {
        val raw = "v81 · Sequential (device or headroom) · map budget 4.5 GiB"
        val start = android.os.SystemClock.elapsedRealtime()
        rule.setContent {
            Column {
                VideoStatus("Preparing your video…", "Part 1 of 10", false, start)
                Tools { VideoDetails(raw, "Running h3_1") }
            }
        }
        rule.onNodeWithText("Part 1 of 10").assertExists()
        rule.onNodeWithText("Preparing your video…").assertExists()
        rule.onNodeWithText("Time spent", substring = true).assertExists()
        rule.onNodeWithText("map budget", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Show details").performClick()
        rule.onNodeWithText("map budget", substring = true).assertExists()
        rule.onNodeWithText("Hide details").performClick()
        rule.onNodeWithText("map budget", substring = true).assertDoesNotExist()
    }

    @Test fun finishedMeasurementsAreAvailableOnDemand() {
        var clicked = false
        rule.setContent {
            Column { VideoDetails("Native execution 15.00 s", comparison = "Raw video identical") { clicked = true } }
        }
        rule.onNodeWithText("Save measurements").assertDoesNotExist()
        rule.onNodeWithText("Show details").performClick()
        rule.onNodeWithText("Raw video identical", substring = true).assertExists()
        rule.onNodeWithText("Save measurements").performClick()
        rule.runOnIdle { assertEquals(true, clicked) }
    }

    private class Player(context: android.content.Context) : android.widget.VideoView(context) {
        var errorHandler: android.media.MediaPlayer.OnErrorListener? = null
        var prepared: android.media.MediaPlayer.OnPreparedListener? = null
        val seeks = mutableListOf<Int>()
        override fun setOnPreparedListener(listener: android.media.MediaPlayer.OnPreparedListener?) { prepared = listener }
        override fun getDuration() = 8000
        override fun seekTo(msec: Int) { seeks.add(msec) }
        override fun start() {}
        var pauses = 0
        var stops = 0
        override fun setOnErrorListener(listener: android.media.MediaPlayer.OnErrorListener?) { errorHandler = listener }
        override fun setVideoPath(path: String?) {}
        override fun pause() { pauses++ }
        override fun stopPlayback() { stops++ }
    }

    @Test fun pausedScrubUsesClosestFrameAndSurvivesDecoderReplacement() {
        lateinit var player: Player
        class Decoder : android.media.MediaPlayer() {
            var stale = false
            val calls = mutableListOf<Pair<Long, Int>>()
            override fun seekTo(msec: Long, mode: Int) {
                check(!stale)
                calls.add(msec to mode)
            }
        }
        val first = Decoder()
        val second = Decoder()
        try {
            rule.setContent {
                Column { ClipPlayer(java.io.File("between.mp4"), false) { Player(it).also { p -> player = p } } }
            }
            rule.runOnIdle { player.prepared!!.onPrepared(first) }
            val slider = rule.onNodeWithContentDescription("Preview position")
            slider.performTouchInput { click(center) }
            rule.onNodeWithText("Play").assertIsEnabled()
            rule.runOnIdle {
                val (target, mode) = first.calls.single()
                assertEquals(true, target in 3900L..4100L)
                assertEquals(android.media.MediaPlayer.SEEK_CLOSEST, mode)
                assertEquals(emptyList<Int>(), player.seeks)
                player.prepared!!.onPrepared(second)
                assertEquals(first.calls, second.calls)
                second.stale = true
            }
            rule.onNodeWithText("Replay").performClick()
            rule.onNodeWithText("Pause").performClick()
            rule.runOnIdle { assertEquals(0, player.seeks.single()) }
        } finally {
            first.release()
            second.release()
        }
    }

    @Test fun seekCommitsOnReleaseAndReplayResetsThePosition() {
        assertEquals("1:01.3", previewTime(61399))
        assertEquals("0:00.0", previewTime(-1))
        lateinit var player: Player
        rule.setContent {
            Column { ClipPlayer(java.io.File("seek.mp4"), false) { Player(it).also { p -> player = p } } }
        }
        rule.onNodeWithContentDescription("Preview position").assertDoesNotExist()
        rule.runOnIdle { player.prepared!!.onPrepared(null) }
        rule.onNodeWithText("0:00.0 / 0:08.0").assertExists()
        rule.onNodeWithContentDescription("Preview position").performTouchInput { click(center) }
        rule.runOnIdle {
            assertEquals(1, player.seeks.size)
            assertEquals(true, player.seeks.first() in 3900..4100)
        }
        rule.onNodeWithText("Replay").performClick()
        rule.onNodeWithText("Pause").performClick()
        rule.runOnIdle { assertEquals(0, player.seeks.last()) }
    }

    @Test fun comparisonRestoresEachPausedCursorAndNewClipStartsAtZero() {
        val latest = androidx.compose.runtime.mutableStateOf(java.io.File("a.mp4"))
        val previous = java.io.File("b.mp4")
        val showPrevious = androidx.compose.runtime.mutableStateOf(false)
        val players = mutableListOf<Player>()
        rule.setContent {
            val file = if (showPrevious.value) previous else latest.value
            val cursor = previewCursor(latest.value, previous, showPrevious.value)
            androidx.compose.runtime.key(file) {
                Column { ClipPlayer(file, false, cursor) { Player(it).also(players::add) } }
            }
        }
        fun prepared() = rule.runOnIdle {
            players.last().also { it.prepared!!.onPrepared(null) }
        }
        val a = prepared()
        rule.onNodeWithContentDescription("Preview position").performTouchInput { click(center) }
        rule.runOnIdle { showPrevious.value = true }
        val b = prepared()
        rule.runOnIdle {
            assertEquals(1, a.stops)
            assertEquals(emptyList<Int>(), b.seeks)
            showPrevious.value = false
        }
        val again = prepared()
        rule.onNodeWithText("Play").assertIsEnabled()
        rule.runOnIdle {
            assertEquals(1, b.stops)
            assertEquals(a.seeks.single(), again.seeks.single())
            latest.value = java.io.File("new.mp4")
        }
        val fresh = prepared()
        rule.runOnIdle { assertEquals(emptyList<Int>(), fresh.seeks) }
        rule.onNodeWithText("0:00.0 / 0:08.0").assertExists()
    }

    @Test fun previewPausesAndCanRetryAfterDecoderFailure() {
        val players = mutableListOf<Player>()
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
        }
        rule.runOnUiThread { owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
        val clip = androidx.compose.runtime.mutableStateOf(java.io.File("first.mp4"))
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLifecycleOwner provides owner
            ) {
                Column { ClipPlayer(clip.value, false) { Player(it).also(players::add) } }
            }
        }
        rule.runOnIdle {
            owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.STARTED
            assertEquals(1, players.single().pauses)
            assertEquals(true, players.single().errorHandler!!.onError(null, 1, 0))
        }
        rule.onNodeWithText("Retry playback").performClick()
        rule.runOnIdle {
            assertEquals(2, players.size)
            assertEquals(null, players.first().errorHandler)
            assertEquals(1, players.first().stops)
            clip.value = java.io.File("second.mp4")
        }
        rule.onNodeWithText("Play").assertExists()
        rule.runOnIdle {
            assertEquals(3, players.size)
            assertEquals(1, players[1].stops)
        }
    }

    @Test fun staleMotionSettingsCanBeRemovedWithoutTouchingOtherFiles() {
        val app = RuntimeEnvironment.getApplication()
        val cache = app.cacheDir
        val vm = StudioEngine(app)
        val record = java.io.File(cache, "stream-motion.json")
        val tensor = StreamLatents.file(cache)
        val other = java.io.File(cache, "stream-resume.json")
        check(listOf(record, tensor, other).none { it.exists() })
        try {
            record.writeText("invalid")
            tensor.writeText("different draft")
            other.writeText("{}")
            rule.setContent {
                Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
            }
            val remove = "Remove saved draft settings"
            rule.waitUntil(10000) { rule.onAllNodesWithText(remove).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Restore motion draft").assertDoesNotExist()
            rule.onNodeWithText(remove).performScrollTo().performClick()
            rule.waitUntil(10000) {
                rule.onAllNodesWithText("Saved draft settings removed.").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(false, record.exists())
            assertEquals(false, vm.stream.active)
            rule.waitUntil(10000) { rule.onAllNodesWithText(remove).fetchSemanticsNodes().isEmpty() }
            assertEquals("different draft", tensor.readText())
            assertEquals("{}", other.readText())
            assertEquals(false, vm.stream.authorized)
        } finally {
            listOf(record, tensor, other).forEach { it.delete() }
        }
    }

    @Test fun reopenMotionAfterPreviewEvictionRequiresReviewAndCanDiscard() {
        val app = RuntimeEnvironment.getApplication()
        val cache = app.cacheDir
        val latent = StreamLatents.file(cache)
        val draft = StreamDraft(scene = "A boat", seed = "76", frames = 22, width = 384, height = 384)
        val vm = StudioEngine(app)
        check(!latent.exists())
        try {
            latent.writeBytes(java.nio.ByteBuffer.allocate(104).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putLong(0x5047534341563031L).putLong(2).array())
            val saved = StreamRecovery.Motion(draft, requireNotNull(StreamLatents.fingerprint(latent)),
                StreamPreviews.destination(cache), 512)
            StreamRecovery.keepMotion(cache, saved)
            rule.setContent {
                Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
            }
            fun waitFor(label: String) = rule.waitUntil(10000) {
                rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
            }
            waitFor("Restore motion draft")
            assertEquals("", vm.stream.draft.scene)
            rule.onNodeWithText("Restore motion draft").performScrollTo().performClick()
            waitFor("Decode at full quality")
            rule.onNodeWithText("Decode at full quality").performScrollTo().assertIsNotEnabled()
            rule.runOnIdle {
                assertEquals(draft, vm.stream.draft)
                assertEquals(false, vm.stream.authorized)
                assertEquals(false, vm.stream.active)
                assertEquals(true, vm.stream.canDecode)
                assertEquals(true, vm.stream.keptMotion)
                assertEquals(false, vm.stream.requestSave())
            }
            rule.runOnIdle { vm.stream.draft = draft.copy(scene = "Changed", seed = "99") }
            rule.onNodeWithText("Decode at full quality").assertDoesNotExist()
            rule.onNodeWithText("Restore draft settings").performScrollTo().performClick()
            rule.runOnIdle {
                assertEquals(draft, vm.stream.draft)
                assertEquals(true, vm.stream.canDecode)
                assertEquals(false, vm.stream.authorized)
                vm.stream.draft = draft.copy(scene = "Keep this edit")
            }
            rule.onNodeWithText("Discard cached latents").performScrollTo().performClick()
            rule.runOnIdle { assertEquals("Keep this edit", vm.stream.draft.scene) }
            rule.runOnIdle {
                assertEquals(false, vm.stream.canDecode)
                assertEquals(false, latent.exists())
                assertEquals(false, java.io.File(cache, "stream-motion.json").exists())
            }
        } finally {
            StreamRecovery.forgetMotion(cache)
            latent.delete()
        }
    }

    @Test fun removalRequiresConfirmationForTheSameVideo() {
        val first = StreamRecovery.Saved(StreamDraft(scene = "Boat", seed = "42", parts = 2), 1,
            "1111111111111111", null, 10L shl 20, emptyList())
        val second = first.copy(key = "2222222222222222", draft = first.draft.copy(scene = "Tree", seed = "43"))
        val viewed = androidx.compose.runtime.mutableStateOf(first)
        val calls = mutableListOf<StreamRecovery.Saved>()
        rule.setContent { SavedPartsRemoval(viewed.value, true) { calls.add(it) } }
        val remove = "Remove saved parts · 10.0 MiB"
        rule.onNodeWithText(remove).performClick()
        rule.onNodeWithText("Seed 42 · 1 of 2 parts", substring = true).assertExists()
        rule.onNodeWithText("Keep parts").performClick()
        rule.onNodeWithText("Remove parts").assertDoesNotExist()
        rule.onNodeWithText(remove).performClick()
        rule.runOnIdle { viewed.value = second }
        rule.onNodeWithText("Remove parts").assertDoesNotExist()
        assertEquals(0, calls.size)
        rule.onNodeWithText(remove).performClick()
        rule.onNodeWithText("Seed 43 · 1 of 2 parts", substring = true).assertExists()
        rule.onNodeWithText("Remove parts").performClick()
        rule.runOnIdle { assertEquals(listOf(second), calls) }
    }

    @Test fun openMovieUsesOnlyTheSelectedPublishedRowAndReadAccess() {
        val selected = androidx.compose.runtime.mutableStateOf<android.net.Uri?>(null)
        val idle = androidx.compose.runtime.mutableStateOf(true)
        val intents = mutableListOf<android.content.Intent>()
        rule.setContent { OpenMovie(selected.value, idle.value) { intents.add(it) } }
        val action = rule.onNodeWithText("Open saved movie")
        action.assertDoesNotExist()
        for (bad in listOf("file:///private/draft.mp4", "content://unrelated/12")) {
            rule.runOnIdle { selected.value = android.net.Uri.parse(bad) }
            action.assertDoesNotExist()
        }
        val latest = android.net.Uri.parse("content://media/external/video/media/18")
        val previous = android.net.Uri.parse("content://media/external/video/media/17")
        rule.runOnIdle { selected.value = latest; idle.value = false }
        action.assertIsNotEnabled()
        rule.runOnIdle { idle.value = true }
        action.performClick()
        rule.runOnIdle { selected.value = previous }
        action.performClick()
        rule.runOnIdle {
            assertEquals(listOf(latest, previous), intents.map { it.data })
            for (intent in intents) {
                assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
                assertEquals("video/mp4", intent.type)
                assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            }
        }
    }

    @Test fun leftoverCleanupRequiresConfirmationForTheSameFiles() {
        val draft = StreamDraft(scene = "Boat", seed = "42", parts = 2)
        val selection = StreamRecovery.Settings("aaaaaaaaaaaaaaaa", draft)
        val first = StreamRecovery.Leftovers(selection, 10L shl 20, mapOf(0 to "a", 2 to "b"))
        val files = androidx.compose.runtime.mutableStateOf(first)
        val idle = androidx.compose.runtime.mutableStateOf(true)
        val calls = mutableListOf<StreamRecovery.Leftovers>()
        rule.setContent { IncompleteRemoval(files.value, idle.value) { calls.add(it) } }
        val action = "Clear incomplete files · 10.0 MiB"
        rule.onNodeWithText(action).performClick()
        rule.onNodeWithText("Seed 42 · 2 files · 10.0 MiB", substring = true).assertExists()
        rule.onNodeWithText("Keep files").performClick()
        rule.onNodeWithText(action).performClick()
        rule.runOnIdle { files.value = first.copy(bytes = 64, slots = mapOf(2 to "b")) }
        rule.onNodeWithText("Clear files").assertDoesNotExist()
        val small = "Clear incomplete files · 64 bytes"
        rule.onNodeWithText(small).performClick()
        rule.runOnIdle { idle.value = false }
        rule.onNodeWithText("Clear files").assertDoesNotExist()
        rule.onNodeWithText(small).assertIsNotEnabled()
        rule.runOnIdle { assertEquals(0, calls.size); idle.value = true }
        rule.onNodeWithText(small).performClick()
        rule.onNodeWithText("1 file · 64 bytes", substring = true).assertExists()
        rule.onNodeWithText("Clear files").performClick()
        rule.runOnIdle { assertEquals(listOf(files.value), calls) }
    }

    @Test fun settingsOnlyRecoveryNeverStartsOrResumes() {
        val app = RuntimeEnvironment.getApplication()
        val vm = StudioEngine(app)
        val key = "f000000000000001"
        val draft = StreamDraft(scene = "Night sky", width = 384, height = 384, frames = 22, parts = 2, seed = "42")
        try {
            StreamRecovery.remember(app.cacheDir, key, draft)
            rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) } }
            rule.waitUntil(10000) { rule.onAllNodesWithText("Restore fields only").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Clear incomplete files", substring = true).assertDoesNotExist()
            rule.onNodeWithText("Forget video settings").performScrollTo().performClick()
            rule.onNodeWithText("Keep settings").performClick()
            rule.onNodeWithText("Restore fields only").performScrollTo().performClick()
            rule.onNodeWithText("Resume clip").assertDoesNotExist()
            rule.onNodeWithText("Encode saved parts").assertDoesNotExist()
            rule.onNodeWithText("Generate clip").assertIsNotEnabled()
            rule.runOnIdle {
                assertEquals(draft, vm.stream.draft)
                assertEquals(false, vm.stream.active)
                assertEquals(false, vm.stream.authorized)
            }
        } finally {
            StreamRecovery.forget(app.cacheDir, key)
        }
    }

    @Test fun browsingOlderScenesPreservesFieldsUntilExplicitRestore() {
        val app = RuntimeEnvironment.getApplication()
        val video = java.io.File(app.cacheDir, "video").apply { mkdirs() }
        val vm = StudioEngine(app)
        val initial = vm.stream.draft
        val scenes = listOf("Older boat", "Newer tree").mapIndexed { i, scene ->
            StreamDraft(scene = scene, width = 384, height = 384, frames = 22, parts = 2, seed = (41 + i).toString())
        }
        val keys = listOf("1111111111111111", "2222222222222222")
        fun file(i: Int, ext: String) = java.io.File(video, "wan_" + keys[i] + ext)
        try {
            scenes.forEachIndexed { i, draft ->
                file(i, ".parts").writeText("1 22")
                file(i, ".audio.fmt").writeText("32000 2 29333")
                java.io.RandomAccessFile(file(i, ".audio"), "rw").use { it.setLength(29333L * 8) }
                java.io.RandomAccessFile(file(i, ".nmv"), "rw").use { it.setLength(20L + 22L * 384 * 384 * 3) }
                StreamRecovery.remember(app.cacheDir, keys[i], draft)
            }
            rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) } }
            rule.waitUntil(10000) { rule.onAllNodesWithText("Next video").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Video 1 of 2 · Newer tree").assertExists()
            rule.onNodeWithText("Next video").performScrollTo().performClick()
            rule.onNodeWithText("Video 2 of 2 · Older boat").assertExists()
            rule.runOnIdle { assertEquals(initial, vm.stream.draft) }
            rule.onNodeWithText("Restore video settings").performScrollTo().performClick()
            rule.onNodeWithText("Resume clip").performScrollTo().assertIsNotEnabled()
            rule.onNodeWithText("Previous video").performScrollTo().performClick()
            rule.onNodeWithText("Current settings still match video 2.").assertExists()
            rule.runOnIdle {
                assertEquals(scenes.first(), vm.stream.draft)
                assertEquals(false, vm.stream.authorized)
                assertEquals(false, vm.stream.active)
            }
        } finally {
            keys.forEachIndexed { i, key ->
                StreamRecovery.forget(app.cacheDir, key)
                listOf(".nmv", ".parts", ".audio", ".audio.fmt").forEach { file(i, it).delete() }
            }
        }
    }

    @Test fun completedPartsOfferDirectEncodingOnlyForExactAuthorizedSettings() {
        val app = RuntimeEnvironment.getApplication()
        val key = "abcdef0123456789"
        val dir = java.io.File(app.cacheDir, "video").apply { mkdirs() }
        fun part(ext: String) = java.io.File(dir, "wan_" + key + ext)
        val draft = StreamDraft(scene = "Boat", width = 384, height = 384, frames = 22, parts = 2, seed = "42")
        val vm = StudioEngine(app)
        try {
            part(".parts").writeText("2 43")
            part(".audio.fmt").writeText("32000 2 57333")
            java.io.RandomAccessFile(part(".audio"), "rw").use { it.setLength(57333L * 8) }
            java.io.RandomAccessFile(part(".nmv"), "rw").use {
                it.write(com.abrah.nightmare.npu.WanVideoNode.nmvHeader(384, 384, 43, 24))
                it.setLength(20L + 43L * 384 * 384 * 3)
            }
            StreamRecovery.remember(app.cacheDir, key, draft, complete = true)
            rule.setContent {
                Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
            }
            rule.waitUntil(10000) {
                rule.onAllNodesWithText("Restore video settings").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Restore video settings").performScrollTo().performClick()
            rule.onNodeWithText("Encode saved parts").performScrollTo().assertIsNotEnabled()
            rule.runOnIdle { vm.stream.authorized = true }
            rule.onNodeWithText("Encode saved parts").assertIsEnabled()
            rule.runOnIdle { vm.stream.draft = draft.copy(seed = "43") }
            rule.onNodeWithText("Encode saved parts").assertDoesNotExist()
            rule.onNodeWithText("Generate clip").assertIsNotEnabled()
        } finally {
            StreamRecovery.forget(app.cacheDir, key)
            listOf(".nmv", ".audio", ".audio.fmt", ".parts").forEach { part(it).delete() }
        }
    }

    @Test fun restoreInterruptedVideoRequiresReviewAndDoesNotAuthorize() {
        val app = RuntimeEnvironment.getApplication()
        val cache = app.cacheDir
        val key = "1234567890abcdef"
        val dir = java.io.File(cache, "video").apply { mkdirs() }
        fun part(ext: String) = java.io.File(dir, "wan_" + key + ext)
        val draft = StreamDraft(scene = "A red boat", camera = "Still", lighting = "Morning", ending = "Shore",
            secondVoice = "Calm", reply = "Bye", dialogue = "Hi", sound = "Wind", voice = "Low",
            compare = true, live = true, parts = 2, continuation = "Turning", lockColour = false,
            width = 384, height = 384, frames = 22, seed = "42", serial = true)
        val vm = StudioEngine(app)
        try {
            StreamRecovery.remember(cache, key, draft)
            assertEquals(null, StreamRecovery.find(cache))
            part(".parts").writeText("1 22")
            part(".audio.fmt").writeText("32000 2 29333")
            java.io.RandomAccessFile(part(".nmv"), "rw").use { it.setLength(20 + 22L * 384 * 384 * 3) }
            java.io.RandomAccessFile(part(".audio"), "rw").use { it.setLength(29333L * 8) }
            assertEquals(draft, StreamRecovery.find(cache)?.draft)
            rule.setContent {
                Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
            }
            rule.waitUntil(5000) {
                rule.onAllNodesWithText("Restore video settings").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Restore video settings").performScrollTo().performClick()
            rule.runOnIdle {
                assertEquals(draft, vm.stream.draft)
                assertEquals(false, vm.stream.authorized)
                assertEquals(false, vm.stream.active)
            }
            rule.onNodeWithText("Resume clip").performScrollTo().assertIsNotEnabled()
            StreamRecovery.forget(cache, "0000000000000000")
            assertEquals(draft, StreamRecovery.find(cache)?.draft)
            part(".parts").writeText("1 21")
            assertEquals(null, StreamRecovery.find(cache))
        } finally {
            StreamRecovery.forget(cache, key)
            listOf(".parts", ".audio.fmt", ".audio", ".nmv").forEach { part(it).delete() }
        }
    }

    @Test fun reconnectWithoutPrivateImportWhenGrantIsLost() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("studio_shared_h3", 0)
        val saved = android.provider.DocumentsContract.buildTreeDocumentUri(
            "com.android.externalstorage.documents", "primary:Studio/H3")
        prefs.edit().putString("tree", saved.toString()).commit()
        try {
            kotlinx.coroutines.runBlocking { SharedH3.reopen(app) }
            assertEquals(false, SharedH3.available(app))
            assertEquals(SharedH3.ACCESS, SharedH3.recovery(app))
            assertEquals("primary:Studio/H3", android.provider.DocumentsContract.getDocumentId(SharedH3.pickerStart(app)))
            val vm = StudioEngine(app)
            rule.setContent {
                Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
            }
            rule.waitUntil(5000) {
                rule.onAllNodesWithText("Reconnect FastH3 folder").fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Reconnect FastH3 folder").performScrollTo().assertIsNotEnabled()
            rule.onNodeWithText("Import folder").assertDoesNotExist()
            rule.runOnIdle { vm.stream.authorized = true }
            rule.onNodeWithText("Reconnect FastH3 folder").assertIsEnabled()
            val invalid = android.net.Uri.parse("file:///invalid")
            val attempt = runCatching { kotlinx.coroutines.runBlocking { SharedH3.bind(app, invalid, SharedH3.Access.PICK) {} } }
            assertEquals(true, attempt.isFailure)
            assertEquals(saved, SharedH3.tree(app))
            val verify = runCatching {
                kotlinx.coroutines.runBlocking {
                    StreamStorage.importOrVerify(app, ModelCatalog.MINIMAX_H3, null) {
                        error("Unexpected model hash")
                    }
                }
            }
            assertEquals(SharedH3.ACCESS, verify.exceptionOrNull()?.message)
            assertEquals(saved, SharedH3.tree(app))
            assertEquals(false, app.contentResolver.persistedUriPermissions.any { it.uri == saved })
        } finally {
            prefs.edit().remove("tree").commit()
        }
    }

    @Test fun clearingAnExpiredPicturePreservesSceneAndSeed() {
        val vm = StudioEngine(RuntimeEnvironment.getApplication())
        val draft = StreamDraft(input = ClipInput.FIRST, picture = "file:///invalid",
            scene = "A boat", seed = "88", parts = 2)
        vm.stream.draft = draft
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
        }
        rule.waitUntil(10000) {
            rule.onAllNodesWithText("Choose a picture from local storage again.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Clear image").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(draft.copy(picture = ""), vm.stream.draft) }
        rule.onNodeWithText("Choose image").assertExists()
        rule.onNodeWithText("Generate clip").assertIsNotEnabled()
    }

    @Test fun nativePortraitExposesSplitAndDecoderWithoutChangingTheSize() {
        val saved = DeviceProbe.measured
        DeviceProbe.measuredForTest(DeviceProbe.Caps(81,8,true,"SM8850",12L shl 30))
        try {
            val vm = StudioEngine(RuntimeEnvironment.getApplication())
            vm.stream.draft = StreamDraft(scene="Street",dialogue="Hi",width=544,height=960,
                parts=5,frames=56,trimTo=240,tail=22)
            rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) } }
            rule.onNodeWithText("Split speech automatically").assertExists()
            rule.onNodeWithText("Part 5 · No speech",substring=true).assertExists()
            for (name in listOf("High precision audio","Clearer speech","Reduce memory copies","Gentler hand gestures"))
                rule.onNodeWithText(name).performScrollTo().performClick()
            rule.runOnIdle {
                val d=vm.stream.draft
                assertEquals(true,d.preciseAudio && d.packedGate && d.steadyHands && d.clearSpeech)
                assertEquals(544 to 960,d.outputWidth to d.outputHeight)
                assertEquals(240,d.outputFrames)
            }
        } finally { DeviceProbe.measuredForTest(saved) }
    }

    @Test fun studioMicFollowsSpeechAndIsIndependentOfCleanup() {
        val vm = StudioEngine(RuntimeEnvironment.getApplication())
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
        }
        rule.onNodeWithText("Studio mic").assertDoesNotExist()
        rule.runOnIdle { vm.stream.draft = vm.stream.draft.copy(dialogue = "Hi") }
        rule.onNodeWithText("Studio mic").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(true, vm.stream.draft.studioMic)
            assertEquals(false, vm.stream.draft.clearSpeech)
            vm.stream.draft = vm.stream.draft.copy(scene = "subject_definitions: S1")
        }
        rule.onNodeWithText("Studio mic").assertDoesNotExist()
    }

    @Test fun onePassRendersAtTheSelectedOutputAndReturnsToNative() {
        val saved = DeviceProbe.measured
        DeviceProbe.measuredForTest(DeviceProbe.Caps(81, 8, true, "SM8850", 12L shl 30))
        try {
            val vm = StudioEngine(RuntimeEnvironment.getApplication())
            vm.stream.draft = StreamDraft(width=544,height=960,frames=56,parts=5,trimTo=240,tail=22)
            rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) } }
            rule.onNodeWithText("Fast 10-second video").performScrollTo().performClick()
            rule.onNodeWithText("upscaled to 544 × 960", substring = true).assertExists()
            rule.onNodeWithText("Rendering speed").performScrollTo().performClick()
            rule.onNodeWithText("Faster").performScrollTo().performClick()
            rule.runOnIdle {
                assertEquals(224 to 384, vm.stream.draft.scale?.source)
                assertEquals(240, vm.stream.draft.outputFrames)
            }
            rule.onNodeWithText("Edit native size and length").performScrollTo().performClick()
            rule.onNodeWithText("Video length (seconds)").assertExists()
            rule.runOnIdle {
                assertEquals(null, vm.stream.draft.scale)
                assertEquals(544 to 960, vm.stream.draft.width to vm.stream.draft.height)
                assertEquals(240, vm.stream.draft.outputFrames)
            }
        } finally { DeviceProbe.measuredForTest(saved) }
    }

    @Test fun portraitPresetHasOnePassAndReturnsToEditableSize() {
        val saved = DeviceProbe.measured
        DeviceProbe.measuredForTest(DeviceProbe.Caps(81, 8, true, "SM8850", 12L shl 30))
        try {
            check(243 in StreamDraft().portrait720().lengths())
            val vm = StudioEngine(RuntimeEnvironment.getApplication())
            rule.setContent {
                Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
            }
            fun select(label: String) {
                rule.onNodeWithText("Resolution").performScrollTo().performClick()
                rule.onNodeWithText(label).performScrollTo().performClick()
            }
            select("720p portrait · 10 seconds")
            rule.onNodeWithText("upscaled to 720 × 1280", substring = true).assertExists()
            rule.runOnIdle { assertEquals(false, vm.stream.draft.scale?.fitTiles) }
            fun processing(label: String) {
                rule.onNodeWithText("Processing").performScrollTo().performClick()
                rule.onNodeWithText(label).performScrollTo().performClick()
            }
            processing("Faster video frames")
            rule.runOnIdle {
                assertEquals(true, vm.stream.draft.scale?.fitTiles)
                assertEquals(false, vm.stream.draft.preciseAudio)
            }
            processing("High precision audio")
            rule.runOnIdle {
                assertEquals(false, vm.stream.draft.scale?.fitTiles)
                assertEquals(true, vm.stream.draft.preciseAudio)
            }
            processing("Faster video and audio")
            rule.runOnIdle {
                val draft = vm.stream.draft
                assertEquals(true, draft.preciseAudio)
                assertEquals(true, draft.scale?.fitTiles)
                assertEquals(false, draft.clearSpeech)
                assertEquals(draft.copy(preciseAudio = false).prompt(), draft.prompt())
            }
            rule.onNodeWithText("Clearer speech").performScrollTo().performClick()
            rule.runOnIdle { assertEquals(true, vm.stream.draft.clearSpeech) }
            rule.onNodeWithText("Video length (seconds)").assertDoesNotExist()
            rule.runOnIdle {
                val d = vm.stream.draft
                assertEquals(1, d.parts)
                assertEquals(243, d.frames)
                assertEquals(240, d.outputFrames)
                assertEquals(720 to 1280, d.outputWidth to d.outputHeight)
                assertEquals(false, d.canProject)
            }
            select("640 × 1152")
            // Changing only the output must not silently start a seven-part render.
            rule.onNodeWithText("upscaled to 640 × 1152", substring = true).assertExists()
            rule.runOnIdle {
                val d = vm.stream.draft
                assertEquals(1, d.parts)
                assertEquals(StreamScale.Quality.DETAIL, d.scale?.quality)
                assertEquals(true, d.scale?.fitTiles)
                assertEquals(240, d.outputFrames)
            }
            rule.onNodeWithText("Edit native size and length").performScrollTo().performClick()
            rule.onNodeWithText("Video length (seconds)").assertExists()
            rule.runOnIdle {
                val d = vm.stream.draft
                assertEquals(640 to 1152, d.outputWidth to d.outputHeight)
                assertEquals(240, d.outputFrames)
                assertEquals(null, d.scale)
            }
            rule.onNodeWithText("Processing").assertDoesNotExist()
            rule.onNodeWithText("High precision audio").assertExists()
            rule.runOnIdle { assertEquals(true, vm.stream.draft.preciseAudio) }
            select("720p landscape · 10 seconds")
            rule.runOnIdle { assertEquals(false, vm.stream.draft.scale?.fitTiles) }
            rule.onNodeWithText("Switch to 1152 × 640 to edit length").performScrollTo().performClick()
            rule.onNodeWithText("Video length (seconds)").assertExists()
            rule.runOnIdle {
                val d = vm.stream.draft
                assertEquals(1152 to 640, d.outputWidth to d.outputHeight)
                assertEquals(240, d.outputFrames)
                assertEquals(null, d.scale)
            }
        } finally {
            DeviceProbe.measuredForTest(saved)
        }
    }

    @Test fun customVideoLengthAndResolution() {
        val vm = StudioEngine(RuntimeEnvironment.getApplication())
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
        }
        fun type(label: String, raw: String) = rule.onNodeWithText(label).performScrollTo().performTextReplacement(raw)
        type("Width", "513")
        rule.onNodeWithText("Use multiples of 32", substring = true).assertExists()
        type("Width", "512")
        type("Height", "384")
        type("Video length (seconds)", "10")
        rule.runOnIdle {
            assertEquals(512, vm.stream.draft.width)
            assertEquals(384, vm.stream.draft.height)
            assertEquals(240, vm.stream.draft.outputFrames)
        }
        rule.onNodeWithText("Resolution").performScrollTo().performClick()
        rule.onNodeWithText("960 × 544").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(960, vm.stream.draft.width)
            assertEquals(544, vm.stream.draft.height)
            assertEquals(240, vm.stream.draft.outputFrames)
        }
        type("Video length (seconds)", "999")
        rule.onNodeWithText("Enter 0.9 to", substring = true).assertExists()
        type("Video length (seconds)", "2,5")
        rule.runOnIdle { assertEquals(60, vm.stream.draft.outputFrames) }
    }

    @Test fun offlineSetupAndDraftModes() {
        val vm = StudioEngine(RuntimeEnvironment.getApplication())
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) { StreamPanel(vm) }
        }
        rule.onNodeWithText("Import folder").assertDoesNotExist()
        rule.onNodeWithText("Use folder in place").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Generate clip").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Generate motion draft").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("384 × 384 test clip").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(22, vm.stream.draft.frames)
            assertEquals(384, vm.stream.draft.width)
            vm.stream.draft = vm.stream.draft.copy(parts = 3)
        }
        rule.runOnIdle { assertEquals(64, vm.stream.draft.totalFrames) }
        rule.onNodeWithText("One video, about 2.7 seconds long.", substring = true).performScrollTo().assertExists()
        rule.runOnIdle { vm.stream.draft = vm.stream.draft.copy(frames = 39, parts = 10) }
        rule.onNodeWithText("One video, about 15.9 seconds long.", substring = true).performScrollTo().assertExists()
        rule.onNodeWithText("Generate motion draft").assertDoesNotExist()
        rule.runOnIdle { vm.stream.draft = StreamDraft(input = ClipInput.REFERENCE) }
        rule.onNodeWithText("H3 Reference · 20.30 GB").performScrollTo().assertExists()
        rule.onNodeWithText("Choose image").performScrollTo().assertExists()
        rule.onNodeWithText("Generate motion draft").assertDoesNotExist()
        rule.onNodeWithText("Generate clip").performScrollTo().assertIsNotEnabled()
    }
}

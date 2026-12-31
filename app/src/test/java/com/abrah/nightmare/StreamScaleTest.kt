package com.abrah.nightmare

import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.PortraitResize
import com.abrah.nightmare.npu.WanVideoNode
import org.junit.Assert.*
import org.junit.Test

class StreamScaleTest {
    @Test fun processingOnlyChangesTheTwoDecodersAndKeepsNativeAvailable() {
        val base = StreamDraft(scene = "Walking", seed = "42", dialogue = "Good morning.")
        for ((w, h) in listOf(720 to 1280, 1280 to 720, 384 to 384, 768 to 1344, 1344 to 384)) {
            for (quality in StreamScale.Quality.entries) {
                val plan = StreamScale.plan(w,h,quality)
                val draft = base.scaled(plan)
                assertEquals(StreamProcessing.STANDARD, draft.processing)
                for (mode in StreamProcessing.entries) {
                    if (mode.tiles && !plan.canFitTiles) {
                        assertThrows(IllegalArgumentException::class.java) { draft.processed(mode) }
                        continue
                    }
                    val next = draft.processed(mode)
                    assertEquals(mode, next.processing)
                    assertEquals(mode.audio, next.preciseAudio)
                    assertEquals(mode.tiles, next.scale!!.fitTiles)
                    assertEquals(draft, next.processed(StreamProcessing.STANDARD))
                    assertEquals(draft.prompt(), next.prompt())
                    assertEquals(240, next.outputFrames)
                    assertEquals(plan.source, next.scale.source)
                    assertEquals(w to h, next.scale.target)
                }
            }
        }
        assertEquals(base.copy(preciseAudio = true), base.processed(StreamProcessing.AUDIO))
        assertThrows(IllegalArgumentException::class.java) { base.processed(StreamProcessing.BOTH) }
    }

    @Test fun smallIntermediateSizesKeepTheChosenProcessingWhenAvailableAgain() {
        val base = StreamDraft(scene = "Walking", seed = "42").portrait720()
        for (mode in StreamProcessing.entries) {
            val original = base.processed(mode)
            val narrow = StreamScale.plan(608, 1344, StreamScale.Quality.DETAIL)
            val reduced = original.scaled(narrow.keepingProcessing(original.scale))
            assertFalse(reduced.scale!!.canFitTiles)
            assertFalse(reduced.scale.fitTiles)
            assertFalse(reduced.processing.tiles)
            assertEquals(mode.audio, reduced.preciseAudio)
            val square = StreamScale.plan(384, 384, StreamScale.Quality.DETAIL)
            val restored = reduced.scaled(square.keepingProcessing(reduced.scale))
            assertEquals(mode, restored.processing)
            assertEquals(384 to 384, restored.scale!!.target)
            assertFalse(square.keepingProcessing(null).fitTiles)
            val disabled = restored.processed(StreamProcessing.STANDARD)
            assertFalse(square.keepingProcessing(narrow.keepingProcessing(disabled.scale)).fitTiles)
        }
    }

    @Test fun comparisonsNameProcessingChangesAndRejectOtherChanges() {
        val source = StreamDraft(scene = "Walking", seed = "42", compare = true).portrait720()
        val both = source.processed(StreamProcessing.BOTH)
        assertEquals(emptyList<String>(), source.speedChanges(source))
        assertEquals(listOf("Faster video frames","High precision audio"), both.speedChanges(source))
        assertEquals(listOf("High precision audio"), both.speedChanges(source.processed(StreamProcessing.FRAMES)))
        assertEquals(listOf("Force sequential loading","Reduce memory copies"),
            both.speedChanges(both.copy(serial = true, packedGate = true)))
        for (other in listOf(source.copy(scene = "Changed"), source.copy(seed = "43"),
            source.copy(clearSpeech = true), source.copy(studioMic = true), source.copy(live = true),
            source.copy(crispPicture = false), source.scaled(StreamScale.plan(720,1280)),
            source.scaled(StreamScale.plan(768,1344,StreamScale.Quality.DETAIL)))) {
            assertNull(both.speedChanges(other))
        }
    }

    @Test fun allManualSizesAreBoundedAndKeepOutputDimensions() {
        var tested = 0
        for (w in 384..1344 step 32) for (h in 384..1344 step 32) {
            if (!validVideoSize(w,h)) continue
            var previous = Int.MAX_VALUE
            for (quality in StreamScale.Quality.entries) {
                val plan = StreamScale.plan(w,h,quality)
                val (sw,sh) = plan.source
                val ratio = sw.toDouble()*h/(sh*w)
                assertTrue("$plan", ratio in 0.90..1.10)
                assertTrue(sw*sh <= minOf(previous, quality.area))
                previous = sw*sh
                assertTrue(sw*sh <= H3Node.LONG_MAX_AREA)
                assertTrue(WanVideoNode.fitsTokens(sw,sh,243,81,WanVideoNode.H3))
                assertFalse(WanVideoNode.fitsTokens(sw,sh,243,75,WanVideoNode.H3))
                val draft = StreamDraft().scaled(plan)
                assertEquals(w to h, draft.outputWidth to draft.outputHeight)
                assertEquals(243,draft.totalFrames)
                assertEquals(240,draft.outputFrames)
                assertEquals(1,draft.parts)
                assertFalse(draft.canProject)
                assertNull(draft.standardSize().scale)
                tested++
            }
        }
        assertTrue(tested > 1500)
    }

    @Test fun fasterFramesAreOptInAndDoNotChangeSourceOrOutput() {
        for (size in listOf(720 to 1280, 1280 to 720, 384 to 384, 640 to 640, 768 to 1344)) {
            for (quality in StreamScale.Quality.entries) {
                val stock = StreamScale.plan(size.first,size.second,quality)
                val experiment = stock.withFittedTiles(true)
                assertFalse(stock.fitTiles)
                assertEquals(minOf(stock.sourceWidth,stock.sourceHeight) > 256, experiment.fitTiles)
                assertEquals(stock, experiment.withFittedTiles(false))
                assertEquals(stock.source, experiment.source)
                assertEquals(stock.target, experiment.target)
                val draft = StreamDraft(scene="Walk",seed="42").scaled(experiment)
                assertEquals(240,draft.outputFrames)
                assertEquals(243,draft.totalFrames)
                assertNull(draft.standardSize().scale)
            }
        }
        assertTrue(StreamDraft().portrait720().scale!!.canFitTiles)
        assertFalse(StreamScale.plan(720,1280).canFitTiles)
    }

    @Test fun portraitAndLandscapeShareTheSameSourceBudget() {
        for (quality in StreamScale.Quality.entries) {
            val a = StreamScale.plan(720,1280,quality)
            val b = StreamScale.plan(1280,720,quality)
            assertEquals(a.source, b.sourceHeight to b.sourceWidth)
        }
        assertEquals(288 to 512, StreamDraft().portrait720().scale!!.source)
        assertEquals(256 to 448, StreamScale.plan(544,960).source)
        assertEquals(224 to 384, StreamScale.plan(544,960,StreamScale.Quality.FAST).source)
        assertThrows(IllegalArgumentException::class.java) { StreamScale.plan(544,950) }
        assertThrows(IllegalArgumentException::class.java) { StreamScale.plan(1344,1344) }
        val single = StreamDraft(scene="Walking", dialogue="One line.").scaled(StreamScale.plan(544,960))
        assertEquals(1, Regex("<d>").findAll(single.prompt()).count())
        single.workflow(42)
        assertThrows(IllegalArgumentException::class.java) { single.copy(parts=2).workflow(42) }
        assertThrows(IllegalArgumentException::class.java) { single.copy(input=ClipInput.FIRST).workflow(42) }
    }

    @Test fun manualOutputNeverExposesTheInternalGridOrDropsTheSpeedSetting() {
        for (quality in StreamScale.Quality.entries) {
            for ((w,h) in StreamPicture.sizes + listOf(StreamScale.PORTRAIT,StreamScale.LANDSCAPE, 1344 to 768, 416 to 928)) {
                val plan = requireNotNull(StreamScale.edited(w.toString(),h.toString(),quality))
                assertEquals(w to h, plan.target)
                assertEquals(quality, plan.quality)
                val (nativeW,nativeH) = plan.nativeTarget
                assertTrue(validVideoSize(nativeW,nativeH))
                assertEquals(w > h, nativeW > nativeH)
                if (validVideoSize(w,h)) assertEquals(plan.target, plan.nativeTarget)
            }
            for (invalid in listOf("", "0", "255", "256", "720", "417", "abc", "9999999999999")) {
                assertNull(StreamScale.edited(invalid,"448",quality))
            }
            assertNull(StreamScale.edited("1344","1344",quality))
        }
    }

    @Test fun fullDetailSquareCanSkipResamplingWithoutChangingAnyPixels() {
        val plan = StreamScale.plan(384,384,StreamScale.Quality.DETAIL)
        assertEquals(plan.target, plan.source)
        val frame = IntArray(384*384) { (it*78903) or (255 shl 24) }
        PortraitResize(384,384,width=384,height=384).use {
            assertArrayEquals(frame, it.scale(frame))
        }
    }

    @Test fun everyPresetScalesWithoutSeamsOrColourDrift() {
        for ((w,h) in StreamPicture.sizes + listOf(StreamScale.PORTRAIT,StreamScale.LANDSCAPE)) {
            val plan = StreamScale.plan(w,h)
            val (sw,sh) = plan.source
            val pixels = IntArray(sw * sh) { -0x123456 }
            PortraitResize(sw,sh,parallel=true,width=w,height=h).use { scaler ->
                assertEquals(w*h,scaler.output.size)
                assertTrue(scaler.scale(pixels).all { it == pixels[0] })
                for (i in pixels.indices) pixels[i] = (i*76543) or (255 shl 24)
                PortraitResize(sw,sh,width=w,height=h).use { single ->
                    assertArrayEquals(single.scale(pixels),scaler.scale(pixels))
                }
            }
        }
    }
}

package com.abrah.nightmare

import com.abrah.nightmare.npu.H3Prompt
import com.abrah.nightmare.npu.WanParts
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamContinuityTest {
    @get:Rule val tmp = TemporaryFolder()
    private val script = "Okay, I know I'm late, but you're never going to believe what just happened to me. Seriously, I couldn't make this stuff up!"
    private val draft = StreamDraft(scene = "Walking\non a busy street.", dialogue = script, voice = "Warm voice",
        ending = "a smile", frames = 56, parts = 5, tail = 22, trimTo = 240, width = 544, height = 960)

    @Test fun timeBudgetAndActualH3PromptsAgree() {
        val graph = draft.workflow(42).graph
        val main = graph.byId.getValue("prompt").params.getValue("prompt")
        val extra = graph.byId.getValue("video").params.getValue(WanParts.PART_PROMPTS)
        val prompts = WanParts.promptsFor(main,extra,5).mapIndexed { i, s ->
            if (i == 0) s else H3Prompt.forPart(main,s,if (i==4) 22 else 56)
        }
        val text = prompts.map { Regex("<d>(.*?)</d>").find(it)?.groupValues?.get(1).orEmpty() }
        assertEquals(script,text.joinToString(" ").trim())
        assertTrue(text.last().split(" ").size <= 3)
        assertTrue(prompts.all { "S1: Warm voice" in it && "on a busy street" in it })
        assertTrue(prompts.dropLast(1).none { "a smile" in it })
        assertTrue("a smile" in prompts.last() && "0.92 seconds" in prompts.last())
        assertArrayEquals(intArrayOf(56,111,166,221),draft.audioJoins())
    }

    @Test fun twoVoicesAndShortLinesDoNotRestart() {
        val plan = StreamDialogue.plan(draft.copy(dialogue="Hi there.",reply="Good morning!"))
        assertEquals("Hi there.",plan.map { it.first }.filter { it.isNotBlank() }.joinToString(" "))
        assertEquals("Good morning!",plan.map { it.second }.filter { it.isNotBlank() }.joinToString(" "))
        assertTrue(plan.last().silent)
        assertTrue(StreamDialogue.plan(draft.copy(reply="Wait!",dialogue="")).all { it.first.isEmpty() })
        assertTrue(StreamDialogue.plan(draft.copy(continuation="Turn")).isEmpty())
        assertTrue(StreamDialogue.plan(draft.copy(autoSpeech=false)).isEmpty())
        assertTrue(StreamDialogue.plan(draft.copy(scene="subject_definitions: S1")).isEmpty())
        assertTrue("Relaxed hands" in draft.copy(steadyHands=true).prompt())
        assertFalse("Relaxed hands" in draft.prompt())
    }

    @Test fun liveOrCancelledTimersNeverClaimAFinishedRender() {
        val clock = StreamClock(1_000L)
        val progress = clock.total(71_000, 3_000)
        assertEquals("Time so far · 1 min 11 sec (includes 3 sec waiting)", progress.label())
        assertEquals("Render so far 71000 ms · waiting 3000 ms · wall 71000 ms", progress.report())
        val stopped = clock.total(71_000, 3_000, StreamClock.State.STOPPED)
        assertTrue(stopped.label().startsWith("Time before stopping"))
        assertTrue(stopped.report().startsWith("Render stopped after "))
        assertFalse(stopped.report().contains(" · complete"))
        val finished = clock.total(71_000, 3_000, StreamClock.State.FINISHED)
        assertEquals("Render total 71000 ms · waiting 3000 ms · complete · wall 71000 ms", finished.report())
        assertTrue(finished.label().startsWith("Total render time"))
        clock.attach(tmp.newFile(), 1)
        assertTrue(clock.total(71_000, 3_000).label().contains("at least"))
        assertEquals("Render total 71000 ms · waiting 3000 ms · partial",
            clock.total(71_000, 3_000, StreamClock.State.FINISHED).report())
    }

    @Test fun overlappingHoldsAreCountedOnlyOnce() {
        val wait = StreamClock.Waits()
        wait.update(200,heat=true)
        wait.update(215,part=true)
        wait.update(220,heat=true)
        wait.update(235,heat=false)
        assertEquals(45L,wait.time(245))
        wait.update(260,part=false)
        assertEquals(60L,wait.time(290))
    }

    @Test fun killedProcessAndOldCheckpointReportLowerBounds() {
        val marker = tmp.newFile("crash.parts").apply { writeText("1 56") }
        val first = StreamClock(100000)
        first.attach(marker,1)
        assertTrue(first.total(50000,0).partial)
        val fresh = StreamClock(100000)
        fresh.attach(marker,0)
        fresh.save(40000,5000)
        val second = StreamClock(220000)
        second.attach(marker,1)
        assertTrue(second.total(2000,0).partial)
        assertEquals(42000L,second.total(2000,0).elapsed)
    }

    @Test fun timeIncludesPausesAndExcludesTimeAwayFromTheApp() {
        val marker = tmp.newFile("example.parts")
        val first = StreamClock(100000)
        first.attach(marker,0)
        marker.writeText("3 166")
        first.save(2500000, 450000,true, stopped = true)
        val second = StreamClock(2800000)
        second.attach(marker,3)
        assertEquals(StreamClock.Total(3777940,685000,3977940,false),second.total(1277940,235000))
        second.save(1277940,235000,true, stopped = true)
        val retry = StreamClock(4200000)
        retry.attach(marker,3)
        assertEquals(3778940L,retry.total(1000,0).elapsed)
        assertTrue(StreamClock(4200000).apply { attach(marker,2) }.total(1000,0).partial)
        assertFalse(StreamClock(4200000).apply { attach(marker,0) }.total(1000,0).partial)
        java.io.File(marker.path+".time").writeText("bad data")
        val lost = StreamClock(4200000).apply { attach(marker,3) }.total(1000,0)
        assertTrue(lost.partial)
        assertNull(lost.span)
        assertEquals("3 166",marker.readText())
    }
}

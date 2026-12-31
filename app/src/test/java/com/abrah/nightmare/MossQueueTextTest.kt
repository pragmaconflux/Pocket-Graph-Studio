package com.abrah.nightmare

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MossQueueTextTest {
    @get:Rule val folder = TemporaryFolder()
    private val pack = Any()
    private val p = StudioPlan("brass", "", 1024, 1024, 42, 4, 1.0, "simple", 1.0, emptyList(), "")
    private val first = StudioPipeline(p, null, emptyList(), false, 1)
    private val second = first.copy(first = p.copy(seed = 43))

    @Test fun measureOnlyConfirmedQueueReuses() {
        val m = StudioMetrics()
        val before = StudioMetrics.current
        try {
            StudioMetrics.current = m
            StudioMetrics.native("te cache: hit, encoder skipped (2 entries, 1.0 MB)")
            StudioMetrics.native("MOSS queued text staged, slot 1")
            assertTrue(m.textHit)
            assertEquals(0, m.queuedTextHits.get())
            repeat(2) { StudioMetrics.native("te cache: hit, queued encoder skipped (1 entries, 0.5 MB)") }
            assertEquals(2, m.queuedTextHits.get())
        } finally {
            StudioMetrics.current = before
        }
    }

    @Test fun repeatRequiresSameSessionAndCompactSetting() {
        val q = MossQueueText(folder.root)
        assertNull(q.prepare(first, null, pack, false))
        assertNull(q.prepare(first, second, null, false))
        val id = requireNotNull(q.prepare(first, second, pack, false))
        assertTrue(id.matches(Regex("[0-9a-f]{32}")))
        assertEquals(id, q.prepare(second, null, pack, false))
        assertNull(q.prepare(second, null, pack, true))
        assertNotEquals(id, q.prepare(first, second, pack, false))
        assertNull(q.prepare(second, null, Any(), false))
        for (change in listOf(p.copy(positive = "silver", negative = "light"), p.copy(width = 768, steps = 6),
            p.copy(steps = 8), p.copy(cfg = 1.5),
            p.copy(parts = mapOf("encoder" to "other")), p.copy(adapters = listOf("a" to 0.2)),
            p.copy(layout = "region"), p.copy(subtraction = 0.3))) {
            val other = first.copy(first = change)
            assertNull(q.prepare(first, other, pack, false))
            assertNotNull(q.prepare(first, second, pack, false))
            assertNull(q.prepare(other, null, pack, false))
        }
        assertNull(q.prepare(first.copy(continuations = listOf(1 to 0.5)), second, pack, false))
    }

    @Test fun fixedGuidanceReusesBothSlotsAboveOne() {
        val queue = MossQueueText(folder.root)
        val a = first.copy(first = p.copy(cfg = 1.25))
        val b = first.copy(first = p.copy(cfg = 1.5))
        assertNull(queue.prepare(a, b, pack, false, guidance = false))
        val token = requireNotNull(queue.prepare(a, b, pack, false))
        val positive = File(folder.root, "plan.moss-$token").apply { writeText("positive") }
        val negative = File(folder.root, "plan.moss-$token.negative").apply { writeText("negative") }
        assertEquals(token, queue.prepare(b, null, pack, false, guidance = true))
        assertEquals("positive", positive.readText())
        assertEquals("negative", negative.readText())
        assertEquals(1.5, b.first.cfg, 0.0)
        assertNull(queue.prepare(a, null, pack, false, guidance = false))
        assertFalse(positive.exists() || negative.exists())
        for (different in listOf(p, p.copy(cfg = 16.0), p.copy(cfg = 1.5, taper = true),
            p.copy(cfg = 1.5, rescale = 0.3), p.copy(cfg = 1.5, speed = 0.4),
            p.copy(cfg = 1.5, steps = 8), p.copy(cfg = 1.5, adapters = listOf("a" to 0.1)))) {
            assertNull(queue.prepare(a, first.copy(first = different), pack, false, guidance = true))
        }
    }

    @Test fun guidanceChangesDoNotOverridePromptOrWeightChanges() {
        val queue = MossQueueText(folder.root)
        val a = first.copy(first = p.copy(cfg = 1.25))
        val b = first.copy(first = p.copy(cfg = 1.5, positive = "silver"))
        val token = requireNotNull(queue.prepare(a, b, pack, false))
        val positive = File(folder.root, "plan.moss-$token").apply { writeText("brass") }
        val negative = File(folder.root, "plan.moss-$token.negative").apply { writeText("unchanged") }
        assertEquals(token, queue.prepare(b, null, pack, false))
        assertFalse(positive.exists())
        assertEquals("unchanged", negative.readText())
        assertNull(queue.prepare(a, null, Any(), false))
        assertFalse(negative.exists())
        for (base in listOf(p.copy(taper = true), p.copy(rescale = 0.5))) {
            assertNull(queue.prepare(first.copy(first = base.copy(cfg = 1.25)),
                first.copy(first = base.copy(cfg = 1.75)), pack, false))
        }
    }

    @Test fun plainTextSurvivesSizeChangesWithIndependentInvalidation() {
        val q = MossQueueText(folder.root)
        val tall = second.copy(first = second.first.copy(width = 768))
        val wide = first.copy(first = p.copy(height = 512, negative = "blur"))
        assertNull(q.prepare(first, tall, pack, false, resize = false))
        val token = requireNotNull(q.prepare(first, tall, pack, false))
        val positive = File(folder.root, "plan.moss-$token")
        val negative = File(folder.root, "plan.moss-$token.negative")
        positive.writeText("positive")
        negative.writeText("negative")
        assertEquals(token, q.prepare(tall, wide, pack, false))
        assertEquals("positive", positive.readText())
        assertEquals("negative", negative.readText())
        assertEquals(token, q.prepare(wide, null, pack, false))
        assertEquals("positive", positive.readText())
        assertFalse(negative.exists())
        assertNull(q.prepare(tall.copy(first = tall.first.copy(layout = "region")), null, pack, false))
        assertFalse(positive.exists())
        assertNotNull(q.prepare(first, tall, pack, false))
        assertNull(q.prepare(tall, null, Any(), false))
        assertNotNull(q.prepare(first, tall, pack, false))
        assertNull(q.prepare(tall, null, pack, true))
    }

    @Test fun editingOnePromptRetainsOnlyTheUnchangedEmbedding() {
        val q = MossQueueText(folder.root)
        val silver = first.copy(first = p.copy(positive = "silver", seed = 72))
        val darker = silver.copy(first = silver.first.copy(negative = "bright"))
        val token = requireNotNull(q.prepare(first, silver, pack, false))
        val positive = File(folder.root, "plan.moss-$token")
        val negative = File(folder.root, "plan.moss-$token.negative")
        val temp = File(folder.root, "plan.moss-$token.tmp")
        positive.writeText("brass")
        negative.writeText("original")
        temp.writeText("incomplete")
        assertEquals(token, q.prepare(silver, darker, pack, false))
        assertFalse(positive.exists() || temp.exists())
        assertEquals("original", negative.readText())
        positive.writeText("silver")
        assertEquals(token, q.prepare(darker, null, pack, false))
        assertFalse(negative.exists())
        assertEquals("silver", positive.readText())
        assertNull(q.prepare(first, null, pack, false))
        assertFalse(positive.exists())
    }

    @Test fun alternatingQueueRestoresOnlyTheExpectedSideAndKeepsOneSpare() {
        for (positiveSide in listOf(true, false)) {
            val q = MossQueueText(folder.root)
            val other = first.copy(first = if (positiveSide) p.copy(positive = "silver") else p.copy(negative = "blur"))
            val small = second.copy(first = second.first.copy(width = 512, height = 512))
            val id = requireNotNull(q.prepare(first, other, pack, false))
            val stem = "plan.moss-$id"
            val active = File(folder.root, stem + if (positiveSide) "" else ".negative")
            val stable = File(folder.root, stem + if (positiveSide) ".negative" else "")
            active.writeText("A")
            stable.writeText("unchanged")
            assertEquals(id, q.prepare(other, small, pack, false))
            assertFalse(active.exists())
            active.writeText("B")
            repeat(6) { step ->
                val a = step % 2 == 0
                val current = if (a) small else other
                val next = if (step == 5) null else if (a) other else small
                assertEquals(id, q.prepare(current, next, pack, false))
                assertEquals(if (a) "A" else "B", active.readText())
                assertEquals("unchanged", stable.readText())
                assertEquals(if (next == null) 2 else 3, folder.root.listFiles()!!.size)
            }
            q.clear()
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }

    @Test fun queuedReturnIsDroppedOnReorderCancelSessionChangeAndMissingFile() {
        val other = first.copy(first = p.copy(positive = "silver"))
        for (reason in 0..6) {
            val q = MossQueueText(folder.root)
            val id = requireNotNull(q.prepare(first, other, pack, false))
            val active = File(folder.root, "plan.moss-$id")
            active.writeText("A")
            q.prepare(other, second, pack, false)
            val spare = folder.root.listFiles()!!.single()
            active.writeText("B")
            when (reason) {
                0 -> q.prepare(second.copy(first = p.copy(positive = "copper")), null, pack, false)
                1 -> q.prepare(other, null, pack, false)
                2 -> q.prepare(second, null, Any(), false)
                3 -> q.prepare(second, null, pack, true)
                4 -> q.clear()
                5 -> MossQueueText(folder.root).clearInterrupted()
                else -> {
                    assertTrue(spare.delete())
                    assertNull(q.prepare(second, null, pack, false))
                }
            }
            assertFalse(spare.exists())
            assertTrue(reason == 1 || !active.exists())
            q.clear()
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }

    @Test fun disabledReturnNeverKeepsChangedSideOrItsTemporaryFile() {
        val q = MossQueueText(folder.root)
        val other = first.copy(first = p.copy(positive = "silver"))
        val id = requireNotNull(q.prepare(first, other, pack, false, alternate = false))
        val active = File(folder.root, "plan.moss-$id")
        active.writeText("A")
        File(folder.root, active.name + ".tmp").writeText("unfinished")
        assertEquals(id, q.prepare(other, second, pack, false, alternate = false))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun failureToDiscardChangedTextForcesFreshEncoding() {
        val q = MossQueueText(folder.root)
        val silver = first.copy(first = p.copy(positive = "silver"))
        val token = requireNotNull(q.prepare(first, silver, pack, false))
        val unavailable = File(folder.root, "plan.moss-$token")
        assertTrue(unavailable.mkdir())
        File(unavailable, "keep").writeText("unrelated")
        assertNull(q.prepare(silver, null, pack, false))
        assertTrue(File(unavailable, "keep").exists())
    }

    @Test fun deletesOnlyItsOwnFilesAndCleansUpAfterInterruption() {
        val q = MossQueueText(folder.root)
        val id = q.prepare(first, second, pack, false)
        val saved = File(folder.root, "plan.moss-$id")
        val tmp = File(folder.root, "plan.moss-$id.tmp")
        val unrelated = File(folder.root, "plan.moss-export.png")
        val negative = File(folder.root, "plan.moss-$id.negative")
        val negativeTmp = File(folder.root, "plan.moss-$id.negative.tmp")
        val entries = listOf(saved, tmp, negative, negativeTmp)
        (entries + unrelated).forEach { it.writeText("test") }
        q.clear()
        assertFalse(saved.exists() || tmp.exists())
        assertTrue(unrelated.isFile)
        assertNull(q.prepare(second, null, pack, false))
        assertTrue(entries.none { it.exists() })
        entries.forEach { it.writeText("test") }
        MossQueueText(folder.root).clearInterrupted()
        assertTrue(entries.none { it.exists() })
        assertTrue(unrelated.isFile)
    }
}

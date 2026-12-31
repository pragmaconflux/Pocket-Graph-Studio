package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream

/** ⭐ The per-op times of a real log: MOSS 1024x1024, 2 steps, INT8 with its LoRA, the S25 forced to an 8 Gen 3's v75 and 4 threads (`docs/KROMA.md` §10a). */
class OpTotalsTest {

    private val log by lazy {
        GZIPInputStream(javaClass.getResourceAsStream("/optotals/moss-v75-2steps.log.gz")!!).bufferedReader().readLines()
    }

    @Test
    fun aRealLogAddsUpByPartAndOp() {
        val t = OpTotals()
        assertFalse(t.done)
        // ⚠ Every per-op line is eaten, and nothing else: those must never reach the 400-line buffer.
        log.forEach { assertEquals(it, "profile-op " in it, t.take(it)) }
        assertTrue(t.done)
        val lines = t.lines()
        val text = lines.joinToString("\n")
        // The DiT first, with what `agg.py` reads from the same log: 11.5 s, attention 4.43 s in 84 ops.
        assertTrue(text, lines[1].startsWith("  DiT: 11.4") || lines[1].startsWith("  DiT: 11.5"))
        assertTrue(text, "13.8 s with the rest of it" in lines[1])
        assertTrue(text, Regex("""^ +4\.43 s +84x +\d+ M cycles +\d+-\d+ MHz +FLASH_ATTN_EXT 128:4119 hmx-pipe$""").containsMatchIn(lines[2]))
        // ⭐ A matmul's uses apart, by its weight: gate + up, then down.
        assertTrue(text, "MUL_MAT_EX 3072:16384" in text && "MUL_MAT_EX 8192:3072" in text)
        // ⚠ A fused op's name carries extra `|`: it is still one kind, not two.
        assertEquals(text, 1, lines.count { "GATED_RESIDUAL" in it })
        assertTrue(text, "  text encoder: " in text && "  decode: " in text)
        assertEquals(text, 2, lines.count { "MOSS-Image streamed step" in it })
        assertTrue("short enough to read: ${lines.size}", lines.size <= 26)
        // ⚠ Nothing of the model's tensor names or a LoRA's file goes out.
        assertFalse(text, "layers" in text || "lora" in text)
    }

    @Test
    fun samplingProfileSeparatesImagesAcrossRetainedAndFreshLaunches() {
        val profile = MossSamplingProfile()
        fun timed(t: OpTotals, us: Int) {
            t.take("profile-op TEXT|prompt|private|usec 20000 cycles 900000")
            t.take("get_learned_condition completed, taking 0.30s")
            t.take("profile-op MUL_MAT|a|kernel1|usec $us cycles 900000")
            t.take("profile-op MUL_MAT|b|kernel2|usec 1000 cycles 900000")
            t.take("profile-op user/prompt|private|bad|usec 5 cycles 900000")
            t.take("sampling completed, taking 0.5s")
            t.take("profile-op VAE|c|k|usec 3000 cycles 900000")
            t.take("decode_first_stage completed, taking 0.40s")
        }
        val first = OpTotals()
        timed(first, 10000)
        profile.record(1, first)
        timed(first, 2333)
        profile.record(2, first)
        val last = OpTotals()
        timed(last, 7000)
        profile.record(3, last)
        assertEquals(listOf("MOSS sampling 1 MUL_MAT 11000 us", "MOSS sampling 1 OTHER 5 us",
            "MOSS sampling 2 MUL_MAT 3333 us", "MOSS sampling 2 OTHER 5 us",
            "MOSS sampling 3 MUL_MAT 8000 us", "MOSS sampling 3 OTHER 5 us"), profile.lines())
        val empty = MossSamplingProfile()
        empty.record(1, OpTotals())
        assertTrue(empty.lines().isEmpty())
    }

    @Test
    fun audioAndVideoDecodeAreCountedSeparatelyAcrossParts() {
        val t = OpTotals()
        fun op(name: String, us: Int) {
            assertTrue(t.take("profile-op $name|a|kernel|usec $us cycles 900000"))
        }
        repeat(2) {
            t.take("get_learned_condition completed, taking 0.30s")
            op("STEP", 200000)
            t.take("sampling completed, taking 0.50s")
            op("FIR", 100000)
            t.take("decoding audio latent completed, taking 0.15s")
            if (it == 0) assertFalse(t.done)
            op("VAE", 300000)
            t.take("decode_first_stage completed, taking 0.40s")
        }
        assertTrue(t.done)
        val summary = t.lines().joinToString("\n")
        assertTrue(summary, "  audio decode: 0.20 s on the NPU in 2 ops, 0.3 s" in summary)
        assertTrue(summary, "  decode: 0.60 s on the NPU in 2 ops, 0.8 s" in summary)
        assertTrue(summary, "  DiT: 0.40 s on the NPU in 2 ops" in summary)
        assertTrue(summary, "FIR" !in summary.substringBefore("  audio decode:"))
    }

    @Test
    fun aLaunchThatTimedNothingSaysNothing() {
        val t = OpTotals()
        assertFalse(t.take("[INFO   ] image.cpp:1115 - sampling completed, taking 13.75s"))
        assertEquals(emptyList<String>(), t.lines())
    }

    /** ⚠ A cut line is kept out of the log all the same, and counts as nothing. */
    @Test
    fun aCutLineIsNotCounted() {
        val t = OpTotals()
        assertTrue(t.take("ggml-hex: HTP0 profile-op MUL_MAT|a x b -> c|3072:30"))
        assertEquals(emptyList<String>(), t.lines())
    }
}

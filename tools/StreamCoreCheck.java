package com.abrah.nightmare;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import static com.abrah.nightmare.StreamPolicy.Mode.*;
import static com.abrah.nightmare.StreamPolicy.MIB;

/** Host smoke tests, no Android SDK, network, or model data. */
public final class StreamCoreCheck {
    private static int checked;
    private static void expect(boolean ok) {
        if (!ok) throw new AssertionError("check " + (checked + 1));
        ++checked;
    }
    interface Attempt { void run() throws Exception; }
    private static void reject(Class<? extends Exception> type, Attempt test) throws Exception {
        try { test.run(); }
        catch (Exception e) { if (!type.isInstance(e)) throw e; ++checked; return; }
        throw new AssertionError("expected " + type.getSimpleName());
    }
    private static final String HASH = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String SOURCE = "example-q4.gguf";
    private static final List<StreamPack.Part> parts = List.of(new StreamPack.Part("dit.gguf", SOURCE, 3));
    private static final StreamPack.Progress progress = (name, count) -> {};
    private static boolean install(File dest, Map<String,String> files, StreamPack.Progress monitor) throws IOException {
        return StreamPack.install(dest, parts, files.keySet(),
            name -> new ByteArrayInputStream(files.get(name).getBytes(StandardCharsets.US_ASCII)), monitor);
    }

    public static void main(String[] args) throws Exception {
        expect(StreamPolicy.partLabel(1, 0, false).isEmpty());
        expect(StreamPolicy.partLabel(3, 0, false).equals("Part 1 of 3"));
        expect(StreamPolicy.partLabel(3, 1, false).equals("Part 2 of 3 · 1 saved"));
        expect(StreamPolicy.partLabel(3, 2, true).equals("Cooling before part 3 of 3 · 2 saved"));
        expect(StreamPolicy.partLabel(3, 3, false).equals("Encoding · all 3 parts saved"));
        expect(StreamPolicy.partLabel(3, 4, false).isEmpty());
        expect(StreamPolicy.cooling(false, 2, null, 40));
        expect(StreamPolicy.cooling(false, 0, 40.0, 40));
        expect(!StreamPolicy.cooling(false, 1, 39.9, 40));
        expect(StreamPolicy.cooling(true, 1, 37.1, 40));
        expect(!StreamPolicy.cooling(true, 1, 37.0, 40));
        expect(!StreamPolicy.cooling(true, 0, null, 40));
        expect(StreamPolicy.launchReason(81, 6144*MIB-1, 4608*MIB, 0, false).equals("short by 1 MiB"));
        expect(StreamPolicy.launchReason(81, 6144*MIB, 4608*MIB, 0, false).equals("ready"));
        expect(StreamPolicy.launchReason(75, 6144*MIB, 4608*MIB, 0, false).equals("short by 1024 MiB"));
        expect(StreamPolicy.launchReason(81, 7144*MIB, 4608*MIB, 2, false).equals("cooling needed"));
        for (String bad : new String[]{null, "NaN", "Infinity", "-1", "1e300", "", "invalid", "0"}) {
            long bytes = StreamPolicy.mapBytes(bad);
            expect(bytes == 0 && StreamPolicy.deviceMode(81, 8192*MIB, 0, false, 0, bytes, false) == SERIAL);
        }
        expect(StreamPolicy.mapBytes("4.5") == 4608*MIB);
        expect(StreamPolicy.deviceMode(81, 8192*MIB, 0, false, 0, Long.MAX_VALUE, false) == SERIAL);
        expect(StreamPolicy.launchReason(81, 8192*MIB, Long.MAX_VALUE, 0, false).equals("unknown map size"));
        for (int arch : new int[]{75,81}) {
            long threshold = (4608 + StreamPolicy.reserveMiB(arch))*MIB;
            expect(StreamPolicy.deviceMode(arch, threshold, 0, false, 0, 4608*MIB, false) == OVERLAP);
            expect(StreamPolicy.deviceMode(arch, threshold-1, 0, false, 0, 4608*MIB, false) == SERIAL);
            expect(StreamPolicy.prefetchReason(arch, threshold, 4608*MIB, 0, false, true, false).equals("off by request"));
            expect(StreamPolicy.prefetchReason(arch, threshold, 4608*MIB, 0, false, false, true).startsWith("off after"));
        }
        long map = 2816 * MIB, ample = 8192 * MIB, floor = 512 * MIB;
        expect(StreamPolicy.decide(ample, floor, false, 0, map, false) == OVERLAP);
        expect(StreamPolicy.decide(ample, floor, false, 0, 4608 * MIB, false) == OVERLAP);
        expect(StreamPolicy.decide(ample, floor, false, 2, map, false) == SERIAL);
        expect(StreamPolicy.decide(ample, floor, false, 3, map, false) == WAIT);
        expect(StreamPolicy.decide(ample, floor, true, 0, map, false) == WAIT);
        expect(StreamPolicy.decide(map, floor, false, 0, map, false) == SERIAL);
        expect(StreamPolicy.decide(ample, floor, false, 0, map, true) == SERIAL);
        expect(StreamPolicy.decide(floor, floor, false, 0, map, true) == WAIT);
        expect(StreamPolicy.decide(ample, floor, false, 0, 0, false) == SERIAL);
        expect(StreamPolicy.deviceMode(75, map + floor + 2048*MIB, floor, false, 0, map, false) == SERIAL);
        expect(StreamPolicy.deviceMode(75, ample, floor, false, 0, map, false) == OVERLAP);
        expect(StreamPolicy.deviceMode(75, ample, floor, false, 1, map, false) == SERIAL);
        expect(StreamPolicy.deviceMode(81, ample, floor, false, 1, 4608*MIB, false) == OVERLAP);
        expect(StreamPolicy.deviceMode(81, ample, floor, false, 3, map, false) == WAIT);
        expect(StreamPolicy.deviceMode(81, ample, floor, false, 0, map, true) == SERIAL);
        expect(StreamPolicy.deviceMode(0, ample, floor, false, 0, map, false) == SERIAL);
        expect(StreamPolicy.depth(OVERLAP, 81, 7680*MIB, 0, 4608*MIB) == 2);
        expect(StreamPolicy.depth(OVERLAP, 81, 7679*MIB, 0, 4608*MIB) == 1);
        expect(StreamPolicy.depth(OVERLAP, 81, ample, 1, map) == 1);
        expect(StreamPolicy.depth(OVERLAP, 75, ample, 0, map) == 1);
        expect(StreamPolicy.depth(SERIAL, 81, ample, 0, map) == 0);
        StreamPolicy.Stats stats = new StreamPolicy.Stats();
        stats.observe("streamed step ...s: exec 1.0, stall 1.0, weights 1; 3 loads overlapped");
        expect(stats.summary().startsWith("No native"));
        for (String reserve : new String[] {"", "reserve 0.01, "})
            stats.observe("DiT streamed step 10.00s: exec 7.00, stall 1.50, weights 4.00, " + reserve +
                "capture 0.1, alloc 0.1, measure 0.1, bind 0.1; 3 loads overlapped, 1.00s");
        expect(stats.summary().equals("2 steps · 3.00 s stalled / 20.00 s · 6 overlapping loads"));
        expect(stats.phases().contains("14.00 s") && stats.phases().contains("8.00 s") && stats.phases().contains("15.0%"));
        stats.observe("PG_STREAM depth=2 ahead=3");
        stats.observe("PG_AV_REPLAY");
        expect(!stats.phases().contains("skipped prompt encoding"));
        stats.observe("PG_AV_REPLAY conditioning_skipped");
        expect(stats.phases().contains("skipped prompt encoding"));
        expect(stats.phases().contains("Second-segment loads 3") && stats.phases().contains("Latent replay"));
        StreamPolicy.Stats selected = new StreamPolicy.Stats();
        expect(!selected.phases().contains("selected"));
        selected.observe("PG_H3_FIT_TILES selected 18x14");
        expect(selected.phases().contains("Fitted decoder tiles 18x14"));
        selected.observe("PG_H3_FIT_TILES selected 20x120");
        expect(selected.phases().contains("Fitted decoder tiles 18x14"));
        selected.observe("PG_H3_REFINE requested");
        selected.observe("PG_H3_REFINE reused no");
        expect(!selected.phases().contains("text refiner"));
        selected.observe("0.20s PG_H3_REFINE staged");
        for (int i = 0; i < 3; ++i) selected.observe("native PG_H3_REFINE reused");
        expect(selected.phases().contains("H3 text refiner staged 1 reused 3 bypassed 0"));
        selected.observe("PG_H3_REFINE bypass");
        expect(selected.phases().contains("H3 text refiner staged 1 reused 3 bypassed 1"));
        selected.observe("PG_H3_DIRECT_V requested");
        selected.observe("PG_H3_DIRECT_V selected false");
        expect(!selected.phases().contains("direct value"));
        selected.observe("backend PG_H3_DIRECT_V selected");
        expect(selected.phases().contains("H3 direct value cast selected"));
        selected.observe("PG_H3_ROW_MERGE requested");
        selected.observe("PG_H3_ROW_MERGE selected false");
        expect(!selected.phases().contains("row merge"));
        selected.observe("0.21s PG_H3_ROW_MERGE selected");
        expect(selected.phases().contains("H3 row merge selected"));
        selected.observe("PG_H3_MOD affine");
        expect(selected.phases().contains("Fused H3 modulation selected"));
        expect(!selected.phases().contains("Fused H3 residual selected"));
        selected.observe("PG_H3_MOD residual");
        expect(selected.phases().contains("Fused H3 residual selected"));
        selected.observe("PG_H3_GATE fc2");
        expect(selected.phases().contains("Reduced copies selected for sampling"));
        expect(!selected.phases().contains("selected for video decode"));
        selected.observe("PG_H3_GATE w2");
        selected.observe("PG_H3_FIR selected");
        expect(selected.phases().contains("Reduced copies selected for video decode"));
        expect(selected.phases().contains("High precision audio filters selected"));
        expect(!selected.phases().contains("Tiled audio activation selected"));
        selected.observe("PG_H3_CONV_F32 requested");
        expect(!selected.phases().contains("Full precision sound"));
        selected.observe("PG_H3_CONV_F32 residual");
        expect(selected.phases().contains("Full precision sound output partial"));
        expect(!selected.phases().contains("Full precision sound output selected"));
        selected.observe("PG_H3_CONV_F32 output");
        expect(selected.phases().contains("Full precision sound output selected"));
        expect(!selected.phases().contains("Full precision sound output partial"));
        selected.observe("PG_H3_SNAKE tiled");
        expect(selected.phases().contains("Tiled audio activation selected"));
        StreamPolicy.Stats phases = new StreamPolicy.Stats();
        phases.observe("decode_first_stage completed, taking -1.5s");
        phases.observe("get_learned_condition completed, taking 1.3.2s");
        expect(phases.phases().isEmpty());
        phases.observe("[INFO] decode_first_stage completed, taking 2.00s");
        phases.observe("decode_first_stage completed, taking 3.25s");
        phases.observe("decoding audio latent completed, taking 0.00s");
        expect(phases.phases().contains("Video decode 5.25 s"));
        expect(phases.phases().contains("Audio decode 0.00 s"));
        expect(!phases.phases().contains("Prompt encoding"));
        phases.observe("get_learned_condition completed, taking 1.75s");
        expect(phases.phases().contains("Prompt encoding 1.75 s"));
        phases.observe("[INFO] PG_REPEAT_TEXT hit");
        phases.observe("[INFO] PG_REPEAT_TEXT hit");
        expect(phases.phases().contains("Reused prompt 2 times"));
        StreamPolicy.Timeline.codecs("video/avc", "audio/mp4a-latm");
        reject(IllegalArgumentException.class, () -> StreamPolicy.Timeline.codecs("video/hevc", "audio/mp4a-latm"));
        reject(IllegalArgumentException.class, () -> StreamPolicy.Timeline.codecs("video/avc", "audio/opus"));
        StreamPolicy.Timeline timing = new StreamPolicy.Timeline(43, 32000);
        reject(IllegalArgumentException.class, () -> timing.video(0, false));
        for (int i = 0; i < 43; ++i) timing.video(i * 1000000L / 24, i % 24 == 0);
        for (int i = 0; i < 58; ++i) timing.audio(i * 32000L);
        expect(timing.finish(1791667, 1856000) == 0);
        reject(IllegalArgumentException.class, () -> timing.video(1791667, false));
        reject(IllegalArgumentException.class, () -> timing.audio(1824000));
        reject(IllegalArgumentException.class, () -> timing.audio(1700000));
        reject(IllegalArgumentException.class, () -> timing.audio(1888000));
        for (int rate : new int[] {32000, 44100, 48000}) {
            StreamPolicy.Timeline regular = new StreamPolicy.Timeline(2400, rate);
            for (int i = 0; i < 2400; i++) regular.video(i * 1000000L / 24, i == 0);
            int count = (100 * rate + 1023) / 1024;
            for (int i = 0; i < count; i++) regular.audio(5000 + i * 1024000000L / rate);
            expect(regular.finish(100000000, count * 1024000000L / rate) == 5000);
        }
        StreamPolicy.Timeline drift = new StreamPolicy.Timeline(43, 32000);
        drift.audio(0);
        reject(IllegalArgumentException.class, () -> drift.audio(100));
        for (int i = 1; i <= 9; i++) drift.audio(i * 30000L);
        reject(IllegalArgumentException.class, () -> drift.audio(300000));
        reject(IllegalArgumentException.class, () -> new StreamPolicy.Timeline(43, 384001));
        StreamPolicy.Timeline gap = new StreamPolicy.Timeline(22, 48000);
        gap.video(0, true);
        reject(IllegalArgumentException.class, () -> gap.video(83333, false));
        for (int i = 1; i < 22; ++i) gap.video(i * 1000000L / 24 + 500, false);
        gap.audio(0);
        reject(IllegalArgumentException.class, () -> gap.finish(916667, 992000));
        reject(IllegalArgumentException.class, () -> new StreamPolicy.Timeline(22, 0));
        expect(StreamPolicy.checkStarts(0, 0, 916667, 992000) == 0);
        expect(StreamPolicy.checkStarts(0, 150000, 1000000, 1000000) == 150000);
        expect(StreamPolicy.checkStarts(150000, 0, 1000000, 1000000) == -150000);
        reject(IllegalArgumentException.class, () -> StreamPolicy.checkStarts(0, -1, 1, 1));
        reject(IllegalArgumentException.class, () -> StreamPolicy.checkStarts(0, 150001, 1, 1));
        reject(IllegalArgumentException.class, () -> StreamPolicy.checkStarts(0, 80000, 1000000, 1080000));
        reject(IllegalArgumentException.class, () -> StreamPolicy.checkStarts(0, Long.MAX_VALUE, 1, 1));
        StreamPolicy.checkTracks(2333333, 2350000, 56, 24);
        reject(IllegalArgumentException.class, () -> StreamPolicy.checkTracks(2333333, 0, 56, 24));
        reject(IllegalArgumentException.class, () -> StreamPolicy.checkTracks(2333333, 2600000, 56, 24));
        reject(IllegalArgumentException.class, () -> StreamPolicy.checkTracks(2333333, 2333333, 22, 24));

        Path root = Files.createTempDirectory("streamcore-check");
        try {
            File dest = root.resolve("model").toFile();
            String sums = HASH + "  " + SOURCE + "\r\n";
            Map<String,String> good = Map.of(SOURCE, "abc", StreamPack.SUMS, sums);
            for (Map<String,String> bad : List.of(
                    Map.of(SOURCE, "ab"), Map.of(SOURCE, "abcd"), Map.of("other", "abc"),
                    Map.of(SOURCE, "abc", "dit.gguf", "abc"),
                    Map.of(SOURCE, "bad", StreamPack.SUMS, sums),
                    Map.of(SOURCE, "abc", StreamPack.SUMS, sums + sums),
                    Map.of(SOURCE, "abc", StreamPack.SUMS, HASH + "  ../bad"),
                    Map.of(SOURCE, "abc", StreamPack.SUMS, "a".repeat(8193)),
                    Map.of(SOURCE, "abc", StreamPack.SUMS, ""))) {
                reject(IOException.class, () -> install(dest, bad, progress));
                expect(Objects.requireNonNull(root.toFile().list()).length == 0);
            }
            reject(CancellationException.class, () -> install(dest, good, (part, bytes) -> {
                if (bytes > 0) throw new CancellationException();
            }));
            expect(!dest.exists() && Objects.requireNonNull(root.toFile().list()).length == 0);
            Path stale = Files.createDirectory(root.resolve(".model.streamcore-import"));
            Files.writeString(stale.resolve("dit.gguf"), "x");
            expect(install(dest, good, progress));
            expect(StreamPack.ready(dest, parts));
            StreamPack.verify(dest, parts, progress);
            reject(IOException.class, () -> install(dest, good, progress));
            Path file = dest.toPath().resolve("dit.gguf");
            expect(Files.readString(file).equals("abc"));
            Files.writeString(file, "xyz");
            reject(IOException.class, () -> StreamPack.verify(dest, parts, progress));
            Files.writeString(file, "x");
            expect(!StreamPack.ready(dest, parts));
            File local = root.resolve("local").toFile();
            expect(!install(local, Map.of("dit.gguf","abc"), progress));
            StreamPack.verify(local, parts, progress);
            expect(StreamPack.ready(local, parts));
            var pinned = List.of(new StreamPack.Part("dit.gguf", SOURCE, 3, HASH));
            File existing = Files.createDirectory(root.resolve("existing")).toFile();
            Path weight = existing.toPath().resolve("dit.gguf");
            Files.writeString(weight, "xyz");
            reject(IOException.class, () -> StreamPack.adopt(existing, pinned, progress));
            expect(!StreamPack.ready(existing, pinned));
            reject(IOException.class, () -> StreamPack.adopt(existing, parts, progress));
            Files.writeString(weight, "abc");
            reject(CancellationException.class, () -> StreamPack.adopt(existing, pinned, (n,b) -> {
                throw new CancellationException();
            }));
            expect(!StreamPack.ready(existing, pinned));
            StreamPack.adopt(existing, pinned, progress);
            expect(StreamPack.ready(existing, pinned));
            StreamPack.verify(existing, pinned, progress);
            expect(Files.readString(weight).equals("abc"));
            var wrong = List.of(new StreamPack.Part("dit.gguf", SOURCE, 3, "0".repeat(64)));
            expect(!StreamPack.ready(existing, wrong));
            reject(IOException.class, () -> StreamPack.install(root.resolve("bad").toFile(), wrong,
                Set.of(SOURCE), n -> new ByteArrayInputStream("abc".getBytes(StandardCharsets.US_ASCII)), progress));
            expect(!Files.exists(root.resolve("bad")));
        } finally {
            try (var walk = Files.walk(root)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println(checked + " checks passed");
    }
}

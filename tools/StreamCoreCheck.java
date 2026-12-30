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
        StreamPolicy.Stats stats = new StreamPolicy.Stats();
        stats.observe("streamed step ...s: exec 1.0, stall 1.0, weights 1; 3 loads overlapped");
        expect(stats.summary().startsWith("No native"));
        for (String reserve : new String[] {"", "reserve 0.01, "})
            stats.observe("DiT streamed step 10.00s: exec 7.00, stall 1.50, weights 4.00, " + reserve +
                "capture 0.1, alloc 0.1, measure 0.1, bind 0.1; 3 loads overlapped, 1.00s");
        expect(stats.summary().equals("2 steps · 3.00 s stalled / 20.00 s · 6 overlapping loads"));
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
        } finally {
            try (var walk = Files.walk(root)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println(checked + " checks passed");
    }
}

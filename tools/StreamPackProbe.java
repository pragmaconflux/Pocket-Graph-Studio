package com.abrah.nightmare;

import java.nio.file.*;
import java.util.*;

/** Exercise the Android importer with local FastH3 files, in an isolated temporary directory. */
public final class StreamPackProbe {
    public static void main(String[] args) throws Exception {
        Path source = Path.of(args[0]).toRealPath();
        var parts = new ArrayList<StreamPack.Part>();
        var names = new HashSet<String>();
        for (String line : Files.readAllLines(Path.of(args[1]))) {
            String[] pair = line.split("  ", 2);
            String name = pair[1];
            if (!name.matches("[a-z_]+[.](gguf|safetensors)") || !names.add(name))
                throw new IllegalArgumentException(name);
            parts.add(new StreamPack.Part(name, name, Files.size(source.resolve(name)), pair[0]));
        }
        if (parts.size() != 5 || parts.stream().mapToLong(p -> p.bytes).sum() != 17527788344L)
            throw new IllegalArgumentException("Expected the complete FastH3 pack");
        Path root = Files.createTempDirectory(Path.of("build"), "pack-check-");
        var dest = root.resolve("model").toFile();
        long start = System.nanoTime();
        try {
            StreamPack.install(dest, parts, names, name -> Files.newInputStream(source.resolve(name)), (n,b) -> {});
            long copied = System.nanoTime();
            if (!StreamPack.ready(dest, parts)) throw new AssertionError("Receipt missing");
            StreamPack.verify(dest, parts, (n,b) -> {});
            System.out.printf(Locale.ROOT, "FastH3 copy %.2fs, recheck %.2fs%n",
                (copied - start) / 1e9, (System.nanoTime() - copied) / 1e9);
        } finally {
            try (var walk = Files.walk(root)) {
                for (Path file : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }
}

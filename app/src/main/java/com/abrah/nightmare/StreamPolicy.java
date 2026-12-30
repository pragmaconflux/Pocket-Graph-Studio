package com.abrah.nightmare;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Launch controls only. Model precision and denoising parameters are independent. */
public final class StreamPolicy {
    static final long MIB = 1L << 20;
    enum Mode { WAIT, SERIAL, OVERLAP }

    // Android thermal status 2 is MODERATE, 3 is SEVERE.
    static Mode decide(long available, long threshold, boolean low, int thermal,
                       long budget, boolean forceSerial) {
        long free = available - Math.max(threshold, 0);
        if (low || thermal >= 3 || free < 512 * MIB) return Mode.WAIT;
        // Leave room for the rest of the pipeline in addition to the NPU map.
        if (forceSerial || thermal >= 2 || budget <= 0 || free < budget + 1536 * MIB)
            return Mode.SERIAL;
        return Mode.OVERLAP;
    }

    /** Read both dit/150 and dit/151 counters. Never store prompts or paths. */
    public static final class Stats {
        private static final Pattern STEP = Pattern.compile(
            "streamed step ([0-9.]+)s: exec [0-9.]+, stall ([0-9.]+), weights [^;]+; (\\d+) loads overlapped");
        private double elapsed, stall;
        private int steps, loads;

        synchronized void observe(String line) {
            if (!line.contains("streamed step ") || line.length() > 2048) return;
            Matcher m = STEP.matcher(line);
            if (!m.find()) return;
            try {
                double s = Double.parseDouble(m.group(1)), w = Double.parseDouble(m.group(2));
                int n = Integer.parseInt(m.group(3));
                if (!Double.isFinite(s) || !Double.isFinite(w) || s <= 0 || w > s + .01) return;
                elapsed += s;
                stall += w;
                loads += n;
                steps++;
            } catch (NumberFormatException ignored) { /* a truncated log is not a render error */ }
        }

        synchronized String summary() {
            if (steps == 0) return "No native step counters";
            return String.format(Locale.ROOT, "%d steps · %.2f s stalled / %.2f s · %d overlapping loads",
                steps, stall, elapsed, loads);
        }
    }

    static void checkTracks(long videoUs, long audioUs, int frames, int fps) {
        if (videoUs <= 0 || audioUs <= 0 || frames <= 0 || fps <= 0)
            throw new IllegalArgumentException("Missing video or sound. Export stopped.");
        // Allow AAC padding and frame timestamp rounding.
        if (Math.abs(videoUs - audioUs) > 150000 ||
            Math.abs(videoUs - frames * 1000000L / fps) > 150000)
            throw new IllegalArgumentException("Unexpected track lengths. Export stopped.");
    }
}

package com.abrah.nightmare;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Launch controls only. Model precision and denoising parameters are independent. */
public final class StreamPolicy {
    static final long MIB = 1L << 20;
    enum Mode { WAIT, SERIAL, OVERLAP }

    static long mapBytes(String gib) {
        if (gib == null) return 0;
        try {
            double bytes = Double.parseDouble(gib) * (1L << 30);
            if (!Double.isFinite(bytes) || bytes < 1 || bytes >= Long.MAX_VALUE) return 0;
            return (long)Math.ceil(bytes);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    // Android thermal status 2 is MODERATE, 3 is SEVERE.
    static Mode decide(long available, long threshold, boolean low, int thermal,
                       long budget, boolean forceSerial) {
        long free = available - Math.max(threshold, 0);
        if (low || thermal >= 3 || free < 512 * MIB) return Mode.WAIT;
        // Leave room for the rest of the pipeline in addition to the NPU map.
        if (forceSerial || thermal >= 2 || budget <= 0 || free - reserveMiB(81) * MIB < budget)
            return Mode.SERIAL;
        return Mode.OVERLAP;
    }

    static Mode deviceMode(int arch, long available, long threshold, boolean low, int thermal,
                           long budget, boolean serial) {
        Mode base = decide(available, threshold, low, thermal, budget, serial);
        if (base != Mode.OVERLAP) return base;
        if (arch == 81) return base;
        if (arch == 75 && thermal == 0 &&
                available - Math.max(0, threshold) - budget >= reserveMiB(75) * MIB) return base;
        return Mode.SERIAL;
    }

    // Check between saved parts. Use hysteresis to avoid restarting on a transient cool sample.
    static boolean cooling(boolean waiting, int thermal, Double battery, double start) {
        return waiting ? thermal >= 2 || (battery != null && battery > start - 3.0)
                       : thermal >= 2 || (battery != null && battery >= start);
    }

    static String partLabel(int parts, int done, boolean cooling) {
        if (parts < 2 || done < 0 || done > parts) return "";
        if (done == parts) return "Encoding · all " + parts + " parts saved";
        String next = (done + 1) + " of " + parts;
        String saved = done > 0 ? " · " + done + " saved" : "";
        return (cooling ? "Cooling before part " : "Part ") + next + saved;
    }

    static long reserveMiB(int arch) { return arch == 75 ? 2560L : 1536L; }

    static String launchReason(int arch, long headroom, long budget, int thermal, boolean warm) {
        if (warm || thermal >= 2 || (arch == 75 && thermal > 0)) return "cooling needed";
        if (arch != 75 && arch != 81) return "unsupported chip";
        long reserve = reserveMiB(arch) * MIB;
        if (budget <= 0 || budget > Long.MAX_VALUE - reserve) return "unknown map size";
        long gap = budget + reserve - Math.max(0, headroom);
        return gap <= 0 ? "ready" : "short by " + (1 + (gap - 1) / MIB) + " MiB";
    }

    static String prefetchReason(int arch, long headroom, long budget, int thermal,
                                 boolean warm, boolean forced, boolean recovering) {
        String capacity = launchReason(arch, headroom, budget, thermal, warm);
        if (!capacity.equals("ready")) return capacity;
        if (forced) return "off by request";
        if (recovering) return "off after prior memory or heat pressure";
        return capacity;
    }

    static int depth(Mode mode, int arch, long headroom, int thermal, long map) {
        if (mode != Mode.OVERLAP) return 0;
        return arch == 81 && thermal == 0 && map > 0 && headroom - map >= 3072 * MIB ? 2 : 1;
    }

    /** Read both dit/150 and dit/151 counters. Never store prompts or paths. */
    public static final class Stats {
        private static final Pattern STEP = Pattern.compile(
            "streamed step ([0-9.]+)s: exec ([0-9.]+), stall ([0-9.]+), weights ([0-9.]+)[^;]*; (\\d+) loads overlapped");
        private static final Pattern LOOKAHEAD = Pattern.compile("PG_STREAM depth=[012] ahead=(\\d{1,6})");
        private static final Pattern PHASE = Pattern.compile(
            "(get_learned_condition|decode_first_stage|decoding audio latent) completed, taking ([0-9]{1,6}(?:\\.[0-9]{1,6})?)s\\b");
        private double conditioning = -1, videoDecode = -1, audioDecode = -1;

        private static String timing(String label, double seconds) {
            return seconds < 0 ? "" : String.format(Locale.ROOT, "\n%s %.2f s", label, seconds);
        }

        enum Stage { NONE, PROMPT_READY, SOUND, FRAMES }
        private Stage stage = Stage.NONE;
        synchronized Stage stage() { return stage; }

        private String decoderTiles = "";
        private int ahead, textHits, refinerStaged, refinerHits, refinerBypass;
        private String promptCheck = "";
        private boolean replay, draft, skippedConditioning;
        private boolean packedSampling, packedDecode, preciseFir, tiledSnake;
        private boolean convResidual, convOut;
        private boolean fusedAffine, fusedResidual, halfRope, mergedRows, directValues;
        private double elapsed, stall, execution, weights;
        private int steps, loads;

        synchronized void observe(String line) {
            if (line.length() > 2048) return;
            if (line.contains("PG_STREAM depth=")) {
                Matcher counters = LOOKAHEAD.matcher(line);
                if (counters.find()) ahead += Integer.parseInt(counters.group(1));
            }
            if (line.contains("PG_H3_FIT_TILES selected ")) {
                Matcher dims = Pattern.compile("PG_H3_FIT_TILES selected (18x14|14x18|20x12|12x20|22x11|11x22|24x10)\\b").matcher(line);
                if (dims.find()) decoderTiles = dims.group(1);
            }
            if (line.endsWith("PG_H3_REFINE staged")) refinerStaged++;
            if (line.endsWith("PG_H3_REFINE reused")) refinerHits++;
            if (line.endsWith("PG_H3_REFINE bypass")) refinerBypass++;
            directValues |= line.endsWith("PG_H3_DIRECT_V selected");
            mergedRows |= line.endsWith("PG_H3_ROW_MERGE selected");
            halfRope |= line.contains("PG_H3_HALF_ROPE selected");
            fusedAffine |= line.contains("PG_H3_MOD affine");
            fusedResidual |= line.contains("PG_H3_MOD residual");
            packedSampling |= line.contains("PG_H3_GATE fc2");
            packedDecode |= line.contains("PG_H3_GATE w2");
            preciseFir |= line.contains("PG_H3_FIR selected");
            convResidual |= line.endsWith("PG_H3_CONV_F32 residual");
            convOut |= line.endsWith("PG_H3_CONV_F32 output");
            tiledSnake |= line.contains("PG_H3_SNAKE tiled");
            if (line.contains("PG_REPEAT_TEXT hit")) textHits++;
            if (line.contains("PG_PROMPT_CHECK ")) {
                Matcher check = Pattern.compile("PG_PROMPT_CHECK equal ([0-9]+) ms").matcher(line);
                if (!promptCheck.equals("mismatch"))
                    promptCheck = check.find() ? "equal " + check.group(1) + " ms" : "mismatch";
            }
            replay |= line.contains("PG_AV_REPLAY");
            skippedConditioning |= line.contains("PG_AV_REPLAY conditioning_skipped");
            draft |= line.contains("PG_AV_DRAFT projected");
            // In this H3 pipeline the sampled latent is unpacked into sound
            // first, then pictures. No percentage is reported during either.
            if (line.contains("generating latent video completed, taking ")) stage = Stage.SOUND;
            if (line.contains(" completed, taking ")) {
                Matcher phase = PHASE.matcher(line);
                if (phase.find()) {
                    double seconds = Double.parseDouble(phase.group(2));
                    switch (phase.group(1)) {
                        case "get_learned_condition":
                            conditioning = Math.max(0, conditioning) + seconds;
                            stage = Stage.PROMPT_READY;
                            break;
                        case "decode_first_stage":
                            videoDecode = Math.max(0, videoDecode) + seconds;
                            stage = Stage.NONE;
                            break;
                        case "decoding audio latent":
                            audioDecode = Math.max(0, audioDecode) + seconds;
                            stage = Stage.FRAMES;
                            break;
                    }
                }
            }
            if (!line.contains("streamed step ")) return;
            Matcher m = STEP.matcher(line);
            if (!m.find()) return;
            try {
                double s = Double.parseDouble(m.group(1)), w = Double.parseDouble(m.group(3));
                double e = Double.parseDouble(m.group(2)), io = Double.parseDouble(m.group(4));
                if (!Double.isFinite(e + io)) return;
                int n = Integer.parseInt(m.group(5));
                if (!Double.isFinite(s) || !Double.isFinite(w) || s <= 0 || w > s + .01) return;
                stage = Stage.NONE;
                elapsed += s;
                execution += e;
                weights += io;
                stall += w;
                loads += n;
                steps++;
            } catch (NumberFormatException ignored) { /* a truncated log is not a render error */ }
        }

        synchronized int overlappedLoads() { return loads; }

        synchronized String phases() {
            String info = (replay ? "\nLatent replay" : "") + (skippedConditioning ? " · skipped prompt encoding" : "") + (draft ? "\nProjected draft" : "") +
                (ahead > 0 ? "\nSecond-segment loads " + ahead : "");
            if (!decoderTiles.isEmpty()) info += "\nFitted decoder tiles " + decoderTiles;
            if (packedSampling) info += "\nReduced copies selected for sampling";
            if (refinerStaged + refinerHits + refinerBypass > 0)
                info += "\nH3 text refiner staged " + refinerStaged + " reused " + refinerHits +
                    " bypassed " + refinerBypass;
            if (directValues) info += "\nH3 direct value cast selected";
            if (mergedRows) info += "\nH3 row merge selected";
            if (halfRope) info += "\nH3 split-half rotations selected";
            if (fusedAffine) info += "\nFused H3 modulation selected";
            if (fusedResidual) info += "\nFused H3 residual selected";
            if (packedDecode) info += "\nReduced copies selected for video decode";
            if (preciseFir) info += "\nHigh precision audio filters selected";
            if (convResidual && convOut) info += "\nFull precision sound output selected";
            else if (convResidual || convOut) info += "\nFull precision sound output partial";
            if (tiledSnake) info += "\nTiled audio activation selected";
            return info + (textHits > 0 ? "\nReused prompt " + textHits + (textHits == 1 ? " time" : " times") : "") +
                (promptCheck.isEmpty() ? "" : "\nPrompt check " + promptCheck) +
                timing("Prompt encoding", conditioning) + timing("Video decode", videoDecode) +
                timing("Audio decode", audioDecode) + (steps == 0 ? "" : String.format(Locale.ROOT,
                "\nNative execution %.2f s · weight loading %.2f s · stall %.1f%%",
                execution, weights, 100 * stall / elapsed));
        }

        synchronized String summary() {
            if (steps == 0) return replay ? "0 diffusion steps" : "No native step counters";
            return String.format(Locale.ROOT, "%d steps · %.2f s stalled / %.2f s · %d overlapping loads",
                steps, stall, elapsed, loads);
        }
    }

    // Only StreamCore's own constant-rate AVC and AAC-LC output. Do not apply to imported media.
    static final class Timeline {
        private long videoStart = -1, audioStart = -1, audioLast = -1;
        private final long packetUs;
        private final int frames, sampleRate;
        private int seen, packets;

        Timeline(int frames, int rate) {
            if (rate <= 0 || rate > 384000 || frames <= 0) throw new IllegalArgumentException("Invalid track format.");
            this.frames = frames;
            sampleRate = rate;
            packetUs = 1024000000L / rate;
        }

        static void codecs(String video, String audio) {
            if (!"video/avc".equals(video) || !"audio/mp4a-latm".equals(audio))
                throw new IllegalArgumentException("Expected H.264 video and AAC audio. Export stopped.");
        }

        void video(long us, boolean sync) {
            if (seen == 0 && !sync)
                throw new IllegalArgumentException("Video must start with a keyframe. Export stopped.");
            if (seen == 0) videoStart = us;
            if (us < 0 || us < videoStart || seen >= frames ||
                    Math.abs((us - videoStart) - seen * 1000000L / 24) > 2000)
                throw new IllegalArgumentException("Unexpected frame timing. Export stopped.");
            seen++;
        }

        void audio(long us) {
            // Derive each boundary from its absolute sample index so rounding at
            // 44.1 kHz cannot accumulate. Small muxer timestamp jitter is fine.
            long expected = packets * 1024000000L / sampleRate;
            if (us < 0 || us <= audioLast || packets == Integer.MAX_VALUE ||
                    (audioLast >= 0 && (us - audioLast < packetUs / 2 ||
                    us - audioLast > packetUs + packetUs / 2 ||
                    Math.abs((us - audioStart) - expected) > packetUs / 2 + 2000)))
                throw new IllegalArgumentException("Unexpected sound timing. Export stopped.");
            if (audioStart < 0) audioStart = us;
            audioLast = us;
            packets++;
        }

        long finish(long videoUs, long audioUs) {
            if (seen != frames) throw new IllegalArgumentException("Encoded " + seen + " of " + frames + " frames.");
            checkTracks(videoUs, audioUs, frames, 24);
            long offset = checkStarts(videoStart, audioStart, videoUs, audioUs);
            long span = audioLast - audioStart;
            if (span >= audioUs || audioUs - span > packetUs * 2 + 2000)
                throw new IllegalArgumentException("Incomplete sound samples. Export stopped.");
            return offset;
        }
    }

    static long checkStarts(long videoStart, long audioStart, long videoUs, long audioUs) {
        if (videoStart < 0 || audioStart < 0 || videoUs <= 0 || audioUs <= 0)
            throw new IllegalArgumentException("Missing MP4 timing information.");
        long offset = audioStart - videoStart;
        long gap = audioUs - videoUs;
        if (Math.abs(offset) > 150000 || Math.abs(gap) > 150000 || Math.abs(offset + gap) > 150000)
            throw new IllegalArgumentException("Audio and video timing differ by over 150 ms. Export stopped.");
        return offset;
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

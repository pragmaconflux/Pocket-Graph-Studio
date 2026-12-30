package com.abrah.nightmare;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Input is untrusted. Only the application's catalogue supplies destination paths. */
final class StreamPack {
    static final String SUMS = "SHA256SUMS";
    private static final String RECEIPT = ".streamcore.sha256";
    private static final Pattern LINE = Pattern.compile("([0-9a-fA-F]{64}) [ *]([^/\\\\\\s]+)");
    private static final int MAX_MANIFEST = 8192;

    interface Source { InputStream open(String name) throws IOException; }
    interface Progress { void update(String file, long bytes); }

    static final class Part {
        final String name, original;
        final long bytes;
        Part(String name, String original, long bytes) {
            if (!name.matches("[a-zA-Z0-9_-]+\\.[a-z0-9]+") || bytes <= 0)
                throw new IllegalArgumentException("Invalid catalogue entry");
            this.name = name;
            this.original = original;
            this.bytes = bytes;
        }
    }

    static Map<String,String> manifest(InputStream in, List<Part> parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > MAX_MANIFEST) throw new IOException("SHA256SUMS is too large");
            out.write(buf, 0, n);
        }
        Map<String,String> result = new LinkedHashMap<>();
        for (String line : new String(out.toByteArray(), StandardCharsets.US_ASCII).split("\\r?\\n")) {
            if (line.isEmpty()) continue;
            Matcher m = LINE.matcher(line);
            if (!m.matches()) throw new IOException("Invalid SHA256SUMS line");
            String name = null;
            for (Part part : parts)
                if (part.name.equals(m.group(2)) || part.original.equals(m.group(2))) name = part.name;
            if (name == null || result.put(name, m.group(1).toLowerCase(Locale.ROOT)) != null)
                throw new IOException("Unexpected or duplicate SHA256SUMS entry");
        }
        if (result.size() != parts.size()) throw new IOException("Incomplete SHA256SUMS");
        return result;
    }

    private static String hash(byte[] bytes) {
        StringBuilder text = new StringBuilder(64);
        for (byte b : bytes) text.append(String.format(Locale.ROOT, "%02x", b & 255));
        return text.toString();
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    private static void clearStage(File dir, List<Part> parts) throws IOException {
        if (!dir.exists()) return;
        if (!dir.isDirectory() || Files.isSymbolicLink(dir.toPath())) throw new IOException("Unsafe staging folder");
        for (Part p : parts) Files.deleteIfExists(new File(dir, p.name).toPath());
        Files.deleteIfExists(new File(dir, RECEIPT).toPath());
        Files.delete(dir.toPath());
    }

    static boolean ready(File target, List<Part> parts) {
        for (Part p : parts) {
            File f = new File(target, p.name);
            if (!f.isFile() || f.length() != p.bytes) return false;
        }
        try (InputStream in = new FileInputStream(new File(target, RECEIPT))) {
            manifest(in, parts);
            return true;
        } catch (IOException e) { return false; }
    }

    /** Copy in one bounded buffer. If rechecking, hash the installed files without copying. */
    private static String transfer(List<Part> parts, Source source, File stage, Map<String,String> expected,
                                   Progress progress) throws IOException {
        byte[] buf = new byte[512 * 1024];
        StringBuilder receipt = new StringBuilder();
        long done = 0;
        for (Part part : parts) {
            MessageDigest sha = digest();
            long left = part.bytes;
            progress.update(part.name, done);
            try (InputStream in = source.open(part.name);
                 FileOutputStream out = stage == null ? null : new FileOutputStream(new File(stage, part.name))) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (n == 0 || n > left) throw new IOException("Invalid size for " + part.name);
                    if (out != null) out.write(buf, 0, n);
                    sha.update(buf, 0, n);
                    left -= n;
                    done += n;
                    progress.update(part.name, done);
                }
                if (left != 0) throw new IOException("Incomplete " + part.name);
                if (out != null) out.getFD().sync();
            }
            String actual = hash(sha.digest());
            if (expected != null && !actual.equals(expected.get(part.name)))
                throw new IOException("SHA-256 mismatch for " + part.name);
            receipt.append(actual).append("  ").append(part.name).append('\n');
        }
        return receipt.toString();
    }

    static void verify(File target, List<Part> parts, Progress progress) throws IOException {
        try (InputStream in = new FileInputStream(new File(target, RECEIPT))) {
            transfer(parts, name -> new FileInputStream(new File(target, name)), null, manifest(in, parts), progress);
        }
    }

    static synchronized boolean install(File target, List<Part> parts, Set<String> names,
                                        Source source, Progress progress) throws IOException {
        if (parts.isEmpty()) throw new IOException("Missing catalogue");
        Map<String,String> chosen = new LinkedHashMap<>();
        long bytes = 0;
        for (Part p : parts) {
            if (!p.name.equals(p.original) && names.contains(p.name) && names.contains(p.original))
                throw new IOException("Two candidates for " + p.name + ". Keep only one in this folder.");
            String pick = names.contains(p.name) ? p.name : p.original;
            if (!names.contains(pick)) throw new IOException("Missing " + p.original);
            chosen.put(p.name, pick);
            bytes = Math.addExact(bytes, p.bytes);
        }
        Map<String,String> hashes = null;
        if (names.contains(SUMS)) {
            try (InputStream in = source.open(SUMS)) { hashes = manifest(in, parts); }
        }
        File root = target.getParentFile();
        if (root == null || (!root.isDirectory() && !root.mkdirs())) throw new IOException("No model storage");
        if (Files.isSymbolicLink(target.toPath()) || (target.exists() && !Arrays.equals(target.list(), new String[0])))
            throw new IOException("Existing model folder preserved. Move it before importing again.");
        File stage = new File(root, "." + target.getName() + ".streamcore-import");
        clearStage(stage, parts);
        if (root.getUsableSpace() < bytes + (1L << 30)) throw new IOException("Free space for the pack plus 1 GiB first.");
        if (!stage.mkdir()) throw new IOException("Could not create staging folder");
        try {
            String receipt = transfer(parts, name -> source.open(chosen.get(name)), stage, hashes, progress);
            try (FileOutputStream out = new FileOutputStream(new File(stage, RECEIPT))) {
                out.write(receipt.getBytes(StandardCharsets.US_ASCII));
                out.getFD().sync();
            }
            progress.update("Installing", bytes);
            if (target.exists()) Files.delete(target.toPath()); // succeeds only for an empty directory
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
            return hashes != null;
        } finally { clearStage(stage, parts); }
    }
}

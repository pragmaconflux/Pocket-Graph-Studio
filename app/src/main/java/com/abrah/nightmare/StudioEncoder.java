package com.abrah.nightmare;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Check identical logical ranges for the original GGUF or five individually transferred files. */
final class StudioEncoder {
    static final long BYTES = 5325940384L;
    static final String HASH = "2be6282b8ae49c61a7517011589f2460142ee2a63637390f3b350eb5e17edf98";
    static final int COUNT = 5;
    private static final long BLOCK = 1L << 30;
    private static final String[] SHA = {
        "6e785a6e85e0d6b62e2f5a3a9c692ae925582a059d1d220b586d0918fc1c9860",
        "77ba05e8c2a3cea939364b42700d9d84cafeac1c5e179b7435b39bbc7fd4e665",
        "9b4970e3c188f76bc56c18ef44a5e84acfebd616b2ac649ad4d8eb06fc7aa672",
        "4911c80230c6131bb68f511be71bb136765cdfab1719014e48164615b3092792",
        "b30ddb25520df33dae91605d5191ef0ecac9c3409e13eef1133276599c028be1"
    };
    private static final Pattern PART = Pattern.compile("Huihui-0([1-5])(?: \\(\\d+\\))?\\.part", Pattern.CASE_INSENSITIVE);
    interface Source { InputStream open(int index) throws IOException; }
    interface Progress { void part(int number); }
    static final class Invalid extends IOException {
        final String diagnostic;
        Invalid(String message, String diagnostic) {
            super(message);
            this.diagnostic = diagnostic;
        }
    }
    static int[] order(String[] names) throws Invalid {
        int[] indices = new int[COUNT];
        boolean[] seen = new boolean[COUNT];
        for (int i=0; i<names.length; i++) {
            Matcher m = PART.matcher(names[i]);
            if (!m.matches()) throw new Invalid("Select only Huihui-01.part through Huihui-05.part.", "unexpected selection");
            int n = Integer.parseInt(m.group(1)) - 1;
            if (seen[n]) throw new Invalid("You selected part "+(n+1)+" twice. Choose one copy of each part.", "duplicate part="+(n+1));
            indices[n] = i;
            seen[n] = true;
        }
        for (int i=0; i<COUNT; i++) if (!seen[i])
            throw new Invalid("Missing Huihui-0"+(i+1)+".part. Select all five files together.", "missing part="+(i+1));
        return indices;
    }
    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(64);
        for (byte b : bytes) result.append(Integer.toHexString((b & 255) + 256).substring(1));
        return result.toString();
    }
    static String verify(boolean split, Source src, OutputStream out, Runnable check, Progress progress) throws IOException {
        byte[] buffer = new byte[1024*1024];
        MessageDigest total = sha(), part = sha();
        long pos = 0;
        try (InputStream whole = split ? null : src.open(0)) {
            for (int i=0; i<COUNT; i++) {
                check.run();
                progress.part(i+1);
                long end = Math.min(BYTES, (i+1)*BLOCK);
                String recovery = split ? "Copy Huihui-0"+(i+1)+".part again and select all five parts."
                    : "Use Import 5 parts with the Huihui-Transfer files.";
                try (InputStream single = split ? src.open(i) : null) {
                    InputStream in = split ? single : whole;
                    while (pos < end) {
                        check.run();
                        int n = in.read(buffer, 0, (int)Math.min(buffer.length, end-pos));
                        if (n <= 0) throw new Invalid("Huihui part "+(i+1)+" ended early after "+pos+" total bytes. "+recovery,
                            "short part="+(i+1)+" bytes="+pos);
                        total.update(buffer,0,n);
                        part.update(buffer,0,n);
                        if (out != null) out.write(buffer,0,n);
                        pos += n;
                    }
                    if ((split || i==COUNT-1) && in.read()!=-1)
                        throw new Invalid("Extra data after Huihui part "+(i+1)+". "+recovery, "extra part="+(i+1)+" bytes="+pos);
                    String got=hex(part.digest());
                    if (!SHA[i].equals(got)) {
                        String details="part="+(i+1)+" bytes="+pos+" expected="+SHA[i].substring(0,12)+" read="+got.substring(0,12);
                        throw new Invalid("Huihui part "+(i+1)+" of 5 differs from the verified model. "+recovery+
                            "\n\nSHA-256 starts with "+got.substring(0,12)+". Expected "+SHA[i].substring(0,12)+".", details);
                    }
                }
            }
        }
        String digest=hex(total.digest());
        if (!HASH.equals(digest)) throw new Invalid("All five parts passed but the full checksum failed. Export logs before retrying.",
            "whole checksum bytes="+pos+" read="+digest.substring(0,12));
        return digest;
    }
}

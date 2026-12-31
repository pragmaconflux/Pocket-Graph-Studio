package com.abrah.nightmare;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Host-only tests for the phone probe, including a trimmed audio tail. */
public final class AudioBandProbeCheck {
    private static byte[] signal(int count, int left, int right) {
        ByteBuffer b=ByteBuffer.allocate(20+8*count).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x31414d4e).putInt(32000).putInt(2).putLong(count);
        for (int i=0;i<count;i++) {
            double t=2*Math.PI*i/32000;
            b.putFloat(i>=320000 ? 2f : (float)Math.sin(t*left));
            b.putFloat(i>=320000 ? -2f : (float)Math.sin(t*right));
        }
        return b.array();
    }

    private static AudioBandProbe inspect(byte[] data) throws Exception {
        AudioBandProbe p=new AudioBandProbe(new ByteArrayInputStream(data));
        if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)).equals(p.sha256))
            throw new AssertionError("Digest must include header and tail");
        return p;
    }

    private static void reject(byte[] data) throws Exception {
        try {
            inspect(data);
            throw new AssertionError("Unexpected probe success");
        } catch (IOException expected) { }
    }

    public static void main(String[] args) throws Exception {
        AudioBandProbe split=inspect(signal(324000,1000,4000));
        if (Math.abs(split.share(0)-50)>.01 || Math.abs(split.share(1)-50)>.01 ||
            !split.summary().endsWith("overloads 0")) throw new AssertionError(split.summary());
        if (inspect(signal(320000,10000,12000)).share(2)<99.99) throw new AssertionError();
        byte[] quiet=signal(320000,0,0);
        if (inspect(quiet).share(0)!=0) throw new AssertionError();
        ByteBuffer b=ByteBuffer.wrap(quiet).order(ByteOrder.LITTLE_ENDIAN);
        b.putFloat(20,-1.2f);
        if (!inspect(quiet).summary().endsWith("overloads 1")) throw new AssertionError();
        b.putFloat(20,Float.NaN);
        reject(quiet);
        b.putFloat(20,0f);
        b.putInt(4,44100);
        reject(quiet);
        b.putInt(4,32000).putLong(12,320001);
        reject(quiet);
        b.putLong(12,Long.MAX_VALUE);
        reject(quiet);
        b.putLong(12,319999);
        reject(quiet);
        reject(new byte[8]);
        System.out.println("Audio bands, stereo, silence, overloads, digest, padding and malformed PCM checks passed");
    }
}

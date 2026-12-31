package com.abrah.nightmare;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Instrumentation only. Analyze the exact NMA1 samples sent to the encoder.
 * Retain one 32 ms block. No PCM file is written by this probe. */
public final class AudioBandProbe {
    private static final int N = 1024;
    private final double[] cos = new double[N/2], sin = new double[N/2], window = new double[N];
    private final double[] real = new double[N], imag = new double[N], power = new double[3];
    private int overloads;
    private double peak;
    public final String sha256;

    public AudioBandProbe(InputStream pcm) throws IOException, NoSuchAlgorithmException {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        DataInputStream input = new DataInputStream(new DigestInputStream(pcm, hash));
        byte[] header = new byte[20];
        input.readFully(header);
        ByteBuffer fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        if (fields.getInt()!=0x31414d4e || fields.getInt()!=32000 || fields.getInt()!=2)
            throw new IOException("Expected 32 kHz stereo");
        long available=fields.getLong();
        if (available<320000 || available>384000)
            throw new IOException("Expected a ten-second clip with bounded decoder padding");
        for (int i=0;i<N/2;i++) {
            cos[i]=Math.cos(2*Math.PI*i/N);
            sin[i]=-Math.sin(2*Math.PI*i/N);
        }
        for (int i=0;i<N;i++) window[i]=0.5-0.5*Math.cos(2*Math.PI*i/(N-1));
        ByteBuffer block = ByteBuffer.allocate(N*8).order(ByteOrder.LITTLE_ENDIAN);
        for (int start=0;start<320000;start+=N) {
            int frames=Math.min(N,320000-start);
            input.readFully(block.array(),0,frames*8);
            for (int ch=0;ch<2;ch++) {
                for (int i=0;i<N;i++) {
                    float value=i<frames?block.getFloat(i*8+ch*4):0;
                    if (!Float.isFinite(value)) throw new IOException("Nonfinite PCM");
                    if (Math.abs(value)>1) overloads++;
                    peak=Math.max(peak,Math.abs(value));
                    int j=Integer.reverse(i) >>> 22;
                    real[j]=value*window[i];
                    imag[j]=0;
                }
                accumulate();
            }
        }
        // An untrimmed 243-frame clip has a short tail. Include it in the
        // digest to match StreamPcm but only compare the first 10 seconds.
        for (int left=(int)(available-320000)*8;left>0;left-=block.capacity())
            input.readFully(block.array(),0,Math.min(left,block.capacity()));
        if (input.read()!=-1) throw new IOException("Longer than reported");
        StringBuilder text=new StringBuilder();
        for (byte b: hash.digest()) text.append(String.format(Locale.ROOT,"%02x",b & 255));
        sha256=text.toString();
    }

    private void accumulate() {
        for (int step=1;step<N;step*=2) {
            for (int start=0;start<N;start+=step*2) {
                for (int k=0;k<step;k++) {
                    int a=start+k, b=a+step, j=k*(N/2)/step;
                    double x=real[b]*cos[j]-imag[b]*sin[j];
                    double y=real[b]*sin[j]+imag[b]*cos[j];
                    real[b]=real[a]-x;
                    imag[b]=imag[a]-y;
                    real[a]+=x;
                    imag[a]+=y;
                }
            }
        }
        for (int k=0;k<=N/2;k++) {
            int hz=k*32000/N;
            int band=hz<3500?0:hz<8000?1:2;
            power[band]+=(real[k]*real[k]+imag[k]*imag[k])*(k==0 || k==N/2 ? 1 : 2);
        }
    }

    public double share(int band) {
        double total=power[0]+power[1]+power[2];
        return total>0?100*power[band]/total:0;
    }

    public String summary() {
        return String.format(Locale.ROOT,
            "Decoder PCM presence %.6f pct upper %.6f pct peak %.6f overloads %d",
            share(1),share(2),peak,overloads);
    }
}

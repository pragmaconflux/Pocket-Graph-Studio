package com.abrah.nightmare.npu;

import java.util.function.BooleanSupplier;
import java.util.concurrent.CancellationException;

/** Offline speech enhancement for short stereo FastH3 clips at 32 kHz. */
public final class VoiceCleanup {
    private static final int N = 1024, H = N / 2;
    private final double[] window = new double[N], cos = new double[H], sin = new double[H];
    private final double[] re = new double[N], im = new double[N], power = new double[H+1];
    private final double[] gain = new double[H+1], history = new double[H+1];

    private final double[] presence = new double[H+1], denominator = new double[H+1];

    public VoiceCleanup() {
        // These coefficients depend only on the fixed sample rate and FFT length.
        for (int k=0; k<=H; k++) {
            double hz=k*32000.0/N;
            // Ease low-mid buildup and lift consonants across a broad band.
            // Roll back before the upper treble to avoid sharpening hiss.
            presence[k]=0.64*Math.exp(-Math.pow((hz-4100)/2400,2))
                + 0.28*Math.exp(-Math.pow((hz-7100)/2200,2))
                - 0.21*Math.exp(-Math.pow((hz-315)/185,2));
            denominator[k]=Math.sqrt(Math.pow(hz,4)+Math.pow(75,4));
        }
        for (int i=0; i<N; i++) window[i] = Math.sin(Math.PI*(i+0.5)/N);
        for (int i=0; i<H; i++) {
            cos[i] = Math.cos(2*Math.PI*i/N);
            sin[i] = Math.sin(2*Math.PI*i/N);
        }
    }

    // Radix-2 complex FFT. Inverse normalization is folded into overlap-add.
    private void transform(boolean inverse) {
        for (int i=0; i<N; i++) {
            int j = Integer.reverse(i) >>> 22;
            if (j <= i) continue;
            double t = re[i]; re[i] = re[j]; re[j] = t;
            t = im[i]; im[i] = im[j]; im[j] = t;
        }
        for (int half=1; half<N; half*=2) {
            for (int base=0; base<N; base+=2*half) {
                for (int k=0; k<half; k++) {
                    int a=base+k, b=a+half, t=k*H/half;
                    double c=cos[t], s=inverse ? sin[t] : -sin[t];
                    double x=c*re[b]-s*im[b], y=c*im[b]+s*re[b];
                    re[b]=re[a]-x; im[b]=im[a]-y;
                    re[a]+=x; im[a]+=y;
                }
            }
        }
    }

    // Estimate one gain across neighboring frequencies. A single noisy bin
    // should not switch on and off independently and create a metallic chirp.
    private static double band(double[] bins, int k) {
        int left = Math.max(0,k-1), right = Math.min(H,k+1);
        return (bins[Math.max(0,k-2)] + 4*bins[left] + 6*bins[k]
            + 4*bins[right] + bins[Math.min(H,k+2)]) / 16;
    }

    public float[] process(float[] input, BooleanSupplier cancelled) {
        if (input.length % 2 != 0 || input.length > 12*32000*2) throw new IllegalArgumentException();
        int frames=input.length/2;
        float[] output=new float[input.length];
        double[] floor=new double[H+1];
        // Estimate a per-frequency floor from the lower envelope of 160 ms
        // averages. Exclude padded edges and digital silence from calibration.
        double[] block=new double[H+1];
        double[] ambience=new double[H+1];
        double[] localPower=new double[H+1];
        java.util.Arrays.fill(floor, Double.POSITIVE_INFINITY);
        java.util.Arrays.fill(history, 1.0);
        int used=0;
        for (int pass=0; pass<2; pass++) {
            if (pass==1 && Double.isFinite(floor[0])) {
                // Continuous voiced harmonics can span every calibration block.
                // Bound narrow peaks by nearby noise before estimating suppression.
                for (int k=0; k<=H; k++) {
                    double nearby = 0;
                    for (int offset=4; offset<=8; offset++) {
                        nearby += floor[Math.abs(k-offset)] + floor[H-Math.abs(H-k-offset)];
                    }
                    block[k] = Math.min(floor[k], 2*nearby/10);
                }
                floor = block;
            }
            for (int start=-H; start<frames; start+=H) {
                if (cancelled.getAsBoolean()) throw new CancellationException();
                if (pass==1) {
                    // A centered voice cancels in L-R. Track the changing stereo
                    // background even during words, without a gate or added delay.
                    for (int i=0; i<N; i++) {
                        int f=start+i;
                        re[i]=f<0 || f>=frames ? 0 : (input[2*f]-input[2*f+1])*0.5*window[i];
                        im[i]=0;
                    }
                    transform(false);
                    for (int k=0; k<=H; k++) {
                        double side=re[k]*re[k]+im[k]*im[k];
                        ambience[k]+=0.35*(side-ambience[k]);
                    }
                }
                for (int i=0; i<N; i++) {
                    int f=start+i;
                    re[i]=f<0 || f>=frames ? 0 : (input[2*f]+input[2*f+1])*0.5*window[i];
                    im[i]=0;
                }
                transform(false);
                double total=0;
                for (int k=0; k<=H; k++) total+=power[k]=re[k]*re[k]+im[k]*im[k];
                if (pass==0) {
                    if (start<0 || start+N>frames || total<0.001) continue;
                    for (int k=0; k<=H; k++) block[k]+=power[k];
                    if (++used==10) {
                        for (int k=0; k<=H; k++) {
                            floor[k]=Math.min(floor[k], block[k]/used);
                            block[k]=0;
                        }
                        used=0;
                    }
                    continue;
                }
                for (int k=0; k<=H; k++) {
                    // The previous frame contributes to noise decisions, but
                    // onsets use the current power immediately to preserve consonants.
                    double current = band(power,k);
                    localPower[k] += 0.45*(current-localPower[k]);
                    double p = Math.max(current,localPower[k]);
                    double noise = Double.isFinite(floor[k]) ? Math.min(band(floor,k),total*0.0015) : 0;
                    double side = band(ambience,k);
                    double excess = Math.max(0.0,side-0.25*p);
                    // Do not count the same stereo noise twice. Bound reduction
                    // so quiet sounds fade naturally instead of dropping out.
                    // Strong vowels should not mask nearby quiet consonants.
                    double masking = 0.000024 / (1 + 6*Math.max(0, presence[k]));
                    double estimate = Math.max(2.8*noise,1.1*excess) + total*masking;
                    double ratio = p/(p+estimate+1e-15);
                    double target = 0.22 + 0.78*ratio*ratio;
                    history[k] += (target-history[k])*(target>history[k] ? 0.88 : 0.28);
                    gain[k]=history[k];
                }
                for (int k=0; k<=H; k++) {
                    double hz=k*32000.0/N;
                    double smooth=band(gain,k);
                    // Only brighten detail that survived the noise estimate.
                    double tone = 1 + presence[k]*(presence[k]>0 ? smooth*smooth : 1);
                    double g=smooth*tone*hz*hz/denominator[k];
                    re[k]*=g; im[k]*=g;
                    if (k>0 && k<H) { re[N-k]=re[k]; im[N-k]=-im[k]; }
                }
                transform(true);
                for (int i=0; i<N; i++) {
                    int f=start+i;
                    if (f<0 || f>=frames) continue;
                    float mid=(float)(re[i]*window[i]/N);
                    output[2*f]+=mid;
                    output[2*f+1]+=mid;
                }
            }
        }
        // Preserve some stereo ambience, reducing off-centre noise in dialogue.
        for (int i=0; i<input.length; i+=2) {
            float side=0.08f*(input[i]-input[i+1]);
            output[i]=limit(output[i]+side);
            output[i+1]=limit(output[i+1]-side);
        }
        return output;
    }
    private static float limit(float x) {
        if (Math.abs(x)<=0.78f) return x;
        return (float)Math.copySign(0.78+0.12*Math.tanh((Math.abs(x)-0.78)/0.12),x);
    }
}

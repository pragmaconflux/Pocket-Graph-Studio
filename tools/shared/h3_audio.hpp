#pragma once
#include <algorithm>
#include <cstdint>
#include <cmath>

namespace streamcore {
// One channel of the 2x transposed convolution. Destination index zero
// corresponds to phase "start" in the full signal, including worker splits.
inline void upsample_span(float* dst, const float* x, const float* taps,
                          int64_t n, int64_t start, int64_t stop) {
    const auto limit = std::min(stop, 2*(n-3));
    int64_t j = start;
    while (j < stop) {
        if (j >= 6 && !(j & 1)) {
            for (; j+1 < limit; j+=2) {
                const auto* p = x+j/2;
                float even=0, odd=0;
                for (int k=0; k<6; ++k) {
                    even += taps[k*2+1]*p[2-k];
                    odd  += taps[k*2]*p[3-k];
                }
                dst[j-start] = 2*even;
                dst[j-start+1] = 2*odd;
            }
        }
        if (j == stop) break;
        float sum = 0;
        for (int k=int((j+5)&1); k<12; k+=2)
            sum += taps[k]*x[std::clamp<int64_t>((j+5-k)/2,0,n-1)];
        dst[j-start] = 2*sum;
        ++j;
    }
}

// BigVGAN 2x anti-alias filters. Samples for each channel are contiguous.
// Partition destination samples, so worker boundaries need no overlap buffers.
template<bool Up>
inline void audio_fir(float* dst, const float* src, const float* taps,
                      int64_t n, int64_t channels, int worker, int workers) {
    const int64_t m = Up ? 2*n : n/2;
    const int64_t end = m*channels*(worker+1)/workers;
    for (int64_t off = m*channels*worker/workers; off < end;) {
        const int64_t c = off/m;
        const float* x = src+c*n;
        float* y = dst+c*m;
        const int64_t stop = std::min(m,end-c*m);
        int64_t j = off-c*m;
        if constexpr (Up) {
            upsample_span(y+j, x, taps, n, j, stop);
        } else {
            const auto limit = std::min(stop, (n-5)/2);
            while (j < stop) {
                if (j >= 3) {
                    for (; j < limit; ++j) {
                        const auto* p = x + 2*j-5;
                        float s = 0;
                        for (int k=0; k<12; ++k) s += taps[k]*p[k];
                        y[j] = s;
                    }
                }
                if (j == stop) break;
                float sum = 0;
                for (int k=0; k<12; ++k)
                    sum += taps[k]*x[std::clamp<int64_t>(2*j+k-5,0,n-1)];
                y[j++] = sum;
            }
        }
        off = c*m+stop;
    }
}

// BigVGAN SnakeBeta between two 12-tap filters. Process one small window
// per worker. The two six-sample margins supply the downsampling filter
// across block and worker boundaries. Only the actual signal ends replicate.
// The GGML graph supplies exp(alpha) and exp(beta)+eps for each channel.
inline void snake_fir(float* dst, const float* src, const float* up, const float* down,
                      const float* alpha, const float* denominator, int64_t n, int64_t channels,
                      int worker, int workers) {
    constexpr int64_t block = 512;
    alignas(64) float scratch[2*block+12];
    const int64_t end = n*channels*(worker+1)/workers;
    for (int64_t off = n*channels*worker/workers; off < end;) {
        const int64_t c = off/n;
        const auto* x = src+c*n;
        const int64_t stop = std::min(n, end-c*n);
        const float a = alpha[c], d = denominator[c];
        for (int64_t j=off-c*n; j<stop; j+=block) {
            const int64_t len = std::min(block, stop-j);
            const int64_t origin = 2*j-6;
            const int64_t lo = std::max<int64_t>(0, origin);
            const int64_t hi = std::min<int64_t>(2*n, 2*(j+len)+6);
            const int64_t left = lo-origin;
            const int64_t right = hi-origin;
            upsample_span(scratch+left,x,up,n,lo,hi);
            for (int64_t i=left; i<right; ++i) {
                const float value = scratch[i];
                const float sine = std::sin(value*a);
                scratch[i] = value + (sine*sine)/d;
            }
            std::fill_n(scratch,left,scratch[left]);
            std::fill(scratch+right,scratch+2*len+12,scratch[right-1]);
            auto* out = dst+c*n+j;
            for (int64_t t=0; t<len; ++t) {
                float s = 0;
                for (int k=0; k<12; ++k) s += down[k]*scratch[2*t+1+k];
                out[t] = s;
            }
        }
        off = c*n+stop;
    }
}
}

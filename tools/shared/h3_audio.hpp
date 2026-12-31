#pragma once
#include <algorithm>
#include <cstdint>

namespace streamcore {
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
        for (int64_t j = off-c*m; j < stop; ++j) {
            float sum = 0;
            if constexpr (Up) {
                // Five replicated samples then a 15-sample crop on each end.
                // Only six of the twelve taps see nonzero inputs at each phase.
                for (int k=int((j+5)&1); k<12; k+=2)
                    sum += taps[k]*x[std::clamp<int64_t>((j+5-k)/2,0,n-1)];
                y[j] = 2*sum;
            } else {
                // Replicate five on the left and six on the right, stride two.
                for (int k=0; k<12; ++k)
                    sum += taps[k]*x[std::clamp<int64_t>(2*j+k-5,0,n-1)];
                y[j] = sum;
            }
        }
        off = c*m+stop;
    }
}
}

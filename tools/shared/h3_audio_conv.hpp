#pragma once
#include <algorithm>
#include <cstdint>

namespace streamcore {
// FastH3's last BigVGAN stage has eight feature channels. Keep both
// the learned weights and source samples in float. Calculate adjacent
// outputs together instead of packing the whole signal as half im2col.
inline bool audio_conv_shape(int64_t samples, int64_t in, int64_t out,
                             int kernel, int stride, int padding, int dilation) {
    if (samples < 1 || samples > INT32_MAX || in != 8 || stride != 1 ||
        (dilation != 1 && dilation != 3 && dilation != 5) ||
        (kernel != 3 && kernel != 7 && kernel != 11) ||
        padding != (kernel - 1) * dilation / 2) return false;
    return out == 8 || (out == 1 && kernel == 7 && dilation == 1);
}

// Layout [time,channel], weights [tap,input,output]. Each worker owns
// disjoint output samples. Only the true signal edges receive zero padding.
inline void audio_conv_eight(float* dst, const float* src, const float* weights,
                             int64_t samples, int64_t outputs, int kernel,
                             int dilation, int worker, int workers) {
    constexpr int64_t block = 128;
    const int64_t blocks = (samples + block - 1) / block;
    const int64_t first = outputs * blocks * worker / workers;
    const int64_t last = outputs * blocks * (worker + 1) / workers;
    const int pad = (kernel - 1) * dilation / 2;
    alignas(64) float values[block];
    for (int64_t b = first; b < last; ++b) {
        const int64_t out = b / blocks;
        const int64_t start = b % blocks * block;
        const int64_t count = std::min(block, samples - start);
        std::fill_n(values, count, 0.f);
        for (int c = 0; c < 8; ++c) {
            const float* x = src + c * samples;
            const float* taps = weights + (out * 8 + c) * kernel;
            for (int k = 0; k < kernel; ++k) {
                const int64_t offset = start + k * dilation - pad;
                const int64_t lo = std::max<int64_t>(0, -offset);
                const int64_t hi = std::min(count, samples - offset);
                const float w = taps[k];
                for (int64_t i = lo; i < hi; ++i) values[i] += x[offset+i] * w;
            }
        }
        std::copy_n(values, count, dst + out * samples + start);
    }
}
} // namespace streamcore

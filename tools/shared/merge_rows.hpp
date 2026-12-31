#pragma once
#include <algorithm>
#include <cstdint>
#include <vector>

namespace streamcore {
// Rectangular non-wrapping tiles only. The caller owns separate contiguous
// source and destination tensors and supplies the decoder's exact blend curve.
template<class Curve>
bool merge_video_rows(const float* tile, float* frame, int64_t planes,
                      int64_t w, int64_t h, int64_t fw, int64_t fh,
                      int x, int y, int overlap_x, int overlap_y,
                      int skip_x, int skip_y, Curve curve) {
    if (!tile || !frame || tile == frame || fw <= 0 || fh <= 0 || planes <= 0 ||
        w <= 0 || h <= 0 || x < 0 || y < 0 ||
        x > fw - w || y > fh - h || skip_x < 0 || skip_x >= w ||
        skip_y < 0 || skip_y >= h || overlap_x < 0 || overlap_y < 0) return false;
    const bool mix = overlap_x > 0 || overlap_y > 0;
    auto weights = [&](int64_t n, int64_t full, int start, int overlap, int skip) {
        std::vector<float> axis(static_cast<size_t>(n), 1.f);
        if (overlap > 0) {
            for (int64_t i = skip; i < n; ++i) {
                const float left = start > 0 ? (i - skip) / float(overlap) : 1.f;
                const float right = start < full - n ? (n - i) / float(overlap) : 1.f;
                axis[i] = curve(std::min(std::min(left, right), 1.f));
            }
        }
        return axis;
    };
    const auto wx = weights(w, fw, x, overlap_x, skip_x);
    const auto wy = weights(h, fh, y, overlap_y, skip_y);
    for (int64_t p = 0; p < planes; ++p) {
        for (int64_t j = skip_y; j < h; ++j) {
            const float* src = tile + (p * h + j) * w;
            float* dst = frame + (p * fh + j + y) * fw + x;
            if (!mix) {
                std::copy(src + skip_x, src + w, dst + skip_x);
                continue;
            }
            // Keep the original product and addition order even at the edges.
            const float row = wy[j];
            for (int64_t i = skip_x; i < w; ++i)
                dst[i] = dst[i] + src[i] * row * wx[i];
        }
    }
    return true;
}
}

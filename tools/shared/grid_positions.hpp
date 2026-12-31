#pragma once
#include <algorithm>
#include <cassert>
#include <cstdint>
#include <utility>
#include <vector>

// Include after model/common/rope.hpp. Each axis has the same dimension
// and theta within a given model. Reuse the upstream rotation calculation
// for each coordinate, then assemble the dense table in token order.
namespace streamcore {
using GridShape = std::pair<int64_t, int64_t>;

inline std::vector<float> moss_positions(const std::vector<GridShape>& grids, int64_t text,
                                         int64_t head_dim, bool references) {
    assert(head_dim > 0 && head_dim % 8 == 0 && text >= 0);
    assert(references ? text == 0 : grids.size() == 1);
    size_t tokens = size_t(text);
    for (auto [w, h] : grids) tokens += size_t(w) * h;
    std::vector<float> table(tokens * 2 * head_dim);
    auto dst = table.begin();
    for (size_t r = 0; r < grids.size(); ++r) {
        const auto [w, h] = grids[r];
        // Zero, the image label or text token indices, centered rows and columns.
        std::vector<float> pos{0.f};
        if (references) pos.push_back(float(r + 1));
        else for (int64_t i = 1; i <= text; ++i) pos.push_back(float(i));
        const size_t row = pos.size();
        for (int64_t i = 0; i < h; ++i) pos.push_back(float(i) - float(h - 1) / 2.f);
        const size_t col = pos.size();
        for (int64_t i = 0; i < w; ++i) pos.push_back(float(i) - float(w - 1) / 2.f);
        const auto axes = Rope::rope(pos, int(head_dim / 4), 10000.f);
        auto axis = [&](size_t i) { dst = std::copy(axes[i].begin(), axes[i].end(), dst); };
        for (int64_t y = 0; y < h; ++y) {
            for (int64_t x = 0; x < w; ++x) {
                axis(references ? 1 : 0);
                axis(size_t(text));
                axis(row + y);
                axis(col + x);
            }
        }
        for (int64_t i = 0; i < text; ++i) {
            axis(0);
            axis(i);
            axis(0);
            axis(0);
        }
    }
    assert(dst == table.end());
    return table;
}

inline std::vector<float> h3_decode_positions(int64_t width, int64_t height, int64_t frames,
                                               int64_t patch_t, bool spatial, int64_t padded) {
    constexpr float two_pi = 6.28318530717958647692f;
    std::vector<float> pos{0.f};
    if (!spatial) {
        for (int64_t t = 0; t < frames; ++t)
            pos.push_back((2.f * (patch_t == 1 ? 0.5f / 7.f : (t + 0.5f) / frames) - 1.f) * two_pi);
    }
    const size_t row = pos.size();
    for (int64_t h = 0; h < height; ++h)
        pos.push_back((2.f * ((h + 0.5f) / height) - 1.f) * two_pi);
    const size_t col = pos.size();
    for (int64_t w = 0; w < width; ++w)
        pos.push_back((2.f * ((w + 0.5f) / width) - 1.f) * two_pi);
    const auto axes = Rope::rope(pos, 16, 100.f);
    const int64_t pairs = spatial ? 16 : 24;
    assert(padded >= pairs);
    std::vector<float> table((size_t(width) * height * frames + 5) * 4 * padded);
    auto dst = table.begin();
    auto axis = [&](size_t i) { dst = std::copy(axes[i].begin(), axes[i].end(), dst); };
    auto token = [&](size_t t, size_t y, size_t x) {
        if (!spatial) axis(t);
        axis(y);
        axis(x);
        // Padding uses positive zeros. The original five trailing tokens
        // use actual rotations at zero (including sine's negative zero).
        for (int64_t j = pairs; j < padded; ++j) {
            dst[0] = dst[3] = 1.f;
            dst += 4;
        }
    };
    for (int64_t t = 0; t < frames; ++t)
        for (int64_t y = 0; y < height; ++y)
            for (int64_t x = 0; x < width; ++x)
                token(1 + t, row + y, col + x);
    for (int i = 0; i < 5; ++i) token(0, 0, 0);
    assert(dst == table.end());
    return table;
}
}

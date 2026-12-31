#pragma once
#include <cstdint>

namespace streamcore {
// Opt-in spatial tiling for the H3 video decoder. Keep the stock
// 16x16 area ceiling. Changing the attention window may change pixels.
struct VideoTile { int x, y; };
constexpr VideoTile fit_video_tile(int64_t width, int64_t height) {
    // FastH3 long clips use even latent dimensions (32-pixel source
    // alignment, 16x spatial compression). A side of 16 or less already
    // fits into one stock tile. Other requests keep their old layout.
    if (width <= 16 || height <= 16 || width > 32 || height > 32 ||
        width % 2 || height % 2 || width * height > 24 * 24) return {16, 16};
    const int side = static_cast<int>(width < height ? width : height);
    const int strip = (16 * 16) / side;
    return width <= height ? VideoTile{side, strip} : VideoTile{strip, side};
}
}

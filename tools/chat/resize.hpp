#pragma once

#include <algorithm>
#include <cstddef>
#include <cstdint>
#if defined(__aarch64__)
#include <arm_neon.h>
#endif

// Use PortraitResize's exact integer tables, including the centre crop and
// rounding. The caller owns the RGB24 input and the strided RGBA8888 bitmap.
namespace pocket_resize {
constexpr int max_edge = 1344;

inline bool valid_axis(const int32_t* taps, int size, int count) {
    if (!taps || size < 1 || count < size || count > max_edge) return false;
    for (int i = 0; i < count; ++i, taps += 8) {
        int sum = 0;
        for (int k = 0; k < 4; ++k) {
            if (taps[k] < 0 || taps[k] >= size ||
                (k && (taps[k] < taps[k-1] || taps[k] > taps[k-1] + 1)) ||
                taps[k+4] < -256 || taps[k+4] > 256) return false;
            sum += taps[k+4];
        }
        if (sum != 256) return false;
    }
    return true;
}

inline uint8_t mix(int a, int b, int c, int d, const int32_t* t) {
    const int v = (a*t[4] + b*t[5] + c*t[6] + d*t[7] + 128) >> 8;
    return static_cast<uint8_t>(std::clamp(v, std::min(b,c), std::max(b,c)));
}

#if defined(__aarch64__)
inline uint8x8_t vertical8(uint8x8_t a, uint8x8_t b, uint8x8_t c, uint8x8_t d, const int32_t* t) {
    // Widen before multiplying. A single product can exceed signed 16 bits.
    const auto aa = vreinterpretq_s16_u16(vmovl_u8(a));
    const auto bb = vreinterpretq_s16_u16(vmovl_u8(b));
    const auto cc = vreinterpretq_s16_u16(vmovl_u8(c));
    const auto dd = vreinterpretq_s16_u16(vmovl_u8(d));
    auto lo = vmull_n_s16(vget_low_s16(aa), t[4]);
    auto hi = vmull_high_n_s16(aa, t[4]);
    lo = vmlal_n_s16(lo, vget_low_s16(bb), t[5]);
    hi = vmlal_high_n_s16(hi, bb, t[5]);
    lo = vmlal_n_s16(lo, vget_low_s16(cc), t[6]);
    hi = vmlal_high_n_s16(hi, cc, t[6]);
    lo = vmlal_n_s16(lo, vget_low_s16(dd), t[7]);
    hi = vmlal_high_n_s16(hi, dd, t[7]);
    // Rounded shift and saturation are equivalent to Kotlin's +128, shr 8
    // and neighbour clamp. All neighbour bounds lie within 0..255.
    return vqmovn_u16(vcombine_u16(vqrshrun_n_s32(lo, 8), vqrshrun_n_s32(hi, 8)));
}
#endif

inline bool scale(const uint8_t* rgb, int sw, int sh, uint8_t* dest, size_t stride,
                  int width, int height, const int32_t* x, const int32_t* y) {
    if (!rgb || !dest || !valid_axis(x, sw, width) || !valid_axis(y, sh, height) ||
        stride < static_cast<size_t>(width)*4 || stride > SIZE_MAX / height) return false;
    // At most four consecutive source rows are live. The row tags must
    // start empty on every frame, even when the same bitmap is reused.
    alignas(64) uint8_t rows[4][max_edge*4];
    int cached[4] = {-1, -1, -1, -1};
    auto row = [&](int r) -> const uint8_t* {
        auto* out = rows[r & 3];
        if (cached[r & 3] != r) {
            const auto* src = rgb + r*sw*3;
            for (int i = 0; i < width; ++i) {
                const auto* t = x + i*8;
                const auto* a = src + 3*t[0];
                const auto* b = src + 3*t[1];
                const auto* c = src + 3*t[2];
                const auto* d = src + 3*t[3];
                for (int j = 0; j < 3; ++j)
                    out[4*i+j] = mix(a[j], b[j], c[j], d[j], t);
                out[4*i+3] = 255;
            }
            cached[r & 3] = r;
        }
        return out;
    };
    for (int r = 0; r < height; ++r) {
        const auto* t = y + r*8;
        const auto* a = row(t[0]);
        const auto* b = row(t[1]);
        const auto* c = row(t[2]);
        const auto* d = row(t[3]);
        auto* out = dest + r*stride;
        int i = 0;
#if defined(__aarch64__)
        for (; i + 16 <= width*4; i += 16) {
            const auto va = vld1q_u8(a+i), vb = vld1q_u8(b+i);
            const auto vc = vld1q_u8(c+i), vd = vld1q_u8(d+i);
            const auto lo = vertical8(vget_low_u8(va), vget_low_u8(vb), vget_low_u8(vc), vget_low_u8(vd), t);
            const auto hi = vertical8(vget_high_u8(va), vget_high_u8(vb), vget_high_u8(vc), vget_high_u8(vd), t);
            const auto v = vcombine_u8(lo, hi);
            vst1q_u8(out+i, vmaxq_u8(vminq_u8(vb, vc), vminq_u8(v, vmaxq_u8(vb, vc))));
        }
#endif
        for (; i < width*4; ++i) out[i] = mix(a[i], b[i], c[i], d[i], t);
    }
    return true;
}
} // namespace pocket_resize

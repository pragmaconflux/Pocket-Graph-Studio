// Host adapter for h3_audio_stage_check.py. Never linked into Studio.
#include "shared/h3_audio.hpp"
#include "shared/h3_audio_conv.hpp"

#ifdef _WIN32
#define HOST_API extern "C" __declspec(dllexport)
#else
#define HOST_API extern "C" __attribute__((visibility("default")))
#endif

HOST_API int pg_stage_convolve(float* y, const float* x, const float* w,
                               int n, int out, int k, int d) {
    if (!streamcore::audio_conv_shape(n, 8, out, k, 1, (k-1)*d/2, d)) return 0;
    for (int i=0; i<5; ++i)
        streamcore::audio_conv_eight(y, x, w, n, out, k, d, i, 5);
    return 1;
}

HOST_API void pg_stage_activate(float* y, const float* x, const float* up, const float* down,
                               const float* alpha, const float* denominator, int n) {
    for (int i=0; i<5; ++i)
        streamcore::snake_fir(y, x, up, down, alpha, denominator, n, 8, i, 5);
}

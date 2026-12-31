#pragma once
#include <cstdint>
#include <cstddef>

// H3 rotates the first 96 channels of each 128-wide head. Form two full
// 64-wide halves. Each gets 48 rotating channels and 16 identity channels.
// This lets the split-half accelerator kernel interleave the rotated pairs
// itself, avoiding a scalar transpose for every query and key. The final
// 32 channels are permuted in the same way for Q and K. Values are untouched.
namespace streamcore {
template<class Runner>
ggml_tensor* h3_rope_halves(Runner* runner, ggml_tensor* x, ggml_tensor* weight,
                           ggml_tensor* theta, int64_t rot, float eps) {
    constexpr int64_t width = 128, lanes = 48, tail = 16;
    auto flat = [](const ggml_tensor* t) {
        return t && t->type == GGML_TYPE_F32 && ggml_is_contiguous(t);
    };
    if (!runner || !runner->backend || sd_backend_is_cpu(runner->backend) ||
        rot != 2 * lanes || !flat(x) || !flat(weight) || !flat(theta) ||
        x->ne[0] != width || x->ne[1] < 1 || x->ne[2] < 1 || x->ne[3] != 1 ||
        x->ne[1] > INT32_MAX / width / x->ne[2] ||
        ggml_nelements(weight) != width || theta->ne[0] != 2 || theta->ne[1] != 2 ||
        theta->ne[2] != width / 2 || theta->ne[3] != x->ne[2]) return nullptr;
    auto* c = runner->ggml_ctx;
    auto pack = [&](ggml_tensor* t, int64_t rows) -> ggml_tensor* {
        constexpr size_t word = sizeof(float);
        auto* a = ggml_view_3d(c, t, lanes, 2, rows, lanes * word, width * word, 0);
        auto* b = ggml_view_3d(c, t, tail, 2, rows, tail * word, width * word, 2 * lanes * word);
        auto* joined = ggml_concat(c, a, b, 0);
        return ggml_backend_supports_op(runner->backend, joined) ? joined : nullptr;
    };
    auto* rows = pack(x, x->ne[1] * x->ne[2]);
    auto* weights = pack(weight, 1);
    if (!rows || !weights) return nullptr;
    auto* input = ggml_reshape_4d(c, rows, width, x->ne[1], x->ne[2], 1);
    auto* norm = ggml_reshape_1d(c, weights, width);
    auto* out = ggml_qknorm_rope_half(c, input, norm, theta, eps);
    return ggml_backend_supports_op(runner->backend, out) ? out : nullptr;
}
} // namespace streamcore

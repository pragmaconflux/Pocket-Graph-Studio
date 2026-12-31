#pragma once
#include <cstdint>
#include <cstddef>

// Opt-in H3 transformer experiment. Two adjacent spans can use the accelerator's
// two-range operations. The final pair normally covers the audio and video
// tokens. Never change their order, modulation rows or floating point types.
namespace streamcore {
template<class Runner, class Spans>
ggml_tensor* h3_modulation(Runner* runner, ggml_tensor* x, ggml_tensor* branch,
                           ggml_tensor* projection, const Spans& spans,
                           int64_t dim, int parameter) {
    auto flat = [](const ggml_tensor* t) {
        return t && t->type == GGML_TYPE_F32 && t->ne[2] == 1 && t->ne[3] == 1 &&
               ggml_is_contiguous(t);
    };
    if (!runner || !runner->backend || sd_backend_is_cpu(runner->backend) ||
        !flat(x) || !flat(projection) || spans.empty() || dim <= 0 || dim > INT32_MAX / 18 ||
        dim % 32 || x->ne[0] != dim || x->ne[1] > INT32_MAX || projection->ne[0] != dim * 6 * 3 ||
        projection->ne[1] < 1 || projection->ne[1] > INT32_MAX ||
        (branch && (!flat(branch) || !ggml_are_same_shape(x, branch)))) return nullptr;
    if (branch ? (parameter != 2 && parameter != 5) : (parameter != 0 && parameter != 3))
        return nullptr;
    int64_t pos = 0;
    for (const auto& s : spans) {
        if (s.start != pos || s.end <= pos || s.end > x->ne[1] || s.modulation_row < 0 ||
            s.modulation_row >= 3 * projection->ne[1]) return nullptr;
        pos = s.end;
    }
    if (pos != x->ne[1]) return nullptr;

    auto* c = runner->ggml_ctx;
    ggml_tensor* out = nullptr;
    for (size_t i = 0; i < spans.size();) {
        const bool pair = (spans.size() - i) % 2 == 0;
        const auto& first = spans[i];
        const int64_t count = spans[i + (pair ? 1 : 0)].end - first.start;
        const int64_t split = first.end - first.start;
        auto tokens = [&](ggml_tensor* t) {
            if (count == x->ne[1]) return t;
            return ggml_view_2d(c, t, dim, count, t->nb[1], first.start * t->nb[1]);
        };
        auto coefficient = [&](bool second, int index) -> ggml_tensor* {
            if (second && !pair) return nullptr;
            const int64_t row = spans[i + (second ? 1 : 0)].modulation_row;
            return ggml_view_1d(c, projection, dim, (row * 6 + index) * dim * sizeof(float));
        };
        ggml_tensor* part;
        if (branch) {
            part = ggml_gated_residual(c, tokens(x), tokens(branch),
                                       coefficient(false, parameter), split, coefficient(true, parameter));
        } else {
            part = ggml_modulate(c, tokens(x), coefficient(false, parameter + 1),
                                 coefficient(false, parameter), split,
                                 coefficient(true, parameter + 1), coefficient(true, parameter));
        }
        if (!ggml_backend_supports_op(runner->backend, part)) return nullptr;
        out = out ? ggml_concat(c, out, part, 1) : part;
        i += pair ? 2 : 1;
    }
    return out;
}
}  // namespace streamcore

#pragma once

namespace streamcore {
// H3's V arrives in packed [128,42,tokens,1] order. Scale each value in
// float in that layout, then convert the permuted view directly to half.
// This removes one full float buffer while retaining scale-before-cast.
template<class Context, class Backend>
ggml_tensor* h3_scaled_values(Context* ctx, Backend backend, ggml_tensor* v,
                             int64_t heads, int64_t tokens, float factor) {
    if (!backend || sd_backend_is_cpu(backend) || factor != 1.f/128.f ||
        heads != 42 || tokens < 1 || !v || v->type != GGML_TYPE_F32 ||
        v->ne[0] != 128 || v->ne[1] != heads || v->ne[2] != tokens ||
        v->ne[3] != 1 || !ggml_is_contiguous(v)) return nullptr;
    auto* scaled = ggml_ext_scale(ctx, v, factor, false);
    if (!ggml_backend_supports_op(backend, scaled)) return nullptr;
    auto* view = ggml_permute(ctx, scaled, 0, 2, 1, 3);
    auto* packed = ggml_cast(ctx, view, GGML_TYPE_F16);
    if (!ggml_backend_supports_op(backend, packed)) return nullptr;
    return ggml_reshape_3d(ctx, packed, 128, tokens, heads);
}
} // namespace streamcore

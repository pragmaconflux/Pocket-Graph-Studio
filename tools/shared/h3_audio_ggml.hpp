#pragma once
#include "h3_audio.hpp"
#include <cstdlib>
#include "model/vae/ltx_audio_vae.hpp"

namespace streamcore {
template<bool Up>
inline void audio_kernel(ggml_tensor* dst, int ith, int nth, void*) {
    const auto* x = dst->src[0];
    const auto* taps = dst->src[1];
    audio_fir<Up>(static_cast<float*>(dst->data), static_cast<const float*>(x->data),
                  static_cast<const float*>(taps->data), x->ne[0], x->ne[1], ith, nth);
}

struct AudioActivation : LTXV::Activation1D {
    using LTXV::Activation1D::Activation1D;

    ggml_tensor* forward(GGMLRunnerContext* ctx, ggml_tensor* x) {
        auto* up = params.at("upsample.filter");
        auto* down = params.at("downsample.lowpass.filter");
        const char* enabled = std::getenv("PG_H3_AUDIO_F32");
        if (!enabled || enabled[0]!='1' || !sd_backend_is_cpu(ctx->backend) ||
            x->ne[0]<=0 || x->ne[2]!=1 || x->ne[3]!=1 || !ggml_is_contiguous(x) ||
            up_ratio!=2 || down_ratio!=2 || ggml_nelements(up)!=12 || ggml_nelements(down)!=12 ||
            !ggml_is_contiguous(up) || !ggml_is_contiguous(down) ||
            x->type!=GGML_TYPE_F32 || up->type!=GGML_TYPE_F32 || down->type!=GGML_TYPE_F32)
            return LTXV::Activation1D::forward(ctx,x);

        ggml_tensor* inputs[] = {x,up};
        auto* expanded = ggml_custom_4d(ctx->ggml_ctx, GGML_TYPE_F32, 2*x->ne[0], x->ne[1], 1, 1,
                                       inputs, 2, audio_kernel<true>, GGML_N_TASKS_MAX, nullptr);
        auto act = std::dynamic_pointer_cast<LTXV::SnakeBeta1D>(blocks.at("act"));
        ggml_tensor* reduced[] = {act->forward(ctx,expanded),down};
        return ggml_custom_4d(ctx->ggml_ctx, GGML_TYPE_F32, x->ne[0], x->ne[1], 1, 1,
                              reduced, 2, audio_kernel<false>, GGML_N_TASKS_MAX, nullptr);
    }
};
}

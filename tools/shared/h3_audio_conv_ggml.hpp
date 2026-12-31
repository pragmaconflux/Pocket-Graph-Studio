#pragma once
#include "h3_audio_conv.hpp"
#include "model/vae/ltx_audio_vae.hpp"
#include <cstdlib>

namespace streamcore {
template<int Dilation>
inline void audio_conv_kernel(ggml_tensor* dst, int ith, int nth, void*) {
    const auto* x = dst->src[0];
    const auto* w = dst->src[1];
    audio_conv_eight(static_cast<float*>(dst->data), static_cast<const float*>(x->data),
                     static_cast<const float*>(w->data), x->ne[0], w->ne[2],
                     static_cast<int>(w->ne[0]), Dilation, ith, nth);
}

// Keep the pinned model's weight initialization, bias and fallback graph.
// This path is opt-in and restricted to the final mono stage of each channel.
struct AudioConv : LTXV::Conv1D {
    using LTXV::Conv1D::Conv1D;
    ggml_tensor* forward(GGMLRunnerContext* ctx, ggml_tensor* x) {
        auto* w = params.at("weight");
        const char* enabled = std::getenv("PG_H3_CONV_F32");
        if (!enabled || enabled[0]!='1' || !std::getenv("PG_H3_AUDIO_F32") ||
            !sd_backend_is_cpu(ctx->backend) || x->type!=GGML_TYPE_F32 ||
            w->type!=GGML_TYPE_F32 || !ggml_is_contiguous(x) || !ggml_is_contiguous(w) ||
            !audio_conv_shape(x->ne[0],in_channels,out_channels,kernel_size,stride,padding,dilation) ||
            x->ne[1]!=in_channels || x->ne[2]!=1 || x->ne[3]!=1 ||
            w->ne[0]!=kernel_size || w->ne[1]!=in_channels || w->ne[2]!=out_channels || w->ne[3]!=1)
            return LTXV::Conv1D::forward(ctx,x);

        if (out_channels==1) {
            static const bool once=[] { LOG_INFO("PG_H3_CONV_F32 output"); return true; }();
            (void) once;
        } else {
            static const bool once=[] { LOG_INFO("PG_H3_CONV_F32 residual"); return true; }();
            (void) once;
        }
        auto* g = ctx->ggml_ctx;
        ggml_tensor* inputs[] = {x,w};
        auto kernel = dilation==1 ? audio_conv_kernel<1> :
                      dilation==3 ? audio_conv_kernel<3> : audio_conv_kernel<5>;
        auto* y = ggml_custom_4d(g, GGML_TYPE_F32, x->ne[0], out_channels, 1, 1,
                                 inputs, 2, kernel, GGML_N_TASKS_MAX, nullptr);
        if (bias) {
            auto* b = ggml_reshape_4d(g, params.at("bias"), 1, out_channels, 1, 1);
            y = ggml_add_inplace(g, y, b);
        }
        return y;
    }
};
} // namespace streamcore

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

inline void snake_kernel(ggml_tensor* dst, int ith, int nth, void*) {
    auto data = [dst](int i) { return static_cast<const float*>(dst->src[i]->data); };
    snake_fir(static_cast<float*>(dst->data), data(0), data(1), data(2), data(3), data(4),
              dst->ne[0], dst->ne[1], ith, nth);
}

// Use the original parameter initialization and graph fallback. Reading the
// two learned vectors here avoids get_param_tensors(), which renames weights.
struct AudioSnake : LTXV::SnakeBeta1D {
    using LTXV::SnakeBeta1D::SnakeBeta1D;
    ggml_tensor* alpha() const { return params.at("alpha"); }
    ggml_tensor* beta() const { return params.at("beta"); }
};

struct AudioActivation : LTXV::Activation1D {
    explicit AudioActivation(int64_t channels) : LTXV::Activation1D(channels) {
        blocks["act"] = std::make_shared<AudioSnake>(channels);
    }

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

        static const bool noted = [] { LOG_INFO("PG_H3_FIR selected"); return true; }();
        (void)noted;
        auto act = std::static_pointer_cast<AudioSnake>(blocks.at("act"));
        auto vector_ok = [x](const ggml_tensor* t) {
            return t->type == GGML_TYPE_F32 && t->ne[0] == x->ne[1] &&
                   ggml_nelements(t) == x->ne[1] && ggml_is_contiguous(t);
        };
        if (act->channels == x->ne[1] && vector_ok(act->alpha()) && vector_ok(act->beta()) &&
            !std::getenv("PG_H3_SPLIT_ACT")) {
            static const bool tiled = [] { LOG_INFO("PG_H3_SNAKE tiled"); return true; }();
            (void)tiled;
            auto* g = ctx->ggml_ctx;
            auto* alpha = ggml_exp(g, act->alpha());
            auto* beta = ggml_exp(g, act->beta());
            auto* epsilon = ggml_ext_scale(g, ggml_ext_ones(g, 1, 1, 1, 1), act->eps);
            ggml_tensor* sources[] = {x, up, down, alpha, ggml_add(g, beta, epsilon)};
            return ggml_custom_4d(g, GGML_TYPE_F32, x->ne[0], x->ne[1], 1, 1,
                                  sources, 5, snake_kernel, GGML_N_TASKS_MAX, nullptr);
        }
        ggml_tensor* inputs[] = {x,up};
        auto* expanded = ggml_custom_4d(ctx->ggml_ctx, GGML_TYPE_F32, 2*x->ne[0], x->ne[1], 1, 1,
                                       inputs, 2, audio_kernel<true>, GGML_N_TASKS_MAX, nullptr);
        ggml_tensor* reduced[] = {act->forward(ctx,expanded),down};
        return ggml_custom_4d(ctx->ggml_ctx, GGML_TYPE_F32, x->ne[0], x->ne[1], 1, 1,
                              reduced, 2, audio_kernel<false>, GGML_N_TASKS_MAX, nullptr);
    }
};
}

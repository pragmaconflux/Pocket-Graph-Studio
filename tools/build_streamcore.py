"""Build the Android overlay from the verified local Studio guidance build and NDK r29."""
import argparse, hashlib, json, os, re, shutil, subprocess, zipfile
from pathlib import Path
from stream_package import check_engine

root = Path(__file__).resolve().parents[1]
ap = argparse.ArgumentParser(description=__doc__)
ap.add_argument("--cache", type=Path, default=Path(os.environ["LOCALAPPDATA"]) / "PocketGraph")
ap.add_argument("--install", action="store_true")
args = ap.parse_args()
cache = args.cache.resolve()
base = cache / "studio094/guidance"
build = cache / "pg35/native"
ndk = cache / "pg34/android-ndk-r29/toolchains/llvm/prebuilt/windows-x86_64/bin"
out = root / "build/stream-native"
out.mkdir(parents=True, exist_ok=True)
commands = json.loads((build / "compile_commands.json").read_text())
def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()

def require(check, message):
    if not check:
        raise RuntimeError(message)

require(sha(base/"engine.zip") == "3390faa586fda9be6eb2bff8f6aa5c049338a1cb74c7e8fa614133a6c12c8938", "Wrong baseline engine")
require(sha(base/"libstable-diffusion.a") == "8d8adef66a317eef251271069501d9d9b6a164c36b699b5b569f59b1afe4820f", "Wrong Studio library")

def compile_unit(name, transform):
    item, = [i for i in commands if Path(i["file"]).name == name]
    source = Path(item["file"])
    dest = out/name
    obj = out/(name+".o")
    code = transform(source.read_text(encoding="utf8"))
    if name in ("model_builders.cpp", "diffusion_engine.cpp", "video.cpp"):
        code = replace(code, '#include "model/diffusion/minimax_h3.hpp"', '#include "pg_h3_dit.hpp"')
    dest.write_text('#include "streamcore.hpp"\n' + code, encoding="utf8")
    flags = item["command"].split(" -o ")[0]
    require(str(ndk/"clang++.exe").lower() in flags.lower(), "Wrong compiler")
    subprocess.run(flags + f' -I"{source.parent}" -I"{root}/tools/shared" -o "{obj}" -c "{dest}"',
                   cwd=out, check=True)
    return obj

def replace(s, old, new):
    require(s.count(old) == 1, "Unexpected native source at " + old[:55])
    return s.replace(old,new)

def image_queue(s):
    src = cache / "pg35/cpp/3rdparty/stable-diffusion.cpp/src/pipeline/image.cpp"
    require(sha(src) == "95f3d24663edc55c533f9608500e893e7edf921be491e7a2ec19956c6d2db763", "Unexpected image pipeline")
    s = replace(s, "const ConditionerParams& cp) {\n        const nm::CondCacheConfig",
                "const ConditionerParams& cp, int slot = 0) {\n        const nm::CondCacheConfig")
    s = replace(s, "auto cond                        = nm_learned_condition(sd, sd_img_gen_params, condition_params);",
                "auto cond = nm_learned_condition(sd, sd_img_gen_params, condition_params, 1);")
    s = replace(s, "                uncond                           = nm_learned_condition(sd, sd_img_gen_params, condition_params);",
                "                uncond = nm_learned_condition(sd, sd_img_gen_params, condition_params, 2);")
    s = replace(s, "        SDCondition cond = cache->get_or_compute(\n            cfg, cacheable ? nm::cond_key",
                "        const auto key = cacheable ? nm::cond_key")
    s = replace(s, """                      : std::string(), cacheable,
            [&]() { return sd->cond_stage_model->get_learned_condition(sd->n_threads, cp); },""",
                """                      : std::string();
        bool queued_hit = false;
        SDCondition cond = cache->get_or_compute(cfg, key, cacheable, [&]() -> SDCondition {
            namespace mq = streamcore::moss_queue;
            std::string file;
            if (slot && cacheable && cfg.enabled && sd->version == VERSION_MOSS_IMAGE &&
                nm_encoder_loras(sd, p).empty() && !std::getenv("PG_SUBTRACT"))
                file = mq::slot(pgstudio::path("plan"));
            if (file.empty()) return sd->cond_stage_model->get_learned_condition(sd->n_threads, cp);
            if (slot == 2) file += ".negative";
            const auto id = std::hash<std::string>{}(key);
            const auto cap = std::min(cfg.max_bytes / 2, mq::limit);
            {
                SDCondition saved;
                queued_hit = mq::load(file, id, cap, [&](auto shape) {
                    saved.c_crossattn = sd::Tensor<float>::zeros(std::move(shape));
                    return saved.c_crossattn.data();
                });
                if (queued_hit) return saved;
            }
            auto fresh = sd->cond_stage_model->get_learned_condition(sd->n_threads, cp);
            const auto& t = fresh.c_crossattn;
            if (!t.empty() && nm_condition_bytes(fresh) == t.numel() * sizeof(float) &&
                mq::save(file, id, t.shape(), t.data(), nm_condition_bytes(fresh), cap))
                LOG_INFO("MOSS queued text staged, slot %d", slot);
            return fresh;
        },""")
    s = replace(s, 'result == nm::CondCache<SDCondition>::Result::HIT    ? "hit, encoder skipped"',
                'queued_hit ? "hit, queued encoder skipped" : result == nm::CondCache<SDCondition>::Result::HIT ? "hit, encoder skipped"')
    return '#include "moss_queue.hpp"\n' + s

def runner(s):
    s = replace(s, "    int preloads        = 0;", """    int preloads = 0, ahead = 0;
    const int depth = streamcore::depth();
    streamcore::Worker reusable;""")
    s = replace(s, "auto prefetch_requests = memory_requests(measurement.buffers, new_cache_bytes);",
                """auto prefetch_requests = streamcore::prefetch_requests(depth, last, [&] {
            return memory_requests(measurement.buffers, new_cache_bytes);
        });""")
    s = replace(s, """        const bool preload = !last && !prefetch_requests.empty() && weights.can_preload_next(index) &&
                             weights.reserve_next(index, prefetch_requests.front());""", """        size_t target = index;
        bool preload = false;
        if (depth != 0 && !last && !prefetch_requests.empty()) {
            if (weights.can_preload_next(index)) {
                preload = weights.reserve_next(index, prefetch_requests.front());
            } else if (depth == 2 && index + 2 < plan.segments.size() &&
                       !weights.params(index + 1).empty() && !weights.params(index + 2).empty() &&
                       weights.can_preload_next(index + 1) &&
                       manager->inspect_compute_backend_params(weights.params(index + 1)).missing_bytes == 0 &&
                       fits(prefetch_requests, weights.params(index + 2))) {
                // Only reach past a resident segment when it needs no eviction. Never
                // speculate across empty groups or reserve two overlapping transfers.
                target = index + 1;
                preload = weights.reserve_next(target, prefetch_requests.front());
            }
        }""")
    s = replace(s, "            std::thread worker([&] {", "            auto compute = [&] {")
    s = replace(s, """            });
            weights.preload_next(index);
            const int64_t load_end = ggml_time_us();
            worker.join();
            ++preloads;""", """            };
            std::thread legacy;
            if (depth < 0) legacy = std::thread(compute);
            else reusable.start(compute);
            const bool loaded = weights.preload_next(target);
            const int64_t load_end = ggml_time_us();
            if (depth < 0) legacy.join();
            else reusable.wait();
            if (target != index) {
                // Keep the storage reclaimable during the intervening segment.
                weights.release_preloaded();
                if (loaded) ++ahead;
            }
            if (loaded) ++preloads;""")
    return replace(s, '        LOG_INFO("%s streamed step', '''        if (depth >= 0) LOG_INFO("PG_STREAM depth=%d ahead=%d", depth, ahead);
        LOG_INFO("%s streamed step''')

def video(s):
    # Cache before attaching frame-specific latents. A vision encoder can read
    # the changing keyframe during conditioning and must never use this path.
    s = replace(s, """        embeds.cond              = sd->cond_stage_model->get_learned_condition(sd->n_threads,
                                                                               condition_params);""", """
        static streamcore::PromptCache<Conditioner, SDCondition> pg_prompt;
        auto pg_model = std::dynamic_pointer_cast<LLMEmbedder>(sd->cond_stage_model);
        const bool pg_text = std::getenv("PG_REPEAT_TEXT") && !std::getenv("PG_NO_REPEAT_TEXT") &&
            sd_version_is_minimax_h3(sd->version) && pg_model && pg_model->llm &&
            !pg_model->llm->enable_vision && latents.minimax_presentation_refs.empty() &&
            !request.use_uncond && !request.use_high_noise_uncond;
        if (pg_text && pg_prompt.lookup(sd->cond_stage_model, condition_params.text,
                                       request.clip_skip, embeds.cond)) {
            if (std::getenv("PG_CHECK_REPEAT_TEXT")) {
                // Instrumentation only. Compare BEFORE per-frame inputs are attached.
                const auto began = ggml_time_ms();
                auto reference = sd->cond_stage_model->get_learned_condition(sd->n_threads, condition_params);
                auto same = [](const auto& a, const auto& b) {
                    return a.shape() == b.shape() && a.numel() == b.numel() &&
                        (a.empty() || std::memcmp(a.data(), b.data(), a.numel() * sizeof(*a.data())) == 0);
                };
                // H3 without vision uses text states and token tags. The video path
                // sets the vector, concat and position inputs below for every part.
                if (!same(reference.c_crossattn, embeds.cond.c_crossattn) ||
                    !same(reference.c_token_types, embeds.cond.c_token_types) ||
                    !reference.extra_c_crossattns.empty() || !embeds.cond.extra_c_crossattns.empty()) {
                    LOG_ERROR("PG_PROMPT_CHECK mismatch");
                    embeds.cond = std::move(reference);
                } else {
                    LOG_INFO("PG_PROMPT_CHECK equal %d ms", int(ggml_time_ms() - began));
                }
            }
            LOG_INFO("PG_REPEAT_TEXT hit");
        } else {
            embeds.cond = sd->cond_stage_model->get_learned_condition(sd->n_threads, condition_params);
            if (pg_text && !embeds.cond.c_crossattn.empty() &&
                embeds.cond.c_crossattn.numel() <= 4194304) {
                pg_prompt.store(sd->cond_stage_model, condition_params.text, request.clip_skip, embeds.cond);
            }
        }""")
    # Only a single-pass H3 replay may bypass conditioning. Keep all packed
    # layout checks before decoding and the original generation path otherwise.
    s = replace(s, "        ImageGenerationEmbeds embeds = prepare_video_generation_embeds(sd,", """
        const bool pg_decode_only = std::getenv("PG_AV_READ") &&
            sd_version_is_minimax_h3(sd->version) && !latent_upscale_enabled &&
            plan.high_noise_sample_steps == 0 && latents.init_latent.dim() <= 5;
        if (std::getenv("PG_AV_READ") && !pg_decode_only) return false;
        ImageGenerationEmbeds embeds = pg_decode_only ? ImageGenerationEmbeds{} : prepare_video_generation_embeds(sd,""")
    # Reuse the exact projection constants from the pinned native source.
    header = (cache / "pg35/cpp/3rdparty/stable-diffusion.cpp/src/runtime/latent-preview.h").read_text()
    constants = header[header.index("const float minimax_latent_rgb_proj"):header.index("const float ltxav_latent_rgb_proj")]
    s = "namespace draft_rgb {\n" + constants + "\n}\n" + s
    s = replace(s, "        sd::Tensor<float> vid = sd->decode_first_stage(video_latent, true);", """        if (std::getenv("PG_AV_DRAFT") && sd_version_is_minimax_h3(sd->version)) {
            const int w = video_latent.shape()[0], h = video_latent.shape()[1], ticks = video_latent.shape()[2];
            const int width = request.width, height = request.height, frames = request.frames;
            if (video_latent.shape()[3] != 24 || w <= 0 || h <= 0 || ticks <= 0 ||
                width <= 0 || height <= 0 || frames <= 0 || w > width || h > height ||
                ticks > frames || width > 2048 || height > 2048 || frames > 243 ||
                int64_t(width) * height * frames > (128LL << 20)) return nullptr;
            auto grid = streamcore::project(video_latent.data(), size_t(w)*h*ticks,
                draft_rgb::minimax_latent_rgb_proj, draft_rgb::minimax_latent_rgb_bias);
            auto images = static_cast<sd_image_t*>(calloc(frames, sizeof(sd_image_t)));
            if (!images) return nullptr;
            for (int i = 0; i < frames; ++i) {
                auto rgb = static_cast<uint8_t*>(malloc(size_t(w)*h*3));
                if (!rgb || sd->get_cancel_flag() == SD_CANCEL_ALL) {
                    free(rgb);
                    for (int j = 0; j < i; ++j) free(images[j].data);
                    free(images);
                    return nullptr;
                }
                streamcore::draft_grid(grid.data(), w, h, ticks, rgb, frames, i);
                images[i] = {uint32_t(w), uint32_t(h), 3, rgb};
            }
            if (num_frames_out) *num_frames_out = frames;
            LOG_INFO("PG_AV_DRAFT projected %dx%dx%d", w, h, ticks);
            return images;
        }
        sd::Tensor<float> vid = sd->decode_first_stage(video_latent, true);""")
    s = replace(s, "        sd::Tensor<float> final_latent = sd->sample(sd->diffusion_model,", """        const bool cacheable = sd_version_is_minimax_h3(sd->version) && !latent_upscale_enabled &&
                               plan.high_noise_sample_steps == 0 && x_t.dim() <= 5;
        if (!cacheable && (std::getenv("PG_AV_READ") || std::getenv("PG_AV_DRAFT"))) return false;
        const char* replay = cacheable ? std::getenv("PG_AV_READ") : nullptr;
        const char* store = cacheable ? std::getenv("PG_AV_WRITE") : nullptr;
        streamcore::Layout layout;
        layout.count = x_t.numel();
        layout.width = request.width;
        layout.height = request.height;
        layout.frames = request.frames;
        layout.seed = request.seed;
        layout.audio = latents.audio_length;
        for (int i = 0; cacheable && i < x_t.dim(); ++i) layout.shape[i] = x_t.shape()[i];
        sd::Tensor<float> final_latent;
        if (replay) {
            final_latent = sd::Tensor<float>(x_t.shape());
            if (!streamcore::load(replay, layout, final_latent.data())) {
                LOG_ERROR("PG_AV_REJECT");
                return false;
            }
            LOG_INFO("PG_AV_REPLAY conditioning_skipped");
        } else {
        final_latent = sd->sample(sd->diffusion_model,""")
    return replace(s, """        int64_t sampling_end = ggml_time_ms();
        if (final_latent.empty()) {""", """            if (store && !final_latent.empty() && final_latent.shape() == x_t.shape() &&
                sd->get_cancel_flag() != SD_CANCEL_ALL &&
                streamcore::save(store, layout, final_latent.data())) LOG_INFO("PG_AV_SAVED");
        }
        int64_t sampling_end = ggml_time_ms();
        if (final_latent.empty()) {""")

def gate(code, projection, split, block):
    # Preserve the exact gate-first SiLU(x) * value ordering. Use the native
    # packed kernel only where the runtime accepts the full row and VTCM cost.
    return replace(code, split, f"""auto* pg_pair = {projection}->forward(ctx, x);
            if (std::getenv("PG_H3_PACKED_GATE") && !sd_backend_is_cpu(ctx->backend) &&
                pg_pair->type == GGML_TYPE_F32 && ggml_is_contiguous(pg_pair) && pg_pair->ne[0]%64 == 0) {{
                auto* fused = ggml_swiglu(ctx->ggml_ctx, pg_pair);
                if (ggml_backend_supports_op(ctx->backend, fused)) {{
                    static const bool noted = [] {{ LOG_INFO("PG_H3_GATE {block}"); return true; }}();
                    (void)noted;
                    return {block}->forward(ctx, fused);
                }}
            }}
            {split.replace(projection+'->forward(ctx, x)', 'pg_pair')}""")

def prepare_dit():
    pipeline = next(Path(c["file"]).parent for c in commands if Path(c["file"]).name == "model_builders.cpp")
    header = pipeline.parent / "model/diffusion/minimax_h3.hpp"
    require(sha(header) == "1d83507932ff26bc237d4601249fab26caea4da8e85a1991d619776631a751e9", "Unexpected H3 transformer")
    code = gate(header.read_text(encoding="utf8"), "fc1",
                "auto uv  = ggml_ext_chunk(ctx->ggml_ctx, fc1->forward(ctx, x), 2, 0);", "fc2")
    code = replace(code, "namespace MiniMaxH3 {", '#include "h3_modulation.hpp"\n\nnamespace MiniMaxH3 {')
    code = replace(code, '#include "h3_modulation.hpp"', '#include "h3_modulation.hpp"\n#include "h3_rope.hpp"')
    marker = "        ggml_tensor* try_forward_rope_partial("
    code = replace(code, marker, """        ggml_tensor* try_halves(GGMLRunnerContext* ctx, ggml_tensor* x, ggml_tensor* theta, int64_t rot_dim) {
            auto* w = params["weight"];
            if (ctx->weight_adapter) {
                w = ctx->weight_adapter->patch_weight(ctx->ggml_ctx, ctx->backend, w, prefix + "weight");
            }
            return streamcore::h3_rope_halves(ctx, x, w, theta, rot_dim, eps);
        }

""" + marker)
    code = replace(code, """                auto q_rope = q_norm->try_forward_rope_partial(ctx, q, pe, rot_dim);
                auto k_rope = q_rope != nullptr ? k_norm->try_forward_rope_partial(ctx, k, pe, rot_dim) : nullptr;""",
        """                ggml_tensor *q_rope = nullptr, *k_rope = nullptr;
                if (std::getenv("PG_H3_HALF_ROPE")) {
                    q_rope = q_norm->try_halves(ctx, q, pe, rot_dim);
                    if (q_rope) k_rope = k_norm->try_halves(ctx, k, pe, rot_dim);
                }
                // Q and K must use the same channel order, even on a partial fallback.
                if (q_rope && k_rope) {
                    static const bool once = [] { LOG_INFO("PG_H3_HALF_ROPE selected"); return true; }();
                    (void)once;
                } else {
                    q_rope = q_norm->try_forward_rope_partial(ctx, q, pe, rot_dim);
                    k_rope = q_rope != nullptr ? k_norm->try_forward_rope_partial(ctx, k, pe, rot_dim) : nullptr;
                }""")
    for name, branch, check, index, label in (
        ("modulate_segments", "nullptr", "expand == 6 && modalities == 3 && scale_index == shift_index + 1",
         "shift_index", "affine"),
        ("gated_residual_segments", "update", "true", "gate_index", "residual")
    ):
        marker = "static ggml_tensor* " + name + "(ggml_context* ctx,"
        code = replace(code, marker, marker + " GGMLRunnerContext* runner,")
        calls = name + "(ctx->ggml_ctx,"
        require(code.count(calls) == 2, "Unexpected H3 segment calls")
        code = code.replace(calls, calls + " ctx,")
        pos = code.index("        ggml_tensor* out = nullptr;", code.index(marker))
        code = code[:pos] + f"""        if ({check} && std::getenv("PG_H3_FUSED_MOD")) {{
            if (auto* result = streamcore::h3_modulation(runner, x, {branch}, projection, segments, hidden_size, {index})) {{
                static const bool noted = [] {{ LOG_INFO("PG_H3_MOD {label}"); return true; }}();
                (void)noted;
                return result;
            }}
        }}
""" + code[pos:]
    # The text-only FastH3 refiner runs before joint attention and has no
    # timestep input. Reuse its exact tensor only during the same runner.
    code = '#include "moss_projection.hpp"\n' + code
    code = replace(code, "    struct MiniMaxH3Runner : public DiffusionModelRunner {",
                   """    struct MiniMaxH3Runner : public DiffusionModelRunner {
        streamcore::H3Refiner pg_refiner;""")
    code = replace(code, "            auto runner_ctx = get_context();\n            auto output     = model.forward(&runner_ctx,",
                   "            auto output     = model.forward(&runner_ctx,")
    code = replace(code, "            auto context       = make_input(context_tensor);",
                   """            auto runner_ctx = get_context();
            constexpr auto slot = "pg.h3.refiner";
            const auto* flag = std::getenv("PG_H3_REFINE");
            const bool requested = flag && std::strcmp(flag, "1") == 0;
            const bool eligible = requested && !runner_ctx.weight_adapter && condition_videos.empty() &&
                condition_audios.empty() && reference_blocks.empty() && keyframe_indices.empty() &&
                config.audio_latent_channels == 32 && config.video_latent_channels == 24 &&
                config.text_dim == 5120 && config.hidden_size == 5376 && config.token_refiner_num_layers == 2 &&
                pg_refiner.accepts(context_tensor.data(), context_tensor.numel(), context_tensor.shape(),
                                   video_input_cache.shape()[0], video_input_cache.shape()[1]);
            auto* cached = eligible ? runner_ctx.load_cache_tensor(slot) : nullptr;
            ggml_tensor* context = nullptr;
            if (cached && cached->type == GGML_TYPE_F32 && cached->ne[0] == config.hidden_size &&
                cached->ne[1] == context_tensor.shape()[1] && cached->ne[2] == 1 && cached->ne[3] == 1) {
                // refine_context in model.forward already accepts a projected prompt.
                context = cached;
                LOG_INFO("PG_H3_REFINE reused");
            } else {
                context = make_input(context_tensor);
                if (eligible && !cached) {
                    context = model.refine_context(&runner_ctx, context);
                    if (context->type == GGML_TYPE_F32 && context->ne[0] == config.hidden_size &&
                        context->ne[1] == context_tensor.shape()[1] && context->ne[2] == 1 && context->ne[3] == 1) {
                        runner_ctx.persist_cache_tensor(slot, context);
                        LOG_INFO("PG_H3_REFINE staged");
                    }
                } else if (requested) {
                    LOG_INFO("PG_H3_REFINE bypass");
                }
            }""")
    (out/"pg_h3_dit.hpp").write_text(code, encoding="utf8")

def h3_decoder(s):
    # Overlay the local headers without modifying the shared source tree.
    pipeline = next(Path(c["file"]).parent for c in commands if Path(c["file"]).name == "model_builders.cpp")
    audio = pipeline.parent / "model/vae/minimax_h3_audio_vae.hpp"
    require(sha(audio) == "7f1767d384e242fab7b5ee678876e18cee6c2fff2b2d1de501bc2dc848016c9c", "Unexpected H3 audio decoder")
    vocoder = audio.read_text(encoding="utf8")
    require(vocoder.count("LTXV::Activation1D") == 6, "Unexpected H3 activation layout")
    vocoder = vocoder.replace("LTXV::Activation1D", "streamcore::AudioActivation")
    start = vocoder.index("    struct AudioAMPBlock")
    end = vocoder.index("    struct AudioVAE :", start)
    stage = vocoder[start:end]
    require(stage.count("LTXV::Conv1D>") == 8, "Unexpected BigVGAN convolutions")
    stage = stage.replace("LTXV::Conv1D>", "streamcore::AudioConv>")
    vocoder = vocoder[:start] + stage + vocoder[end:]
    (out/"pg_h3_audio.hpp").write_text('#include "h3_audio_ggml.hpp"\n#include "h3_audio_conv_ggml.hpp"\n' + vocoder, encoding="utf8")
    s = replace(s, '#include "model/vae/minimax_h3_audio_vae.hpp"', '#include "pg_h3_audio.hpp"')
    require(sha(pipeline.parent / "runtime/tiling.cpp") == "8be9601d735e4ff80baf248538ce8a9682a8c8b24c3949039b34b162b0a2cf1d",
            "Unexpected spatial tile and overlap implementation")
    header = pipeline.parent / "model/vae/minimax_h3_vae.hpp"
    require(sha(header) == "d27ae5f87b8b18a32db9fd3236ac6f0d6577080ccb27e2a8f48eaca587533fd0", "Unexpected H3 decoder")
    old = """GGML_ASSERT(plan.tiles.size() == static_cast<size_t>(num_chunks));
            auto result = process_vae_temporal_tiles(input, plan,"""
    new = """GGML_ASSERT(plan.tiles.size() == static_cast<size_t>(num_chunks));
            auto result = streamcore::decode_h3(input, plan, frames_per_chunk, frame_pre_padding, frame_overlap,"""
    code = replace(header.read_text(encoding="utf8"), old, new)
    code = '#include "h3_tiles.hpp"\n' + code
    code = replace(code, "            constexpr int64_t tokens_per_chunk  = 5;", """
            if (std::getenv("PG_H3_FIT_TILES") && !circular_x && !circular_y &&
                tiling.rel_size_x == 0 && tiling.rel_size_y == 0) {
                auto tile = streamcore::fit_video_tile(input.shape()[0], input.shape()[1]);
                if (tile.x * tile.y < 256) {
                    tiling.tile_size_x = tile.x;
                    tiling.tile_size_y = tile.y;
                    LOG_INFO("PG_H3_FIT_TILES selected %dx%d", tile.x, tile.y);
                }
            }
            constexpr int64_t tokens_per_chunk  = 5;""")
    code = replace(code, "            sd::Tensor<float> overlap;\n", "")
    code = replace(code, "frame_overlap, [&](const sd::Tensor<float>& chunk, const VAETemporalTile& tile) {",
                   "frame_overlap, [&](const sd::Tensor<float>& chunk) {")
    code = replace(code, "                int64_t first_end = std::min<int64_t>(frames_per_chunk, decoded.shape()[2]);",
                   """                return decoded;
            }, [&](const sd::Tensor<float>& decoded, const VAETemporalTile& tile, sd::Tensor<float>& overlap) {
                int64_t first_end = std::min<int64_t>(frames_per_chunk, decoded.shape()[2]);""")
    code = gate(code, "w1", "auto gate = ggml_ext_chunk(ctx->ggml_ctx, w1->forward(ctx, x), 2, 0);", "w2")
    code = replace(code, "    sd::Tensor<float> rope_cache;", """    sd::Tensor<float> rope_cache;
        streamcore::PositionKey<5> pg_rope_key;""")
    code = replace(code, """                rope_cache = build_rope(input.shape()[0],
                                        input.shape()[1],
                                        input.shape()[2]);""", """                const auto& dims = input.shape();
                pg_rope_key.ensure(rope_cache, {dims[0], dims[1], dims[2], config.patch_size_t,
                                             int64_t(config.vit_decoder_2d)}, [&] {
                    return build_rope(dims[0], dims[1], dims[2]);
                });""")
    code = replace(code, "first   = blend_temporal(overlap, first, frame_overlap);",
                   """if (!streamcore::blend_h3(overlap, first, frame_overlap))
                        first = blend_temporal(overlap, first, frame_overlap);""")
    moss = pipeline.parent / "model/diffusion/moss_image.hpp"
    require(sha(moss) == "b98b85aae2c6c3921815cae137a86fa7e7ee3ff1c4e8c4a1397560bdc62ede8d", "Unexpected MOSS runner")
    image = replace(moss.read_text(encoding="utf8"), "struct MOSSImageRunner : public DiffusionModelRunner {",
                    """struct MOSSImageRunner : public DiffusionModelRunner {
        streamcore::PositionKey<4> pg_position_key;
        streamcore::MossPromptKeys pg_projection;""")
    # The MOSS text stack precedes the timestep and joint attention. Opt-in
    # only. Persist its output in the runner's own segmented graph cache.
    image = '#include "moss_projection.hpp"\n#include <cstdlib>\n' + image
    image = replace(image, "ggml_tensor* time0 = nullptr) {",
                    "ggml_tensor* time0 = nullptr, bool keep_projection = false) {")
    first = image.index('            text              = linear("text_embedder.proj", text);')
    last = image.index('            time      = linear("time_embedding.2"', first)
    original = image[first:last]
    image = image[:first] + """            // The stock negative prompt skips layer 22 in the joint stack, after
            // the text-only projection. Keep both inputs and results independent.
            const auto slot = skip.empty() ? "pg.moss.positive" : "pg.moss.negative";
            auto cached_text = keep_projection ? ctx->load_cache_tensor(slot) : nullptr;
            if (cached_text && cached_text->type == GGML_TYPE_F32 &&
                cached_text->ne[0] == config.dim && cached_text->ne[1] == text->ne[1] &&
                cached_text->ne[2] == 1 && cached_text->ne[3] == 1) {
                text = cached_text;
                LOG_INFO("PG_MOSS_PROJECTION reused");
            } else {
""" + "".join("    " + line for line in original.splitlines(keepends=True)) + """
                if (keep_projection && !cached_text && text->type == GGML_TYPE_F32) {
                    ctx->persist_cache_tensor(slot, text);
                    LOG_INFO("PG_MOSS_PROJECTION stage queued");
                } else if (keep_projection) {
                    LOG_INFO("PG_MOSS_PROJECTION stage unsupported");
                }
            }
""" + image[last:]
    image = replace(image, "                ggml_build_forward_expand(gf, model.forward(&ctx, x, time, text, pe, skip, refs, ref_pe, time0));",
                    """                const char* enable = std::getenv("PG_MOSS_PROJECTION");
                const bool negative = skip.size() == 1 && skip.front() == 22;
                const bool stock = config.dim == 3072 && config.text_dim == 4096 && config.head_dim == 128;
                const bool keep_projection = enable && std::strcmp(enable, "1") == 0 &&
                    refs.empty() && (skip.empty() || negative) && stock &&
                    pg_projection.accepts(ctx.weight_adapter, negative, inputs.context->data(),
                                          inputs.context->numel(), inputs.context->shape(), w, h);
                if (enable && std::strcmp(enable, "1") == 0 && !keep_projection) {
                    const char* reason = !refs.empty() ? "reference" : !skip.empty() && !negative ? "skip" :
                        !stock ? "model" : "context";
                    LOG_INFO("PG_MOSS_PROJECTION stage %s", reason);
                }
                ggml_build_forward_expand(gf, model.forward(&ctx, x, time, text, pe, skip, refs, ref_pe, time0, keep_projection));""")
    # The two verified models use equal dimensions and theta on every axis.
    # Keep the upstream trigonometry and reuse rotations for repeated coordinates.
    require(sha(pipeline.parent/"model/common/rope.hpp") == "003973598db70760a938b95d468c58a2582ff8c9956329338d6045a97db31b27",
            "Unexpected rotary position implementation")
    rope = '#include "model/common/rope.hpp"'
    with_grid = rope + '\n#include "grid_positions.hpp"'
    image = replace(image, rope, with_grid)
    code = replace(code, rope, with_grid)
    start = image.index("                // Image tokens first")
    end = image.index("                time_data.resize(config.freq_dim)", start)
    image = image[:start] + """                // Image tokens first, then text positions.
                pg_position_key.ensure(pe_data, {w, h, nt, config.head_dim}, [&] {
                    return streamcore::moss_positions({{w, h}}, nt, config.head_dim, false);
                });
""" + image[end:]
    image = replace(image, "std::vector<std::vector<float>> rids;", "std::vector<streamcore::GridShape> ref_shapes;")
    start = image.index("                        const int64_t rh = t->ne[1]")
    end = image.index("                        set_backend_tensor_data(ref_pe,", start)
    image = image[:start] + """                        ref_shapes.emplace_back(t->ne[0], t->ne[1]);
                    }
                    if (!refs.empty()) {
                        ref_pe_data = streamcore::moss_positions(ref_shapes, 0, config.head_dim, true);
                        const auto count = static_cast<int64_t>(ref_pe_data.size()) / (2 * config.head_dim);
                        ref_pe = ggml_new_tensor_4d(compute_ctx, GGML_TYPE_F32, 2, 2, config.head_dim / 2, count);
""" + image[end:]
    start = code.index("            std::vector<std::vector<float>> ids;", code.index("sd::Tensor<float> build_rope("))
    end = code.index("                                     std::move(table));", start)
    code = code[:start] + """            constexpr int64_t padded = DecoderAttention::head_dim / 2;
            auto table = streamcore::h3_decode_positions(width, height, num_frames, config.patch_size_t,
                                                          config.vit_decoder_2d, padded);
            return sd::Tensor<float>({2, 2, padded, width * height * num_frames + 5},
""" + code[end:]
    (out/"pg_moss_image.hpp").write_text('#include "h3_decode.hpp"\n' + image, encoding="utf8")
    s = replace(s, '#include "model/diffusion/moss_image.hpp"', '#include "pg_moss_image.hpp"')
    (out/"pg_h3_vae.hpp").write_text('#include "h3_decode.hpp"\n' + code, encoding="utf8")
    return replace(s, '#include "model/vae/minimax_h3_vae.hpp"', '#include "pg_h3_vae.hpp"')

def attention_values(s):
    path = cache / "pg35/cpp/3rdparty/stable-diffusion.cpp/src/core/ggml_extend.cpp"
    require(sha(path) == "2b14231804f9682e80d1a019a0d0ad1c5b766635fc7fb49ebf62fbe3f2e3e301",
            "Unexpected attention source")
    s = replace(s, '#include "core/ggml_extend_backend.h"',
                '#include "core/ggml_extend_backend.h"\n#include "core/util.h"\n#include "h3_scaled_values.hpp"')
    control = "if (kv_scale == 1.0f && !v_old && v_strided && N == 1) {"
    s = replace(s, control, """auto* direct_v = skip_reshape && !v_old && N == 1 && !mask_in &&
                         std::getenv("PG_H3_DIRECT_V")
            ? streamcore::h3_scaled_values(ctx, backend, v_in, n_kv_head, L_k, kv_scale) : nullptr;
        if (direct_v) {
            v_in = direct_v;
        } else """ + control)
    marker = "        ggml_flash_attn_ext_set_prec(out, GGML_PREC_F32);"
    return replace(s, marker, """        if (direct_v) {
            static const bool once = [] { LOG_INFO("PG_H3_DIRECT_V selected"); return true; }();
            (void) once;
        }
""" + marker)

def spatial_merge(s):
    # The pinned tiling.cpp is verified by h3_decoder before compiling this unit.
    # Only the test runner requests this. Leave circular layouts on the original path.
    hook = """    if (!circular_x && !circular_y && plane_count >= 3 &&
        std::getenv("PG_H3_ROW_MERGE") && streamcore::merge_video_rows(
            input.data(), output->data(), plane_count, width, height, img_width, img_height,
            x, y, overlap_x, overlap_y, x_skip, y_skip, smootherstep_f32)) {
        static const bool once = [] { LOG_INFO("PG_H3_ROW_MERGE selected"); return true; }();
        (void) once;
        return;
    }
"""
    loop = "    for (int iy = y_skip; iy < height; iy++) {"
    return '#include "merge_rows.hpp"\n#include <cstdlib>\n' + replace(s, loop, hook + loop)

def sampler(_):
    # Use the same guidance overlay as the pinned archive. The scalar multiply
    # takes its lhs by value. Transfer the dead prediction instead of cloning it.
    path = base/"diffusion_engine.cpp"
    require(sha(path) == "f2e4680d818cbf47227a0e7c4fe722b04bd3eb8f04ce3732455cd01f5c082aeb", "Unexpected guidance source")
    s = replace(path.read_text(encoding="utf8"),
        "denoised = guided.pred * c_out + x * c_skip;",
        "denoised = std::move(guided.pred) * c_out + x * c_skip;")
    # Spectrum prediction needs the last tensor across calls. For normal runs
    # transfer the finished buffer only after masking, preview and progress.
    s = replace(s, """        output.pred = denoised;
        return output;
    };""", """        if (cache_runtime.spectrum_enabled) output.pred = denoised;
        else output.pred = std::move(denoised);
        return output;
    };""")
    # The final assignment after masking and preview is the only one observed.
    return replace(s, """        output.pred = denoised;
        if (needs_uncond_denoised)""", "        if (needs_uncond_denoised)")

def draft_wrapper():
    # The fixed ABI returns a list. Keep it compact and expand only at the synchronous sink.
    source = cache/"pg35/cpp/dit/DitEngine.cpp"
    require(sha(source) == "f61cdd2d28e20d6f3a51323f161f166410cd26e28db309ef7176bcdda2833ebd", "Unexpected engine wrapper")
    target = "CMakeFiles/dit_engine.dir/DitEngine.cpp.o"
    command = subprocess.check_output([cache/"pg34/bin/ninja.exe", "-C",build,"-t","commands",target],text=True).splitlines()[-1]
    flags = command.split(" -MD ")[0]
    require(str(ndk/"clang++.exe").lower() in flags.lower() and " -MD " in command, "Unexpected wrapper command")
    src = replace(source.read_text(encoding="utf8"), "  bool delivered = true;", """
  const bool compact = std::getenv("PG_AV_DRAFT") != nullptr;
  bool delivered = true;""")
    src = replace(src, "    const uint8_t *data = frame.data;", """    if (compact) {
      delivered = frame.channel == 3 && streamcore::deliver_grid(
          frame.data, frame.width, frame.height, params->width, params->height, rgb,
          [&](const uint8_t* pixels, int width, int height) {
              return on_frame(i, frame_count, pixels, width, height, user_data);
          });
      if (!delivered) ctx->last_error = "draft frame delivery stopped";
      continue;
    }
    const uint8_t *data = frame.data;""")
    dest, obj = out/"DitEngine.cpp", out/"DitEngine.cpp.o"
    dest.write_text('#include "streamcore.hpp"\n' + src, encoding="utf8")
    subprocess.run(flags + f' -I"{source.parent}" -I"{root}/tools/shared" -o "{obj}" -c "{dest}"',cwd=out, check=True)
    return target, obj

prepare_dit()
wrapper, wrapper_obj = draft_wrapper()
objects = [compile_unit("ggml_runner.cpp", runner), compile_unit("video.cpp", video),
           compile_unit("model_builders.cpp", h3_decoder), compile_unit("diffusion_engine.cpp", sampler),
           compile_unit("image.cpp", image_queue), compile_unit("tiling.cpp", spatial_merge),
           compile_unit("ggml_extend.cpp", attention_values)]
lib = out / "libstable-diffusion.a"
shutil.copyfile(base/lib.name, lib)
subprocess.run([ndk/"llvm-ar.exe","rcs",lib,*objects],check=True)
cmd = subprocess.check_output([cache/"pg34/bin/ninja.exe","-C",build,"-t","commands","lib/arm64-v8a/libdit_engine.so"],text=True).splitlines()[-1].split(" && ")[1]
cmd = replace(cmd, wrapper, f'"{wrapper_obj}"')
output = out/"libdit_engine.so"
cmd = cmd.replace("sdcpp/libstable-diffusion.a",f'"{lib}"').replace(r"lib\arm64-v8a\libdit_engine.so",f'"{output}"').replace(r"CMakeFiles\dit_engine.dir\link.d",f'"{out}/link.d"')
require(str(output) in cmd and str(lib) in cmd, "Unexpected NDK link command")
cc=[ndk/"clang.exe","--target=aarch64-linux-android28","-O3","-fPIC","-fstack-protector-strong","-D_FORTIFY_SOURCE=2"]
bridge=out/"liblabmoss.so"
subprocess.run(cc+[root/"app/src/main/java/com/abrah/nightmare/moss_bridge.c","-ldl","-pie","-Wl,-z,max-page-size=16384","-s","-o",bridge],check=True)
subprocess.run(cc+["-D_GNU_SOURCE","-c",root/"tools/shared/model_fd.c","-o",out/"model_fd.o"],check=True)
cmd,count=re.subn(r'\S+/model_fd\.c\.o',lambda m:f'"{out}/model_fd.o"',cmd)
require(count==1,"Missing shared model adapter")
subprocess.run(cmd,cwd=build,check=True)
data = output.read_bytes()
require(data[:4]==b"\x7fELF" and data[18:20]==b"\xb7\x00","Expected arm64")
check_engine(data)
def exports(path):
    lines = subprocess.check_output([ndk/"llvm-nm.exe","--dynamic","--defined-only",path],text=True)
    return {line.split()[-1] for line in lines.splitlines() if line.strip()}
require(exports(output)==exports(base/output.name), "ABI changed")
archive = out/"engine.zip"
with zipfile.ZipFile(archive,"w") as z:
    z.writestr(zipfile.ZipInfo(output.name,(2026,1,1,0,0,0)),data,compress_type=zipfile.ZIP_DEFLATED,compresslevel=7)
print("Verified arm64 ABI and engine markers",len(data),sha(archive))
if args.install:
    app = root/"app/src/main"
    pin = app/"java/com/abrah/nightmare/DitEngine.kt"
    target = app/"assets/pocket-runtime/engine.zip"
    text = pin.read_bytes().decode()
    require(sha(target) in text, "Installed runtime has unrecognized changes")
    for key,value in [("NPU_BYTES",str(archive.stat().st_size)+"L"),("NPU_FILE_BYTES",str(len(data))+"L"),("NPU_SHA256",'"'+sha(archive)+'"')]:
        text,count = re.subn(r'(private const val '+key+r' = )\S+',lambda m:m[1]+value,text)
        require(count==1,key)
    shutil.copyfile(target,out/("backup-"+sha(target)+".zip"))
    shutil.copyfile(archive,target)
    pin.write_bytes(text.encode())
    installed=app/"jniLibs/arm64-v8a"/bridge.name
    pins=root/"tools/studio-native.sha256"
    old=sha(installed)
    require(old in pins.read_text(),"Unknown shared bridge")
    shutil.copyfile(installed,out/("backup-"+old+".so"))
    shutil.copyfile(bridge,installed)
    pins.write_bytes(pins.read_bytes().replace(old.encode(),sha(bridge).encode()))

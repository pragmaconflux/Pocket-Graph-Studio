"""Build the Android overlay from the verified local Studio guidance build and NDK r29."""
import argparse, hashlib, json, os, re, shutil, subprocess, zipfile
from pathlib import Path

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
    dest.write_text('#include "streamcore.hpp"\n' + transform(source.read_text(encoding="utf8")), encoding="utf8")
    flags = item["command"].split(" -o ")[0]
    require(str(ndk/"clang++.exe").lower() in flags.lower(), "Wrong compiler")
    subprocess.run(flags + f' -I"{source.parent}" -I"{root}/tools/shared" -o "{obj}" -c "{dest}"',
                   cwd=out, check=True)
    return obj

def replace(s, old, new):
    require(s.count(old) == 1, "Unexpected native source at " + old[:55])
    return s.replace(old,new)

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

def h3_decoder(s):
    # Overlay the local headers without modifying the shared source tree.
    pipeline = next(Path(c["file"]).parent for c in commands if Path(c["file"]).name == "model_builders.cpp")
    audio = pipeline.parent / "model/vae/minimax_h3_audio_vae.hpp"
    require(sha(audio) == "7f1767d384e242fab7b5ee678876e18cee6c2fff2b2d1de501bc2dc848016c9c", "Unexpected H3 audio decoder")
    vocoder = audio.read_text(encoding="utf8")
    require(vocoder.count("LTXV::Activation1D") == 6, "Unexpected H3 activation layout")
    vocoder = vocoder.replace("LTXV::Activation1D", "streamcore::AudioActivation")
    (out/"pg_h3_audio.hpp").write_text('#include "h3_audio_ggml.hpp"\n' + vocoder, encoding="utf8")
    s = replace(s, '#include "model/vae/minimax_h3_audio_vae.hpp"', '#include "pg_h3_audio.hpp"')
    header = pipeline.parent / "model/vae/minimax_h3_vae.hpp"
    require(sha(header) == "d27ae5f87b8b18a32db9fd3236ac6f0d6577080ccb27e2a8f48eaca587533fd0", "Unexpected H3 decoder")
    old = """GGML_ASSERT(plan.tiles.size() == static_cast<size_t>(num_chunks));
            auto result = process_vae_temporal_tiles(input, plan,"""
    new = """GGML_ASSERT(plan.tiles.size() == static_cast<size_t>(num_chunks));
            auto result = streamcore::join_h3(input, plan, frames_per_chunk - frame_pre_padding, frame_overlap,"""
    code = replace(header.read_text(encoding="utf8"), old, new)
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
        streamcore::PositionKey<4> pg_position_key;""")
    image = replace(image, "                std::vector<std::vector<float>> ids;", """
                pg_position_key.ensure(pe_data, {w, h, nt, config.head_dim}, [&] {
                std::vector<std::vector<float>> ids;
                ids.reserve(static_cast<size_t>(h*w + nt));""")
    image = replace(image, "pe_data = Rope::embed_nd(ids, 1, 10000.f, std::vector<int>(4, static_cast<int>(config.head_dim / 4)));",
                    """return Rope::embed_nd(ids, 1, 10000.f, std::vector<int>(4, static_cast<int>(config.head_dim / 4)));
                });""")
    (out/"pg_moss_image.hpp").write_text('#include "h3_decode.hpp"\n' + image, encoding="utf8")
    s = replace(s, '#include "model/diffusion/moss_image.hpp"', '#include "pg_moss_image.hpp"')
    (out/"pg_h3_vae.hpp").write_text('#include "h3_decode.hpp"\n' + code, encoding="utf8")
    return replace(s, '#include "model/vae/minimax_h3_vae.hpp"', '#include "pg_h3_vae.hpp"')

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

wrapper, wrapper_obj = draft_wrapper()
objects = [compile_unit("ggml_runner.cpp", runner), compile_unit("video.cpp", video),
           compile_unit("model_builders.cpp", h3_decoder), compile_unit("diffusion_engine.cpp", sampler)]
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
for key in (b"PG_H3_AUDIO_F32", b"draft frame delivery stopped", b"PG_STREAM depth", b"PG_REPEAT_TEXT hit", b"PG_AV_REPLAY conditioning_skipped", b"PG_AV_SAVED", b"PG_CFG_FADE", b"PG_MOSS_CONTEXT_8192", b"PG_SFT4", b"PG_DENOISE4", b"NM_H3_CLIPPROJ"):
    require(key in data, "Missing "+repr(key))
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

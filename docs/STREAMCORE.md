# StreamCore: MOSS images + H3 video

## Scope and current status
- MOSS remains the primary image model. Text-to-image, image-to-image and inpainting retain the current workflow behavior and pack.
- MiniMax H3 (FastH3 and H3 Reference variants) is the sole built-in video generation family in the development branch.
- Legacy Wan, Neodragon and portrait animation graphs remain readable but are stopped before execution. No user files are deleted. Existing video assets remain usable.
- No model weights are supplied, downloaded, or converted by this change. H3 requires an authorized offline pack; the upstream community license excludes the USA, EU, UK and South Korea. See [the original license](https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE) and obtain separate authorization where required.
- This is the workflow/routing milestone, not a completed streaming engine, validated Android APK or performance claim.

## Next milestones
1. Authorized offline pack manifest with verified sizes and SHA-256, explicit consent/authorization information, atomic imports and cancellation. Preserve the offline app's removed INTERNET permission.
2. Baseline H3 on v75/v81: measure peak resident memory, decode, NPU map and storage stalls; record clip dimensions, frames, steps, temperature and audio duration. Compare identical seeds/weights.
3. Adapt selective native prefetch and buffer reuse from [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) (MIT), with upstream credit and compatibility review for the pinned engine ABI.
4. Evaluate [LightX2V](https://github.com/ModelTC/LightX2V) (Apache-2.0) double-buffered video block scheduling; avoid duplicate physical residency on mobile unified memory. Study [Strata](https://github.com/Niko1221/Strata), [DiffSynth-Studio](https://github.com/modelscope/DiffSynth-Studio), and [FastVideo](https://github.com/hao-ai-lab/FastVideo) before porting desktop patterns.
5. Validate quality against the original authorized checkpoint and test native audio/video sync. Preview decoders are optional; final export keeps the full decoder.
6. Improve MOSS image-to-image by benchmarking strength, reference guidance, masking and aspect preservation before changing defaults.

Do not infer runnable phone performance from desktop benchmarks. Preserve third-party license notices and review model-weight licenses independently before distribution.

# StreamCore on Android

This development branch adds a video panel to StudioActivity. The 0.9.8 APK does not include the panel. Model weights are separate and the Android manifest still removes network permissions. The [MiniMax H3 community license](https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE) excludes the United States, EU, UK and Republic of Korea. In excluded regions obtain separate authorization before using the weights, including for private offline use. The in-app confirmation records no identity and does not grant a license.

## Make a clip

1. Open **Menu → MiniMax H3 video**. Choose Text or First frame for FastH3. Reference subject uses the separate Ref2VA pack. **Animate** on a saved MOSS image sets it as the opening frame.
2. Confirm permission and choose a local subfolder with the files below. Either filename in each row works. Keep one copy of each file in that folder. The Android folder picker may prevent selecting the Downloads root.
3. Describe the action. Camera, speaker, dialogue and sound fields are optional. Review the structured prompt before rendering. Pasting a full structured H3 prompt bypasses the extra fields. The existing H3 formatter handles clip length.
4. Choose a frame shape close to the source to reduce cropping. Durations come from the model's frame grid and device limits. Start with 384 × 384 and 22 frames for an integration check. Use a fixed nonzero seed for comparisons.
5. Generate with the panel open or return to the canvas. Reopen the panel to stop or review. Review the picture and sound before **Save MP4**. Saving copies the exact preview without generating or encoding it again. The preview is temporary and can disappear after a restart, cache eviction or the next successful render.

## Local packs

FastH3 needs its own first row plus all four shared rows, totaling 17,527,788,344 bytes. Reference needs its three rows plus all four shared rows, totaling 20,300,801,568 bytes. Import copies complete packs separately. Keep the source folder plus enough free space for the private copy and 1 GiB of headroom. With both installed, private copies alone take about 37.83 GB. Do not put the two files named `dit.gguf` in the same folder.

| Pack | Source name from ModelCatalog | Installed name | Exact bytes |
| --- | --- | --- | ---: |
| FastH3 | `fasth3_dense_v1_euler4_q4_0.gguf` | `dit.gguf` | 11583540608 |
| Both | `minimax_h3_video_vae_Q8_0.gguf` | `vae.gguf` | 2936962688 |
| Both | `minimax_h3_audio_vae_fp32.safetensors` | `audio_vae.safetensors` | 605254808 |
| Both | `mmh3-4b-ClipProj-v3.1.safetensors` | `clipproj.safetensors` | 26256128 |
| Both | `Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf` | `llm.gguf` | 2375774112 |
| Reference | `h3_ref2va_pruned_q4_0.gguf` | `dit.gguf` | 11564180576 |
| Reference | `mmproj-Qwen_Qwen3-VL-4B-Instruct-f16.gguf` | `llm_vision.gguf` | 836180256 |
| Reference | `minimax_h3_ref2v_turbo_4step_v0.1_comfyui_bf16.safetensors` | `ref2v_turbo4.safetensors` | 1956193000 |

Include a trusted `SHA256SUMS` file for every part in that pack when available. Use one 64-digit SHA-256 hex digest, two spaces and a filename per line. Either original or short names work. The importer rejects missing, duplicate or unexpected entries. A matching manifest verifies integrity against that manifest. Trust in the source must be established separately.

Without a manifest, Studio checks byte counts, calculates SHA-256 during the copy and saves a local receipt. This cannot detect a same-size substitution present before import. **Recheck SHA-256** rereads every file against the receipt. Launch checks receipt structure and sizes to avoid reading 17–20 GB twice per generation. Failed rechecks block generation. A nonempty destination is never replaced. The stage is removed after errors and stale partial copies are cleaned on the next attempt for that pack.

## Scheduling and quality

The app reuses [Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile)'s H3 graph, weight loader, NPU budget planner, 24 fps output, full video decoder and PCM-to-AAC muxer. The shared class name WanVideoNode describes inherited infrastructure. The video job runs only h3.sample. No Wan fallback, new quantization, extra denoising shortcut or remote inference is used.

- Studio takes its existing render lock, releases other models and clears intermediate caches. The backend receives the H3 memory budget, including learned limits. Existing nominal map budgets are 2.75 GiB for v75 and 4.5 GiB for v81, with a separate 5.25 GiB long-clip case. Map budgets do not represent total system memory use.
- StreamCore chooses the existing native segment loader mode at launch. It permits next-segment prefetch when Android reports adequate headroom and low heat. Low memory or severe heat can defer launch. The battery watcher can pause sampling between steps. Critical Android heat interrupts the job. Observed pressure requests sequential loading for the next launch. A clean completion clears that hint. These thresholds need phone measurements.
- The live report samples system memory and thermal status every 2.5 seconds. Minimum available RAM is system-wide, not process RSS. Native stall time and overlapped load counts depend on the pinned binary emitting the timing lines. Missing counters remain explicitly unavailable.
- The preview uses the full clip. Studio requires audio and video and checks reported durations within 150 ms of each other and video duration against frame count. This catches gross timing errors. Inspect actual speech sync and motion on the phone.
- MOSS remains the image default. **Menu → MOSS image to image** opens a separate workflow. Choose Load Image, edit the positive prompt, then open Image to Image to choose Light edit, Balanced or Restyle. These are starting values for denoise and source blending.

## Verification

Run the host checks from the repository root using JDK 17 or later.

```sh
mkdir -p build/streamcore-check
javac -d build/streamcore-check app/src/main/java/com/abrah/nightmare/Stream*.java tools/StreamCoreCheck.java
java -Xmx32m -cp build/streamcore-check com.abrah.nightmare.StreamCoreCheck
```

The branch workflow runs those checks and selected Android unit tests. A runnable APK additionally requires the verified native dependencies in `tools/build-pocket.ps1` and `tools/pocket_runtime.py`. In particular, the pinned engine archive must match DitEngine's hash. Do not substitute a different ABI.

On authorized v75 and v81 devices, compare forced sequential and automatic runs with identical weights, prompts, seed, size and frame count. Capture elapsed time, stalls, heat, memory and both track durations. Repeat after cooling. Test stop during sampling, low storage, corrupt copies, MOSS → H3 → MOSS transitions and export after preview. No speed, memory reduction or quality parity is claimed from host tests.

## Credits

Native scheduling comes from the existing [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) integration and Nightmare's patches 050, 150 and 151. [Strata](https://github.com/Niko1221/Strata) and [LightX2V](https://github.com/ModelTC/LightX2V) are design references for staged loading and overlap. No external code or weights from those projects are included by this change.

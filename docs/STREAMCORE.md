# StreamCore on Android

StreamCore 1.0.0-rc1 is an experimental ARM64 build for Hexagon v75 and v81. Device validation is in progress. Model weights are separate and the Android manifest still removes network permissions. The [MiniMax H3 community license](https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE) excludes the United States, EU, UK and Republic of Korea. In excluded regions obtain separate authorization before using the weights, including for private offline use. The in-app confirmation records no identity and does not grant a license.

## Make a clip

1. Open **Menu → MiniMax H3 video**. Choose Text or First frame for FastH3. Reference subject uses the separate Ref2VA pack. **Animate** on a saved MOSS image sets it as the opening frame.
2. Confirm permission and choose **Use folder in place** for FastH3. Select **Internal storage → PSG → H3** or another local subfolder with the files below and approve the Android folder prompt. If access is lost, use **Reconnect FastH3 folder** and grant read access to the same directory. Studio keeps read-only handles, links and verification metadata. Leave the files there. The Reference pack still uses a private import. Either filename in each row works. Keep one copy of each file in that folder. The Android folder picker may prevent selecting the Downloads root.
3. Describe the action. Camera, speaker, dialogue and sound fields are optional. Review the structured prompt before rendering. Pasting a full structured H3 prompt bypasses the extra fields. The existing H3 formatter handles clip length.
4. For first-frame input, check the opening crop. **Keep more of the picture** suggests a better shape when one fits the chosen duration. The center crop preserves proportions. Pick a **Resolution** preset or type a width and height in multiples of 32 from 384 to 1344 pixels. Some combinations are too large for the phone. Enter the total **Video length (seconds)**, for example 10 at 960 × 544. Studio chooses the fewest supported parts, joins them and trims extra video and audio from the end. Timing is rounded to the nearest frame at 24 frames per second. Reference subject mode supports one part. **Adjust parts** lets you override the automatic choice and resets the trim. More parts extend the clip and may introduce changes in appearance at joins. For a quick test, choose **384 × 384 test clip**. Use a fixed nonzero seed for comparisons.
5. Generate with the panel open or return to the canvas. Reopen the panel to stop or review. Use the preview slider to review motion and sound. **Save to Movies** publishes the full clip in **Internal storage → Movies → PocketGraphStudio**. After saving, **Open saved movie** opens the selected clip in a player with read-only access. If you delete the movie, Studio offers to save it again once Android confirms it is gone and the temporary preview is still available. **Save MP4 as…** opens the Android picker to choose a different location. Both actions copy the exact preview without generating or encoding it again. Studio never automatically publishes drafts or tests. The preview is temporary and can disappear after a restart, cache eviction or the next successful render.

## Galaxy S26 Ultra results

### Earlier H3 renders

The [paper boat samples](../README.md#streamcore-video-samples) use the same prompt, seed and 384 × 384 settings. The table gives elapsed time on the phone. The [full CSV](samples/stream-timings.csv) includes all eight runs in recorded order. Blank cells mean a measurement was unavailable.

| Run | Output frames | Elapsed | Peak battery temperature | Lowest available memory |
| --- | ---: | ---: | ---: | ---: |
| [Sequential](samples/boat-serial.mp4) | 22 | 109.96 s | 38.6 °C | 1,440 MiB |
| Automatic | 22 | 116.13 s | 41.9 °C | 1,457 MiB |
| [Resume from 22 frames](samples/boat-parts.mp4) | 43 | 131.04 s | 43.2 °C | 1,495 MiB |
| Later motion draft | 22 | 92.19 s | 37.4 °C | 1,566 MiB |
| Replay of that draft | 22 | 28.13 s | 37.4 °C | 3,781 MiB |

Both initial runs loaded weights sequentially, so this comparison cannot establish a prefetch speedup. Replay reused previously generated motion and skipped new sampling. All 22 decoded frames matched the sequential reference. Five captured single-part files had identical compressed video and audio streams, so one represents them here. The resumed run reached Android thermal status 3. Treat these as individual observations. Render time varies with available memory, temperature and settings.

### 1.0.0-rc1 duration and recovery checks

For a 10-second request, the phone chose five parts at 960 × 544 and seven at 1152 × 640. Both [export tests](samples/duration-tests.csv) used synthetic frames and silent audio. Each MP4 contained 240 frames, 10,000 ms of video and 10,000 ms of audio, with a 0 ms start offset. These checks cover duration planning, trimming and MP4 timing. Full H3 generation at those sizes and continuous speech across joins remain unverified.

The on-device recovery test verified cancellation, retry from saved tracks and private MP4 copying. The selected local Android tests passed 301 checks across 45 suites, with two symbolic link tests skipped on Windows.

## StreamCore audio update for 1.0.0-rc1

Choose the [StreamCore audio APK](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/download/v1.0.0-rc1/Pocket-Graph-Studio-1.0.0-rc1-streamcore-audio-debug.apk) for these changes. The original video-controls APK remains available. Earlier phone results below provide baselines. The new audio decoder still needs a phone listening test.

- Automatic duration planning keeps the first sections at the selected length. It chooses the shortest supported final section that covers the remaining time, including the shared opening frame. At 640 × 1152, 10 seconds now takes six 39-frame sections and one 22-frame section. After the joins, 250 frames remain and the export keeps 240. The previous schedule generated 267 after joins. The final motion and speech can differ because the model sees a shorter ending. Manual part settings and saved older jobs keep their original schedule.
- FastH3 can reuse a repeated prompt within one render. The cache requires the same text, model instance and clip skip. It excludes vision conditioning and reference inputs. Every new starting frame is still processed. The cache lives in the backend process and closes with it. The device check compared cached text states and token tags with a fresh calculation and found them identical. Recomputing that short prompt took 3.35 seconds.
- The shorter final section keeps the chosen resolution, 24 fps, four sampling steps, model precision and the existing cooling and memory limits. A prototype that removed intermediate copies was dropped. Its 39-frame portrait run took 618.17 seconds versus 614.65 seconds in the original profiled run, and decoded video hashes differed.
- The S26 Ultra joined 39 and 22 frames of generated 384 × 384 footage into 60 frames in 245.50 seconds including 32 seconds of cooling. The 2.500-second video and 2.592-second audio track started together. Separate synthetic exports verified 240 frames and 10.000 seconds on both tracks at 960 × 544 and 1152 × 640.

The final automatic 640 × 1152 run generated 39 frames (1.625 seconds) in 530.09 seconds. It used sequential loading, with 6,021 MiB launch headroom against a 6,144 MiB prefetch threshold. Peak sampled battery temperature was 37.1 °C, versus 43.9 °C for the initial profiled run. The decoded pictures were visually similar (SSIM 0.985867) but differed. This single-section test uses neither a repeated prompt nor a shorter last section. It cannot establish an end-to-end speedup. No complete 10-second generation at native 640 × 1152 was timed on the new build.

For the debug test runner, use mode `portrait` for a 640 × 1152, 39-frame run, `shortTail` for the mixed-length fixture, or `parts` with `-e reuse check` to compare cached and recomputed prompt data. Model runs require permission confirmation. The check intentionally adds work. Mode `duration` tests the output using synthetic tracks without model inference. Use `tools/stream_report.py` on completed logs to compare timing, cooling and prompt reuse. Different launch temperatures, prompts, profiling options and resumed parts can affect timings.

### 720p portrait

Under **MiniMax H3 video**, select **Text**, **FastH3** and **Resolution → 720p portrait · 10 seconds**. The option appears on devices that support the full source length. Select another resolution to edit size and duration again.

The phone generates 243 frames at 288 × 512 in one pass, scales each frame to 720 × 1280 during encoding with **Sharper picture** enabled by default, and keeps 240 frames at 24 fps with audio. It skips the joins between sections. Upscaling preserves the portrait framing but cannot recover native 720p detail. The debug runner uses mode `portrait720` for the walking and talking test with seed 42.

On the S26 Ultra, a cold-weather run took **885.19 seconds (14 min 45 s)** to reach the preview. The battery sensor started at 7.0 °C and peaked at 30.9 °C. Android reported no thermal pressure. This is one measurement and indoor timing remains unverified. Sampling took 543.93 seconds, audio decoding 85.19 seconds, video decoding 240.53 seconds and encoding 5.67 seconds. The exported H.264 and AAC tracks each measured 10.000 seconds with zero initial offset. Saving the preview to Movies is separate.

### High precision audio (experimental)

On the ten-second 720p portrait preset, **High precision audio** enables a native H3 decoder experiment independently of Studio mic and Clearer speech. It defaults to off. The CPU path uses direct float32 convolutions for the two 12-tap resampling filters around each SnakeBeta activation. It preserves the trained filters, boundary replication, phase, length and 32 kHz output rate. The original implementation remains available for other layouts, backends and weight types. The other decoder layers retain their original precision.

Compile `tools/h3_audio_check.cpp` with C++17 and assertions enabled. Run once with asymmetric test taps and again with a raw 12-float little-endian filter file as the only argument. On the local H3 pack, all 254 resampling filters had identical coefficients. The maximum absolute error against double-precision reference calculations with those taps was 3.14e-7 or less across the test signals, including channel edges and uneven worker splits. This checks arithmetic only.

For a phone comparison, run `portrait720` with `-e speechTest original` both times. Set `-e preciseAudio false` for the baseline and `-e preciseAudio true` for the experiment. Save each result separately. Keep seed 42, scene and speech unchanged. Check the exported audio tracks for a sample difference, then compare voice texture, timing, decode time and peak memory. If hashes match, investigate fallback before interpreting the listening test.

### Studio mic

Enter a spoken line in **Scene and sound** to reveal **Studio mic**. It is off by default. Turn it on to ask H3 for close, clear speech with crisp consonants, little echo and quiet background sound. The request goes into the soundscape before generation. Your words, voice descriptions and ambient directions stay in the prompt. Plain continuation lines inherit the soundscape. Full structured prompts supply their own directions.

H3 generates sound and picture together. A change to the soundscape can affect both, even with a fixed seed. The switch does not change model weights, decoder settings or audio processing. Leave **Clearer speech** off to hear the generated sound without Studio's voice filter.

For a listening test, run the Android `portrait720` check twice using `-e speechTest original` and then `-e speechTest studio`. Both use the walking scene and seed 42 with cleanup off. Save each clip before the next run. Compare high consonants, echo, background hiss, lip sync and the picture at matched loudness. Repeat with `cleanup` (the existing default) and `both` to check the filter separately. All four exports still use AAC. The effect on generated speech needs phone validation.

### Portrait picture and speech controls

The ten-second preset also includes two export switches. The sample on the project homepage predates both changes.

- **Sharper picture** defaults to on. The resize uses four neighboring samples per axis and limits each color to the range of the two nearest neighbors to avoid halos. Turning it off restores the bilinear resize. Neither setting generates new scene detail.
- **Clearer speech** defaults to off. Turn it on for a centered speaking voice. Studio reduces rumble and low-mid buildup around 315 Hz. It brightens consonants most around 4 kHz, with less boost where the filter detects noise. Noise reduction changes smoothly across adjacent frequencies and releases gradually after a sound. The stereo image narrows. The effect applies to the entire mix, including ambience. It cannot fix pronunciation, missing words or distortion already in the voice.

A PC preview of the revised filter used the existing ten-second walking clip. With a 0.7 dB trim for the listening comparison, both MP4s measured −15.1 LUFS. Before re-encoding, the center channel gained about 3 dB at 3–6 kHz and lost 1.9 dB at 200–450 Hz including that trim. These figures describe the tonal change on one sample. The preview used decoded AAC and still needs a listening comparison with a fresh phone export.

Speech processing runs before AAC encoding on the portrait preset's 32 kHz stereo audio. It preserves the number of samples. Other rates, channel layouts and tracks longer than 12 seconds bypass the effect. The debug runner's `portrait720` test enables both controls.

With both switches enabled, the initial single-threaded resize run took 901.83 seconds on the S26 Ultra, including 21.696 seconds of encoding. Battery readings ranged from 11.2 °C at launch to a peak of 33.2 °C. Both tracks lasted 10.000 seconds with zero initial offset. The 28,274,841-byte file contains 240 frames.

The updated APK distributes resizing over four workers. The `portraitExport` check reconstructs test inputs by reducing the cached portrait test video to 288 × 512 and repeating the final frame three times. Encoding those same 243 frames without audio took 6.507 seconds with bilinear scaling and 8.623 seconds with sharper scaling. Those files were 8,532,296 and 10,943,327 bytes respectively. This isolates the export cost. Full generation time with the parallel resize remains unmeasured.

### Image and video engine checks after the portrait tests

These are desktop checks of the updated engine. The phone measurements above used an earlier build. Keep the same seed, model, prompt, resolution, step count and starting temperature when comparing phone runs.

- **MOSS cleanup** on the HexAnima route reuses the first vertical average, filters adjacent columns together, and reuses temporary buffers. At 1408 × 1408 the three channels plus pixel and scratch arrays require about 98.8 MiB versus 143.7 MiB before, excluding bitmaps, array headers and model memory. Single-channel output matched exactly in a host comparison at nine sizes. The 1408² median of nine timed passes after three warm-ups went from 61.6 to 48.0 ms. This filter only runs when `MossGrid.appliesTo` is true.
- **H3 full decode** still uses the original seven-token tiles and overlap blending. The join writes each finished tile into a preallocated tensor. A single 288 × 512 × 243 RGB float tensor is 410 MiB. The old final join allocated that tensor while retaining the prior partial result. Unusual tile lengths fall back to concatenation. A synthetic 243-frame host check, including fixture creation, took 712 ms before and 247 ms after. The decoded frame data matched byte for byte. This check excludes model inference.
- **Shared sampler** moves the final guided prediction into the existing scalar multiply and eliminates an unused intermediate assignment. The final prediction still follows the original mask, preview and cache handling. No model weights, precision, guidance or sampling steps changed.
- The earlier **Clearer speech** filter used differences between stereo channels to estimate changing background noise during dialogue. Centered mono input matched the prior filter exactly. In a local test, the centered walking-clip audio was mixed with independent Gaussian noise on both channels at three strengths. Relative to the processed clean reference, signal-to-error ratio during active windows improved by 0.33 to 0.52 dB. This is a synthetic comparison. The optional filter can suppress off-center voices and ambience.

Compile `tools/h3_decode_check.cpp` with C++17, assertions enabled, and the verified stable-diffusion.cpp source directory (`src`) on the include path. It checks the original tensor library against the new join for normal and unusual shapes, failed tiles, and the sampler arithmetic for image and video tensors. The Android overlay is built by `tools/build_streamcore.py`. Check the final device render against the previous engine before a stable release, especially the first and last frames, joins, audio sync, cancellation, peak memory and thermal behavior.

### Reusing position data and blending H3 overlaps

The local MOSS runner now retains a key alongside its existing position table. A change to width, height, text token count or head size rebuilds it. The H3 decoder does the same for width, height, temporal depth, temporal patch size and decoder mode. Both tables belong to their runner. Neither key contains text, latents or prior images. Timesteps, prompt embeddings and reference images remain independent. The normal sampler transfers its finished output buffer after previews. Spectrum prediction retains its previous copy.

The H3 overlap blend now traverses adjacent pixels directly in the owned output slice. A host comparison with the original coordinate-based code matched every float, including short overlaps and multiple batches. On a 288 × 512 five-frame overlap, one desktop check took 279 ms before and 0.54 ms after. This measures one CPU operation and excludes neural inference. The old blend remains available for unsupported shapes.

After a native build, run `python tools/check_positions.py` and compile the generated `build/positions.cpp` as C++17 with assertions enabled and both `tools` and the verified stable-diffusion.cpp `src` directory on the include path. The test extracts the actual table builders, checks byte equality across shape changes and times repeated calls. A host run measured 53.2 to 14.7 ms for four MOSS calls and 101.4 to 7.9 ms for fourteen H3 calls. These results do not predict whole-phone generation times.

On the HexAnima route, repeated step previews now read just the 16-byte header. New steps use a view of the input floats and reuse a blur buffer. Truncated files are skipped until a complete estimate arrives.

## Local packs

FastH3 needs its own first row plus all four shared rows, totaling 17,527,788,344 bytes. Reference needs its three rows plus all four shared rows, totaling 20,300,801,568 bytes. When FastH3 is installed and verified, a separate Reference folder containing just the three Reference rows works as an add-on. Studio borrows the other four files from FastH3. This needs 14,356,553,832 more bytes. Keep FastH3 installed. Two separate full packs use 37.83 GB and the shared arrangement uses 31.88 GB. Leave another 1 GiB for import and more for long clips. Do not put the two files named `dit.gguf` in the same folder.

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

Both packs use built-in SHA-256 values checked against the model repositories. Any supplied manifest must match them. For the add-on, include only its three entries or omit the manifest. The shared FastH3 folder is checked against the built-in pins directly. For private installations, if the short filenames already exist in the model directory, **Verify existing files** hashes them in place. A successful import or verification creates a receipt. Launch checks the receipt and sizes, so recheck hashes after moving files. An interrupted import leaves the original pack alone.

## Motion drafts, prompts and continuation

- With **Text**, **FastH3**, one part and **Compare runs** off, choose **Generate motion draft**. The engine samples all four steps, caches the packed video and audio tensor, and projects the 24 visual channels onto a small RGB grid. It interpolates that grid over time, expands one frame at a time for the normal video writer and uses the normal audio decoder. Judge layout, rough motion and sound. Faces and fine detail require the full decoder.
- Keep the settings unchanged and choose **Decode at full quality**. Studio checks the private file digest and the native reader checks size, seed, dimensions, tensor shape and audio length. The backend still starts and prepares inputs. Replay skips diffusion and runs the normal decoders. Only a finished full decode can be saved. The cache holds one temporary draft. If you change the prompt or settings, **Restore draft settings** returns to the exact values used for sampling. A normal **Generate clip** starts fresh.
- Choose **Keep draft for later** to save the prompt and settings in private cache. Studio reuses the existing tensor. After restarting, choose **Restore motion draft** and review the settings before decoding. Restore works even if Android has removed the temporary MP4. Model authorization remains separate. Cache eviction, a different version code or replacing the draft can prevent recovery. **Discard cached latents** removes the tensor and recovery record. It leaves saved movies alone.
- **Enhance scene locally** uses the separately installed Huihui model to propose movement, lighting and sound. Review the suggestion before appending. It never sends the prompt to a server. Full structured prompts bypass the extra fields.
- Choose **Parts** from 1 through 10 for text or first-frame video. Each later line describes the next part. Blank lines repeat the previous direction. Each join drops one duplicate frame and trims the corresponding audio. Turn off **Keep colours** for intentional changes in lighting. Reuse the locked seed and settings after interruption to resume where a valid checkpoint exists. Subject references allow one part.

For multipart text renders, Studio keeps interrupted recipes in its private cache. Use **Previous video** and **Next video** to browse them without replacing the current fields. Each recipe includes the scene, dialogue, other prompt fields, dimensions, seed and rendering switches. Reopen MiniMax H3 video and choose **Restore video settings** to replace the visible fields. Review the settings and permissions before choosing **Resume clip**. The action is offered only when the marker, RGB prefix and audio agree. Android can evict the cache. First-frame jobs still require the original input. The shortcut does not persist model authorization or automatically start a job. When all parts are complete but encoding or staging failed, **Encode saved parts** uses the checked raw video and audio directly. This path requires permission confirmation but does not load the model, sample frames or require access to the original model folder. Studio checks the saved recipe, build, key, file metadata, lengths and NMV header. It verifies the source again before staging. These checks do not hash every raw frame. Legacy records without this completion information use **Retry encoding** through the normal backend. A successful staged clip releases its source checkpoint.

**Remove saved parts** shows the storage used. Confirming removes the chosen video’s temporary frames, audio and recovery settings. This cannot be undone. Exported MP4s stay in place. If Android has already evicted part of a job, **Restore fields only** lets you reuse the prompt and settings for a new render. **Clear incomplete files** shows how much temporary storage you can reclaim after partial eviction. Confirm to remove the verified remnants while keeping the recipe. This option requires matching identity records from a valid checkpoint. Older records, changed files and links do not qualify. **Forget video settings** removes the listed settings and leaves media alone. If you want to clear the files, do that before forgetting the settings.

After a checkpoint, StreamCore waits if Android reports low memory or less than 512 MiB remains above its low-memory threshold. Thermal pauses start at moderate status or a battery reading of 40 °C, or earlier if a lower pause temperature is configured. After a thermal pause, resumption requires a status below moderate and a battery reading at least 3 °C below the pause threshold when temperature is available. Memory must also have recovered. Stop remains available. After 15 minutes of waiting, use the saved checkpoint to resume later. Each audio join now uses the cumulative video frame count to avoid accumulating decoder padding across parts. Mismatches over 150 ms stop the join.
- FastH3 remains the default. With the Reference weights installed, **Weights → Ref2VA** also enables experimental text and first-frame generation with the Reference model and its four-step adapter. This selection is local to the video node. The Studio video policy continues to exclude legacy Wan generators.

## Scheduling and quality

The app reuses [Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile)'s H3 graph, weight loader, NPU budget planner, 24 fps output, full video decoder and PCM-to-AAC muxer. The shared class name WanVideoNode describes inherited infrastructure. The video job runs only h3.sample. No Wan fallback, new quantization, extra denoising shortcut or remote inference is used.

- Studio takes its existing render lock, releases other models and clears intermediate caches. The backend receives the H3 memory budget, including learned limits. Existing nominal map budgets are 2.75 GiB for v75 and 4.5 GiB for v81, with a separate 5.25 GiB long-clip case. Map budgets do not represent total system memory use.
- StreamCore chooses the existing native segment loader mode at launch. It permits next-segment prefetch when Android reports adequate headroom and low heat. Low memory or severe heat can defer launch. The battery watcher can pause sampling between steps. Critical Android heat interrupts the job. Observed pressure requests sequential loading for the next launch. A clean completion clears that hint. These thresholds need phone measurements.
- The live report samples system memory and thermal status every 2.5 seconds. Minimum available RAM is system-wide, not process RSS. Native stall time and overlapped load counts depend on the pinned binary emitting the timing lines. Missing counters remain explicitly unavailable.
- The preview uses the full clip. Studio requires audio and video and checks reported durations within 150 ms of each other and video duration against frame count. This catches gross timing errors. Inspect actual speech sync and motion on the phone.
- MOSS remains the image default. **Menu → MOSS image to image** opens a separate workflow. Choose Load Image, edit the positive prompt, then open Image to Image to choose Light edit, Balanced or Restyle. These are starting values for denoise and source blending.

## Compare loading modes

1. Choose **384 × 384 test clip** for 22 frames. Enable **Compare runs** and **Force sequential loading**, leaving **Live draft** off. Set a seed or leave zero to lock the first random seed. Generate once.
2. Let the phone cool, turn off **Force sequential loading**, and generate again. Keep the same source image, including file contents, and all other settings. Auto can select sequential again. Check the actual mode and overlap count before attributing a difference to prefetch.
3. Review both clips with **Show previous** and **Show latest**. Both save controls use the clip on screen. Comparison hashes the complete NMV1 and NMA1 files before compression, including headers. Different bytes warrant checking motion, colour, speech and timing. Both encoders hash the bytes as they read them. Each preview remembers its position when switching within the panel.
4. Choose **Save measurements** after the second render. Raw track comparison happens during encoding, so encode time includes hashing when comparison is on. The local text report omits the prompt and image path. It gives current settings, seed, timing, track lengths, heat, memory samples and previous timing for matching runs. Sampling excludes accelerator utilization and the separate backend heap. Native execution and loading can overlap.

Run `python tools/stream_report.py StreamCore.txt` on a saved measurement report or supply several reports and device logs together. The CSV includes one row per completed run, omitting embedded previous comparisons. Older exports may show `studio` for the render path. Empty fields mean the run did not report that counter. Compare actual overlapping loads and second-segment loads alongside the configured depth. Check for resumed parts, pauses and mismatched frame counts before comparing durations. Studio skips the elapsed difference when either run reused saved parts or paused between parts.

The v75 policy requires thermal status NONE and at least 2,560 MiB beyond the map and system threshold to prefetch. The v81 policy requires 1,536 MiB and thermal status below MODERATE. Both are experimental. One reusable worker executes the streamed graph while the loader prepares the next segment. On a cool v81 with at least 3,072 MiB beyond the map and threshold, the loader can look two segments ahead when the immediate successor is already resident and the second fits without eviction. There is only one transfer in flight. The counters report actual second-segment loads. Forced sequential disables both prefetch paths. The engine releases the backend after both raw tracks close, before MP4 encoding.

**Live draft** requests projected JPEG previews from the native callback. Some engine paths may return no previews. This is independent of the motion draft. All saved clips use the full decoder.

## Native build

On this Windows workstation run **python tools/build_streamcore.py --install** with the original PocketGraph build cache and NDK r29. The script checks the baseline Studio guidance archive and static library, compiles two modified translation units in build/stream-native, relinks a private copy, compares ARM64 exports and verifies feature markers. Installation backs up the previous engine, stages the new archive and updates the Kotlin size and hash pins. No model is included. The ignored native inputs are required to reproduce this build on another computer.

For the standalone C++ checks, compile tools/streamcore_check.cpp as C++17 with threading and pass a nonexistent temporary file path to the program. It tests thread reuse, projected colours and timing, malformed caches and tensor round trips. For comparable timings use an optimized build with assertions enabled. The check compares 31 alternating samples of the reference and fused RGB projection for three grids and verifies identical output. Host timings do not measure Hexagon or full video generation.

## Verification

Run the host checks from the repository root using JDK 17 or later.

```sh
mkdir -p build/streamcore-check
javac -d build/streamcore-check app/src/main/java/com/abrah/nightmare/Stream*.java tools/StreamCoreCheck.java
java -Xmx32m -cp build/streamcore-check com.abrah.nightmare.StreamCoreCheck
```

For a real copy and verification test, compile tools/StreamPackProbe.java alongside the host check. Run it from the repository root with the short-name source directory and checksum file. It uses a temporary directory under build and needs the pack size plus 1 GiB free.

~~~sh
java -Xmx32m -cp build/streamcore-check com.abrah.nightmare.StreamPackProbe ../H3 tools/FastH3.sha256
~~~

The branch workflow runs those checks and selected Android unit tests. A runnable APK additionally requires the verified native dependencies in `tools/build-pocket.ps1` and `tools/pocket_runtime.py`. In particular, the pinned engine archive must match DitEngine's hash. Do not substitute a different ABI.

On authorized v75 and v81 devices, compare forced sequential and automatic runs with identical weights, prompts, seed, size and frame count. Capture elapsed time, stalls, heat, memory and both track durations. Repeat after cooling. Test stop during sampling, low storage, corrupt copies, MOSS → H3 → MOSS transitions and export after preview. No speed, memory reduction or quality parity is claimed from host tests.

## Phone acceptance run

Use a phone with USB debugging already authorized. The profiler is optional and read-only. It does not install an APK, launch a render, read logcat or change device settings. Run the following in a terminal while testing. Set a distinct output name for each run.

~~~sh
python tools/stream_profile.py --seconds 600 --out v75-sequential.csv
~~~

If two phones are connected, specify --serial with an adb device ID. Every three seconds the CSV records elapsed time, app and child backend RSS in KiB, available system memory, battery temperature in tenths of a degree Celsius and Android thermal status. Missing readings stay blank. Shared mappings can appear in both RSS columns. Compare them separately. This is not a measurement of DSP utilization.

Repeat the following on both phones before promoting the candidate.

1. Generate a small MOSS image and keep it as an input for later. Open the H3 panel. Check the imported pack and run **384 × 384 test clip** with seed 42. Use the same prompt for every baseline run, for example “A red paper boat drifts across a shallow pool. The camera stays still. Gentle splashes.”
2. Compare forced sequential and automatic as described above. Repeat in reverse order after cooling. Keep each report and both exports. Record differences in visual detail, motion, duration, stalls and thermal status. A run that selected sequential twice cannot demonstrate overlap.
3. Turn off comparison and generate a motion draft. Decode it at full quality. Check for the latent replay indicator and compare the result with a direct full render at the same seed. Also try changing the prompt before decoding. Settings changes should disable replay.
4. Animate the saved MOSS image with two 22-frame parts. Expect 43 frames with one audio track. Test stopping between parts and resuming without changing the seed. Return to MOSS and check another image. Test the Reference pack separately when available.
5. Check cancellation, a full disk and a corrupted copy on test storage. Keep original model files untouched. A failed verification must block generation. Confirm that a projected draft cannot be exported as a full clip.

## S26 Ultra device checks

On the connected v81 phone, setup detected the existing shared MOSS folder. The five files under Internal storage/PSG/H3 matched tools/FastH3.sha256 on device. The former private FastH3 folder contained no files after the move.

With 384 × 384 text input, 22 frames, 24 fps, four steps and seed 42, forced sequential took 109.96 s and automatic took 116.13 s. Both ran sequentially under the memory guard. The raw video and PCM hashes matched. Exported video SSIM was 1.0000 across all frames and the AAC tracks had no measured level differences. Both tracks started together. Video measured 916.67 ms and audio 992 ms. Peak sampled battery temperature across the pair was 41.9 °C. This comparison does not measure a prefetch speedup.

A cancellation test stopped after the first checkpoint with 22 frames. Across a process restart the next run completed the 43-frame film in 131.04 s with only four new diffusion steps. The tracks were 1791 ms and 1888 ms. The battery peaked at 43.2 °C with Android thermal status 3. These are measurements from before the subsequent cooldown and audio alignment changes.

The projected draft took 104.26 s. A changed prompt disabled replay. Restoring the settings let the full decoder reuse the latent in 33.56 s without another diffusion pass. The replay matched the direct output at SSIM 1.0000. Making a draft and then decoding it took longer overall than a single full render.

Build the application and the separate debug test APK with :app:assembleDebug and :app:assembleDebugAndroidTest. Install both with the same debug signing key. Only run the following with permission to use the weights and interrupt Studio. Save changes and finish other jobs first.

~~~sh
adb shell am instrument -w -e mode setup app.pocketgraph.studio.test/com.abrah.nightmare.StreamDeviceCheck
adb shell am instrument -w -e mode link -e permission confirmed app.pocketgraph.studio.test/com.abrah.nightmare.StreamDeviceCheck
~~~

Use mode recovery for isolated fixtures covering interrupted writes, draft restoration, colour correction, two 22-frame segments joined into 43 frames, cancelled encoding and a successful video and audio retry. It verifies the exported MP4 in a private temporary folder. It never touches existing checkpoints.

Choose PSG/H3 in Android’s picker for the link test. This checks the shared folder and asserts that the private model folder has no files. Use the same command with mode verify for a fresh hash check, pair for sequential then automatic, reverse for automatic then sequential, draft for latent replay, stop to cancel after the first 22 frames, and parts to resume the 43-frame clip. Copy test clips from the app cache before repeating a run. The checks use a fixed paper boat scene and seed 42. Only the debug test APK contains this runner.

## Desktop review

Save both matching clips under different names. With Python, FFmpeg and the local ffmpeg-skill installed, run the following from the repository root.

~~~sh
python tools/compare_streamcore.py sequential.mp4 automatic.mp4
~~~

Pass --scripts followed by the skill scripts folder for a custom install. The tool rejects mismatched video dimensions, rate or length. It reports track offset, duration gap, SSIM, PSNR and picture and sound changes. A nonzero exit requests review, including for silent audio. These checks cannot establish lip sync, prompt adherence or artistic quality.

## Credits

Native scheduling comes from the existing [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) integration and Nightmare's patches 050, 150 and 151. [Strata](https://github.com/Niko1221/Strata) and [LightX2V](https://github.com/ModelTC/LightX2V) are design references for staged loading and overlap. No external code or weights from those projects are included by this change.

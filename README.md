# Pocket Graph Studio 0.3.0

Separate Android app on branch `studio-offline` with ID `app.pocketgraph.studio`. Install alongside Pocket Graph 0.2.1. The SDK and command-line Gradle build are sufficient. No USB debugging or device control is required.

The launcher opens a ten-node editor for a single MOSS text-to-image pipeline. It follows the connections upstream from Save Image, validates socket types, then sends a single job to the original fused native sampler. The diffusion, encoder and VAE nodes use the corresponding files in one verified pack. They do not swap arbitrary desktop weights. Model-only LoRAs can be added and stacked. The speed adapter is sent once at the connected strength. Bypassing it changes the model behavior.

The graph, result preview and diagnostic events are local to Studio. Save Image writes to Pictures/PocketGraphStudio. Menu → Export diagnostics writes a user-selected text document with runtime, settings, progress and failure categories. No system logs, raw engine output, prompt text, file paths, media or serial numbers are exported. Classic's developer operations and network services are absent from the Studio manifest.

Use `tools/CheckStudio.java` after assembly with the same host classpath as CheckPocket, the official MOSS template and a destination JSON path. It exports the starter graph after the checks. Studio JSON uses the ComfyUI 0.4 structure with a Studio marker. The converter for other MOSS JSON files only brings over positive prompt, fitted size and seed.

**Testing scope.** Studio is a PC-built test APK. The on-device results below are for Classic only.

## Classic history and build prerequisites

Local noncommercial Android adaptation of [Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile/tree/8d02947f57363411141b45df4e123d5a6f1cd819) by Abraham Paul Jaison, based on 1.6.446. Branch `s24-offline`, package `app.pocketgraph.offline`. See [NOTICE](NOTICE) and [LICENSE](LICENSE).

## Changes in 0.2.1

The first Run probes the local engine before starting it. Version 0.2.0 threw an exception when the Unix socket was absent, which aborted the launch. A cold probe now returns a disconnected response so the launcher can start the app's own child process. Unexpected render exceptions appear on the canvas run bar.

### First physical render · Galaxy S26 Ultra

On 2026-12-21 a Galaxy S26 Ultra (SM-S948U, SM8850, v81) rendered one 512 × 512 MOSS SFT image from a cold engine. The saved workflow used seed 42, Euler, CFG 1, 8 steps and the bundled speed LoRA at 1.0. The app reported NPU INT8. The image showed a red fox in a snowy pine forest at dawn.

| Measurement | Seconds |
| --- | ---: |
| Sampling alone | 13.37 |
| Graph including sampling | 16.64 |
| Backend start through result saved | 18.95 |

These durations overlap. This single test does not establish sustained throughput or predict S24+ performance. The native engine reported that force_ref_timestep_zero is Krea2-only. Decoding and saving completed for this text-only graph.

## Changes in 0.2.0

- Both Hexagon targets ship in one signed APK. The app picks v75 for SM8650 and v81 for SM8850. It stages only the matching QNN trio, shared pair and DSP kernel, checking their SHA-256 values at startup. The MOSS pack, application ID and workflow format are unchanged.
- The S24+ remains the MOSS baseline. Both chips stream from disk with a default 2.75 GiB mapping budget. Smaller learned limits still apply. Device-specific kernels use the actual chip. This does not emulate total RAM, bandwidth or thermal behavior.
- Check the initial setup screen or MOSS dialog for the selected Hexagon version. No Android Studio is needed for the command-line build.

## Initial features

- Local, SHA-256 checked MOSS directory installation through the Android folder picker. Select the copied MOSS-S24 directory. Runtime assets come from the APK. The app requires no network permissions, root access or running server on a second device.
- The native canvas, queue, results and LoRA picker are retained. The Pocket Graph bar can create an 8-step MOSS preset or translate a supported ComfyUI JSON into native prompt, sampler and output nodes. It can also export a conventional 10-node ComfyUI workflow. Export uses desktop filenames and the fixed Euler preset.
- This is a converter for a subset of MOSS SFT text-to-image graphs. Import keeps positive text, size fitted to the 512–1024 grid and a mobile seed. No arbitrary Python execution, full layout round trip or matching desktop pixels. Foxlet translation and the network API are disabled. Some inherited screens still describe upstream online features.
- Desktop tests cover the converter and the contents of the APK. The S26 Ultra passed a cold-start test on 0.2.1. An S24+ render remains unverified.

## Build on Windows

Use JDK 21, Android SDK platform 35 and build tools 34.0.0. Set JAVA_HOME and ANDROID_HOME if necessary. The script uses the local PocketGraph SDK and Gradle caches when present. A new checkout needs Python 3 with requests and network access during staging and the first build.

~~~powershell
.\tools\build-pocket.ps1 -Stage
python tools/pocket_models.py
python tools/check_pack.py app/build/outputs/apk/debug/app-debug.apk ../MOSS-S24
.\tools\build-pocket.ps1 -Offline
~~~

The staging script pins the upstream 1.6.440 ARM64 native binaries, ABI 111 DiT engine, v75 and v81 skels and QNN libraries. The app layer builds from this fork. Staged binaries and the five large model files stay outside Git. The model sources, revisions, sizes and hashes are in [pocket-moss.json](app/src/main/assets/pocket-moss.json). Keep third-party redistribution terms separate from this project's CC BY-NC 4.0 licence.

For host converter tests after assembly, use JDK 21 with the compiled debug classes, Kotlin stdlib 2.0.21 and org.json 20250517. Pass [the pinned template](https://github.com/Comfy-Org/workflow_templates/blob/413543c5d469526da711a17f47ca27565c129525/templates/image_moss_image_t2i.json) and an output path for the sample export.

~~~powershell
java -classpath "app/build/tmp/kotlin-classes/debug;$stdlib;$jsonJar" tools/CheckStudio.java ../research/comfy-moss.json ../PocketGraph-MOSS.json
java -classpath "app/build/tmp/kotlin-classes/debug;$stdlib;$jsonJar;$env:ANDROID_HOME/platforms/android-35/android.jar" tools/CheckRuntime.java app/build/outputs/apk/debug/app-debug.apk
# Set $coroutines to the kotlinx-coroutines-core-jvm 1.10.2 jar.
java -classpath "app/build/tmp/kotlin-classes/debug;$stdlib;$jsonJar;$env:ANDROID_HOME/platforms/android-35/android.jar;$coroutines" tools/CheckColdStart.java
~~~

---

## Original upstream documentation

The following describes the upstream app and releases. Use the instructions above to build this fork.

# Nightmare Mobile

**ComfyUI-style image and video generation on an Android phone, running on the Snapdragon NPU.**
FLUX.2, Z-Image, Qwen Image, SDXL, Ideogram 4, Wan 2.2 video and 51 more models, as a node graph made for
touch. No server, no account, no cloud.

**[Download the APK](https://github.com/AbrahamPaulJ/nightmare-mobile/releases/latest)** ·
**[Demo video](https://abrahampaulj.github.io/nightmare-mobile/demo/)** ·
**[Telegram group](https://t.me/nightmare_mobile)** ·
**[All releases](https://github.com/AbrahamPaulJ/nightmare-mobile/releases)** ·
**[User guide](https://abrahampaulj.github.io/nightmare-mobile/)** ·
**[Report a problem](https://github.com/AbrahamPaulJ/nightmare-mobile/issues)**

<p align="center">
  <a href="https://abrahampaulj.github.io/nightmare-mobile/demo/"><img src="media/demo-race.jpg" alt="21 text to image models racing on one Galaxy S25 Ultra, from Anything V5 in 3 seconds to Qwen Image 2.1 in 4 minutes 48; links to the 65 second demo video"></a>
</p>

## Why it is worth a look

- **21 models, one phone, real times** (a Galaxy S25 Ultra, above): SD 1.5 in 3 to 7 s, SDXL at 1024x1024 in
  6 to 47 s, NitroFusion 2 and FLUX.2 Klein 4B in under 25 s, Z-Image Turbo in under 2 min, Qwen Image 2.1 and
  Ideogram 4 (readable text in pictures) in under 5.
- **Video too**: Wan 2.2 makes a 5 s clip at 832x480 in under 3 minutes, MiniMax H3 makes clips with speech,
  sound and music, and Motion transfer moves your picture the way a video you pick moves.
- **Music**: a sung song from a description and your lyrics with ACE-Step 1.5 (or its XL, YuE2, or ACE-Music V1 Flash,
  made with [ACE Music](https://acemusic.ai)), up to 3 minutes,
  on the NPU: about a minute for 30 s on an 8 Elite. Listen while it is still being made, add LoRAs, import your
  own ACE-Step or YuE2 GGUF, or have YuE2 sing your words to the melody of a song you pick (a cover) or to a score you edit.
- **A real node graph, made for fingers**: ComfyUI's nodes and wires, with a one-step Default view when you just
  want a picture. Every result reopens as the flow that made it.
- **Your own models**: a CivitAI FLUX.2, Z-Image, Qwen Image, Krea 2, Anima or MOSS-Image fine-tune
  (`.safetensors` or GGUF) runs as it is, with no conversion. Search and download checkpoints from CivitAI, and LoRAs
  from CivitAI and Hugging Face, inside the app, or install [Mr.J's](https://huggingface.co/Mr-J-369) ([Fancy AI](https://github.com/Mr-J-369/Fancy-Ai)) phone builds from their own tab.
- **The desktop toolbox**: inpaint and outpaint, tap to select (Segment Anything), ControlNet, IP-Adapter,
  LoRAs, hires fix, Fix faces and hands (ADetailer), editing by instruction (FLUX.2 Klein, Qwen Image,
  Fibo 2.0, MiniMax H3 Image), background removal (RMBG 3.0), a character from one picture (SnapRef on Anima, no LoRA), upscalers, seed, setting and prompt sweeps as grids, and A1111 `parameters` in every saved PNG.
  A picture described as a prompt, and a short idea written up as a full one, by Qwen3-VL 4B on the phone.
- **Offline and private**: nothing is uploaded, and an optional content filter (Settings, Results) holds back
  nudity on the phone. A local API (off by default) also speaks AUTOMATIC1111's
  `/sdapi/v1/txt2img`, so other apps can use your phone as their image generator.

<p align="center">
  <img src="media/screens.jpg" alt="Nine screens of the app on a phone: a picture from a text prompt, the node graph, a MiniMax H3 clip with sound, painting an inpaint mask, a render in progress, sending a picture to another flow, the Models and Flows pages, and Results">
</p>

**[Everything it does](https://abrahampaulj.github.io/nightmare-mobile/features/)**, with measurements, and the **[user guide](https://abrahampaulj.github.io/nightmare-mobile/)**, which explains each part.

## What we built

The app started from Local Dream's NPU server (SD 1.5 and SDXL) and its early DiT engine (FLUX.2 Klein and
Z-Image). The rest is Nightmare's own work: the server's source is in [`backend/`](backend/), and every engine change
is public in [`backend-patches/`](backend-patches/):

- **Most of the models, brought to the phone here**: Qwen Image 2.1, Krea 2, Anima, MOSS-Image, Iris, Ideogram 4,
  FLUX.3 Klein, Fibo 2.0 Edit and Dev, FLUX.1 dev and Fill, and MiniMax H3 Image, and all of the video: Wan 2.2 5B and 14B, motion transfer (Wan 2.2
  Fun Control) and MiniMax H3 with sound. Where the engine lacked a model or ran it wrong on the NPU, we ported or
  fixed it: 85 patches to stable-diffusion.cpp and ggml's Hexagon backend.
- **A 14B video model on a 12 GB phone**: Wan 2.2 14B's two experts stream from storage instead of sitting in RAM.
- **Faster NPU kernels, measured**: tensor concat about 23 times faster, a cheaper softmax and earlier prefetch
  in flash attention (a 5 s Wan clip renders 8.6 % faster from that alone), threaded copies.
- **DiT models below the flagships**: the engine runs on the 8 Gen 2 and the 8s chips, and every Snapdragon gets
  FLUX.2 Klein and NitroFusion 2 on the Adreno GPU, in pieces small enough that the screen keeps responding. On
  the 8s Gen 3 and 8s Gen 4 the NPU's matrix unit turned out to return wrong results on every model in 16-bit, so
  those chips use its 8-bit mode instead; it is checked at every start, and if that is wrong too they run with it off.
- **A faster 8-bit mode**: FLUX.2 Klein, Z-Image, MOSS-Image, Krea 2 and Anima run their big matrix products
  in INT8 on the 8 Gen 3 and the 8 Elites (MOSS-Image at 8 steps, 1024x1024, Galaxy S25: 62 to 46 seconds; FLUX.2 Klein 9B, Z-Image and Krea 2 too).
  It is the default there; pick NPU in **Run on** for 16-bit.
- **Drop-in fine-tunes**: a CivitAI DiT checkpoint imports as it is; int8, fp8, ConvRot and mxfp8 files, and 16-bit
  MOSS-Image and Anima ones, become Q8_0 on the phone, and a self-made GGUF the engine cannot read is repaired on import.
- **LoRA, ControlNet and IP-Adapter chosen per render** on SD 1.5 and SDXL, on an NPU whose models are compiled
  ahead of time (the Swap models, converted with our [npuforge](https://github.com/AbrahamPaulJ/npuforge)).
- **Diagnose a wrong picture**: it renders again with each part of the NPU moved to the CPU in turn, and the
  one that comes out right names the faulty part on your chip.
- **A node graph for fingers**: a touch canvas, plugin nodes in JavaScript (QuickJS), and a scheduler that orders
  a graph with several checkpoints so each one loads once.

## What your phone needs

Android 12 or newer and a Snapdragon with a Hexagon NPU. Models are not in the APK: each one downloads when you
pick it, and the app shows which ones your phone can run.

| chip | runs, among others |
|---|---|
| Snapdragon 888 and newer | SD 1.5 |
| 8 Gen 1, 8+ Gen 1 | Anima and MOSS-Image on the NPU through HexAnima's kernels (being tested on these phones); FLUX.2 Klein 4B and NitroFusion 2 on the GPU |
| 8 Gen 2, 8s Gen 3, 8s Gen 4 | Z-Image Turbo, NitroFusion 2, FLUX.2 Klein 4B and 9B, Anima Turbo, Iris (not on the 8s chips), MOSS-Image on the 8s chips (slower there than on an 8 Gen 3) |
| 8 Gen 3 and newer | SDXL, Qwen Image 2.1, MOSS-Image, FLUX.3 Klein, Wan 2.2 video; Krea 2, Fibo 2.0 Edit and Dev, MiniMax H3 and MiniMax H3 Image with 12 GB of RAM |
| 8 Elite and newer | all of the above, plus Ideogram 4 (12 GB), FLUX.1 dev and Fill, and Neodragon video |
| 8 Elite Gen 6 | the DiT models, and since 1.6.424 SD 1.5, SDXL and the other NPU models too (not yet confirmed on one: please report) |

Without a Snapdragon (MediaTek Dimensity, Exynos, Google Tensor) Text to image and Image to image still run with
an imported SDXL MNN or SD 1.5 CPU model, on the GPU or CPU. The [full table](https://abrahampaulj.github.io/nightmare-mobile/features/#what-your-phone-needs)
has every model and caveat.

## Credits

**Built on Local Dream.** The C++ inference server started as a fork of
[xororz/local-dream](https://github.com/xororz/local-dream): its QNN pipelines, model conversions,
per-chip build tiers and device gating, and the SD 1.5, SDXL and upscaler archives the app
downloads. Anyone interested in how Stable Diffusion runs on a Hexagon NPU should start
there. The DiT and video models run on [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp) (leejet)
with [happyyzy's Hexagon work](https://github.com/happyyzy/stable-diffusion.cpp), on ggml; Music on
[acestep.cpp](https://github.com/ServeurpersoCom/acestep.cpp), [yue2.cpp](https://github.com/ServeurpersoCom/yue2.cpp) and [audio.cpp](https://github.com/0xShug0/audio.cpp). The Mr.J tab offers
phone builds by [Mr.J](https://huggingface.co/Mr-J-369), the author of [Fancy AI](https://github.com/Mr-J-369/Fancy-Ai), whose GPU and upscaler patches
the DiT engine carries too. On a Snapdragon 8 Gen 1 / 8+ Gen 1, Anima and MOSS-Image run on the NPU through
[HexAnima](https://github.com/ayanoby/hexanima) (ayanoby, MIT)'s own Hexagon kernels, built from source and downloaded
by those phones only. The engine's INT8 and fused-operation speed work learned from [Pixfanthav](https://github.com/Pixfanthav)'s
[Metheus](https://github.com/Pixfanthav/Kroma) and its engine [Kengine](https://github.com/Pixfanthav/Kengine): we studied its design and wrote our own code. Every engine, model
and helper, with its authors and licence: **[credits](https://abrahampaulj.github.io/nightmare-mobile/credits/)** and [NOTICE](NOTICE).

## Building it

Everything needed for an APK that renders is here or fetched at a pinned version: the C++ inference server is in
[`backend/`](backend/) and `bash backend/build.sh` builds it (Android NDK 27.2, Rust, CMake; it fetches its vendor
sources and about 3 MB of Qualcomm's QAIRT 2.49 headers). The QNN runtime and the DiT engine are not in the APK:
the app downloads them for the phone's NPU at first use. Step by step for Linux, WSL and Windows:
**[docs/BUILDING.md](docs/BUILDING.md)**.

## Licence

**CC BY-NC 4.0**, inherited from [xororz/local-dream](https://github.com/xororz/local-dream) rather
than chosen; no further restrictions are added. Share it, fork it, build on it. Don't sell it or
ship it inside something you sell. Full text in [LICENSE](LICENSE); third-party components in
[NOTICE](NOTICE). The Qualcomm AI Runtime is under Qualcomm's own terms and is not in this repository.

## Something failed?

Tap the **share** icon on the red error message: it shows a full report with the error, the backend's
log, your phone and model files, but never your prompt. Copy or share it as a `.txt`, then attach it to an
[issue](https://github.com/AbrahamPaulJ/nightmare-mobile/issues), or ask in the [Telegram group](https://t.me/nightmare_mobile). More in the
[troubleshooting guide](https://abrahampaulj.github.io/nightmare-mobile/troubleshooting/).

## Support

Tips are welcome and change nothing: the app stays free, offline and CC BY-NC, and nothing is gated
behind them.

- **[Buy Me a Coffee](https://buymeacoffee.com/abrahampaulj)**
- **[Afdian (爱发电)](https://afdian.com/a/abrahampj)**, for supporters in China and anyone else who prefers it.
  中国用户可以通过爱发电支持。

<sub>**Keywords:** on device AI, offline Stable Diffusion, ComfyUI for Android, mobile Stable
Diffusion, local image generation, on device video generation, node editor, Qualcomm Hexagon NPU,
Snapdragon, QNN, FLUX.2, Z-Image, Qwen Image, Krea 2, Iris, MOSS-Image, Ideogram 4, SDXL, Anima, Illustrious, ControlNet,
IP-Adapter, LoRA, img2img, inpainting, outpainting, Segment Anything, npuforge, image to prompt,
Danbooru tags, no cloud, private.</sub>

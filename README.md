<p align="center"><img src="icon.png" width="120" alt="Pocket Graph Studio icon"></p>

# Pocket Graph Studio

**A ComfyUI-style node editor that makes images on your phone, with no internet connection.**

You build a workflow by connecting nodes: models, prompts, a sampler, detail and upscale steps, then save. The phone's own Snapdragon NPU runs the [MOSS-Image](https://huggingface.co/OpenMOSS-Team/MOSS-Image-SFT) model. The app has no network permission, so prompts and pictures stay on the phone. There is no account, server or subscription.

**[Get the app, models and workflow](../../releases/latest)** · [User guide](docs/GUIDE.md) · [Model files and sources](docs/MODELS.md) · [What's new](#whats-new-in-089)

| Made on a Galaxy S26 Ultra | Made on a PC with the same model files |
| :---: | :---: |
| ![Fox in snow at sunrise](docs/images/phone-fox-1024.jpg) | ![Fox in a teal scarf beside a brass lantern](docs/images/lantern-fox-1024.jpg) |
| 1024 × 1024, seed 42, early build | 1024 × 1024, seed 42, 4 steps, CFG 1.25 |

## What it does

- **Node editor for touch.** Drag, pinch, wire, group, lock, collapse and bypass. Nodes snap to a grid and to each other's sizes. Undo and redo, mouse and keyboard shortcuts.
- **Workflow tabs.** Up to eight open at once, each with its own undo history.
- **Four-step images.** The included speed LoRA cuts a render to four sampling steps.
- **Structured prompts.** Advanced Prompt describes up to several people or objects separately: appearance, hair, clothing, light and scene. Each field has its own weight and on/off switch. Prompts can hold 65,536 characters, with an encoder limit of 8,192 tokens.
- **Image references.** Up to three active pictures can guide a render, each with strength, crop and mask.
- **LoRAs.** Stack them, set strength, switch each one off. If a LoRA needs a trigger word, the app adds it to the prompt for you.
- **Real detail, then size.** Face, hand and foot repair, High-res Refine, and Neural or Real-ESRGAN upscaling, up to about 9.4 megapixels (3072 × 3072).
- **Editing.** Image to image, inpaint, outpaint, regional prompts, pose, background removal and replacement.
- **Queue.** Batches, seed control, progress preview, image titles and saved PNGs that reopen as a workflow.
- **Import and export.** Studio JSON, PNGs saved by the app, and supported ComfyUI MOSS workflows. It does not run arbitrary ComfyUI custom nodes.

## Tested phones

| Phone | Chip | What has been run | Result |
| --- | --- | --- | --- |
| **Samsung Galaxy S24+** (US Snapdragon, 12 GB) | Snapdragon 8 Gen 3, Hexagon v75 | Studio 0.3.1, 8 steps | 512 px in 29 s, 1024 px in about 92 s |
| | | Studio 0.8.7, 4 steps with the LoRA | Images completed, about 140 to 205 s each. The phone reached Android's **Critical** heat level |
| **Samsung Galaxy S26 Ultra** (SM-S948U) | Snapdragon 8 Elite Gen 5, Hexagon v81 | Studio 0.3.1, 8 steps | 512 px in 18 s |
| | | Classic 0.2.1, 8 steps | 1024 px in 37 s |

These are single runs from exported logs, with different settings, so they are not a benchmark. Two things have only been checked on a PC so far: the 0.8.9 popup, tab and queue layouts, and the High-res Refine workflow below.

**You need** a Snapdragon phone with Hexagon **v75** (SM8650) or **v81** (SM8850) and Android 12 or newer. Other chips are not supported. 12 GB of RAM is the tested minimum. Long renders make the phone hot, and the app does not stop at a temperature limit, so take breaks and keep it out of a case.

## Install

Everything is on the [release page](../../releases/latest).

1. Download `Pocket-Graph-Studio-0.8.9.apk` and open it on the phone. To update, install over the old version. Do not uninstall first, because that deletes imported models.
2. On a PC, download the MOSS files into one folder. GitHub limits file size, so the two largest are in parts. Put `join-models.ps1` in that folder and run:

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\join-models.ps1
   ```

   It joins the parts, checks every SHA-256 and makes a `MOSS-S24` folder with five files (9.5 GB).
3. Copy the `MOSS-S24` folder to the phone's **Download** folder with a USB cable.
4. Open the app and choose **Use MOSS-S24 in place**, then pick that folder.
5. Choose **Menu → Workflow → Import JSON or PNG** and open `PocketGraph-Refine-3072.json`.

macOS and Linux commands, and the original download links, are in [docs/MODELS.md](docs/MODELS.md).

## Models used

| File | What it is | Format | Size |
| --- | --- | --- | ---: |
| `dit.gguf` | MOSS-Image SFT diffusion model | GGUF, Q4_0 | 3.22 GB |
| `llm.gguf` | Qwen3.5 9B text encoder (default) | GGUF, Q4_0 | 5.38 GB |
| `vae.safetensors` | MOSS VAE | safetensors | 250 MB |
| `tokenizer.json` | MOSS tokenizer | JSON | 20 MB |
| `moss_sft_4step_rank_64_lora.safetensors` | Four-step speed LoRA, strength 1.0 | safetensors | 595 MB |
| `Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf` | Optional alternate text encoder | GGUF, Q4_0 | 5.33 GB |
| `Snapshot-Photo-v15.safetensors` | Optional phone-photo style LoRA, trigger `photo` | safetensors | 159 MB |
| `MOSS-Image-NSFW-Uncensored-LoRA-ComfyUI.safetensors` | Optional **adult-content (18+)** LoRA, trigger `moss_xvstyle`. Not hosted here: [Hugging Face page](https://huggingface.co/axiomofmind/Moss-image-nsfw-uncensored-lora) | safetensors | 74 MB |

The first five are the required pack. The other three are optional. All except the 18+ LoRA are on the [release page](../../releases/latest). All of them were published by their authors under Apache-2.0. [Sources, checksums and credits](docs/MODELS.md).

## The High-res Refine workflow

[`workflows/PocketGraph-Refine-3072.json`](workflows/PocketGraph-Refine-3072.json) is the current workflow. It draws a 1024 image, repairs faces, hands and feet, redraws the picture in tiles at 1536 to add detail, then enlarges it to 3072.

```mermaid
flowchart LR
  M[Load Diffusion Model] --> L[Load LoRA<br/>4-step]
  C[Load Text Encoder] --> P[Advanced Prompt]
  C --> N[Negative prompt]
  R[3 Image References<br/>optional] --> P
  L --> K[KSampler<br/>4 steps, CFG 1.25]
  P --> K
  N --> K
  S[Empty Latent<br/>1024 × 1024] --> K
  K --> D[VAE Decode]
  V[Load VAE] --> D
  D --> F[Face / Hand / Foot<br/>Detail]
  F --> H[High-res Refine<br/>1.5×, denoise 0.28]
  H --> U[Upscale Image<br/>Neural 2×]
  U --> O[Save Image<br/>3072 × 3072]
```

- **Refine** uses scale 1.5, denoise 0.28, tile 768 and the Neural filter. Raise denoise toward 0.35 for more new detail, or lower it if things change too much.
- **It is slow.** Refine redraws nine tiles. Find a picture you like first: long-press Refine and choose **Bypass**, then fix the seed and turn it back on.
- **Keep Original** is on for Refine, so you also get the 1024 picture to compare. Turn it off to save only the final image.
- **Start from 1024 × 1024 or smaller.** 1.5× then 2× from a larger size goes over the app's limit. For a wide picture, 1280 × 704 gives 3840 × 2112.
- If memory runs low, set tile to 512.

## Examples

These two show a negative prompt at work. Same prompt, same seed 901, 512 × 512, four steps, CFG 1.25, made on a PC with the same model files.

| No negative prompt | Negative: `red flowers, roses, red petals` |
| :---: | :---: |
| ![Flowers without a negative prompt](docs/images/flowers.jpg) | ![Flowers with a negative prompt](docs/images/flowers-negative.jpg) |

> A still life photograph of a bouquet of flowers in a blue ceramic vase on a wooden table next to a sunlit window, natural colors, detailed petals, soft shadows.

| Example | Prompt |
| :---: | --- |
| <img src="docs/images/lantern-fox-1024.jpg" width="300" alt="Fox with scarf and lantern"> | A detailed wildlife photograph of a red fox wearing a teal knitted scarf sitting beside a small brass lantern in a snow-covered pine forest at dawn, delicate fur, golden rim light, soft shadows, visible texture in the snow.<br><br>1024 × 1024, seed 42, 4 steps, CFG 1.25, PC |
| <img src="docs/images/cabin.jpg" width="300" alt="Red cabin in snow"> | A photograph of a small red wooden cabin with a green front door among snow-covered pine trees in bright winter sunshine, a blue sky with wispy white clouds, visible texture in the snow, natural colors.<br><br>512 × 512, seed 137, 4 steps, CFG 1.25, PC |
| <img src="docs/images/phone-first-render-512.jpg" width="300" alt="First phone render"> | The first picture made on the Galaxy S26 Ultra.<br><br>512 × 512, 8 steps, about 19 s including start-up |

## Nodes

| Group | Nodes |
| --- | --- |
| Loaders | Load Diffusion Model, Load Text Encoder, Load VAE, Load LoRA, Load Image, Load Upscale Model |
| Prompts | Advanced Prompt, CLIP Text Encode, MOSS Layout Prompt, Negative Subtract, Regional Prompt, Subject, Environment, Lighting, Camera |
| Sampling | Empty Latent Image, KSampler (up to eight chained), VAE Decode |
| Reference and pose | Image Reference, Reference Strength, OpenPose Body, Apply ControlNet (SD 1.5) |
| Editing | Image to Image, Inpaint, Outpaint, Remove Background, Replace Background |
| Detail and size | Face / Hand / Foot Detail, High-res Refine, Upscale Image, Sharpen Detail |
| Output and wiring | Preview Image, Save Image, Reroute |

What each one does, and the settings to try first, is in the [user guide](docs/GUIDE.md).

## What's new in 0.8.9

- **Popup buttons stay on screen.** Delete is on the left, Cancel and Apply on the right, always in the last row.
- **Tabs** for open workflows.
- **Image titles**, before a run or afterwards.
- **Smaller popups** for single settings, and a tidier queue section.
- **New workflow** with High-res Refine already connected.

## Build it yourself

Windows, JDK 21, Android SDK platform 35 and build tools 34.0.0.

```powershell
.\tools\build-pocket.ps1 -Offline
python tools\check_all.py --quick
```

The native engine, Qualcomm libraries and detector models are **not in the source tree**, because they have their own licences. A clean clone therefore does not build by itself. The matching files are all inside the release APK, which is a ZIP: copy its `lib/arm64-v8a` files to `app/src/main/jniLibs/arm64-v8a` and any missing files under `assets` to `app/src/main/assets`. Those files match the ones used for this release, but the route has not been tried on a second PC. You also need your own signing key, and an APK signed with a different key cannot update the released one.

`backend/`, `backend-patches/`, `engines/`, `guide/` and `docs/BUILDING.md` come from the original project and describe Nightmare Mobile. Studio's own engine changes are in `tools/shared/`.

## Credits and licence

Pocket Graph Studio is a modified version of **[Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile/tree/8d02947f57363411141b45df4e123d5a6f1cd819)** by Abraham Paul Jaison, which builds on [Local Dream](https://github.com/xororz/local-dream) by xororz. It is not affiliated with or endorsed by either project, ComfyUI, OpenMOSS, Samsung or Qualcomm.

The code is under [CC BY-NC 4.0](LICENSE): credit the authors, and no commercial use. The app includes third-party libraries and models under their own terms, listed in [NOTICE](NOTICE). The model files keep their own licences.

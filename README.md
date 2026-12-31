<p align="center"><img src="icon.png" width="120" alt="Pocket Graph Studio icon"></p>

# Pocket Graph Studio

**A ComfyUI-style node editor for offline image and video generation on Android.**

You build a workflow by connecting nodes: models, prompts, a sampler, detail and upscale steps, then save. The phone's own Snapdragon NPU runs the [MOSS-Image](https://huggingface.co/OpenMOSS-Team/MOSS-Image-SFT) model. The app has no network permission, so prompts and pictures stay on the phone. There is no account, server or subscription.

- **[Watch the H3 samples and see Galaxy S26 Ultra timings](#streamcore-video-samples)** · 1.0.0-rc1 prerelease
- **[Download the 1.0.0-rc1 StreamCore Fast APK for Android](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/download/v1.0.0-rc1/Pocket-Graph-Studio-1.0.0-rc1-streamcore-fast-debug.apk)**
- **[Test results and pictures](docs/TESTING.md#results)**: speed, heat and memory on a real phone
- **[User guide](docs/GUIDE.md)**: how to use the app
- **[Model files](docs/MODELS.md)**: what each file is and where it came from
- **[What's new in 1.0.0-rc1](#streamcore-in-100-rc1)**

## Sample pictures

You type a description, and the AI model draws it. **These were made on a Galaxy S26 Ultra**, with the same description and seed at three sizes. The time is how long the phone took.

| 1024 × 1024 | 1280 × 1280 | 1408 × 1408 |
| :---: | :---: | :---: |
| <a href="docs/images/size-test/cat-1024.jpg"><img src="docs/images/size-test/cat-1024.jpg" width="260" alt="Orange tabby cat running down a wet brick alley"></a> | <a href="docs/images/size-test/cat-1280.jpg"><img src="docs/images/size-test/cat-1280.jpg" width="260" alt="Orange tabby cat running down a wet brick alley"></a> | <a href="docs/images/size-test/cat-1408.jpg"><img src="docs/images/size-test/cat-1408.jpg" width="260" alt="Orange tabby cat running down a wet brick alley"></a> |
| 46 seconds | 73 seconds | 109 seconds |

All three used seed 170593567, 4 steps and CFG 1.25. [See all six sizes, the full results, the prompt and the workflow](docs/TESTING.md#results).

**What those settings mean:**

- **Size**, such as 1024 × 1024: the picture's width and height in pixels.
- **Seed**: the number that sets the random starting point. The same seed and settings let you repeat a picture. A new seed gives a different one.
- **Steps**: how many passes the model makes to draw the picture. Fewer is faster.
- **CFG**: how strongly the picture follows your description.

## What it does

- **Node editor for touch.** Drag, pinch, wire, group, lock, collapse and bypass. Nodes snap to a grid and to each other's sizes. Undo and redo, mouse and keyboard shortcuts.
- **Workflow tabs.** Up to eight open at once, each with its own undo history.
- **Four-step images.** The included speed LoRA cuts a render to four sampling steps.
- **Structured prompts (experimental, but working).** [Advanced Prompt](#advanced-prompt-experimental-but-working) describes each person or object separately, plus the scene, light and camera.
- **Image references.** Choose up to three local images in standalone nodes. Adjust strength, turn a guide off, or clear it. The first MOSS text pass picks up the active images automatically.
- **LoRAs.** Stack them, set strength, switch each one off. If a LoRA needs a trigger word, the app adds it to the prompt for you.
- **Real detail, then size.** Face, hand and foot repair, High-res Refine, and Neural or Real-ESRGAN upscaling, up to about 9.4 megapixels (3072 × 3072).
- **Editing.** Image to image, inpaint, outpaint, regional prompts, pose, background removal and replacement.
- **Queue.** Batches, seed control, progress preview, a count of images still waiting, image titles and saved PNGs that reopen as a workflow.
- **History.** See your past pictures, compare two, and reopen the workflow behind any of them.
- **Ready to run.** A new tab opens with a complete 512 × 512 workflow and a Notes node that explains it.
- **Import and export.** Studio JSON, PNGs saved by the app, and supported ComfyUI MOSS workflows. It does not run arbitrary ComfyUI custom nodes.

## Tested phones

All results here use the 4-step LoRA.

| Phone | Chip | 4-step result |
| --- | --- | --- |
| **Galaxy S24+** (US, 12 GB) | Snapdragon 8 Gen 3 | Final images of 2304 × 3456 and 3072 × 3072, about 2 to 3½ minutes each to generate |
| **Galaxy S26 Ultra** | Snapdragon 8 Elite Gen 5 | 46 seconds for 1024 × 1024. See the [sample pictures](#sample-pictures) |

- **The phone gets hot.** The S24+ reached Android's Critical heat level in those runs, which used version 0.8.7. The app does not stop at a temperature limit, so take breaks and remove the case.
- **The S26 Ultra gets hot too.** It also reached Critical heat, with the battery at up to 47.8 °C during back-to-back size tests.

**Measure your own phone:** from 0.8.11, the app keeps a results table of times, memory, heat and settings for every run. [docs/TESTING.md](docs/TESTING.md) has the steps.

**Will it run on mine?** You need Android 12 or newer and one of the two chips above. Other chips are not supported. 12 GB of RAM is the least it has been tested with.

## StreamCore video samples

### Walking and talking for 10 seconds

[![Eight frames of a woman in a red jacket talking and gesturing on a city sidewalk](docs/samples/streamcore-fast-720p.png)](docs/samples/streamcore-fast-720p.mp4)

**[Watch with sound](docs/samples/streamcore-fast-720p.mp4)** · [Download 12 full render measurements](docs/samples/streamcore-fast.csv) · [Settings and limitations](docs/STREAMCORE.md#s26-ultra-measurements)

A Galaxy S26 Ultra rendered this scene in **11 minutes 49 seconds** using **More detail** and **Faster video and audio**. FastH3 generated one continuous shot at 288 × 512. Studio enlarged it to 720 × 1280 and exported 240 frames at 24 fps with 10 seconds of stereo audio. The speaker finishes her line without a break. Her voice still sounds slightly muffled and moving fingers sometimes leave trails.

The phone started cool. This timing includes export to the preview. Seven output sizes each finished under 15 minutes at least once across the tests. Performance varies with the scene, temperature and settings. Upscaling limits fine detail.

### Earlier 720p sample

[![Five frames of a woman in a blue jacket walking toward the camera on a city sidewalk](docs/samples/walk-720p.png)](docs/samples/walk-720p.mp4)

**[Watch with sound](docs/samples/walk-720p.mp4)** · [Download the benchmark CSV](docs/samples/walk-720p.csv)

A Galaxy S26 Ultra took **14 minutes 45 seconds** to generate this clip entirely on the phone. This sample was recorded on an earlier test build before the new audio controls. It serves as a baseline for listening tests. FastH3 generated 243 frames at 288 × 512 in one pass using seed 42. Studio upscaled them to 720 × 1280 and kept 240 frames at 24 fps. The picture and sound each last exactly 10 seconds. Fine detail is limited by the source resolution.

This was one cold-weather run. The battery started at 7.0 °C and peaked at 30.9 °C. The 885.19 seconds include encoding through preview readiness and exclude saving to Movies. Indoor performance may differ.

### Red paper boat

These two clips came from earlier MiniMax H3 runs on a Galaxy S26 Ultra. Select a preview to open the original MP4 with sound. Both clips use 384 × 384 pixels, 24 fps and seed 42.

[![Three frames from the first clip showing a red paper boat on water](docs/samples/boat-serial.png)](docs/samples/boat-serial.mp4)

**[Watch the single part](docs/samples/boat-serial.mp4)** · 22 frames · 0.92 seconds of video · 109.96 seconds to render.

[![Three frames from the recovered clip showing the boat moving to the right](docs/samples/boat-parts.png)](docs/samples/boat-parts.mp4)

**[Watch the resumed clip](docs/samples/boat-parts.mp4)** · 43 frames · 1.79 seconds of video · 131.04 seconds for the resumed run. Studio kept the first 22 frames and joined the next part at the shared frame.

> A red paper boat drifts across a shallow pool. The camera stays still.
>
> Gentle splashes and soft wind.

[See the measurements and limitations](docs/STREAMCORE.md#galaxy-s26-ultra-results) · [Download eight render timing records](docs/samples/stream-timings.csv) · [Download 10-second export checks](docs/samples/duration-tests.csv)

## StreamCore in 1.0.0-rc1

Open **Menu → MiniMax H3 video → Text → FastH3**. Choose **720p portrait** or **720p landscape**, or set a size and tap **Fast 10-second video** on supported phones. For the red jacket sample, choose **More detail** and **Faster video and audio**. For a shorter wait, try **Balanced**. See the [video guide](docs/GUIDE.md#make-a-video).

| Control | What it changes |
| --- | --- |
| Studio mic | Asks H3 for close, clear speech with less echo when you enter a spoken line. This can also change the picture. |
| High precision audio | Uses 32-bit calculations in the decoder's resampling filters. The [phone comparison](docs/STREAMCORE.md#high-precision-audio-experimental) showed faster decoding, with little audible difference in clarity. |
| Clearer speech | Brightens voices and reduces background noise before encoding. Narrows stereo sound. |

For image batches, MOSS can reuse prompt calculations. In a [three-image test](docs/STREAMCORE.md#comparing-moss-guidance-settings) on the S26 Ultra, the queue finished in **46.84 seconds** instead of **54.22 seconds**. All three PNGs matched the originals byte for byte.

Choose a resolution preset or enter width and height, then type the total length in seconds. Studio chooses the fewest supported parts, joins them and trims the end. **Adjust parts** provides manual control. **Show details** reveals performance measurements during generation. Interrupted jobs can resume from saved parts.


MOSS-Image remains the primary image engine, including text-to-image, image-to-image and inpainting.
MiniMax H3 is the sole supported video generator in this branch (text, first-frame and reference video, with native audio).
Older video graphs remain readable but must be updated to H3 to run. No existing model folders are deleted.
Open **Menu → MiniMax H3 video** to import an authorized folder, generate a clip, review its sound and save an MP4. **Animate** starts from a saved MOSS result. **Menu → MOSS image to image** opens an editable workflow.
See [StreamCore setup and testing](docs/STREAMCORE.md) for filenames, storage, scheduling and current limitations. The prerelease APK includes these controls.
H3 weights are separate. The [H3 license](https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE) excludes the US, EU, UK and South Korea, including offline use. Separate authorization is required there.

## Install

Choose **streamcore-fast** in the [1.0.0-rc1 prerelease](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/tag/v1.0.0-rc1). All three builds are debug-signed for ARM64. The earlier [streamcore-audio source](https://github.com/pragmaconflux/Pocket-Graph-Studio/tree/520e95b284b1c7c97c7260ebf6e6f10141d9b818) and [original video-controls tag](https://github.com/pragmaconflux/Pocket-Graph-Studio/tree/v1.0.0-rc1) remain available. Download [MOSS](docs/MODELS.md) or [MiniMax H3](docs/STREAMCORE.md) weights separately.

StreamCore Fast APK SHA-256 `d3b5f5bd6d8ac4d78163fad431ca171c1a72040081ddb431f1d5972cf680cb4d`

Save any open previews before updating. Installing an update restarts Studio. For video, open **Menu → MiniMax H3 video** after installation and follow the [video guide](docs/STREAMCORE.md). Steps 2–6 below set up MOSS for images.

1. Download `Pocket-Graph-Studio-1.0.0-rc1-streamcore-fast-debug.apk` and open it on the phone. To update, install over the old version. Do not uninstall first, because that deletes imported models.
2. On a PC, download the MOSS files into one folder. If you have a split pack, put [`join-models.ps1`](tools/join-models.ps1) in that folder and run:

   ```powershell
   powershell -ExecutionPolicy Bypass -File .\join-models.ps1
   ```

   It joins the parts, checks every SHA-256 and makes a `MOSS-S24` folder with five files (9.5 GB).
3. Copy the `MOSS-S24` folder to the phone's **Download** folder with a USB cable.
4. Open the app and choose **Use MOSS-S24 in place**, then pick that folder.
5. Tap **Generate** to try the workflow that is already open. Its seed is fixed, so it makes the same picture each time. For a different one, tap **KSampler** and choose **New seed every run**, then **Apply**.
6. For larger pictures, choose **Menu → Workflow → Import JSON or PNG** and open `PocketGraph-Refine-3072.json`.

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

The first five are the required pack. The other three are optional. All of them were published by their authors under Apache-2.0. [Sources, checksums and credits](docs/MODELS.md).

### Why is Huihui in five parts?

`Huihui-01.part` to `Huihui-05.part` are **one file cut into five pieces**: `Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf`. GitHub does not accept files over 2 GiB, and this one is 5.33 GB. Think of one film split across five discs.

- **You need all five.** One part does nothing by itself. They are not five models or five quality levels.
- **Nothing is lost.** Joined in order, they are byte for byte the same as the original file.

**Is it required?** No. Huihui is an optional replacement for the standard text encoder, the part that reads your prompt. It has its refusal training removed. It also powers optional offline chat and local prompt completion.

**Use it in Pocket Graph Studio.** You do not need to join anything:

1. Copy all five Huihui parts to your phone if using the split version. Allow about 11 GB of free space.
2. Open the **Load Text Encoder** node and tap **Import 5 parts**.
3. Select all five files together. The app checks each part and joins them for you.
4. When the check finishes, make sure Huihui is selected, then tap **Apply**. To go back, choose the standard encoder in the same node.

If the app says a part is missing, ended early or differs, download that part again, then select all five again.

**Use it in another app**, such as PocketPal or LM Studio. Those need the single `.gguf`, not the parts. Download **i1-Q4_0** from [Hugging Face](https://huggingface.co/mradermacher/Huihui-Qwen3.5-9B-abliterated-i1-GGUF), or join the parts yourself in the folder that holds them.

Windows Command Prompt:

```bat
copy /b Huihui-01.part+Huihui-02.part+Huihui-03.part+Huihui-04.part+Huihui-05.part Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf
```

macOS or Linux:

```sh
cat Huihui-0[1-5].part > Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf
```

The finished file should be exactly 5,325,940,384 bytes. Its SHA-256 is in [docs/MODELS.md](docs/MODELS.md).

## The High-res Refine workflow

[`workflows/PocketGraph-Refine-3072.json`](workflows/PocketGraph-Refine-3072.json) is the workflow for large pictures. It is separate from the 512 × 512 one that a new tab opens with, so [import it](#install) first. It draws a 1024 image, repairs faces, hands and feet, redraws the picture in tiles at 1536 to add detail, then enlarges it to 3072.

```mermaid
flowchart LR
  M[Load Diffusion Model] --> L[Load LoRA<br/>4-step]
  C[Load Text Encoder] --> P[Advanced Prompt]
  C --> N[Negative prompt]
  R[Up to 3 local Image References] -. automatic .-> K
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

## Normal Prompt

Open **Node library → Prompts → Normal Prompt** for one plain text box. Tap the node to type. Connect its output to the positive or negative input on KSampler. Studio connects the text encoder automatically if there is a single active encoder. Adding a node leaves existing sampler connections alone.

For a complete starting graph, select **Workflow templates → Normal Prompt**. It includes separate positive and negative text boxes. A negative prompt needs CFG above 1 for standard guidance. The node uses the same CLIPTextEncode format as earlier workflows, so existing CLIP Text Encode nodes open under the new name.

## Advanced Prompt (experimental, but working)

Advanced Prompt builds a **positive prompt** from smaller fields. It remains the default in new tabs. The fields and how they combine may change as the editor develops.

**How it works**

1. **Character tab.** Add a subject for each person or object, up to 16. Each has its own Basics, Appearance, Hair and Clothing fields. Fill in only what matters.
2. **Scene & style tab.** Say what is happening, and refer to subjects by number: `Subject 1 hands a cup to Subject 2`. There are also fields for setting, lighting, camera, mood and image quality.
3. **Preview tab.** Review or export the assembled text. Choose a local photo separately in **+ Node → Image Reference**.

Connect the node to **positive** on the KSampler. Things you do *not* want still go in a separate negative prompt.

**Example.** These fields:

| Field | Text | Weight |
| --- | --- | ---: |
| Subject 1, Age | adult | 1.0 |
| Subject 1, Hair color | silver | 1.0 |
| Subject 1, Upper body | yellow raincoat | 1.3 |
| Scene and action | Subject 1 waits at a tram stop in the rain | 1.0 |
| Lighting | soft evening light | 1.0 |

become this prompt:

```text
Subject 1 — age – adult, hair color – silver, upper body – (yellow raincoat:1.3)
Subject 1 waits at a tram stop in the rain
soft evening light
```

### Leaving a field blank

A blank field is skipped completely. Neither its name nor any text goes into the prompt. For example, leave **Headwear** blank and the prompt says nothing about headwear. Leave every field blank and that subject gets no description.

Blank means "not mentioned", not "none". The model can still add a hat by itself. To keep hats out, put `hat, headwear` in the negative prompt and set CFG above 1.

### Height and body shape

These are in **Appearance**, next to Body type. Type plain words.

| Field | Examples |
| --- | --- |
| Height | tall, 5 ft 4 in, a head shorter than Subject 2 |
| Breast size | small, medium, large |
| Butt size | small, round, wide |

- **Height shows best next to something**, such as a second person or a doorway. Alone in the frame, a subject has nothing to be measured against.
- **Keep Body type in agreement.** "Very slim" and "large" in different fields can pull the picture both ways.

### Animals, creatures and humanoids

A subject does not have to be a person. The field names are written for people, but you can type anything in them. Three tips:

- **Use Race for what it is**, such as `orange tabby cat` or `silver robot`. The app has no separate species field.
- **Leave out what does not fit.** An animal usually needs no Hair or Clothing. Put fur, scales or metal in **Skin**.
- **Say it again in Scene and action**, such as `Subject 1, an orange tabby cat, is running`. This helps make clear what Subject 1 is.

**Animal**, based on the cat in the [sample pictures](#sample-pictures):

| Field | What to type |
| --- | --- |
| Race | orange tabby cat, a real domestic cat |
| Facial features | green eyes, white whiskers, pink nose |
| Body type | lean, four legs, one long striped tail |
| Skin | short orange striped fur |
| Hands, Feet, Hair, Clothing | Leave blank |
| Scene and action | Subject 1, an orange tabby cat, is running toward the camera on all four paws |

**Non-human creature**, such as a dragon:

| Field | What to type |
| --- | --- |
| Race | green dragon |
| Facial features | long snout, amber eyes, two curved horns |
| Body type | large, four legs, two wings, long tail |
| Skin | overlapping green scales |
| Hands, Feet, Hair, Clothing | Leave blank |
| Scene and action | Subject 1, a green dragon, is resting on a rocky cliff with its wings folded |

**Humanoid**, such as a robot, elf or cat person:

| Field | What to type |
| --- | --- |
| Race | humanoid robot |
| Facial features | smooth face plate, glowing blue eyes |
| Body type | tall and slim, two arms, two legs, standing upright |
| Skin | brushed silver metal panels |
| Hands | metal hands with five fingers |
| Hair | Leave blank for a robot, or fill it in for an elf |
| Upper body | long brown coat |
| Scene and action | Subject 1, a humanoid robot, is walking through a busy market |

The dragon and robot are starting points and have not been tested on a phone.

**Matching negatives.** For an animal, try `person, human hands, clothes, extra legs, two tails`. For a humanoid, leave out words such as `person` and `clothes`, because they can work against what you want.

**Bypass Face / Hand / Foot Detail for animals and creatures.** That node looks for human features and can mistake a paw or snout for one.

### Controls

- **Weight** makes a field count more or less, from 0.1 to 2.0. Small changes such as 1.2 are a good start.
- **On/off switches** turn off a field, a section or a whole subject without deleting its text.
- **Lighting**, **Camera** and **Styles** in Scene & style help you compose and reuse descriptions. Use **Scene tools → Complete locally** for an optional suggestion from the installed Huihui model.
- **Duplicate** copies a subject, and **Character presets** save one to use again.
- **Expand subject descriptions** repeats a subject's details wherever the scene mentions it. Try it if details land on the wrong person.
- **Offline scene rewrite** suggests a new wording for the scene. You choose whether to use it.

**Limits.** With several subjects, the model can still mix up details between them. A prompt can hold 65,536 characters, but the model reads at most 8,192 tokens, and very long prompts are slower and use more memory.

## Examples

These two show a negative prompt at work. Same prompt, same seed 901, 512 × 512, four steps, CFG 1.25, made on a PC with the same model files.

| No negative prompt | Negative: `red flowers, roses, red petals` |
| :---: | :---: |
| ![Flowers without a negative prompt](docs/images/flowers.jpg) | ![Flowers with a negative prompt](docs/images/flowers-negative.jpg) |

> A still life photograph of a bouquet of flowers in a blue ceramic vase on a wooden table next to a sunlit window, natural colors, detailed petals, soft shadows.

| Example | Prompt |
| :---: | :---: |
| <img src="docs/images/lantern-fox-1024.jpg" width="300" alt="Fox with scarf and lantern"> | A detailed wildlife photograph of a red fox wearing a teal knitted scarf sitting beside a small brass lantern in a snow-covered pine forest at dawn, delicate fur, golden rim light, soft shadows, visible texture in the snow.<br><br>1024 × 1024, seed 42, 4 steps, CFG 1.25, PC |
| <img src="docs/images/cabin.jpg" width="300" alt="Red cabin in snow"> | A photograph of a small red wooden cabin with a green front door among snow-covered pine trees in bright winter sunshine, a blue sky with wispy white clouds, visible texture in the snow, natural colors.<br><br>512 × 512, seed 137, 4 steps, CFG 1.25, PC |

## Nodes

| Group | Nodes |
| --- | --- |
| Loaders | Load Diffusion Model, Load Text Encoder, Load VAE, Load LoRA, Load Image, Load Upscale Model |
| Prompts | Advanced Prompt, Normal Prompt (CLIP Text Encode), MOSS Layout Prompt, Negative Subtract, Regional Prompt, Subject, Environment, Lighting, Camera |
| Sampling | Empty Latent Image, KSampler (up to eight chained), VAE Decode |
| Reference and pose | Image Reference, Reference Strength, OpenPose Body, Apply ControlNet (SD 1.5) |
| Editing | Image to Image, Inpaint, Outpaint, Remove Background, Replace Background |
| Detail and size | Face / Hand / Foot Detail, High-res Refine, Upscale Image, Sharpen Detail |
| Output and wiring | Preview Image, Save Image, Reroute |
| Notes | Notes |

What each one does, and the settings to try first, is in the [user guide](docs/GUIDE.md).

## 0.9.8 prerelease

Open **Menu → Performance & recovery → Image processing** to choose Auto, NPU, GPU or CPU. The setting applies to Neural, Photo 2×, Anime 2× and Real-ESRGAN upscaling, face and hand detection, pose and background masks. It leaves MOSS generation settings alone.

**Benchmark image processors** compares the available routes to CPU output on this phone. Studio stores timings locally and chooses a verified route for each model and tile size. Some models or devices may only pass on CPU. See [how to test the routes](docs/TESTING.md#image-processors-in-098).

## Also included from 0.9.7

- [Normal Prompt](#normal-prompt) and its template are available alongside Advanced Prompt.
- The queue checks projected dimensions across the whole batch. Repeated sharpening applies every requested pass, including on writable images.
- Basic photo tools such as **Upscale a photo** can run without the MOSS pack. From setup, choose **Explore the canvas without a model**. Diffusion still needs MOSS.
- The engine reuses unchanged reference data within a queue and image buffers within each stage. It avoids unnecessary preview transfers and repeated checkpoint writes.
- **Performance & recovery** includes a [1024 px benchmark](docs/TESTING.md#engine-comparison-in-097), detailed timings and optional tile-level cooling. The v81 weight retention experiment starts off. Model files and sampling defaults are unchanged.

## What's new in 0.9.6

The UI-02 prerelease keeps the existing canvas nodes and updates the surrounding controls. Open **Menu → Create & manage** for templates, sketching, image edits, batches, groups and workflow versions. Use **Image Reference** for local photo guidance. See the [user guide](docs/GUIDE.md) for new tools and limits.

## What's new in 0.8.12

- **New default workflow:** 512 × 512, with prompts filled in and a Notes node that explains each step. Face / Hand / Foot Detail is included but off.
- **History** button beside Queue Prompt, showing the pictures themselves.
- **On/off switches** for each Advanced Prompt section and field.
- **+ Attach image** adds, connects and names an Image Reference in one tap.
- **Queue count**, such as 4/5, while several images are waiting.
- **Smaller popups** for typing a single value.

## What's new in 0.8.11

- **Results table.** Every run records its sizes, settings, times, memory and heat. [How to use and export it](docs/TESTING.md).

## What's new in 0.8.10

- **Clearer help on Face / Hand / Foot Detail:** it is for people, not animals.

## What's new in 0.8.9

- **Popup buttons stay on screen.** Delete is on the left, Cancel and Apply on the right, always in the last row.
- **Tabs** for open workflows.
- **Image titles**, before a run or afterwards.
- **Smaller popups** for single settings, and a tidier queue section.
- **New workflow** with High-res Refine already connected.

## Build it yourself

Windows, JDK 21, Android SDK platform 35 and build tools 34.0.0.

```powershell
.\tools\build-pocket.ps1
python tools\check_all.py --quick
```

Some native binaries and model files are distributed separately from the source tree. Before building, open the matching release APK as a ZIP and copy any missing files under `assets` to `app/src/main/assets`. From `lib/arm64-v8a`, copy only the following files into `app/src/main/jniLibs/arm64-v8a` to avoid duplicating libraries provided by Gradle.

```text
liblabblend.so
liblabmoss.so
libnmjs.so
libnmmp3.so
libnmqnn.so
libpocketchat.so
libpocketpixels.so
libstable_diffusion_core.so
```

Gradle resolves ONNX Runtime and the image processor QNN libraries on the first build. Use `-Offline` once dependencies are cached. These setup steps have not been tested on a second PC. An APK signed with a different key cannot update the released one.

`backend/`, `backend-patches/`, `engines/`, `guide/` and `docs/BUILDING.md` come from the original project and describe Nightmare Mobile. Studio's own engine changes are in `tools/shared/`.

## Credits and licence

Pocket Graph Studio is a modified version of **[Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile/tree/8d02947f57363411141b45df4e123d5a6f1cd819)** by Abraham Paul Jaison, which builds on [Local Dream](https://github.com/xororz/local-dream) by xororz. It is not affiliated with or endorsed by either project, ComfyUI, OpenMOSS, Samsung or Qualcomm.

The code is under [CC BY-NC 4.0](LICENSE): credit the authors, and no commercial use. The app includes third-party libraries and models under their own terms, listed in [NOTICE](NOTICE). The model files keep their own licences.
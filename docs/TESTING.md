# Testing and results

[Image queues](#image-queues) · [Image processor tests](#image-processors) · [Earlier size tests](#results) · [Experimental video](#experimental-video)

## Image queues

These Galaxy S26 Ultra measurements come from the 1.0.0-rc1 development cycle. Each test used the four-step MOSS model and produced three previews. Times are sums of per-image timings. Each comparison used the same settings and seeds for its two runs. All nine images in the three paired tests matched the corresponding control PNG files byte for byte.

| Change across the queue | Control | Reuse | Reduction |
| --- | ---: | ---: | ---: |
| Guidance 1.25, 1.50 and 1.75 at 512 × 512 | 54.215 s | 46.842 s | 13.6% |
| Brass, silver, then brass again at 512 × 512 | 52.467 s | 49.025 s | 6.6% |
| 512 × 512, 1024 × 1024, then 512 × 512 | 73.293 s | 68.011 s | 7.2% |

In the first comparison, time spent reading the prompt fell from 10.66 to 3.46 seconds. In the mixed-size comparison it fell from 10.37 to 5.83 seconds. Other stages also varied. These are individual pairs, not guarantees.

A separate three-image **1024 × 1024** series took 36.362, 32.722 and 35.795 seconds. The second image used a new seed with the same prompt. The third changed the prompt. This series provides a timing reference only.

[See the lanterns](../README.md#sample-pictures) · [Download all 21 image timings](samples/moss-s26.csv) · [Reproduce the guidance comparison](STREAMCORE.md#comparing-moss-guidance-settings)

## What the app records

Each image run adds one row to a results table, including runs that fail or are stopped. The newest 300 are kept.

| Recorded | Not recorded |
| --- | --- |
| Date, app version, phone model, Android version | Prompts and pictures |
| Start size, final size, steps, CFG, sampler, seed | File names, folders and image titles |
| LoRA strengths, model and text encoder | LoRA names |
| Total, text, diffusion and decode times | Serial numbers or account details |
| Each image node: size in and out, settings, time | How good the picture looks |
| Peak app memory, lowest free memory | |
| Battery temperature, hottest heat level, charging | |
| Whether the model was already loaded, and any reuse | |

## Export it

- **Export logs…** in the menu saves the table and the event log in one text file. Best for finding a problem.
- **Test grid & benchmarks → Export results table** saves the table alone, ready to paste into a GitHub page.

## Image processors

1. Open **Menu → Performance & recovery → Image processing** on a cool phone with at least 1600 MiB of available RAM. Choose **Benchmark image processors**. The test unloads MOSS and uses local synthetic inputs for four upscalers, two detectors, MoveNet and U²-Net.
2. Each route runs once from startup and three more times with the same session. Auto estimates job time by adding startup and first inference to the median warm time for each remaining call. It includes the CPU first-tile check for accelerated upscaling. The table estimates cost per tile for 16 tiles or the total for one detection, pose or mask. Real jobs use the actual tile count.
3. Run a fixed photo through each neural upscale model. Repeat with Auto and with CPU, NPU and GPU selected. Check **Latest node times** and **Export logs** for the actual routes. Repeat with a face, hands, a pose and a cutout. Confirm that a rejected route recomputes on CPU and cancellation stops the job. Run the benchmark again to retry rejected routes.
4. Compare the same output dimensions, tile edges, transparency, detections, body landmarks and foreground boundaries. For multi-tile images repeat after changing the RGB tile size. Timings are scoped to APK version, system build, model, tile size and CPU threads. Existing workflows can retain a fixed device.

Accelerated sessions require full provider support for the graph. The comparison rejects nonfinite results, absolute errors above 0.002 for luminance or 0.004 for RGB, box differences above one model pixel and differences above 0.01 for scores, pose values or masks. On a driver failure Studio retries the current input on CPU. A rejected accelerator remains excluded for that configuration until retested.

The host check `CheckHardware` runs the model shape rewrite against the packaged models, compares CPU outputs, checks native library packaging and exercises simulated errors and cancellation. Actual NPU and GPU eligibility and speed require a compatible phone.

## Image engine comparison

Open **Menu → Performance & recovery**. The 512 px probe runs two different seeds with a shared prompt. **Benchmark MOSS · 1024 px** first restarts the local backend and clears the graph cache. It runs three four-step previews without saving to the gallery or replacing your canvas.

| Run | Change | What to look for |
| --- | --- | --- |
| 1 | Fresh engine, fixed seed | Startup, prompt encoding, sampling and decode |
| 2 | Same prompt, new seed | Text cache hit and repeated-generation time |
| 3 | Same seed as run 2, changed prompt | Cost of encoding new text |

Android may still have files cached. Exclude whole-image cache hits from sampling comparisons.

On Hexagon v81, test **Keep MOSS weights · experimental** off and on with matching starting heat, charger state and app settings. It starts off. The experiment applies to stock single-pass generation up to 1024 pixels per edge without extra adapters or references. It requires at least 8 GiB free at launch, respects learned memory caps and uses streaming when conditions are unsuitable. It leaves v75 unchanged. A retention request means Studio asked to keep diffusion weights. Confirm any benefit from completed run times.

Alternate at least five pairs, cooling between tests. Compare the median and range for each run separately. Check for changes in output, failures and peak heat. **Cooling pauses** waits at job, pass, crop and tile boundaries when Android reports severe heat. Stop cancels that wait. A single native call may take time to return.

**Export logs** includes benchmark rows for the latest 200 completed jobs. The results table also includes failures. Queue time precedes the job. Elapsed time includes picker and cooling waits during the job. Active time excludes those waits. Text, diffusion and decode occur inside base generation. Checkpoint, tile, resizing and PNG times overlap their parent stages. Avoid adding all columns together. App PSS is sampled for the app process alone. Lowest free memory is device-wide.

Compare the same 1024 input with and without the 3072 workflow's Detail, Refine and Upscale stages. Inspect edges, transparency, texture and seams. Compare sparse and dense masks. Test cancel and resume between crops. Calibration reports the median of three warm Real-ESRGAN CPU calls per setting plus one complete four-tile Neural resize with setup.

## Size test

This times the first picture alone.

1. Bypass High-res Refine, Upscale Image, Face / Hand / Foot Detail and Sharpen Detail.
2. Keep the four-step LoRA on at 1.0, with 4 steps. Use one prompt, one CFG, a fixed seed and batch 1.
3. Unplug the phone, close other apps, and let it cool for 3 to 5 minutes between runs.
4. Run 1024 × 1024 twice. The first run includes loading the model.
5. Run 1152, 1280, 1408 and 1536 square. 1792 and 2048 are optional and heavy.
6. Run 1024 × 1024 once more, to see how much heat slowed the phone.

If a run only returns the earlier picture, the table says `base image reused`. Change the seed and run it again. Stop if the phone is uncomfortably hot.

## Refine and upscale test

Start from 1024 × 1024 and turn on one node at a time: Refine only, Upscale only, then both.

## Results

**Historical image size comparison.** These runs used 0.8.9. For current queue timings see [Image queues](#image-queues).

### Size test, 25 December 2026

All results below are from a **Galaxy S26 Ultra**. App 0.8.9, Snapdragon 8 Elite Gen 5, 4 steps with the four-step LoRA, CFG 1.25, Euler, Qwen encoder. One prompt, one seed (170593567), except 2048, which used a different seed. **One run per size**, so treat these as a guide.

| Size | Diffusion | Whole picture | Battery, start to peak | Heat level, start to peak | Lowest free memory |
| --- | --- | --- | --- | --- | --- |
| 1024 × 1024 | 35 s | 46 s | 40.3 to 44.5 °C | Moderate to Severe | 2.3 GB |
| 1152 × 1152 | 52 s | 57 s, prompt reused | 44.9 °C | Severe to Critical | 2.6 GB |
| 1280 × 1280 | 59 s | 73 s | 37.1 to 42.8 °C | Normal to Severe | 2.4 GB |
| 1408 × 1408 | 89 s | 109 s | 42.8 to 45.4 °C | Severe to Critical | 2.1 GB |
| 1536 × 1536 | 238 s, see below | 266 s | 45.4 to 47.1 °C | Critical | 1.9 GB |
| 1792 × 1792 | 201 s | 232 s | 47.1 to 47.8 °C | Critical | 1.5 GB |
| 2048 × 2048 | 283 s | 309 s | 35.2 to 44.3 °C | Light to Critical | 2.1 GB |

- **The 1536 time includes a pause of about two minutes.** The log stops and the battery cools during it. The cause is not known. Without it, diffusion took roughly two minutes.
- **Starting heat differed.** 1280 to 1792 ran back to back, so the later sizes started hotter. The times do not compare sizes on equal terms.
- **1024, 1152 and 2048 come from runs that had Refine and Upscale on.** The times and memory above cover only the first picture. The app closed later in the 2048 run, during Refine, for an unknown reason.

**The pictures.** One prompt, a cat running down an alley, and seed 170593567 for all six. Tap one for full size. These are JPEG copies of the saved pictures. There is no 2048 picture here.

| <a href="images/size-test/cat-1024.jpg"><img src="images/size-test/cat-1024.jpg" width="260" alt="Orange tabby cat running down a wet brick alley"></a> | <a href="images/size-test/cat-1152.jpg"><img src="images/size-test/cat-1152.jpg" width="260" alt="Orange tabby cat running down a wet brick alley, with two tails"></a> | <a href="images/size-test/cat-1280.jpg"><img src="images/size-test/cat-1280.jpg" width="260" alt="Orange tabby cat running down a wet brick alley"></a> |
| --- | --- | --- |
| **1024 × 1024**<br>Diffusion 35 s, whole picture 46 s<br>Battery 40.3 to 44.5 °C<br>Clean, one tail | **1152 × 1152**<br>Diffusion 52 s, whole picture 57 s, prompt reused<br>Battery 44.9 °C<br>Two tails | **1280 × 1280**<br>Diffusion 59 s, whole picture 73 s<br>Battery 37.1 to 42.8 °C<br>Clean, one tail |
| <a href="images/size-test/cat-1408.jpg"><img src="images/size-test/cat-1408.jpg" width="260" alt="Orange tabby cat running down a wet brick alley"></a> | <a href="images/size-test/cat-1536.jpg"><img src="images/size-test/cat-1536.jpg" width="260" alt="Orange tabby cat running down a wet brick alley, with two tails"></a> | <a href="images/size-test/cat-1792.jpg"><img src="images/size-test/cat-1792.jpg" width="260" alt="Orange tabby cat running down a wet brick alley, with uneven color"></a> |
| **1408 × 1408**<br>Diffusion 89 s, whole picture 109 s<br>Battery 42.8 to 45.4 °C<br>Clean, most natural detail | **1536 × 1536**<br>Diffusion 238 s, whole picture 266 s, including a pause of about 2 minutes<br>Battery 45.4 to 47.1 °C<br>Two tails | **1792 × 1792**<br>Diffusion 201 s, whole picture 232 s<br>Battery 47.1 to 47.8 °C<br>Uneven color, blocky patches, no visible tail |

1152 failed where 1280 and 1408 did not, so one seed cannot show a size limit. On this evidence, 1280 suits everyday use and 1408 suits more detail.

### Prompt and workflow

Workflow: [`size-test-cat-1024.json`](../workflows/size-test-cat-1024.json), taken unchanged from the saved 1024 picture. The six size test pictures have the same workflow except for width and height. To repeat a size, import the file and change those two numbers.

Refine, Upscale and Face / Hand / Foot Detail are bypassed in this file.

**Positive prompt**, as typed into the Advanced Prompt node:

| Field | Text |
| --- | --- |
| Subject 1: gender | Male |
| Subject 1: age | Adult |
| Subject 1: race | Orange tabby cat, a real domestic cat |
| Subject 1: face | green eyes, white whiskers, pink nose, alert ears |
| Subject 1: skin | lean and athletic, four legs, long striped tail |
| Scene | Subject 1, an orange tabby cat, is running toward the camera on all four paws, mid-stride, with its front paws off the ground. |
| Environment | A narrow city alley with brick walls, wet pavement, a few puddles and blurred trash cans in the background. |
| Light | Warm late afternoon sunlight from behind, with soft shadows and a glowing edge on the fur. |
| Camera | Low angle at cat height, 85mm lens, fast shutter speed, blurred background. |
| Mood | Candid wildlife-style photograph, energetic, natural colors. |
| Quality | Sharp focus on the eyes and face, detailed fur texture. |

**Negative prompt:**

```text
person, human, human face, human hands, clothes, collar, leash, kitten, second cat, multiple animals, extra legs, missing legs, extra paws, extra tail, two tails, fused legs, deformed paws, twisted body, bad anatomy, deformed face, crossed eyes, uneven eyes, sitting, standing still, lying down, gray fur, black fur, cartoon, anime, painting, illustration, 3d render, plastic fur, smooth fur, blurry cat, out of focus face, low quality, noise, jpeg artifacts, oversaturated, text, watermark, logo, border
```

### Refine and Upscale limit

A 1152 × 1152 start with Refine 1.5× and Upscale 2× stopped at Upscale, after 272 s in Refine. The result would have been 3456 × 3456, which is over the app's 9.4 megapixel limit.

## Experimental video

The [MiniMax H3 measurements](STREAMCORE.md#s26-ultra-measurements) cover a ten-second walking and talking scene with seed 42 on a Galaxy S26 Ultra. Each full export has 240 frames at 24 fps and 10 seconds of stereo sound. The [14-run table](samples/streamcore-fast.csv) includes setup, generation, pauses and export to preview. Saving to Movies is separate.

For a repeatable comparison use the same prompt, seed, source size and processing settings. Record starting temperature and any pauses. Use **Show details → Save measurements** in the video panel. Compare total render time across attempts. An interrupted job may only have a lower bound.

### Fast resizing

[Watch the original](samples/resize-original.mp4) · [Watch the faster resize](samples/resize-fast.mp4) · [Download the three test records](samples/resize-s26.csv)

FastH3 generated the same raw picture and stereo sound at 352 × 416 in each test. The first output was 928 × 1088. The edit changed the output to 544 × 640. Studio offered 48 compatible sizes. Only one destination was timed.

| Run | Full render | Paused during render | Test cooldown before resize | Resize only |
| --- | ---: | ---: | ---: | ---: |
| Earlier build, rebuild picture and sound | 11 min 31.9 sec | None | Unmeasured | 144.953 s |
| StreamCore Fast, first attempt | 14 min 37.1 sec | None | 10 min limit reached | Did not start |
| StreamCore Fast, repeat | 27 min 5.6 sec | 13 min 20.2 sec | 9 min 8.7 sec | 3.468 s |

**What the result means.** The successful edit used saved picture and sound, skipped all generation and decoding, and took 141.485 seconds less than the earlier edit. The earlier build also used an older encoder path. The 41.8× difference covers the whole edit and cannot be attributed to frame reuse alone. The repeat included a longer wait allowance in the test runner. The app and temperature threshold stayed the same.

**Quality.** Both sizes kept 240 distinct frames, regular timestamps, zero initial audio offset and identical AAC audio. The newer 544 × 640 video averaged 1.40 Mb/s compared with 3.66 Mb/s on the earlier build. It looked slightly softer. Raw inputs matched, but the encoded pictures differed. Speech still sounded somewhat hollow and some gestures blurred.

**Storage.** Studio cleared the temporary scene after the test. The two released MP4s contain only the finished picture and sound. See [Quick resize instructions](GUIDE.md#resize-an-existing-scene) and the [device test procedure](STREAMCORE.md#resize-or-change-the-sound-of-a-finished-scene).

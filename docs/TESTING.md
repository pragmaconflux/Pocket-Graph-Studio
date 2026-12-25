# Testing and results

How to measure Pocket Graph Studio on a phone, and where the measurements go. Needs 0.8.11 or newer.

## What the app records

Every run adds one row to a results table, including runs that fail or are stopped. The newest 300 are kept.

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

### Galaxy S26 Ultra, 25 December 2026

App 0.8.9, Snapdragon 8 Elite Gen 5, 4 steps with the four-step LoRA, CFG 1.25, Euler, Qwen encoder. One prompt, one seed (170593567), except 2048, which used a different seed. **One run per size**, so treat these as a guide.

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

**What the pictures looked like**, from one prompt of a running cat:

| Size | Result |
| --- | --- |
| 1024, 1280, 1408 | Clean, one tail. 1408 had the most natural detail |
| 1152, 1536 | Two tails |
| 1792 | Uneven color, blocky patches, no visible tail |

1152 failed where 1280 and 1408 did not, so one seed cannot show a size limit. On this evidence, 1280 suits everyday use and 1408 suits more detail.

### Refine and Upscale, same phone and day

| Start | Refine 1.5× | Upscale 2× | Result |
| --- | --- | --- | --- |
| 1024 × 1024 | 210 s | 8 s | Finished at 3072 × 3072 in 4 min 33 s |
| 1152 × 1152 | 272 s | Stopped | 3456 × 3456 is over the app's 9.4 megapixel limit |

The 3072 picture had heavier contrast, smeared brick and grittier ground than its 1024 original.

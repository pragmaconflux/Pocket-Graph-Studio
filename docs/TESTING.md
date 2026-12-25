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

No four-step runs have been recorded with this table yet. When they are, note anything the app cannot see, such as doubled limbs or stretched shapes, and the first size where it appears.

<p align="center"><img src="icon.png" width="104" alt="Pocket Graph Studio"></p>

# Pocket Graph Studio

Create and edit images offline on Android with **MOSS-Image**. Start with a ready-to-run workflow or connect your own prompts, references, and image tools on a touch canvas. Studio runs on the phone's Snapdragon processor and has no network permission.

**[Download Studio 1.0.0-rc1 for Android](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/download/v1.0.0-rc1/Pocket-Graph-Studio-1.0.0-rc1-streamcore-fast-debug.apk)** · [Install](#install) · [User guide](docs/GUIDE.md) · [Model files](docs/MODELS.md) · [Experimental video](#experimental-video) · [Release notes](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/tag/v1.0.0-rc1)

> **Prerelease** · StreamCore Fast is the general RC1 build. For the Snapdragon Galaxy S24+, see [finishing edits and Negative Subtract](docs/GUIDE.md#finishing-edits-on-the-snapdragon-galaxy-s24) and [build details](docs/HISTORY.md#galaxy-s24-detail-build). Both ARM64 builds are debug-signed. Model weights are separate.

## Sample pictures

The Galaxy S26 Ultra drew these three **512 × 512** images in one queue. Each used the same starting seed and prompt. Increasing guidance changes how closely the image follows the prompt.

| Guidance 1.25 | Guidance 1.50 | Guidance 1.75 |
| :---: | :---: | :---: |
| [![Brass lantern by a window, guidance 1.25](docs/samples/moss-queue-1.png)](docs/samples/moss-queue-1.png) | [![Brass lantern by a window, guidance 1.50](docs/samples/moss-queue-2.png)](docs/samples/moss-queue-2.png) | [![Brass lantern by a window, guidance 1.75](docs/samples/moss-queue-3.png)](docs/samples/moss-queue-3.png) |
| 18.05 seconds | 14.36 seconds | 14.44 seconds |

The second and third images reused the prompt. A separate 1024 × 1024 test took **32.7–36.4 seconds per picture**. [Current results](docs/TESTING.md#image-queues) · [Earlier size comparison](docs/TESTING.md#results) · [Cat workflow](workflows/size-test-cat-1024.json)

## Install

Studio requires Android 12 or newer. Testing covers the Snapdragon **Galaxy S24+** (8 Gen 3) and **Galaxy S26 Ultra** (8 Elite Gen 5). The smallest tested configuration had 12 GB of RAM.

1. Choose the [general RC1 APK](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/download/v1.0.0-rc1/Pocket-Graph-Studio-1.0.0-rc1-streamcore-fast-debug.apk) or the [Galaxy S24+ detail build](docs/HISTORY.md#galaxy-s24-detail-build) and open it on the phone. For an update, save any open preview first and install over your existing copy. Uninstalling deletes private app data.
2. For image generation, get the [five MOSS files](docs/MODELS.md#required-pack) and put them together in **Download/MOSS-S24**. The folder takes 9.46 GB. Already have the folder? Keep using it.
3. In Studio, tap **Use MOSS-S24 in place** and select the folder. This keeps one copy of the model.
4. Open **Advanced Prompt**, describe your image and tap **Generate**. The starter workflow makes a 512 × 512 image. Find saved pictures in **Pictures/PocketGraphStudio**.

To try the canvas or upscale an existing photo before setting up MOSS, choose **Explore the canvas without a model**.

<details>
<summary>APK name, SHA-256 and source</summary>

`Pocket-Graph-Studio-1.0.0-rc1-streamcore-fast-debug.apk`

`d3b5f5bd6d8ac4d78163fad431ca171c1a72040081ddb431f1d5972cf680cb4d`

[Matching app source](https://github.com/pragmaconflux/Pocket-Graph-Studio/tree/e3273129eb40912fdd7ca9dd7ce6f3a5845ae841) · [Earlier builds and changes](docs/HISTORY.md)

</details>

## Working with images

| I want to… | Start here |
| --- | --- |
| Draw from a description | [Write a plain or structured prompt](docs/WORKFLOWS.md#normal-prompt) |
| Guide the image with a photo | [Use up to three image references](docs/GUIDE.md#image-references) |
| Change one area or extend the frame | [Edit, mask or extend an image](docs/GUIDE.md#create-and-manage) |
| Get a sharper, larger picture | [Refine and upscale to 3072 × 3072](docs/WORKFLOWS.md#the-high-res-refine-workflow) |
| Compare prompts and settings | [Queue images and revisit saved workflows](docs/GUIDE.md#making-a-picture) |

Studio opens its own JSON workflows, saved PNGs and supported ComfyUI MOSS workflows. Arbitrary ComfyUI custom nodes are unsupported.

## Image performance

On the Galaxy S26 Ultra, Studio reused prompt calculations across three-image queues. Each image still went through all four sampling steps. **Every image matched its control pixel for pixel.**

| Three-image test | Earlier behavior | With prompt reuse | Time saved |
| --- | ---: | ---: | ---: |
| Change prompt strength at 512 × 512 | 54.22 s | 46.84 s | 13.6% |
| Alternate two prompts at 512 × 512 | 52.47 s | 49.03 s | 6.6% |
| Mix 512 and 1024 pixel images | 73.29 s | 68.01 s | 7.2% |

Each row is one paired test. These numbers measure a queue, so they do not predict first-image speed. [See the comparison images and methods](docs/TESTING.md#image-queues).

<a id="streamcore-video-samples"></a>

## Experimental video

**MiniMax H3** generates short videos with stereo sound on supported phones. Try **Menu → MiniMax H3 video → Text → FastH3**. It requires [separate weights and permission](docs/STREAMCORE.md#local-packs). FastH3 uses 17.53 GB. The image workflow works independently of H3.

### Walking and talking for 10 seconds

[<img src="docs/samples/streamcore-fast-720p.png" width="560" alt="Eight frames of the speaking and walking test on a city sidewalk">](docs/samples/streamcore-fast-720p.mp4)

**[Watch with sound](docs/samples/streamcore-fast-720p.mp4)** · [Try these settings](docs/GUIDE.md#make-a-video) · [All 14 measured renders](docs/samples/streamcore-fast.csv)

The Galaxy S26 Ultra made this portrait clip in **11 min 49 sec** starting cool. It generated one shot at 288 × 512, then enlarged it to 720 × 1280. The voice stays continuous but can sound muffled. Fingers can blur in motion.

| Ten-second test | Generated → exported | Time to preview |
| --- | --- | ---: |
| Square, native | 384 × 384 → 384 × 384 | 11 min 31 sec |
| Portrait, Balanced | 256 × 448 → 544 × 960 | 10 min 15 sec |
| Portrait, More detail | 288 × 512 → 720 × 1280 | 11 min 49 sec |
| Landscape, profiling enabled | 512 × 288 → 1280 × 720 | 11 min 39 sec |
| Latest two runs on the published APK | 352 × 416 → 928 × 1088 | 14 min 37 sec and 27 min 6 sec |
| Full native portrait, five parts | 544 × 960 → 544 × 960 | 53 min 14 sec |

The table includes time spent cooling. The 27-minute run paused for **13 min 20 sec**. Seven output sizes finished under 15 minutes at least once. That target depends on temperature, scene and settings. Enlarging a frame cannot restore native detail.

### Faster resizing

Changing a completed scene from **928 × 1088 to 544 × 640** took **3.468 seconds** with saved frames, compared with **144.953 seconds** on an earlier build. The new file kept all 240 frames and identical audio. It used a lower video bitrate and looked slightly softer.

The timer covers the edit alone. The first test timed out while cooling after generation. The repeat waited another 9 min 9 sec before timing the resize. [See the full test](docs/TESTING.md#fast-resizing).

[Original clip](docs/samples/resize-original.mp4) · [Resized clip](docs/samples/resize-fast.mp4) · [Resize data](docs/samples/resize-s26.csv) · [All experimental results and earlier samples](docs/STREAMCORE.md#s26-ultra-measurements)

## Project resources

[Build Studio](docs/BUILDING.md) · [Run benchmarks](docs/TESTING.md) · [Downloadable workflows](docs/WORKFLOWS.md) · [Release history](docs/HISTORY.md) · [Report a problem](https://github.com/pragmaconflux/Pocket-Graph-Studio/issues)

## Credits and licence

Pocket Graph Studio is a modified version of [Nightmare Mobile](https://github.com/AbrahamPaulJ/nightmare-mobile/tree/8d02947f57363411141b45df4e123d5a6f1cd819) by Abraham Paul Jaison, which builds on [Local Dream](https://github.com/xororz/local-dream) by xororz. It is independent of the original projects, ComfyUI, OpenMOSS, Samsung and Qualcomm.

The code is licensed under [CC BY-NC 4.0](LICENSE). Credit the authors and use it for noncommercial purposes. See [NOTICE](NOTICE) for third-party components and the [model list](docs/MODELS.md) for sources and licences.

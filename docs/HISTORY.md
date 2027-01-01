# Release history

For the current Android download see [Install Studio](../README.md#install). Older entries describe when features were introduced. Settings, defaults and model support have changed since those builds.

## Galaxy S24+ detail build

Look for `Pocket-Graph-Studio-1.0.0-rc1-S24-Subtract-Detail.apk` in [GitHub Releases](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases). It uses the same Android package, version code 802 and debug signing certificate as StreamCore Fast. Save any open preview and install over RC1 to keep your workflows and settings.

SHA-256 `64d4e8231f3c2ac8e74582ec4c84079cba0510ff50b601c5a3e745dacd7bd850`

The Snapdragon S24+ can share one sampler between Negative Subtract and Face / Hand / Foot Detail. Finishing edits can reuse the decoded base. Face-only edits can also reuse an identical face tile. The Galaxy S26 Ultra keeps its existing rendering path. See [setup](GUIDE.md#finishing-edits-on-the-snapdragon-galaxy-s24) and [measurements](STREAMCORE.md#reusing-a-decoded-moss-image-on-hexagon-v75).

## 1.0.0-rc1

Three debug builds share [this prerelease](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/tag/v1.0.0-rc1). The filenames distinguish them. GitHub's automatic source archives point to the original tag.

| APK name contains | Changes | Matching source |
| --- | --- | --- |
| **streamcore-fast** · general RC1 | Faster image queues and experimental video with 10-second presets, continuous speech controls and quick resizing | [e3273129](https://github.com/pragmaconflux/Pocket-Graph-Studio/tree/e3273129eb40912fdd7ca9dd7ce6f3a5845ae841) |
| streamcore-audio | Portrait 720p, audio decoder controls and shorter final parts | [520e95b2](https://github.com/pragmaconflux/Pocket-Graph-Studio/tree/520e95b284b1c7c97c7260ebf6e6f10141d9b818) |
| video-controls | Original candidate with manual duration and resolution controls | [v1.0.0-rc1](https://github.com/pragmaconflux/Pocket-Graph-Studio/tree/v1.0.0-rc1) |

The S26 Ultra [resize test](TESTING.md#fast-resizing) used the published StreamCore Fast APK. The follow-up changes extend the test runner's cooling timeout and document the results. The app itself is unchanged.

## 0.9.8 image processing

Open **Menu → Performance & recovery → Image processing** to choose Auto, NPU, GPU or CPU. The setting applies to Neural, Photo 2×, Anime 2× and Real-ESRGAN upscaling, face and hand detection, pose and background masks. It leaves MOSS generation settings alone.

**Benchmark image processors** compares the available routes to CPU output on this phone. Studio stores timings locally and chooses a verified route for each model and tile size. Some models or devices may only pass on CPU. See [how to test the routes](TESTING.md#image-processors).

## 0.9.7

- [Normal Prompt](WORKFLOWS.md#normal-prompt) and its template are available alongside Advanced Prompt.
- The queue checks projected dimensions across the whole batch. Repeated sharpening applies every requested pass, including on writable images.
- Basic photo tools such as **Upscale a photo** can run without the MOSS pack. From setup, choose **Explore the canvas without a model**. Diffusion still needs MOSS.
- The engine reuses unchanged reference data within a queue and image buffers within each stage. It avoids unnecessary preview transfers and repeated checkpoint writes.
- **Performance & recovery** includes a [1024 px benchmark](TESTING.md#image-engine-comparison), detailed timings and optional tile-level cooling. The v81 weight retention experiment starts off. Model files and sampling defaults are unchanged.

## What's new in 0.9.6

The UI-02 prerelease keeps the existing canvas nodes and updates the surrounding controls. Open **Menu → Create & manage** for templates, sketching, image edits, batches, groups and workflow versions. Use **Image Reference** for local photo guidance. See the [user guide](GUIDE.md) for new tools and limits.

## What's new in 0.8.12

- **New default workflow:** 512 × 512, with prompts filled in and a Notes node that explains each step. Face / Hand / Foot Detail is included but off.
- **History** button beside Queue Prompt, showing the pictures themselves.
- **On/off switches** for each Advanced Prompt section and field.
- **+ Attach image** adds, connects and names an Image Reference in one tap.
- **Queue count**, such as 4/5, while several images are waiting.
- **Smaller popups** for typing a single value.

## What's new in 0.8.11

- **Results table.** Every run records its sizes, settings, times, memory and heat. [How to use and export it](TESTING.md).

## What's new in 0.8.10

- **Clearer help on Face / Hand / Foot Detail:** it is for people, not animals.

## What's new in 0.8.9

- **Popup buttons stay on screen.** Delete is on the left, Cancel and Apply on the right, always in the last row.
- **Tabs** for open workflows.
- **Image titles**, before a run or afterwards.
- **Smaller popups** for single settings, and a tidier queue section.
- **New workflow** with High-res Refine already connected.

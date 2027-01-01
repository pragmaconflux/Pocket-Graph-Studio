# Experimental video with MiniMax H3

[Studio home](../README.md) · [Getting started](GUIDE.md#make-a-video) · [Model files](#local-packs) · [S26 Ultra measurements](#s26-ultra-measurements) · [Resize results](TESTING.md#fast-resizing)

**1.0.0-rc1 · StreamCore Fast** runs H3 on a supported phone. The latest two ten-second generations at 928 × 1088 took **14 min 37 sec** and **27 min 6 sec**. The second included **13 min 20 sec** of heat pauses. A separate edit took **3.468 seconds** using cached frames. Large outputs use upscaling in Fast mode. Expect some softness in speech, distortion around moving hands and occasional changes of voice across parts.

StreamCore 1.0.0-rc1 is an experimental ARM64 build for Hexagon v75 and v81. Device validation is in progress. Model weights are separate and the Android manifest still removes network permissions. The [MiniMax H3 community license](https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE) excludes the United States, EU, UK and Republic of Korea. In excluded regions obtain separate authorization before using the weights, including for private offline use. The in-app confirmation records no identity and does not grant a license.

## Make a clip

1. Open **Menu → MiniMax H3 video**. Choose Text or First frame for FastH3. Reference subject uses the separate Ref2VA pack. **Animate** on a saved MOSS image sets it as the opening frame.
2. Confirm permission and choose **Use folder in place** for FastH3. Select **Internal storage → PSG → H3** or another local subfolder with the files below and approve the Android folder prompt. If access is lost, use **Reconnect FastH3 folder** and grant read access to the same directory. Studio keeps read-only handles, links and verification metadata. Leave the files there. The Reference pack still uses a private import. Either filename in each row works. Keep one copy of each file in that folder. The Android folder picker may prevent selecting the Downloads root.
3. Describe the action. Camera, speaker, dialogue and sound fields are optional. Review the structured prompt before rendering. Pasting a full structured H3 prompt bypasses the extra fields. The existing H3 formatter handles clip length.
4. For first-frame input, check the opening crop. **Keep more of the picture** suggests a better shape when one fits the chosen duration. The center crop preserves proportions. Pick a **Resolution** preset or type a width and height in multiples of 32 from 384 to 1344 pixels. Some combinations are too large for the phone. Enter the total **Video length (seconds)**, for example 10 at 960 × 544. Studio chooses the fewest supported parts, joins them and trims extra video and audio from the end. Timing is rounded to the nearest frame at 24 frames per second. Reference subject mode supports one part. **Adjust parts** lets you override the automatic choice and resets the trim. More parts extend the clip and may introduce changes in appearance at joins. For a quick test, choose **384 × 384 test clip**. Use a fixed nonzero seed for comparisons.
5. Generate with the panel open or return to the canvas. Reopen the panel to stop or review. Use the preview slider to review motion and sound. **Save to Movies** publishes the full clip in **Internal storage → Movies → PocketGraphStudio**. After saving, **Open saved movie** opens the selected clip in a player with read-only access. If you delete the movie, Studio offers to save it again once Android confirms it is gone and the temporary preview is still available. **Save MP4 as…** opens the Android picker to choose a different location. Both actions copy the exact preview without generating or encoding it again. Studio never automatically publishes drafts or tests. The preview is temporary and can disappear after a restart, cache eviction or the next successful render.

## Speech and timing in StreamCore Fast

For a new multi-part clip, type the whole line once, use a consistent voice description and leave **Next actions** empty. **Split speech automatically** shows what each part will say before you generate. It divides the words by the time each part contributes to the finished clip and favors nearby punctuation. Short lines can finish early. The final action goes in the last part. Manual directions and fully structured prompts take priority. Restored older jobs retain the original prompts.

Every part gets the speaker descriptions and the same instructions about pitch, accent and distance. H3 still generates each part separately and can change the voice or omit words. Studio gently matches levels across parts and fades the 4 milliseconds on either side of each join when automatic splitting is active. The original saved tracks stay unchanged. **Gentler hand gestures** adds direction about movement to the prompt.

**Total render time** counts time spent on the job across attempts, including waits for cooling and memory. Time away between a stop and a resume is excluded. Missing records or a killed process give a lower bound labeled **at least**. For a measurement file, open the video panel and choose **Show details → Save measurements**. In `tools/stream_report.py`, use `render_total_ms` and `render_wait_ms` for the job, `seconds` for the last attempt and `wall_ms` for the span including gaps when known.

### Fast 10-second video

With FastH3 and **Text**, choose an output resolution or enter a custom size, then tap **Fast 10-second video**. The control appears on devices that support the long single-pass model run. Leave manual directions for other parts empty. Native generation remains available through **Edit native size and length**. The dedicated **720p portrait** and **720p landscape** choices use one pass by default. In Fast mode, **Width** and **Height** always show the output size. Editing either field or switching presets keeps your rendering speed. If a smaller size cannot use faster video frames, Studio remembers your choice when you switch back to a size that can. To leave a 720p preset, use the switch to 640 × 1152 or 1152 × 640 and choose a length. A 384 × 384 output with **More detail** skips resizing because the generated pixels already match.

The phone generates 243 frames at 24 fps and keeps 240. **Rendering speed** selects a source pixel budget. Studio shows the exact source and output sizes. A single pass avoids the sound and motion changes that can happen at part boundaries. The settings are experimental. Smaller sources can lose detail. The app preserves proportions by centering the picture and cropping excess edges.

| Output | More detail | Balanced | Faster |
|---|---|---|---|
| 544 × 960 or 720 × 1280 | 288 × 512 | 256 × 448 | 224 × 384 |
| 960 × 544 or 1280 × 720 | 512 × 288 | 448 × 256 | 384 × 224 |
| 640 × 640 | 384 × 384 | 320 × 320 | 288 × 288 |

For a ten-second portrait clip, select **720p portrait** under Resolution, **More detail** under Rendering speed and **Faster video and audio** under Processing. Studio generates 288 × 512 and delivers 720 × 1280. The two faster decoders leave sampling steps, resolution and frame count unchanged. Small visual details and the sound can change.

**Processing** appears when both generated sides exceed 256 pixels in Fast mode. Choose Standard, Faster video frames, High precision audio or both. The faster frame decoder uses fewer overlapping sections. It switches off for a smaller source or native mode. The audio setting carries over and is available on its own for those sizes. **Compare runs** now keeps a matched pair when only the processing choice changes and lists which options differed. Changing the prompt, seed, size, speech cleanup or sharpness starts a new comparison.

The 15-minute target includes setup, inference, cooling and export to the preview. No mode guarantees a fixed render time. For a matched benchmark, use the same prompt and seed, keep acceleration and audio controls fixed, and allow the phone to cool. The debug runner accepts `-e mode continuity -e permission confirmed -e quality BALANCED -e outputWidth 544 -e outputHeight 960`. Choose `DETAIL`, `BALANCED` or `FAST`, or omit quality for the native 544 × 960 baseline. These runs use the same scene, with dialogue divided only for the multipart baseline. `tools/stream_report.py` separates source and output dimensions. `tools/stream_joins.py` measures level changes in an exported 16-bit PCM WAV at the four native 56-frame section boundaries. A change in level can also be a natural pause. Listen to the results.

### S26 Ultra measurements

[Watch the portrait sample](samples/streamcore-fast-720p.mp4) or [download all 14 full render measurements](samples/streamcore-fast.csv). The sample is the row named `precise-720-16`. Times in `wall_ms` include setup, waiting and preview export. The first reported peak is the highest battery reading up to the first progress report. The CSV distinguishes ordinary runs, runs with profiling enabled and an experimental run. Replays and synthetic encoder checks are excluded. The first 12 records span development builds. The final two rows use the published StreamCore Fast APK. Both completed generation. Only the second completed the subsequent resize. The [separate edit table](samples/resize-s26.csv) includes the first test’s cooling timeout.

Eleven of the 14 measured generations finished within 15 minutes across seven output sizes. This set includes profiling, an experimental setting and repeat runs of the same scene. It is not a probability estimate. The [short encoder sweep](#check-advertised-h264-formats) checked 754 output sizes with synthetic frames. Generation time is unknown for the other 747 sizes.

The same woman walks and then jogs toward the camera in a red jacket while speaking. The runs used the FastH3 pack, seed 42, four sampling steps per pass and no voice cleanup. The first four used standard audio decoding. Faster video and audio uses the high precision sound decoder. Each produced 240 frames and 10.000 seconds of stereo audio. Times include waits and export to the preview.

| Generated size | Output size | Passes | Total time | Waiting | Peak battery temperature |
|---|---|---:|---:|---:|---:|
| 544 × 960 native | 544 × 960 | 5 | 53 min 13.5 sec | 5 min 40.2 sec | 43.9 °C |
| 256 × 448 Balanced | 544 × 960 | 1 | 10 min 15.4 sec | 0 sec | 37.2 °C |
| 288 × 512 More detail | 544 × 960 | 1 | 15 min 27.9 sec | 0 sec | 37.8 °C |
| 288 × 512 More detail with Faster video frames | 720 × 1280 | 1 | 13 min 14.5 sec | 0 sec | 36.4 °C |
| 288 × 512 More detail with Faster video and audio | 720 × 1280 | 1 | 11 min 48.6 sec | 0 sec | 34.3 °C |
| 288 × 512 More detail with Faster video and audio | 768 × 1344 | 1 | 11 min 38.6 sec | 0 sec | 32.1 °C |
| 384 × 384 More detail with Faster video and audio | 384 × 384 | 1 | 11 min 31.0 sec | 0 sec | 32.8 °C |
| 512 × 288 More detail with Faster video and audio, profiling on | 1280 × 720 | 1 | 11 min 38.8 sec | 0 sec | 32.1 °C |
| 256 × 576 More detail with High precision audio | 608 × 1344 | 1 | 11 min 40.1 sec | 0 sec | 32.6 °C |
| 352 × 416 More detail with Faster video and audio, earlier build | 928 × 1088 | 1 | 11 min 31.9 sec | 0 sec | 32.6 °C |
| 352 × 416 More detail with Faster video and audio, published APK | 928 × 1088 | 1 | 14 min 37.1 sec | 0 sec | 44.5 °C |
| 352 × 416 More detail with Faster video and audio, published APK repeat | 928 × 1088 | 1 | 27 min 5.6 sec | 13 min 20.2 sec | 45.5 °C |

The table highlights 12 runs. The CSV also includes a 720p experiment and a profiled 544 × 960 capture. The first reported battery readings for the three 928 × 1088 runs were 16.4, 31.0 and 35.7 °C. The generated picture and sound matched before compression despite the timing differences. The temperature column uses Studio’s sampled peak, which can differ from separate device polling.

The largest portrait export and the 720p portrait with the same settings matched exactly before resizing and compression. After export, the decoded stereo samples still matched. The 768 × 1344 crop removed four source pixels at the top and bottom. On the shared 288 × 504 region the two exports had mean brightness SSIM of 0.9916 over 240 frames. Both retain the same underlying detail. The square example used its native size. Its face stayed consistent, although one word sounded unclear and the hands showed trails.

The landscape run included operation timing and a check of the raw sound. The first sentence was clear. A short garbled sound preceded a louder, hollow second sentence. Energy at 3.5–8 kHz accounted for 3.84% before AAC and 3.89% after export over the first 10 seconds. This clip shows little loss in that band during export. The battery started near 15 °C for both the landscape and largest portrait runs. Room temperature was unknown.

The two portrait 720p runs produced identical raw frames before resizing and compression. Sound decoding fell from 90.10 to 17.75 seconds. The high precision clip had continuous speech with a slightly muffled tone and moving fingers still blurred. It started at a battery reading of 15.3 °C versus 25.6 °C for the prior test. The rest of the timing difference includes the effects of temperature and other build changes. These are individual results, with no confirmed room temperature.

On Balanced, the speaker finished the line without restarting or switching voices. The last few words sounded thinner. The face looked softer, and moving fingers sometimes doubled. In the native version, the voice and background sound changed between sections. The speed difference includes the change in source size and pass count. Results vary with the scene and phone conditions.

More detail kept the dialogue continuous and produced clearer street details, but the voice sounded muffled and some moving fingers doubled. Sampling took 572.77 seconds and decoding the picture took 241.01 seconds. The original decoder processes six overlapping spatial tiles per group of frames for this source size.

The phone completed the 720p run in 13 minutes 14.5 seconds with three spatial tiles per group. Video decoding took 124.02 seconds, and all 240 frames were distinct from their immediate neighbors. The raw sound matched the earlier 288 × 512 run exactly. The output size and starting phone temperature differed between runs. The street and face looked consistent in the sampled frames, though fingers still doubled during gestures. This time is for one upscaled clip. The 720p preset uses upscaling.

Replaying the **same sampled scene** at 720 × 1280 with the original six tiles took 240.46 seconds to decode the frames. The three-tile version saved 116.44 seconds in that stage (48.4%). Both kept identical raw audio and all 320,000 decoded stereo sample pairs matched. The pictures differed by an average of 3.43 brightness levels on a 0–255 scale across 240 frames. Neither contact sheet showed a horizontal seam. Both showed distorted fingers. Phone temperatures and preceding workloads differed. This comparison measures one scene and cannot establish equal quality on every scene. The replay skipped sampling, so its 322.79 seconds do not count as a generation time.

The four sampling steps took 411.47 seconds on Balanced. Sound creation took another 99.91 seconds and frame decoding took 85.85 seconds. The progress display now names these two stages and hides the step counter while they run.

### Native 544 × 960 comparison

A reported 10-second render took over an hour. The last session alone recorded 1,277.94 seconds including 235 seconds of waiting, with three of five parts already saved. Sampling accounted for 709.61 seconds of that session. Earlier timing records are unavailable. The goal of 10–15 minutes at the same native resolution remains unverified.

**Reduce memory copies** is off by default. This experiment combines the gate activation and multiply on supported accelerator paths during sampling and video decoding. It keeps the size, frame rate, weights and step count unchanged. A selection message indicates which paths qualified. Verify the output on the phone before relying on the speed or quality. Use **Compare runs** with a fixed seed and change only **Reduce memory copies** after the phone cools. Check raw video and audio matches, time, peak temperature, memory and pauses. Listen for repeated syllables, changes in voice and level jumps.

The debug runner supports a shorter check with the same opening prompt, seed and native dimensions. With permission confirmed for the model and both debug APKs installed, run both commands on a cool phone.

```sh
adb shell am instrument -w -e mode continuity -e permission confirmed -e firstOnly true -e reducedCopies false app.pocketgraph.studio.test/com.abrah.nightmare.StreamDeviceCheck
adb shell am instrument -w -e mode continuity -e permission confirmed -e firstOnly true -e reducedCopies true app.pocketgraph.studio.test/com.abrah.nightmare.StreamDeviceCheck
```

Compare the raw track hashes reported by the runner. Omit `-e firstOnly true` for the five-part, 240-frame run. Use `-e preciseAudio true` in a separate comparison. Use `-e profile true` for diagnostic timings only.

## Galaxy S26 Ultra results

### Earlier H3 renders

[Earlier 720p sample with sound](samples/walk-720p.mp4) · [Contact sheet](samples/walk-720p.png) · [Timing and temperature](samples/walk-720p.csv)

[Single-part boat frames](samples/boat-serial.png) · [Resumed boat frames](samples/boat-parts.png)

The paper boat samples below use seed 42 and 384 × 384 frames. The prompt asks for a red paper boat drifting across a shallow pool with a still camera, gentle splashes and soft wind. The table gives elapsed time on the phone. The [full CSV](samples/stream-timings.csv) includes all eight runs in recorded order. Blank cells mean a measurement was unavailable.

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

These features first appeared in the [earlier audio build](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/download/v1.0.0-rc1/Pocket-Graph-Studio-1.0.0-rc1-streamcore-audio-debug.apk). The [StreamCore Fast APK](../README.md#install) includes them and adds the newer controls and decoder improvements described above.

- Automatic duration planning keeps the first sections at the selected length. It chooses the shortest supported final section that covers the remaining time, including the shared opening frame. At 640 × 1152, 10 seconds now takes six 39-frame sections and one 22-frame section. After the joins, 250 frames remain and the export keeps 240. The previous schedule generated 267 after joins. The final motion and speech can differ because the model sees a shorter ending. Manual part settings and saved older jobs keep their original schedule.
- FastH3 can reuse a repeated prompt within one render. The cache requires the same text, model instance and clip skip. It excludes vision conditioning and reference inputs. Every new starting frame is still processed. The cache lives in the backend process and closes with it. The device check compared cached text states and token tags with a fresh calculation and found them identical. Recomputing that short prompt took 3.35 seconds.
- The shorter final section keeps the chosen resolution, 24 fps, four sampling steps, model precision and the existing cooling and memory limits. A prototype that removed intermediate copies was dropped. Its 39-frame portrait run took 618.17 seconds versus 614.65 seconds in the original profiled run, and decoded video hashes differed.
- The S26 Ultra joined 39 and 22 frames of generated 384 × 384 footage into 60 frames in 245.50 seconds including 32 seconds of cooling. The 2.500-second video and 2.592-second audio track started together. Separate synthetic exports verified 240 frames and 10.000 seconds on both tracks at 960 × 544 and 1152 × 640.

The final automatic 640 × 1152 run generated 39 frames (1.625 seconds) in 530.09 seconds. It used sequential loading, with 6,021 MiB launch headroom against a 6,144 MiB prefetch threshold. Peak sampled battery temperature was 37.1 °C, versus 43.9 °C for the initial profiled run. The decoded pictures were visually similar (SSIM 0.985867) but differed. This single-section test uses neither a repeated prompt nor a shorter last section. It cannot establish an end-to-end speedup. No complete 10-second generation at native 640 × 1152 was timed on the new build.

For the debug test runner, use mode `portrait` for a 640 × 1152, 39-frame run, `shortTail` for the mixed-length fixture, or `parts` with `-e reuse check` to compare cached and recomputed prompt data. Model runs require permission confirmation. The check intentionally adds work. Mode `duration` tests the output using synthetic tracks without model inference. Use `tools/stream_report.py` on completed logs to compare timing, cooling and prompt reuse. Different launch temperatures, prompts, profiling options and resumed parts can affect timings.

### 720p portrait

Under **MiniMax H3 video**, select **Text**, **FastH3** and **Resolution → 720p portrait · 10 seconds**. The option appears on devices that support the full source length. Use **Edit native size and length** to return to manual duration settings.

The phone generates 243 frames at 288 × 512 in one pass, scales each frame to 720 × 1280 during encoding with **Sharper picture** enabled by default, and keeps 240 frames at 24 fps with audio. It skips the joins between sections. Upscaling preserves the portrait framing but cannot recover native 720p detail. The debug runner uses mode `portrait720` for the walking and talking test with seed 42.

On the S26 Ultra, a cold-weather run took **885.19 seconds (14 min 45 s)** to reach the preview. The battery sensor started at 7.0 °C and peaked at 30.9 °C. Android reported no thermal pressure. This is one measurement and indoor timing remains unverified. Sampling took 543.93 seconds, audio decoding 85.19 seconds, video decoding 240.53 seconds and encoding 5.67 seconds. The exported H.264 and AAC tracks each measured 10.000 seconds with zero initial offset. Saving the preview to Movies is separate.

### High precision audio (experimental)

In StreamCore Fast at any resolution, **High precision audio** enables a native H3 decoder experiment independently of Studio mic and Clearer speech. It defaults to off. The CPU path uses direct float32 convolutions for the two 12-tap resampling filters around each SnakeBeta activation. It preserves the trained filters, boundary replication, phase, length and 32 kHz output rate. The original implementation remains available for other layouts, backends and weight types. The other decoder layers retain their original precision.

Compile `tools/h3_audio_check.cpp` with C++17 and assertions enabled. Run once with asymmetric test taps and again with a raw 12-float little-endian filter file as the only argument. On the local H3 pack, all 254 resampling filters had identical coefficients. The maximum absolute error against double-precision reference calculations with those taps was 3.14e-7 or less across the test signals, including channel edges and uneven worker splits. This checks arithmetic only.

In this build the precision path runs the two filters and SnakeBeta activation together in 512-sample blocks. Each worker uses 4,144 bytes for its expanded audio window. Margins come from the neighboring signal, with replication only at the true ends. The model still supplies both filters, the channel parameters and the epsilon. The default decoder is unchanged. To compare the two precision implementations on CPU, run the same continuity check twice with `-e preciseAudio true`, adding `-e splitAudio true` only to the reference run. Check raw hashes and audio decode time in both logs. The tiled run must report `Tiled audio activation selected`. With two replays from the same sample, run `python tools/stream_report.py --replay-pair first.log second.log`. This checks that both skipped prompt processing and sampling and that the input hash and output dimensions match.

On the S26 Ultra, the standard audio decoder took 71.03 seconds during a replay of the ten-second 720p walking scene. The tiled high precision path took 10.68 seconds. Both used the exact same generated sound data and started with battery temperatures near 25 °C. Their picture tile settings differed. Sound was decoded first. The line was intelligible in both exports, with the same slightly muffled quality. Average active level changed by 0.04 dB. A faster decoder alone did not make this voice noticeably clearer.

A third replay with the high precision filters run separately took 12.38 seconds for sound. The tiled version saved 1.70 seconds of sound processing. Raw video, raw audio and all stereo samples from the exported clips matched between these precision paths. Their total replay times were nearly identical because the picture stage varied by 1.83 seconds. None of these replay times includes sampling.

The host check compares full buffers with tiled output byte for byte, including short signals and worker boundaries. With synthetic parameters and signals on the Windows development PC, the median for the combined filters and activation fell from 9.23 to 7.80 ms (3,000 × 256), 19.57 to 16.35 ms (12,000 × 128) and 31.59 to 26.94 ms (320,000 × 8). This measures one operation on one CPU thread. It does not establish voice quality or Android speed.

Compile `tools/h3_audio_bench.cpp` with C++17 and optimization enabled for a single-thread filter benchmark. For the exact sample comparison on GCC or Clang, use `-ffp-contract=off` so both implementations round products and sums the same way. On the Windows development PC the original and paired filters produced identical samples. Median times over seven measured pairs of passes fell from 21.19 to 5.33 ms (3,000 × 256), 43.36 to 11.14 ms (12,000 × 128) and 18.22 to 4.55 ms (76,800 × 8). These measurements cover only the resampling filters in the optional precision path. See the complete S26 portrait test above for the combined video and sound settings.

For a phone comparison, run `portrait720` with `-e speechTest original` both times. Set `-e preciseAudio false` for the baseline and `-e preciseAudio true` for the experiment. Save each result separately. Keep seed 42, scene and speech unchanged. Check the exported audio tracks for a sample difference, then compare voice texture, timing, decode time and peak memory. If hashes match, investigate fallback before interpreting the listening test.

### Studio mic

Enter a spoken line in **Scene and sound** to reveal **Studio mic**. It is off by default. Turn it on to ask H3 for close, clear speech with crisp consonants, little echo and quiet background sound. The request goes into the soundscape before generation. Your words, voice descriptions and ambient directions stay in the prompt. Plain continuation lines inherit the soundscape. Full structured prompts supply their own directions.

H3 generates sound and picture together. A change to the soundscape can affect both, even with a fixed seed. The switch does not change model weights, decoder settings or audio processing. Leave **Clearer speech** off to hear the generated sound without Studio's voice filter.

For a listening test, run the Android `portrait720` check twice using `-e speechTest original` and then `-e speechTest studio`. Both use the walking scene and seed 42 with cleanup off. Save each clip before the next run. Compare high consonants, echo, background hiss, lip sync and the picture at matched loudness. Repeat with `cleanup` (the existing default) and `both` to check the filter separately. All four exports still use AAC. The effect on generated speech needs phone validation.

### Portrait picture and speech controls

The ten-second preset also includes two export switches. The sample on the project homepage predates both changes.

- **Sharper picture** defaults to on. The resize uses four neighboring samples per axis and limits each color to the range of the two nearest neighbors to avoid halos. Turning it off restores the bilinear resize. Neither setting generates new scene detail.
- **Clearer speech** defaults to off. StreamCore Fast also offers this switch for short clips at other resolutions. Turn it on for a centered speaking voice. Studio reduces rumble and low-mid buildup around 315 Hz. It brightens consonants most around 4 kHz, with less boost where the filter detects noise. Noise reduction changes smoothly across adjacent frequencies and releases gradually after a sound. The stereo image narrows. The effect applies to the entire mix, including ambience. It cannot fix pronunciation, missing words or distortion already in the voice.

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

The latest local decoder writes the 17 kept frames and five overlap frames from each full 28-frame tile directly to the final tensor. The next tile blends into those five slots. This avoids allocating and copying the two slices and the extra combined tail. Unusual layouts still use the original crop and blend path. The host test compares all float bytes, including a switch to the original path midway through a clip. Across five Windows runs the median for assembly including fixture generation at 544 × 960 × 56 fell from 453.9 ms to 330.2 ms. This covers one CPU operation only. Full decoder timing needs a separate device measurement.

Compile `tools/h3_decode_check.cpp` with C++17, assertions enabled, and the verified stable-diffusion.cpp source directory (`src`) on the include path. It checks the original tensor library against the new join for normal and unusual shapes, failed tiles, and the sampler arithmetic for image and video tensors. The Android overlay is built by `tools/build_streamcore.py`. Check the final device render against the previous engine before a stable release, especially the first and last frames, joins, audio sync, cancellation, peak memory and thermal behavior.

### Reusing position data and blending H3 overlaps

The local MOSS runner now retains a key alongside its existing position table. A change to width, height, text token count or head size rebuilds it. The H3 decoder does the same for width, height, temporal depth, temporal patch size and decoder mode. Both tables belong to their runner. Neither key contains text, latents or prior images. Timesteps, prompt embeddings and reference images remain independent. The normal sampler transfers its finished output buffer after previews. Spectrum prediction retains its previous copy.

The H3 overlap blend now traverses adjacent pixels directly in the owned output slice. A host comparison with the original coordinate-based code matched every float, including short overlaps and multiple batches. On a 288 × 512 five-frame overlap, one desktop check took 279 ms before and 0.54 ms after. This measures one CPU operation and excludes neural inference. The old blend remains available for unsupported shapes.

After a native build, run `python tools/check_positions.py` and compile the generated `build/positions.cpp` as C++17 with assertions enabled and both `tools` and the verified stable-diffusion.cpp `src` directory on the include path. The updated test compares bytes across shape changes, reference edits, different head sizes, up to 8,192 text tokens, and spatial and temporal video decoding. It times nine alternating pairs of cold table builds after a warmup. The new builder computes each coordinate's rotation once and assembles the full table directly. It uses the model's own rotation function. One Windows run measured 10.98 to 0.87 ms for MOSS (64 × 64 grid and 77 tokens) and 5.46 to 0.44 ms for the H3 decoder (18 × 32 × 7). Repeated calls still use the table cache. These timings cover only position setup.

On the HexAnima route, repeated step previews now read just the 16-byte header. New steps use a view of the input floats and reuse a blur buffer. Truncated files are skipped until a complete estimate arrives.

### Repeating a MOSS prompt in a queue

For adjacent plain text images in the same queue with the shared stock pack, Studio can reuse text embeddings even when memory pressure forces the model to unload. When the seed, canvas dimensions or both change, Studio can still reuse both prompts. Edit one prompt and Studio drops that embedding unless the very next queued image returns to it. The other prompt remains eligible for reuse. The native engine checks its key and data before using it. Changing both prompts, changing other plan settings, references, alternate weights, extra adapters, region layouts and refinement passes all bypass reuse from the previous image.

The active pair occupies up to 4 MiB of float data in private cache. If the queue goes from brass to silver and straight back to brass, Studio can move the brass embedding aside during the silver render. This adds at most one 2 MiB slot for one job. It is eligible only if the next plan still matches, apart from the seed. A different request, session change or canceled queue discards it. The files contain no prompt text or weights. Studio removes them when the queue ends and cleans up interrupted files on startup. If a file is missing or invalid, the engine encodes the text again. The built-in MOSS test now counts the embeddings retrieved from these files separately from an in-memory hit.

In the S26 Ultra lantern test at 1024 × 1024, the second seed took 40.218 seconds without cross-process reuse, 39.461 seconds with positive text reuse and 33.717 seconds with both sides cached. Reported text encoding fell from 4.06 to 2.93 to 0.00 seconds. All RGB channels of the first, second and changed-prompt images matched their respective originals. The three series ended at 37.7 °C, 38.2 °C and 31.7 °C, so the difference in total times also reflects varying phone conditions.

With independent reuse enabled, the same second seed took 33.596 seconds and both embeddings were reused. Changing the lantern from brass to silver kept only the unchanged negative embedding. Text encoding for that edit went from 3.46 to 2.51 seconds, and the complete render went from 37.580 to 36.592 seconds. All three images matched the corresponding uncached outputs pixel for pixel. The series ended at 31.0 °C. Each figure is from a single trial.

### Reusing a decoded MOSS image on Hexagon v75

Run one fixed-seed MOSS image, then change only a finishing node such as Neural upscale or Sharpen. Studio can reuse the decoded image and run the new finishing steps. The results table reports **base image reused**. The stock encoder and a verified Huihui encoder are supported. Changing the prompt, seed, sampling settings, weights or processor requires a new base. References, extra adapters, multi-image queues and checkpoint recovery skip this optimization. The v81 renderer keeps its existing behavior.

Studio keeps one private ARGB copy in memory, up to 8 MiB. At 896 × 1152 it takes about 3.94 MiB. Clearing the render cache, memory pressure or severe heat can discard the copy. The cache adds no image files.

On the Snapdragon Galaxy S24+ (SM-S926, Hexagon v75), this also works after Negative Subtract at CFG 1. The first render must receive the engine's subtraction confirmation. Keep both prompts, the subtraction amount and the seed fixed when editing upscale or sharpening. Changing any of them runs generation again. An unchanged workflow also requests a fresh render. This does not change how the native engine handles subtraction or enable it on refinement passes.

For a preview-only device check, use the MOSS instrumentation mode with `-e subtractFinishing true -e permission confirmed` and prompt history off. It uses the stock encoder, an 896 × 1152 base, four steps, CFG 1 and subtraction 0.15. The check returns to Neural 3× and sharpen 0.35 after each edit and compares every pixel to the fresh preview. It does not save gallery images.

One SM-S926U run with Neural on CPU took 50.0 s for the fresh preview, 5.6 s after switching from 2× back to 3× and 5.7 s after restoring sharpening from 0.20 to 0.35. Both restored 2688 × 3456 previews matched the fresh pixels exactly. The cached base took 5–13 ms across the four edits. These times exclude gallery saving and Face Detail.

To check a finishing edit, render Neural 2×, change to Neural 3× and generate again. Repeat 3× without editing the workflow. Compare the two **3×** results. Confirm the first reports reuse and the second shows fresh sampling and decoding times. Compare decoded pixels, check whether Face Detail redrew a crop on both runs, and record the starting temperature for each.

### Face Detail on the Snapdragon Galaxy S24+

When Face / Hand / Foot Detail shares the base KSampler, keep the existing settings wire connected. At CFG 1 with Negative Subtract enabled, the first text-to-image pass applies the selected amount once. The detailer uses the resulting pixels and ordinary crop settings. It does not subtract the prompt again. The saved graph keeps its original wiring and parameters. A separate edit sampler, photo refinement and High-res Refine still reject active subtraction.

To include the shared detailer in the preview check above, add `-e sharedDetail true`. This variant requires the verified Huihui encoder and renders a full-body Advanced Prompt portrait. A Neural loader feeds Upscale Image, followed by Face / Hand / Foot Detail with all targets, then Sharpen Detail. This check keeps Neural at 3× and varies sharpening. With all targets enabled, editing sharpening can reuse the base but the detailer still processes the detected areas.

In a separate full-body preview on the SM-S926U, the detailer processed one face, two hands and two feet. The workflow used Huihui, 896 × 1152, four steps, CFG 1, subtraction 0.15, Neural 3× on CPU and a requested detail tile of 768 px. Studio reported 129.8 s for 2688 × 3456, including 43.3 s for the base, 4.5 s for upscale, 81.1 s for detail and 0.8 s for sharpening. This was one run without gallery saving. The number of detected areas affects timing.

The SM-S926 series with Hexagon v75 uses lossless WebP for supported Face Detail recovery checkpoints. Studio can still read PNG checkpoints and falls back to PNG if encoding fails. Gallery images remain PNG.

For a fixed-seed image with **Detect** set to **Face**, try editing Sharpen after Face Detail. Studio repeats detection and blending. It can skip diffusion for the last face if the sampled input, mask, prompt, strength and generation settings all match. The event log reports **Detailer reused exact face tile** on a hit. Changing the scale before Face Detail normally changes the crop pixels and requires a new redraw.

The input tile, mask and redrawn tile occupy 4.69 MiB together at 640 × 640. Their combined limit is 8 MiB in addition to the base copy. Evicting the base releases the tiles. To verify the path, compare an edit against the same settings rendered from scratch and check the decoded pixels, the edit tile count and the checkpoint time.

The S24+ test used Huihui, 896 × 1152, four Euler steps, CFG 1, Neural 3× and one face at strength 0.32. The effective tile was 640 px. Each build rendered a fresh portrait, then changed only Sharpen from 0.35 to 0.30. Both pairs of 2688 × 3456 outputs had identical decoded pixels across builds. Each run wrote four checkpoints.

| Single trial | Face Detail | Total | Sampled peak app PSS |
| --- | ---: | ---: | ---: |
| Fresh, previous build | 38.7 s | 103.1 s | 548 MiB |
| Fresh, optimized | 26.6 s | 86.4 s | 605 MiB |
| Sharpen edit, previous build | 29.7 s | 45.3 s | 489 MiB |
| Sharpen edit, optimized | 4.3 s | 13.2 s | 880 MiB |

Checkpoint time across the fresh render fell from 21.7 s to 3.0 s. The face model still ran on that render. Only the matching edit skipped it. Temporary encoding allocations can exceed the size of the retained tiles. App PSS excludes the separate inference process.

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

Run `python tools/stream_report.py StreamCore.txt` on a saved measurement report or supply several reports and device logs together. The CSV includes one row per completed run, omitting embedded previous comparisons. Older exports may show `studio` for the render path. Empty fields mean the run did not report that counter or lacked the measurements to evaluate it. The column `ten_second_wall_goal` reports whether the total time from first start through completion exceeded 900 seconds. It requires a completed 240-frame generation, a 10-second video track, an audio duration within 100 ms of that track and complete wall-clock history. A replay or export-only run cannot meet this test. The result measures time only. Review picture, motion and sound separately. Compare actual overlapping loads and second-segment loads alongside the configured depth. Check for resumed parts, pauses and mismatched frame counts before comparing durations. Studio skips the elapsed difference when either run reused saved parts or paused between parts.

The v75 policy requires thermal status NONE and at least 2,560 MiB beyond the map and system threshold to prefetch. The v81 policy requires 1,536 MiB and thermal status below MODERATE. Both are experimental. One reusable worker executes the streamed graph while the loader prepares the next segment. On a cool v81 with at least 3,072 MiB beyond the map and threshold, the loader can look two segments ahead when the immediate successor is already resident and the second fits without eviction. There is only one transfer in flight. The counters report actual second-segment loads. Forced sequential disables both prefetch paths. The engine releases the backend after both raw tracks close, before MP4 encoding.

**Live draft** requests projected JPEG previews from the native callback. Some engine paths may return no previews. This is independent of the motion draft. All saved clips use the full decoder.

## Native build

For a native rebuild on Windows, run **python tools/build_streamcore.py --install** with the original PocketGraph build cache and NDK r29. The script checks the baseline Studio guidance archive and static library, compiles the modified engine sources in build/stream-native, relinks a private copy, compares ARM64 exports and verifies feature markers. Installation backs up the previous engine, stages the new archive and updates the Kotlin size and hash pins. No model is included. The ignored native inputs are required to reproduce this build on another computer. For an Android build with the packaged engine, follow [Building Studio](BUILDING.md).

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

Use mode `moss` with `-e permission confirmed` for a cold and warm pair at 1024 × 1024 followed by a changed prompt at the warm seed. The two seeds are 170593567 and 170593568. The final prompt replaces the brass lantern with a silver one. With `-e edge 512` the test stops after the first two seeds. The runner checks for distinct image pixels, logs the preview path, times a direct copy against a PNG round trip and stores the test PNGs in the app cache after rendering. It never saves these samples to the gallery. Collect them before repeating a size.

### Check advertised H.264 formats

In the debug runner, `-e mode sizeSupport` checks the default Android H.264 encoder against Studio’s output sizes at 24 fps. It uses the same bit rate, keyframe interval and surface input as the writer. The summary lists how many formats the phone advertises. On the S26 Ultra, the default encoder reported support for all 754 output sizes. This query does not measure generation time or verify actual export. The separate `sizeSweep` test passed all 754 outputs on the S26 Ultra using the default AVC encoder at 24 fps and four synthetic frames per size. The 240-frame `scaleExport` test passed 16 sizes with sound and trimming. Neither test runs H3 inference.

### Checking the sharper video resize

Build `pocketpixels` from `tools/chat` for arm64, then run `-e mode resizeCheck` in the debug runner. It compares the original four-worker Kotlin path with a direct RGB-to-bitmap path. Both use the same crop, four taps and integer rounding. At each size the test checks every pixel of four boundary patterns and twelve seeded random frames. The twelve timed pairs alternate which path goes first. The timings cover only conversion and resizing. Use the full video test to measure the time to a playable clip.

In an S26 Ultra check with 240 synthetic frames per output, all 15 upscaled sizes exported faster in the later build. Median time for those 15 exports, including sound and trimming, went from 10.286 to 7.824 seconds. Portrait 720p went from 10.908 to 8.968 seconds. The sixteenth size, 384 by 384, required no resize. Neither measurement includes generating the scene.

A second change skips the extra encoder poll after every submitted frame has been returned. The writer still waits for pending frames and drains at the end. In a matched test of all 16 sizes on the S26 Ultra, median export time fell from 7.752 to 4.511 seconds including sound and trimming. Portrait 720p fell from 8.968 to 5.612 seconds. These are export-only numbers.

The S26 Ultra comparison covered ten shapes, including seven video sizes and three small cases. The two paths matched on all 160 frames. For 288 by 512 to 720 by 1280, median time per frame dropped from 24.978 ms to 1.963 ms. Studio now uses the direct path for sharper upscaling when available. A missing library or rejected bitmap falls back to the original Kotlin filter for the rest of the export.

On a computer, compile `tools/check_resize.cpp` as C++17 with assertions enabled. It checks edge clamping, alpha, padded rows and invalid inputs against an independent two-pass reference.

### Comparing MOSS guidance settings

| Guidance 1.25 | Guidance 1.50 | Guidance 1.75 |
| --- | --- | --- |
| ![Brass lantern at 1.25](samples/moss-queue-1.png) | ![Brass lantern at 1.50](samples/moss-queue-2.png) | ![Brass lantern at 1.75](samples/moss-queue-3.png) |

Run `-e mode moss -e permission confirmed -e edge 512 -e guidance control`, then repeat with `-e guidance reuse`. Both runs use the same seed, model, prompt and four steps for each image. Only the fixed guidance setting varies within the queue, from 1.25 to 1.50 to 1.75. The experiment reuses the positive and negative text encodings while the sampler still applies each selected value. It excludes guidance at 1, tapered guidance, rescaling and image references. Leave other benchmark switches off. Expect no queued hits in the control and two hits on each of the last two trial images. Confirm that the three pictures differ within each run and that each picture matches its counterpart across runs.

In one S26 Ultra comparison the control took 54.215 seconds for all three images. With text reuse enabled, it took 46.842 seconds. Prompt processing fell from 10.66 to 3.46 seconds. The three guidance settings produced distinct images. Each corresponding pair matched pixel for pixel and had identical PNG data. This measured a queue of three jobs, so it does not predict a faster first image.

### Alternating MOSS prompts

For an alternating comparison, run `-e mode moss -e permission confirmed -e edge 512 -e alternate control` and then replace `control` with `reuse`. The three images are brass, silver and brass with a new seed each time. The control still reuses the unchanged negative prompt. Look for 0, 1, 1 reused entries in the control and 0, 1, 2 in the trial. Compare all three PNGs and total times, and check the private queue files are gone.

In a 512 × 512 S26 Ultra trial, returning to brass took 14.293 seconds with both entries reused versus 16.808 seconds when only the unchanged negative prompt was reused. The complete three-image queue took 49.025 versus 52.467 seconds. The PNGs matched byte for byte. This is one paired measurement. The different sampling times account for part of that 3.442-second gap.

### MOSS queues with different canvas sizes

For adjacent text-only images in the same queue, the stock MOSS encoder can reuse an unchanged prompt even if the width or height changes. Each image still runs all sampling and decoding at the new size. The native cache key checks the encoder inputs. References, regions, custom model parts and adapters bypass this path. Changing the linked model pack or compact mode invalidates both text entries.

To compare sizes, run the debug MOSS test with `-e resize control` and again with `-e resize reuse`. Each run generates a 512-pixel brass lantern, a 1024-pixel brass lantern with the next seed, then a 512-pixel silver lantern at the second seed. Use the default 1024 setting for this mixed test. The control restricts text reuse to equal sizes. The trial should report two queued text hits on image two and one on image three. Compare the three corresponding PNGs pixel for pixel and confirm the text and total timings. Leave projection and profiling off for this comparison.

On the S26 Ultra the mixed-size queue took 73.293 seconds with size-restricted reuse and 68.011 seconds with cross-size reuse. All three images matched the controls pixel for pixel. Prompt encoding fell from 10.37 to 5.83 seconds. The second image reused both prompts and the third reused only the unchanged negative prompt. Both runs finished at thermal level 0, with battery readings of 28.9 and 29.6 °C. This is one matched pair.

| Canvas and prompt | Control | Reuse |
|---|---:|---:|
| 512 square, brass | 18.858 s | 18.363 s |
| 1024 square, brass, new seed | 36.094 s | 32.817 s |
| 512 square, silver, same seed as second | 18.341 s | 16.831 s |

### Resize or change the sound of a finished scene

For a Fast 10-second text video, enable **Keep scene for quick edits** before generating. Studio locks the seed and keeps one small sample in its private cache for the current session. The preview is still a complete video. Save that version to Movies if you want to keep it.

Use **Quick resize** to see output sizes that reuse your saved scene. The list also works if you tried a different size and want to return to the saved one. It appears when you have a compatible scene and a size to switch to. Picking a size leaves your preview intact. To render it, choose **Apply changes to saved scene**. You can also adjust sound, sharpening and frame decoding before applying. Studio can skip sampling when the prompt, seed and generated size still match. For example, **More detail** uses 288 × 512 for both 720 × 1280 and 544 × 960. Changing the underlying generation size or the scene itself requires a new generation. Upscaling cannot add native detail. The normal **Generate clip** button always requests a fresh render.

If you expect to export several sizes, enable **Keep frames for faster resizing** before starting. This experimental option defaults to off. It keeps the temporary picture and sound from one scene in the private cache, up to 106 MiB at More detail. Studio moves its own temporary files without duplicating them. When the decoder settings match, Studio can resize the original frames and use the original sound without decoding either again. If a track is missing or changed, Studio can still rebuild it from the small saved sample.

**Clear quick edits** releases the temporary files. A new render or Android cache cleanup can also replace or remove them. Saved movies, model files and motion drafts are separate. Quick edit times cover export and any necessary decoding, never a new generation.

[Watch the original 928 × 1088 clip](samples/resize-original.mp4) · [Watch the 544 × 640 resize](samples/resize-fast.mp4) · [Download the resize measurements](samples/resize-s26.csv)

On a Galaxy S26 Ultra, resizing one ten-second scene from 928 × 1088 to 544 × 640 took **3.468 seconds** with saved frames. An earlier build took 144.953 seconds to decode and export the same scene. The runs used identical 352 × 416 source frames and sound. Both exports kept all 240 frames, and the AAC audio matched byte for byte. The newer export used a lower video bit rate (1.40 versus 3.66 Mb/s) and showed slightly softer fine detail. Other encoder changes between builds can affect these results.

These times cover the edit alone. The first generation finished in 14 min 37 sec, but the test runner timed out during its cooling wait. On the repeat, generation took 27 min 6 sec including 13 min 20 sec of heat pauses. The test runner waited a further 9 min 9 sec before timing the resize. It verified that no sampling or decoding ran during the edit, then cleared the private scene cache.

In the debug runner, add `-e keepFrames true` to a compatible `-e editSize` test. The check requires identical source track hashes, no sampling or decoding in the second export, and release of both stored tracks after the edit.

For a device check use a single-pass `continuity` run with `-e quality DETAIL -e outputWidth 384 -e outputHeight 384 -e editSize 640x640`. The runner checks a prompt change is rejected, resizes the same scene, verifies that sampling was skipped and compares both raw tracks. Use `python tools/stream_report.py run.log` for generation and `python tools/stream_report.py --quick-edit run.log` for the resize alone. The second report requires a completed generation and a verified edit with matching scene settings, skipped prompt encoding and zero new sampling steps. Only the first report counts toward the 15-minute target.

### H3 sampling experiment

The debug runner accepts `-e fusedModulation true` for a fresh single-pass `continuity` run. It groups adjacent token ranges in pairs and asks the accelerator to combine the scale and shift operations and the gated updates. The public app keeps the original operations. Unsupported shapes and backends fall back to them. Check for both **Fused H3 modulation selected** and **Fused H3 residual selected** before comparing. Match the scene, seed, weight pack, source and target sizes, sampling steps and audio settings. Check the raw video and audio hashes, sample time, total time and heat. The C++17 test `tools/h3_modulation_check.cpp` exercises range selection and ordering with a simulated backend. It cannot establish device speed or quality.

The S26 Ultra ran this pair with the same four-step FastH3 model, walking scene, seed 42, 288 × 512 generation size, 720 × 1280 output size and faster video and audio decoding. The first run took 708.625 seconds and the fused run took 685.792 seconds. Sampling took 550.29 and 527.02 seconds respectively. Both raw picture hashes matched, both raw audio hashes matched and all 320,000 decoded samples per channel were identical. The MP4 encodes differed slightly. Both starts were cool (15.3 and 18.1 °C battery readings) and thermal conditions differed. One pair does not establish a typical speed improvement.

### H3 sound experiments

For a single-pass scaled `continuity` run with `-e preciseAudio true`, add `-e finalConv true` to try float32 convolution in the last eight-channel sound stage. This retains the input precision for 18 residual convolutions and the final waveform projection. It uses CPU blocks of up to 128 samples, keeps the original weights and leaves the earlier stages unchanged. This debug option cannot be combined with `splitAudio` or an edit. Check for **Full precision sound output selected** before timing. That message confirms both residual and output paths were reached. Unsupported shapes use the regular kernel. Ordinary renders use the regular path.

Capture a control and replay the same sample with the trial enabled. Keep `audioProbe` matched and compare via `python tools/stream_report.py --decoder-pair control.log trial.log`. Compare audio decode times separately from the complete control render. Listen to both files at matched volume and check speech continuity. The standalone C++17 test `tools/h3_audio_conv_check.cpp` checks indexing, boundaries and work splitting against a scalar reference. It cannot predict audible improvement or speed on the device.

On the S26 Ultra, a matched replay kept the same picture. Energy between 3.5 and 8 kHz changed from 0.249365% to 0.249368% before export. All 133 active 40 ms intervals aligned after export. Listening revealed no clear improvement in the voice. This path remains off by default. The replay began cooler than the end of the original generation, so comparing their decode times cannot establish a speedup.

For a numerical check using your local model, compile `tools/h3_audio_stage_check.cpp` as a host shared library. For example, run `c++ -O2 -std=c++17 -fPIC -shared tools/h3_audio_stage_check.cpp -o build/stage.so` on Linux. Run `python tools/h3_audio_stage_check.py /path/to/audio_vae.safetensors build/stage.so` with NumPy installed. The check reads the last stage’s parameters into memory and compares three synthetic inputs against an independent float64 reference. It covers the activation filters, nonlinearities, residual connections, biases, projection and clamp. The half-input comparison simulates rounding at the convolution inputs only.

To check quiet or muffled sound at its source, use `-e audioProbe true` on one single-pass `continuity` test. The runner checks the decoder data against the raw audio digest and reports only levels. No extra soundtrack is saved. Run `python tools/stream_report.py --pcm-profile run.log` for the percentage of stereo energy at 3.5–8 kHz and 8–16 kHz, the absolute peak, the number of samples outside the encoder range and the time spent checking. Measurements cover the first 320,000 stereo pairs in 1,024-sample Hann windows with a zero-padded final window. All windows count, including quiet ones. The probe adds time to export. These measurements cannot establish whether a voice sounds natural.

### Comparing full video renders

Run `python tools/stream_report.py --render-pair control.log trial.log` on two successful 10-second single-pass `continuity` runs. Use the same prompt and verified model files. The tool checks the seed, device architecture, frame count, both sizes, track durations and step count. It reports the separate changes in total wall time, waits, sampling, decoding and export. Raw video and audio hashes are compared separately. The output lists which processing settings changed, so check that only the intended option differs. A single comparison cannot rule out temperature or system activity. Captures, replays, profile runs and quick edits are excluded. Use `--decoder-pair` when testing a change with a captured scene.

### H3 attention experiment

For a 10-second single-pass `continuity` run, `-e profile true` collects NPU operation times. Run `python tools/stream_report.py --h3-profile run.log` to see the leading operations and the remaining work in each phase. The table groups the rows by phase and preserves the ranking of individual kernels. Several rows can share a name. Each percentage uses that phase’s measured NPU time and can differ slightly due to rounding. If a short setup phase rounds to 0.00 seconds, its share is blank and the operation count is retained. Loading, CPU work, waiting and export are outside these totals. Use another run with profiling off to measure ordinary performance.

For a fresh single-pass `continuity` test, `-e directValues true` tests a change to attention. H3 normally copies the values into a new order, scales them in 32-bit precision, then converts them to 16 bits. The trial scales first and reorders during conversion. It keeps the same scaling factor and checks accelerator support before selecting the new path. It leaves keys, queries and attention settings unchanged. Look for **H3 direct value cast selected**. If this is missing, exclude the timing. The test clip name adds `-direct`. Compare raw tracks and sampling times at identical settings with profiling off.

The standalone C++17 test `tools/h3_scaled_values_check.cpp` compares the exact inputs to conversion across six sequence lengths and exercises unsupported layouts. It simulates the graph on the host. Actual hardware conversion, outputs and speed need a paired device test.

Use `-e rowMerge true` in a single-pass `continuity` test to try blending overlapping picture tiles one row at a time. This preserves the tile positions and multiplication order. It calculates each edge weight once per axis. Circular tiles still use the original loop. Look for **H3 row merge selected** before comparing with the control. Keep `fitTiles` identical across the pair and compare raw video and audio digests. The debug runner adds `-rows` to the clip name. Ordinary renders keep the original loop.

Compile `tools/h3_rows_check.cpp` with C++17, assertions enabled and the pinned `stable-diffusion.cpp/src` on the include path. It compares every output float, including the untouched regions, across varied tile boundaries and four 28-frame decoder shapes. Host checks alone cannot establish phone speed or equivalence.

An experimental test with `-e refineText true` saves the first step’s refined prompt in the active FastH3 runner. The next three steps can reuse it if the prompt tensor matches exactly. This does not skip joint attention, sound generation or a sampling step. Only a single text input with at most 256 tokens and the supported FastH3 dimensions qualifies. Longer inputs, adapters and reference clips keep the standard path. The private snapshot and result together use up to 10.25 MiB. The option is off in Studio.

Only compare a completed test that reports **H3 text refiner staged 1 reused 3 bypassed 0**. Check raw picture and sound hashes against a control with the same inputs. The `refiner_reuses` column stays blank if the three hits are missing.

For a fresh single-pass `continuity` test, `-e halfRope true` asks the accelerator to rotate the first 96 channels of each 128-wide query and key. The implementation groups the first 48 channels with 16 unrotated channels in each half to remove the per-head transpose. Queries and keys must both support the new layout. Otherwise both use the original path. The final 32 channels have a shared permutation, and floating-point sums can change with the new order. This is a developer experiment. The default remains unchanged.

Check for **H3 split-half rotations selected** and compare a matched run without the flag. `tools/h3_rope_check.cpp` checks the view strides, identity channels, rotation pairs and attention scores on simulated data. An S26 run still needs its own timing, raw hashes, voice and picture review.

### MOSS text processing experiment

Run the 1024 image series in `moss` mode once normally and once with `-e projection true` on the same build. The experimental path can reuse the first two text blocks across sampling steps. It keeps separate exact inputs for the positive prompt and the stock negative branch that skips layer 22. Each accepts at most 128 tokens. Both inputs and results together use up to 7 MiB. The benchmark uses a fixed adapter. A different adapter, a size change, a longer input, reference images or a custom layer selection bypasses reuse. The cache does not keep adapter weights alive. Confirm each image reports **reused text projection** before comparing sampling time. Compare all three PNGs with the control, including the change of prompt. This feature is off in ordinary renders.

### MOSS sampling profile

Use `-e profile true` in `moss` mode to collect operation timings for each image. Run `python tools/stream_report.py --moss-profile run.log` to rank the measured operations. Each percentage uses that image’s measured sampling time on the accelerator. CPU work, loading, waiting, prompt encoding and decoding are outside that total. The collector subtracts earlier images if the same process stays alive and resets when the backend restarts. Use a separate run with profiling disabled to measure ordinary generation time.

Pass `-e expectedArch 75` for an S24+ experiment or `-e expectedArch 81` for an S26 Ultra experiment. The test checks the detected Hexagon architecture before applying its diagnostic options or rendering. Specify `adb -s SERIAL` if multiple devices are connected. The architecture check is in the instrumentation runner and does not change regular Studio renders.

### Decoder comparisons

For a controlled decoder comparison, add `-e captureLatents true` to a scaled `continuity` test. It saves a private test copy of the sampled tensor before decoding and reports its SHA-256. After cooling, repeat with the same output, quality and scene using `-e replayHash HASH` in place of the capture flag. Add `-e preciseAudio true` to try the high precision decoder. For the final replay add `-e releaseLatents true` to discard the fixture after the test. The app's motion draft is separate. Compare the two saved logs using `python tools/stream_report.py --decoder-pair original.log replay.log`. The report checks the sample identity and raw tracks before comparing decode times. Replays skip sampling and cannot qualify as a full render.

Use `-e mode sizeSweep -e start 0 -e count 16` for a short codec check on a charging phone. Select 1–256 consecutive outputs by zero-based index, in the same order as `sizeSupport` (width, then height, then the extra portrait and landscape 720p choices). The runner stops before the next case on heat, low charge or three minutes elapsed. Each temporary file has four AVC frames at 24 fps with a color pattern that changes halfway. The runner uses More detail and the sharp resizer for upscaled frames. It checks the frame count, decodes both endpoints and verifies the dimensions and quadrant colors. These results do not measure generation, audio or full export times.

Use `python tools/stream_report.py --size-sweep first.log next.log` to combine successful, non-overlapping batches. The CSV includes the size index and encoder name. A subset is valid. Check that you have indices 0 through 753 before claiming coverage of all sizes. Each row’s time includes opening and closing the file and verifying the two decoded endpoints.

Use `python tools/stream_report.py --export-pair before.log after.log` to compare export times for two synthetic sweeps with matching sources, delivery sizes, order and quality settings. The report distinguishes a confirmed direct resize, an older export without a path marker and an output that needed no scaling.

Use mode `scaleExport` for an on-device export check without model inference. It sends synthetic two-position color grids through the sharp resize, encoder, AAC mux and trim. It verifies the corners of each quadrant on the first and last frames, then removes its own temporary files. The default sweep covers all 12 presets and four extreme shapes with the Balanced source budget. Select one with `-e size 544x960` or switch source budgets with `-e quality detail` or `-e quality fast`. The reported times exclude inference, data setup and cooling. Use `continuity` for real generation times.

Use the optional test flag `-e fitTiles true` with a scaled test whose generated width and height both exceed 256 pixels to change the video decoder's attention windows. This can change pixels. The test keeps the number of spatial positions per tile at or below 256. Verify the "Fitted decoder tiles" line, compare against a replay without the flag and inspect tile boundaries in motion. The faster frame decoder is off by default. Add `-e preciseAudio true` to test **Faster video and audio**.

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

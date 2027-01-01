# Pocket Graph Studio user guide

[Install Studio](../README.md#install) · [First picture](#making-a-picture) · [Workflows](WORKFLOWS.md) · [Experimental video](#experimental-video) · [Troubleshooting](#if-something-goes-wrong)

Studio 1.0.0-rc1 opens with an image workflow. Tap **Use MOSS-S24 in place** to select the [five-file model folder](MODELS.md#required-pack). For a quick start, tap **Advanced Prompt**, describe your subject and tap **Generate**. Images save to **Pictures/PocketGraphStudio**.

## Moving around

- Pinch to zoom, drag the background to pan, tap a node to edit it. Tap a single setting on a node to change just that one.
- Drag from an output to an input to connect them. Tap a connected input to unplug it.
- **+ Node** adds a node. The search box finds it by name.
- Long-press a node, or right-click with a mouse, for Bypass, Lock, Duplicate, Delete and more. The supplied workflow opens with every card locked, so dragging a card pans the canvas. Unlock a card to move it.
- **Menu → Studio settings → Edit & arrange** has separate switches for grid snapping and size snapping.
- Each workflow you open gets its own tab, up to eight. Tap the workflow name at the top to switch, add or close tabs. Tabs come back after a restart.
- **Ctrl+B** bypasses the selected node, and arrow keys move it.

## Making a picture

1. Tap **Advanced Prompt** and describe the subjects and the scene. Blank fields are skipped. For animals, creatures and humanoids, see the [field examples](WORKFLOWS.md#animals-creatures-and-humanoids).
2. Put things you do not want in the negative prompt. It only works when CFG is above 1.
3. Tap **Generate**. While a render runs, use **Add to queue** to schedule another one. To name your picture, tap the workflow name and choose **Image title**.
4. Pinch the result to zoom. Pictures are saved in **Pictures/PocketGraphStudio**.

A new tab opens with a complete 512 × 512 workflow. Its Notes node explains each step. Tap width or height in **Empty Latent Image** to change the size. Its seed is fixed, so running it again unchanged gives the same picture. For a different one, tap **KSampler** and choose **New seed every run**, then **Apply**.

When several images are queued, the Queue button shows how many are still waiting, such as 4/5.

**Menu → Gallery** shows your saved pictures, newest first. Tap one to see its size, steps, CFG and seed, mark it as a favorite, or reopen its workflow. **Compare two** puts a slider between two pictures. History keeps smaller copies of the last 40 pictures plus every favorite. Pictures shown only with Preview Image are not included.

To compare two settings, set the seed to a number such as 42 and set the control after it to **fixed**.

## KSampler

| Setting | Meaning | Start with |
| --- | --- | --- |
| seed | The starting noise. The same seed and settings give the same picture. 0 picks a random seed | 0 to explore, a number to compare |
| steps | Sampling passes. The speed LoRA needs exactly 4 | 4 |
| cfg | How strongly the prompt is followed. Above 1 roughly doubles the sampling work, and turns on the negative prompt | 1.25 |
| sampler, scheduler | The speed LoRA needs these | euler, normal |
| rescale | Softens harsh contrast caused by CFG | 0.35 |
| batch | Pictures per run | 1 |
| continuation | How much a second, chained KSampler changes the first one's result | 0.45 |

## LoRAs

Tap **+ Node → Load LoRA**, then import a `.safetensors` file made for MOSS-Image. The app connects it before the sampler. Keep the four-step LoRA at 1.0 and use only one speed LoRA.

If a LoRA needs a trigger word, turn on **Requires a trigger word**. When the file states its own phrase, the app fills it in. Many files do not, so check the page you downloaded it from.

## Text encoders

The default is Qwen3.5 9B (`llm.gguf`). To try Huihui, open **Load Text Encoder**, import it, select it and tap **Apply**. You can choose the single GGUF, or tap **Import 5 parts** and select all five `Huihui-0x.part` files together, without joining them first. [Why five parts?](MODELS.md#optional-encoder) Allow about 11 GB of free space. Switch back in the same node at any time.

## Image References

Choose **+ Node → Image Reference → Choose photo**. Studio stores a private working copy on the device, up to 2,048 pixels on its long edge. Set Strength and tap **Apply**. Look above Generate for the KSampler number. Tap the node to replace or clear its photo, disable it, or set strength to zero. A reference can affect the entire picture and cannot guarantee facial identity.

The first MOSS text-to-image sampler feeding the output takes up to three guides in total. Additional latent passes share that generation. Standalone photos stay inactive for photo edits, post-processing and classic checkpoints. **Load Image** still provides ordinary image connections for editing, masks, pose and upscaling.

Saved reference links, masks, crops and subject associations still work. An older unconnected reference stays inactive until you choose a photo again. Remove a legacy link in its destination's Connections section, or in Preview for Advanced Prompt. Workflow JSON stores a photo identifier. When moving to a different device, select the local photo again.

## Create and manage

Open **Menu → Create & manage** or press **Ctrl+Shift+N** on DeX.

- **Workflow templates** opens text generation, photo editing, selective regeneration, canvas expansion, upscaling, guided generation or a four-image batch. Choose your picture in Load Image or Image Reference as appropriate. Edit Advanced Prompt before generating.
- **Sketch to image** provides a square drawing area, color, brush size, eraser and undo. Describe the result and open the sketch as an editable image-to-image workflow. Denoise starts at 0.72. Reduce it to follow the drawing more closely.
- **Edit result** opens the same creation menu from the latest picture. Start a photo edit or select **Selective regeneration**, paint a mask over the object in Inpaint, then describe the replacement in Advanced Prompt. Use feathering for the edge. Pen-only mode ignores finger strokes. Pen pressure sets width continuously in Sketch and at the beginning of a mask stroke.
- **Extend canvas** previews the added border in green. Select a side, corner, axis or all sides, set 32–512 pixels and describe the new area. Open the workflow and generate. Repeat from the result in any direction. Each branch uses a working copy up to 2,048 pixels on its long edge and each pass is limited to 9 MP. The original PNG stays unchanged.
- **Batch & variations** creates random or sequential seeds, with an optional prompt addition per line. Each line uses the same seed series. Up to 16 jobs fit in the queue. Use **Parameter comparison** to vary one or two settings and save a labeled grid. A speed LoRA can restrict valid step counts and schedules.
- **Generation timeline** opens a previous workflow as a new branch. Gallery also searches prompts, titles and seeds. New saved pictures link back to their original local PNG while it remains accessible. Mark favorites to retain their gallery entries beyond the latest 40.
- **Workflow versions** keeps the last 12 distinct consecutive checkpoints and pre-overwrite copies per workflow name. Choose **Save checkpoint** before experimenting. **Ctrl+Shift+H** opens this list.
- **Node groups** inserts saved selections with fresh node IDs and their internal wires. To save one, use **Studio settings → Edit & arrange → Box select**, drag across nodes, choose **Group**, enter a name and save a reusable copy. Apply the group name to collapse it in Node groups. Tap the collapsed header to expand. Folding is a workspace view and resets when switching tabs. **Arrange nodes** positions unlocked nodes in dependency order around locked cards.

## Prompt tools

In **Advanced Prompt → Scene & style**, drag the light and choose brightness, softness and color. Camera shows a framing guide with lens, angle, distance and aperture. Replace or append the resulting description. These controls write prompt text, so the model interprets the settings. **Styles** saves lighting, camera, mood and quality together while leaving subjects and scene intact.

**Complete locally** in Text Encode or Scene tools asks the installed Huihui model for one more phrase. It releases the image engine, uses the end of your prompt as context and skips chat history. Append or dismiss the suggestion. Preview exports the assembled Advanced Prompt to a text file.

## Performance and comparisons

Open **Queue** to see output dimensions, a pixel buffer estimate, available RAM and the previous peak memory of the app for a similar run when available. The estimate excludes model weights and driver allocations. Live drafts appear when the backend supplies them. Drag the floating draft or open Queue for a larger view.

**Performance & recovery** shows timings for image stages and available native phases. Chained latent sampling shares a timing. With Stage comparisons on, open a result, choose **Compare before and after**, select an image stage and move the slider. These previews last until a new result or app restart.

Cooling pauses can wait before queued renders during severe heat. Local CPU tools limit threads under heat or memory pressure. Studio reuses the current compiled workflow and caches up to 12 MiB of exact-input sharpen and smooth or pixel resize results. It drops these copies under pressure or when clearing the cache.

### Choosing an image processor

In **Performance & recovery → Image processing**, leave **Processor** on **Auto** for normal use. New Upscale Image and High-res Refine nodes also default to Auto. Older workflows retain saved CPU and GPU choices. A fixed processor in Performance overrides the choices in individual nodes.

- **Auto** checks available processors the first time each image model and tile size runs. This can take longer than a regular render. Studio uses the CPU result from the check for that first tile or detection.
- **NPU** requests Qualcomm Hexagon. **GPU** uses OpenGL for upscaling and Qualcomm GPU inference for the other models. Unsupported models, driver errors and failed comparisons revert to CPU.
- **CPU** skips accelerator trials. Smooth and Pixel resize do not use a neural model. MOSS generation has its own settings.

To test without providing an image, choose **Benchmark image processors**. This frees the MOSS engine and runs local test patterns. It saves timings and availability on this device. A dash means that route failed or was unavailable. Run the benchmark again to retry. **Latest node times** shows which processor handled each image model in the last render.

## Getting a sharp picture

Upscaling alone makes a picture bigger. To add detail, redraw first and enlarge after. The default workflow has no Refine or Upscale node. Import `PocketGraph-Refine-3072.json` from the [workflows folder](../workflows/PocketGraph-Refine-3072.json), which has them connected.

| Step | Setting | Result from 1024 × 1024 |
| --- | --- | --- |
| Face / Hand / Foot Detail | 0.30 for faces, 0.25 for hands and feet | Repairs small areas at full resolution |
| High-res Refine | 1.5×, denoise 0.28, tile 768, Neural | 1536 × 1536 with new detail |
| Upscale Image | 2×, Neural, sharpen 0 | 3072 × 3072 |

- **denoise** is how much is redrawn. Stay between 0.2 and 0.35. Higher values can invent extra objects.
- **tile** is the size of each piece redrawn at once. Smaller uses less memory and can make the tiles match less well.
- **sharpen** adds edge contrast, not detail. Leave it at 0, then try 0.1 to 0.2.
- **keepOriginal** also saves the picture as it was before that node, with `_before_` in its name.
- **Choose areas before redrawing**, on the detail node, pauses so you can tick the faces, hands and feet to redo.

**The detail node is for people.** It looks for human faces, hands and feet. For animals, objects or landscapes, bypass it so it does not mistake a paw or an animal face for a human one. Use High-res Refine instead, which redraws the whole picture and sharpens fur, eyes and texture.

Faces and hands are found by detectors inside the app. Feet are estimated from the leg position, so cropped legs and unusual poses can be missed.

### Finishing edits on the Snapdragon Galaxy S24+

In the [S24+ detail build](HISTORY.md#galaxy-s24-detail-build), set **CFG** to **1**, connect the same negative prompt to Negative Subtract and KSampler, and try **0.15** for the subtraction amount. Connect Negative Subtract's output to KSampler's positive input. Above CFG 1, Studio uses standard negative guidance and ignores the subtraction amount.

For a full-body portrait, connect **VAE Decode → Upscale Image → Face / Hand / Foot Detail → Sharpen Detail → Save Image**. Use the base KSampler for the detail node's settings. Negative Subtract runs on the base image. The detailer redraws the selected crops with its regular settings. Choose **Face + hands + feet** and **All** to include every detected area.

Keep the seed fixed and change only scale or sharpening to reuse the decoded base. Look for **Base image cached** in the results. Changing a prompt, seed, subtraction amount or model starts a fresh render. Reuse is temporary and can be lost under memory pressure. Face-only mode can also reuse an identical crop. All-target mode still redraws the detected areas.

## What each node does

| Node | Use |
| --- | --- |
| Load Diffusion Model, Text Encoder, VAE | The three parts of MOSS-Image |
| Load LoRA | Adds a speed or style adapter |
| Advanced Prompt | Structured subjects, scene, lighting, camera and styles |
| CLIP Text Encode | A plain text prompt, positive or negative |
| MOSS Layout Prompt | Places things in areas of the picture |
| Negative Subtract | Pushes the prompt away from the negative text |
| Regional Prompt | A different prompt for one area |
| Subject, Environment, Lighting, Camera | Small prompt blocks to combine |
| Empty Latent Image | Picture size |
| KSampler | Makes the picture |
| VAE Decode | Turns the sampler's output into pixels |
| Load Image, Image to Image | Starts from a picture you have |
| Inpaint, Outpaint | Redraws a painted area, or extends past the edges |
| Remove Background, Replace Background | Cuts out the subject, or puts it on another picture |
| OpenPose Body | Reads a pose from a photo |
| Image Reference | Automatically guides a MOSS text generation from a local picture |
| Reference Strength | Scales a wired guide in an existing workflow |
| Apply ControlNet SD 1.5 | For SD 1.5 workflows. MOSS does not use it |
| Face / Hand / Foot Detail | Optional, and off in a new workflow. Finds and redraws human faces, hands and feet, which can fix them or change how they look, and takes longer. Leave it off for animals |
| High-res Refine | Enlarges, then redraws in tiles |
| Load Upscale Model, Upscale Image | Enlarges by 2× or more |
| Sharpen Detail | Adds edge contrast |
| Preview Image, Save Image | Shows or saves the result |
| Reroute | Tidies a wire |
| Notes | Text on the canvas. It never affects a picture |

## If something goes wrong

- **Out of memory:** use a smaller size, set the Refine tile to 512, or bypass Refine and Detail.
- **Phone too hot:** let it cool down. Bypassing Refine and Detail shortens a run the most.
- **An alternate model will not start:** choose the stock model again in the loader.
- **Reporting a problem:** use **Menu → Studio settings → Export logs**. Read the file before sharing it.
- **Before sharing a PNG:** check **Menu → Studio settings → PNG workflow metadata**. A saved picture can contain its workflow, including the prompt.

## Experimental video

### Make a video

Open **Menu → MiniMax H3 video** and follow the [model setup guide](STREAMCORE.md). This feature needs a separate H3 pack and permission to use it. Choose a resolution or type the dimensions, then enter the **total** seconds you want. Studio handles parts and joins automatically. More parts let you make a longer scene and can introduce changes in voice or appearance.

For one continuous ten-second shot, choose **Text** and **FastH3** on a supported phone. Pick **720p portrait** or **720p landscape**. For a custom output size, enter the dimensions and tap **Fast 10-second video**. The size fields show the final video. **Edit native size and length** takes you back to regular generation.

To match the [walking sample](../README.md#walking-and-talking-for-10-seconds), choose **720p portrait**, **More detail** and **Faster video and audio**. Studio generates one shot at 288 × 512 and enlarges it to 720 × 1280. **Balanced** uses a smaller picture for faster rendering. **Sharper picture** is on by default.

For longer scenes, type your line once and leave **Next actions** empty. **Split speech automatically** previews the words for each part. The voice can still change between parts.

To compare the [audio decoder](STREAMCORE.md#high-precision-audio-experimental), keep the same prompt and seed, switch off **Studio mic** and **Clearer speech**, and compare **Standard** with **High precision audio** at the same volume. Try **Studio mic** separately to ask for less echo during generation, or **Clearer speech** to reduce noise in the finished sound.

Use **Hide** to return to the canvas while Studio works. Open the panel again to review the result. **Save to Movies** writes the clip to **Movies/PocketGraphStudio**. Save it before restarting Studio.

### Resize an existing scene

1. In a Fast 10-second text video, enable **Keep scene for quick edits**, then **Keep frames for faster resizing** before you generate. This extra option starts off.
2. Save the first preview to Movies if you want to keep both sizes. Stay in the same session.
3. Choose **Quick resize** and a compatible size. Keep the prompt, seed, rendering speed and picture and sound processing unchanged. Tap **Apply changes to saved scene**. **Generate clip** starts a new render.
4. Tap **Clear quick edits** when finished. This releases temporary storage, up to 106 MiB for retained tracks at More detail, and leaves your saved movies in place.

In an [S26 Ultra comparison](TESTING.md#fast-resizing), the edit took 3.468 seconds after generation and a cooling wait. Changing the source size requires another generation. Changing decoder settings or losing cached frames can require Studio to rebuild the picture and sound.

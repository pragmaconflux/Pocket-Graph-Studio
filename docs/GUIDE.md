# User guide

For Pocket Graph Studio 0.8.12. See the [README](../README.md) for installing.

## Moving around

- Pinch to zoom, drag the background to pan, tap a node to edit it. Tap a single setting on a node to change just that one.
- Drag from an output to an input to connect them. Tap a connected input to unplug it.
- **+ Node** adds a node. The search box finds it by name.
- Long-press a node, or right-click with a mouse, for Bypass, Lock, Duplicate, Delete and more. The supplied workflow opens with every card locked, so dragging a card pans the canvas. Unlock a card to move it.
- **Menu → Edit** has separate switches for grid snapping and size snapping.
- Each workflow you open gets its own tab, up to eight. Tabs come back after a restart.
- **Ctrl+B** bypasses the selected node, and arrow keys move it.

## Making a picture

1. Tap **Advanced Prompt** and describe the subjects and the scene. Blank fields are skipped. For animals, creatures and humanoids, see the [field examples](../README.md#animals-creatures-and-humanoids).
2. Put things you do not want in the negative prompt. It only works when CFG is above 1.
3. Tap **Queue Prompt**. You can type a title for the picture in the queue bar.
4. Pinch the result to zoom. Pictures are saved in **Pictures/PocketGraphStudio**.

A new tab opens with a complete 512 × 512 workflow. Its Notes node explains each step. Tap width or height in **Empty Latent Image** to change the size. Its seed is fixed, so running it again unchanged gives the same picture. For a different one, tap **KSampler** and choose **New seed every run**, then **Apply**.

When several images are queued, the Queue button shows how many are still waiting, such as 4/5.

**History**, beside Queue Prompt, shows your saved pictures, newest first. Tap one to see its size, steps, CFG and seed, mark it as a favorite, or reopen its workflow. **Compare two** puts a slider between two pictures. History keeps smaller copies of the last 40 pictures plus every favorite. Pictures shown only with Preview Image are not included.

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

The default is Qwen3.5 9B (`llm.gguf`). To try Huihui, open **Load Text Encoder**, import it, select it and tap **Apply**. You can choose the single GGUF, or tap **Import 5 parts** and select all five `Huihui-0x.part` files together, without joining them first. [Why five parts?](../README.md#why-is-huihui-in-five-parts) Allow about 11 GB of free space. Switch back in the same node at any time.

## Image References

In **Advanced Prompt**, tap **+ Attach image** in a section to add, connect and name an Image Reference in one step. Or open an **Image Reference** node and choose a picture. Set the strength, crop it, or paint the part to keep. Up to three can be active. A reference guides the picture and does not guarantee the same face.

## Getting a sharp picture

Upscaling alone makes a picture bigger. To add detail, redraw first and enlarge after. The default workflow has no Refine or Upscale node. Import `PocketGraph-Refine-3072.json` from the [release page](../../../releases/latest), which has them connected.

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

## What each node does

| Node | Use |
| --- | --- |
| Load Diffusion Model, Text Encoder, VAE | The three parts of MOSS-Image |
| Load LoRA | Adds a speed or style adapter |
| Advanced Prompt | Structured subjects, scene, light and references |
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
| Reference Strength | Changes how strongly a reference counts |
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
- **Reporting a problem:** use **Menu → Export logs**. Read the file before sharing it.
- **Before sharing a PNG:** check **Menu → Workflow → PNG workflow metadata…**. A saved picture can contain its workflow, including the prompt.

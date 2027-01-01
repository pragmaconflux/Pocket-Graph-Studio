# Image workflows and prompts

In **Menu → Workflow → Import JSON or PNG**, open one of these files. Load the [MOSS files](MODELS.md#required-pack) before generating. The seed and image size can be changed in the workflow.

| Example | What to expect |
| --- | --- |
| [Cat size test](../workflows/size-test-cat-1024.json) | A fixed seed at 1024 × 1024 for comparing settings. [See the results](TESTING.md#results). |
| [Photo 2×](../workflows/PocketGraph-0.9.4-Photo2x.json) | A 768 × 1024 starting image with Photo 2× upscaling. The filename identifies the original workflow version. |
| [Refine to 3072](../workflows/PocketGraph-Refine-3072.json) | A 1024 × 1024 image refined in tiles and enlarged to 3072 × 3072. Allow extra time and memory. |

For the basics, see [Making a picture](GUIDE.md#making-a-picture). For prompt examples, jump to [Normal Prompt](#normal-prompt), [Advanced Prompt](#advanced-prompt) or [Examples](#examples).

## The High-res Refine workflow

[`workflows/PocketGraph-Refine-3072.json`](../workflows/PocketGraph-Refine-3072.json) is the workflow for large pictures. It is separate from the 512 × 512 one that a new tab opens with, so [import it](../README.md#install) first. It draws a 1024 image, repairs faces, hands and feet, redraws the picture in tiles at 1536 to add detail, then enlarges it to 3072.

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
- **It is slow.** Refine redraws nine tiles. To find a picture you like first, long-press Refine and choose **Bypass**, then fix the seed and turn it back on.
- **Keep Original** is on for Refine, so you also get the 1024 picture to compare. Turn it off to save only the final image.
- **Start from 1024 × 1024 or smaller.** 1.5× then 2× from a larger size goes over the app's limit. For a wide picture, 1280 × 704 gives 3840 × 2112.
- If memory runs low, set tile to 512.

## Normal Prompt

Open **Node library → Prompts → Normal Prompt** for one plain text box. Tap the node to type. Connect its output to the positive or negative input on KSampler. Studio connects the text encoder automatically if there is a single active encoder. Adding a node leaves existing sampler connections alone.

For a complete starting graph, select **Workflow templates → Normal Prompt**. It includes separate positive and negative text boxes. A negative prompt needs CFG above 1 for standard guidance. The node uses the same CLIPTextEncode format as earlier workflows, so existing CLIP Text Encode nodes open under the new name.

## Advanced Prompt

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

**Animal**, based on the cat in the [earlier size test](TESTING.md#results):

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
| ![Flowers without a negative prompt](images/flowers.jpg) | ![Flowers with a negative prompt](images/flowers-negative.jpg) |

> A still life photograph of a bouquet of flowers in a blue ceramic vase on a wooden table next to a sunlit window, natural colors, detailed petals, soft shadows.

| Example | Prompt |
| :---: | :---: |
| <img src="images/lantern-fox-1024.jpg" width="300" alt="Fox with scarf and lantern"> | A detailed wildlife photograph of a red fox wearing a teal knitted scarf sitting beside a small brass lantern in a snow-covered pine forest at dawn, delicate fur, golden rim light, soft shadows, visible texture in the snow.<br><br>1024 × 1024, seed 42, 4 steps, CFG 1.25, PC |
| <img src="images/cabin.jpg" width="300" alt="Red cabin in snow"> | A photograph of a small red wooden cabin with a green front door among snow-covered pine trees in bright winter sunshine, a blue sky with wispy white clouds, visible texture in the snow, natural colors.<br><br>512 × 512, seed 137, 4 steps, CFG 1.25, PC |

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

What each one does, and the settings to try first, is in the [user guide](GUIDE.md).

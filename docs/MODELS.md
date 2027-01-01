# Studio model files

[Install Studio](../README.md#install) · [MOSS sources and checksums](#sources-and-credits) · [Optional encoder](#optional-encoder) · [Experimental video](#experimental-video)

The [1.0.0-rc1 prerelease](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/tag/v1.0.0-rc1) contains the application. Download model files separately from the listed sources. The [optional Portrait Continuity pack](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/tag/experimental-moss-portrait-v1) is an editing adapter and test workflow. It still needs the base MOSS files.

## Required pack

The five files total **9,460,920,713 bytes**. Use the [source table](#sources-and-credits) below to find each original and rename it as shown. Place them together in **Download/MOSS-S24**. In Studio, choose **Use MOSS-S24 in place** to avoid a second model copy. Studio checks the files. Keep the folder in place after setup.

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `dit.gguf` | 3,217,359,072 | `ea14b359f45302bafdae5421c6b15a218410b04f28868b3d334f1dc4ed142b0d` |
| `llm.gguf` | 5,379,417,312 | `17670346b4260ddcb0173965145155885024f3c9a4a24389a3370751edbcde24` |
| `vae.safetensors` | 249,521,372 | `c3bdf94dc67ec69b30ea9fe1fa8340085679cae64d019f7c7e4a9921f1a7f17a` |
| `tokenizer.json` | 19,989,325 | `06b9509352d2af50381ab2247e083b80d32d5c0aba91c272ca9ff729b6a0e523` |
| `moss_sft_4step_rank_64_lora.safetensors` | 594,633,632 | `ee75c67bccdb11343e419b8434e904dbcaec8e7f443b3b722cc4924a69424767` |

## Optional files

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf` | 5,325,940,384 | `2be6282b8ae49c61a7517011589f2460142ee2a63637390f3b350eb5e17edf98` |
| `Snapshot-Photo-v15.safetensors` | 158,884,144 | `555843795897b5088eb865b98eb4162d47321965197ac0f876632c5e4984e64a` |
| `MOSS-Image-NSFW-Uncensored-LoRA-ComfyUI.safetensors` | 74,379,592 | `4480e3154fd663d5ee6daa86ac59d0fd211ce495b9dfeedfb914c38f777f3a0b` |

- **Huihui** is a text encoder with its refusal training removed. It is experimental for images. The app imports the five `.part` files directly, so there is no need to join them.
- **Snapshot Photo** gives a phone-photo look. Put `photo` in the prompt and start at strength 0.5. It was trained for MOSS Base, so results with this SFT model are experimental.
- **NSFW Uncensored** is for **explicit adult content, 18+ only**. It is not hosted here. Get it from its [Hugging Face page](https://huggingface.co/axiomofmind/Moss-image-nsfw-uncensored-lora). Trigger `moss_xvstyle`, strength 0.7 to 0.9. Use it only for adults, only with consent, and only where it is lawful.

## Optional encoder

Huihui is one alternative text encoder. If supplied as five parts, all five together make a single 5.33 GB file. In **Load Text Encoder → Import 5 parts**, select all five parts together, then choose Huihui and tap **Apply**. Allow about 11 GB while keeping the parts and the joined file. Choose the standard encoder in the same node to switch back.

## Joining the parts

Skip this section if you have the complete files. For a compatible split pack, keep each set in order and verify the result against the sizes and hashes above. The [Windows join script](../tools/join-models.ps1) checks each file.

**Windows.** Run `join-models.ps1` in the download folder. Add `-Huihui` to also build the single Huihui file.

```powershell
powershell -ExecutionPolicy Bypass -File .\join-models.ps1
```

**macOS and Linux.**

```sh
mkdir -p MOSS-S24
cat dit.gguf.part1 dit.gguf.part2 > MOSS-S24/dit.gguf
cat llm.gguf.part1 llm.gguf.part2 llm.gguf.part3 > MOSS-S24/llm.gguf
mv vae.safetensors tokenizer.json moss_sft_4step_rank_64_lora.safetensors MOSS-S24/
shasum -a 256 MOSS-S24/*
```

The app does not need Huihui joined. To make the single file for another app:

```sh
cat Huihui-0[1-5].part > Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf
shasum -a 256 Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf
```

Compare the output with the tables above.

## Sources and credits

See each source for its licence and attribution requirements. Retain the supplied licences and notices with the files.

| File | Author's page and file |
| --- | --- |
| `dit.gguf` | [AbrahamPJ/nightmare-moss-image](https://huggingface.co/AbrahamPJ/nightmare-moss-image/tree/3744d13056d78a26fc5d1eeeb170bfd3c2da3cab), `moss-image-sft-q4_0.gguf`. Made from [MOSS-Image-SFT](https://huggingface.co/OpenMOSS-Team/MOSS-Image-SFT) by the OpenMOSS team |
| `llm.gguf` | [unsloth/Qwen3.5-9B-GGUF](https://huggingface.co/unsloth/Qwen3.5-9B-GGUF/tree/3885219b6810b007914f3a7950a8d1b469d598a5), `Qwen3.5-9B-Q4_0.gguf`. Made from Qwen3.5 9B by the Qwen team |
| `vae.safetensors` | [realrebelai/MOSS-Image_GGUFs](https://huggingface.co/realrebelai/MOSS-Image_GGUFs/tree/4f21f583c9213eb2230a09e9b33bfa86605aecf2), `MOSS-VAE.safetensors` |
| `tokenizer.json` | [OpenMOSS-Team/MOSS-Image-Base](https://huggingface.co/OpenMOSS-Team/MOSS-Image-Base/tree/85975793d8b3d432f1b6e27f352abaa4c2a4c0d3), `tokenizer/tokenizer.json` |
| `moss_sft_4step_rank_64_lora.safetensors` | [lvladikov/MOSS-SFT-Distill-4step-LoRA](https://huggingface.co/lvladikov/MOSS-SFT-Distill-4step-LoRA/tree/a4d7d0e0fdb301ff373ef5db0dc3a51294d6a18c) |
| Huihui encoder | [mradermacher/Huihui-Qwen3.5-9B-abliterated-i1-GGUF](https://huggingface.co/mradermacher/Huihui-Qwen3.5-9B-abliterated-i1-GGUF/tree/4cc15cd6f643e668e18902550f80e2274a212473). Made from [huihui-ai's model](https://huggingface.co/huihui-ai/Huihui-Qwen3.5-9B-abliterated) |
| Snapshot Photo LoRA | [ai-characters/Smartphone-Snapshot-Photo-Reality_for_MOSS-Image-Base](https://huggingface.co/ai-characters/Smartphone-Snapshot-Photo-Reality_for_MOSS-Image-Base/tree/8267be9245f72f509efb24751337fe4c7104ebe8), version 15, renamed |
| NSFW LoRA | [axiomofmind/Moss-image-nsfw-uncensored-lora](https://huggingface.co/axiomofmind/Moss-image-nsfw-uncensored-lora/tree/5f24e258ebb2a7d8aa77ee4940504dd57b54d5b9) (adult content) |

## Experimental video

MiniMax H3 uses **different model files**. Keep them in a separate folder because some short filenames overlap with MOSS. For FastH3, put the five authorized files in **Internal storage/PSG/H3** and choose **Use folder in place**. The total is 17,527,788,344 bytes. [Check model permissions and filenames](STREAMCORE.md#local-packs) before setup. The optional reference model has additional requirements.

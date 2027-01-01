# Studio 0.3.9 offline build

> **Historical reference.** These tools use the old 0.3.9 package. Follow the [current build instructions](../../docs/BUILDING.md) for StreamCore Fast.

The Studio application ID stays app.pocketgraph.studio. Install this update over Studio 0.3.4 through 0.3.8, separately from the Lab app. No phone or ADB connection is needed to build.

From the Studio checkout, using a trusted signed copy of the 0.3.9 APK, run these commands in PowerShell if the ignored binaries need restoring.

    python tools/subtraction/stage.py ../Pocket-Graph-Studio-0.3.9.apk
    ./tools/build-pocket.ps1 -Offline
    python tools/check_pack.py app/build/outputs/apk/debug/app-debug.apk ../MOSS-S24

The staging script verifies the combined engine, both detector assets and both ARM libraries before writing them. The original SDK, JDK, Gradle cache and 0.3.4 runtime dependencies are also required for an offline build. Keep any old negative.zip outside app/src/main/assets. A fresh checkout without the common runtime dependencies can use the build script's -Stage option after restoring the pinned files. The build does not install anything.

The NPU engine combines the 0.3.4 subtraction implementation with the Lab 765 MOSS conditioning and cache changes. The local native build used the existing 0.3.4 patched C++ tree and NDK r29, with conditioner.hpp, moss_weights.hpp and nm_cond_cache.hpp from Lab under stable-diffusion.cpp/src/conditioning. The patches and CPU checks here document the changes. Subtraction uses a separate backend session. Numeric prompt weights require GGUF encoding. The external INT8 encoder does not implement them.

moss_bridge.c builds as a PIE executable named liblabmoss.so. labblend.c builds as a JNI shared library named liblabblend.so. Their sources are alongside LabShared.java and LabBlend.java. Update the tool checksums and DitEngine.kt pins if rebuilding native components. Detector credits are in assets/lab.

## Device checks

1. Run a normal private MOSS graph. Try F1, mouse wheel zoom, middle drag, node context actions, undo, redo and Ctrl+Enter. Edit a prompt containing shortcut letters and spaces.
2. In Models, open MOSS storage and select Use MOSS-S24 in place. Choose the local MOSS-S24 folder itself. The app requests read access to this folder. It should survive cancel, invalid folder and malformed pack tests without changing the five original files.
3. Complete verification, render, close and reopen Studio, and render again. Remove folder access and check that Studio offers recovery or private import. Export logs if an error occurs.
4. Check image refinement, history, layout, weighted prompts and subtraction independently. Android thermal status is informational. Studio no longer pauses or stops on temperature.

## 0.3.9 shared reader

After applying the 0.3.5 engine changes, run python tools/shared/apply_inputs.py <native-cpp-root> to stage the descriptor-backed metadata readers. Then include tools/shared/model_fd.cmake by absolute path at the end of the native dit/CMakeLists.txt and rebuild dit_engine. The read adapter is compiled only into that library. Rebuild moss_bridge.c with the matching protocol. The bridge checks the app's five read-only file handles and identities and tests read and mapping before handing them to the renderer. D means buffered streams or mapped weights need the authorized handles. Y means ordinary paths reopened. E is followed by a bounded operation and errno for diagnostics. For a failed test, export logs from the canvas before retrying setup.

For a reproducible ARM64 unit check, run from the project root with the NDK's clang on PATH and pyelftools and unicorn available in Python.

    clang --target=aarch64-linux-android28 -std=c11 -fno-stack-protector -ffreestanding -nostdlib -static -ffunction-sections -fdata-sections "-Wl,--gc-sections,-e,run" -O1 -Iapp/src/main/java/com/abrah/nightmare tools/shared/check_fd.c -o arm_check
    python tools/shared/run_fd_check.py arm_check

The test simulates Android calls. It does not verify socket transport, the phone's document provider or real inference.

The shared folder stays read-only. Studio 0.3.9 keeps only the SHA-256-verified tokenizer in its no-backup directory. The backend reads the real file at model_dir/tokenizer.json. The same path is passed through SD_QWEN35_TOKENIZER and the same inode through the launcher. The verified cache from 0.3.8 migrates atomically on first use. The two GGUFs, VAE and speed LoRA use the original model handles. This also applies to persisted grants from 0.3.6 and 0.3.7.

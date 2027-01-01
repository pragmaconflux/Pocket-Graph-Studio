# Building Pocket Graph Studio

These steps cover Studio **1.0.0-rc1** for ARM64. To use the app, [install the verified APK](../README.md#install). The Android project includes source, manifests and checksums. A clean checkout still needs the matching runtime files. Building the native engine from scratch also requires inputs outside this repository.

## Prerequisites

- Windows, PowerShell, Python 3 and JDK 21. Set `JAVA_HOME` to the JDK.
- Android SDK platform 35, build tools 34.0.0 and platform tools. Set `ANDROID_HOME` to the SDK directory. The [build script](../tools/build-pocket.ps1) uses `%LOCALAPPDATA%\PocketGraph\sdk` if that folder exists.
- [StreamCore Fast APK](https://github.com/pragmaconflux/Pocket-Graph-Studio/releases/download/v1.0.0-rc1/Pocket-Graph-Studio-1.0.0-rc1-streamcore-fast-debug.apk) for the packaged runtime. Use the [matching app source](https://github.com/pragmaconflux/Pocket-Graph-Studio/tree/e3273129eb40912fdd7ca9dd7ce6f3a5845ae841) to reproduce the candidate. The original tag points to the earlier video-controls build.
- Network access for Gradle dependencies on the first build. Studio itself runs offline.

## Verify the input APK

Run from the repository root. Keep the downloaded APK outside the checkout. The expected SHA-256 below identifies the published StreamCore Fast file.

```powershell
$apk = Join-Path $HOME 'Downloads\Pocket-Graph-Studio-1.0.0-rc1-streamcore-fast-debug.apk'
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $apk).Hash -ne 'd3b5f5bd6d8ac4d78163fad431ca171c1a72040081ddb431f1d5972cf680cb4d') {
    throw 'Expected the StreamCore Fast APK'
}
python tools/check_studio_apk.py $apk --build-tools "$env:ANDROID_HOME/build-tools/34.0.0" --certificate 2f3b24363c9eaed33fcb2035f09e83e1a452e05862ba8285ac41e337b193531e
```

The check verifies the signer, app ID `app.pocketgraph.studio`, version name `1.0.0-rc1`, version code `802`, ARM64 packaging and permission list. A locally rebuilt APK may use a different debug signing key.

## Restore the packaged runtime

Open the verified APK as a ZIP. Keep the folder structure and copy only missing files. Do not replace tracked source files or add external model weights to the APK.

| APK source | Project destination | Contents |
| --- | --- | --- |
| `assets/` | `app/src/main/assets/` | Missing files under `ditlibs`, `lab`, `pocket-runtime`, `studio54`, `studio60`, `studio70` and `studio94` |
| `lib/arm64-v8a/` | `app/src/main/jniLibs/arm64-v8a/` | Only the eight libraries below |

```text
liblabblend.so
liblabmoss.so
libnmjs.so
libnmmp3.so
libnmqnn.so
libpocketchat.so
libpocketpixels.so
libstable_diffusion_core.so
```

Gradle supplies ONNX Runtime, AndroidX and the image processor QNN libraries. Copying the entire `lib` directory can introduce duplicate libraries. The packaged engine is in `assets/pocket-runtime/engine.zip`.

## Build and verify

```powershell
.\tools\build-pocket.ps1
```

The script checks the required files, assembles the debug APK and checks its signature and manifest. Use `-Offline` once its Gradle cache is populated. The output is `app/build/outputs/apk/debug/app-debug.apk`. The separate `-Stage` option is for a configured native development environment. It requires additional build inputs.

To check the combined package with your existing [MOSS folder](MODELS.md#required-pack), run the following from the root, substituting its actual location.

```powershell
python tools/check_pack.py app/build/outputs/apk/debug/app-debug.apk ..\MOSS-S24
```

For a phone update, save any open previews first. Android requires a matching signing key to update in place. Keep a working installation if your local signing key differs. Removing the app also removes private data.

## Tests

The [StreamCore workflow](../.github/workflows/streamcore.yml) lists the current native, Java, Python and Android test commands. These host checks run without the full MOSS and video packs.

```powershell
python -m unittest discover -s tools -p "test_stream*.py"
python tools/stream_profile.py --self-test
.\gradlew.bat :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests "*Stream*Test" --tests "*MossQueueTextTest"
```

The larger `tools/check_all.py` suite uses additional local assets and historical fixtures. A second clean Windows machine has not been used to reproduce the entire build. [Image benchmarks](TESTING.md#image-queues) and [experimental video tests](STREAMCORE.md#phone-acceptance-run) describe which checks require hardware.

## Source layout

- `app/` contains the Android app and tests. Studio retains the original Kotlin namespace `com.abrah.nightmare`.
- `tools/shared/` contains native extensions. [Native rebuild notes](STREAMCORE.md#native-build) explain the external build cache and engine pins.
- `backend/`, `backend-patches/` and `engines/` include upstream code. The [archived Nightmare Mobile build guide](../guide/upstream/BUILDING.md) covers those older scripts and their original prerequisites. Its package and install instructions apply only to that upstream project.
- [Licence](../LICENSE) and [third-party notices](../NOTICE) cover attribution and component licences.

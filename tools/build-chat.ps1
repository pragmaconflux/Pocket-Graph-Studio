param($Cache="$env:LOCALAPPDATA\PocketGraph\studio094",$Tools="$env:LOCALAPPDATA\PocketGraph\pg34")
$ErrorActionPreference='Stop'
$cmake="$Tools\cmake\data\bin\cmake.exe"
$src="$Cache\llama"
if(!(Test-Path "$src\CMakeLists.txt")){git clone --depth 1 --branch v1.2.0 https://github.com/ggml-org/llama.cpp.git $src}
if((git -C $src rev-parse HEAD) -ne '7b923e60af99239b876f33c192b736623ab573cf'){throw 'Unexpected llama.cpp revision'}
& $cmake -S "$PSScriptRoot/chat" -B "$Cache/b" -G Ninja "-DCMAKE_MAKE_PROGRAM=$Tools/bin/ninja.exe" "-DCMAKE_TOOLCHAIN_FILE=$Tools/android-ndk-r29/build/cmake/android.toolchain.cmake" "-DLLAMA_SRC=$($src.Replace('\','/'))" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod"
if($LASTEXITCODE){throw 'Chat configure failed'}
& $cmake --build "$Cache/b" --target pocketchat pocketpixels --parallel 5
if($LASTEXITCODE){throw 'Chat build failed'}
$out="$PSScriptRoot/../app/src/main/jniLibs/arm64-v8a/libpocketchat.so"
& "$Tools/android-ndk-r29/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe" --strip-unneeded -o $out "$Cache/b/libpocketchat.so"
if($LASTEXITCODE){throw 'Chat strip failed'}
& "$Tools/android-ndk-r29/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe" --strip-unneeded -o "$PSScriptRoot/../app/src/main/jniLibs/arm64-v8a/libpocketpixels.so" "$Cache/b/libpocketpixels.so"
if($LASTEXITCODE){throw 'Pixel library strip failed'}
Copy-Item "$src/LICENSE" "$PSScriptRoot/../app/src/main/assets/llama-LICENSE.txt"

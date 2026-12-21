param([switch]$Stage, [switch]$Offline)
$ErrorActionPreference = 'Stop'
if ($Stage -and $Offline) { throw 'Stage downloads missing native dependencies. Use it before building offline.' }
$cache = Join-Path $env:LOCALAPPDATA 'PocketGraph'
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Android\openjdk\jdk-21.0.8' }
if (Test-Path "$cache/sdk") { $env:ANDROID_HOME = "$cache/sdk" }
$env:GRADLE_USER_HOME = "$cache/gradle"
$env:Path = "$env:JAVA_HOME/bin;$env:Path"
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    if ($Stage) {
        python tools/pocket_runtime.py
        if ($LASTEXITCODE) { throw 'Runtime staging failed' }
    }
    foreach ($file in @('assets/pocket-runtime/engine.zip','jniLibs/arm64-v8a/libstable_diffusion_core.so',
        'assets/ditlibs/libggml-htp-v75.so','assets/pocket-runtime/libQnnHtpV75Skel.so')) {
        if (-not (Test-Path "app/src/main/$file")) { throw "Missing $file. Run the build with -Stage first." }
    }
    $options = @('--max-workers=2','--console=plain','-Pkotlin.compiler.execution.strategy=in-process',':app:assembleDebug')
    if ($Offline) { $options += '--offline' }
    & .\gradlew.bat @options
    if ($LASTEXITCODE) { throw 'Android build failed' }
    $apk = 'app/build/outputs/apk/debug/app-debug.apk'
    $bt = "$env:ANDROID_HOME/build-tools/34.0.0"
    & "$bt/apksigner.bat" verify --verbose $apk
    if ($LASTEXITCODE) { throw 'Signature check failed' }
    $manifest = & "$bt/aapt.exe" dump badging $apk
    if ($LASTEXITCODE -or !($manifest -match "package: name='app.pocketgraph.offline'") -or
        ($manifest -match 'uses-permission.*(INTERNET|ACCESS_LOCAL_NETWORK|ACCESS_NETWORK_STATE)')) {
        throw 'Invalid package or unexpected network access'
    }
    Get-FileHash $apk
} finally {
    Pop-Location
}

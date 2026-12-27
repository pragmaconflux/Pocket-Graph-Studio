param([Parameter(Mandatory=$true)][string]$Model)
$ErrorActionPreference="Stop"
$cache="$env:LOCALAPPDATA\PocketGraph\studio094"
$tools="$env:LOCALAPPDATA\PocketGraph\pg34"
$env:STUDIO_CHAT_TEST_MODEL=(Resolve-Path -LiteralPath $Model).Path
if(!$env:JAVA_HOME){$env:JAVA_HOME="C:\Program Files\Android\openjdk\jdk-21.0.8"}
$vc=Get-ChildItem "C:\Program Files\Microsoft Visual Studio\*\*\VC\Auxiliary\Build\vcvars64.bat" |Select-Object -Last 1
$cmake="$tools\cmake\data\bin\cmake.exe"
$script=Join-Path $cache "test-chat.cmd"
@"
@echo off
call "$($vc.FullName)" >nul || exit /b 1
"$cmake" -S "$PSScriptRoot\chat" -B "$cache\win" -G Ninja "-DCMAKE_MAKE_PROGRAM=$tools\bin\ninja.exe" "-DLLAMA_SRC=$($cache.Replace('\','/'))/llama" -DCMAKE_BUILD_TYPE=Release || exit /b 1
"$cmake" --build "$cache\win" --target pocketchat --parallel 3 || exit /b 1
"$env:JAVA_HOME\bin\javac.exe" -d "$cache\win" "$PSScriptRoot\chat\CheckChat.java" || exit /b 1
"$env:JAVA_HOME\bin\java.exe" -cp "$cache\win" com.abrah.nightmare.PocketChatNative "$cache\win\pocketchat.dll"
"@ |Set-Content -LiteralPath $script -Encoding ASCII
& $script
if($LASTEXITCODE){throw "Host chat check failed"}


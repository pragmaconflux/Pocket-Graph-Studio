<# Joins the downloaded MOSS parts and checks every file.
   Run it in the folder that holds the downloads. Nothing is deleted. #>
param([switch]$Huihui, [string]$Folder = (Get-Location).Path)
$ErrorActionPreference = 'Stop'
$pack = Join-Path $Folder 'MOSS-S24'
New-Item -ItemType Directory -Force $pack | Out-Null

function Build-Model([string]$Target, [string[]]$Parts, [string]$Sha) {
    $name = Split-Path -Leaf $Target
    if (Test-Path -LiteralPath $Target) {
        if ((Get-FileHash -LiteralPath $Target).Hash -eq $Sha) { Write-Host "Already correct: $name"; return }
        throw "$Target exists but does not match. Move it away and run this again."
    }
    foreach ($part in $Parts) {
        if (-not (Test-Path -LiteralPath (Join-Path $Folder $part))) { throw "Missing $part" }
    }
    Write-Host "Making $name"
    $temp = "$Target.tmp"
    $out = [IO.File]::Create($temp)
    try {
        foreach ($part in $Parts) {
            $in = [IO.File]::OpenRead((Join-Path $Folder $part))
            try { $in.CopyTo($out, 4MB) } finally { $in.Dispose() }
        }
    } finally { $out.Dispose() }
    if ((Get-FileHash -LiteralPath $temp).Hash -ne $Sha) {
        Remove-Item -LiteralPath $temp
        throw "$name does not match its checksum. Download its parts again."
    }
    Move-Item -LiteralPath $temp -Destination $Target
    Write-Host "Checked: $name"
}

Build-Model "$pack\dit.gguf" @('dit.gguf.part1', 'dit.gguf.part2') 'ea14b359f45302bafdae5421c6b15a218410b04f28868b3d334f1dc4ed142b0d'
Build-Model "$pack\llm.gguf" @('llm.gguf.part1', 'llm.gguf.part2', 'llm.gguf.part3') '17670346b4260ddcb0173965145155885024f3c9a4a24389a3370751edbcde24'
Build-Model "$pack\vae.safetensors" @('vae.safetensors') 'c3bdf94dc67ec69b30ea9fe1fa8340085679cae64d019f7c7e4a9921f1a7f17a'
Build-Model "$pack\tokenizer.json" @('tokenizer.json') '06b9509352d2af50381ab2247e083b80d32d5c0aba91c272ca9ff729b6a0e523'
$lora = 'moss_sft_4step_rank_64_lora.safetensors'
Build-Model "$pack\$lora" @($lora) 'ee75c67bccdb11343e419b8434e904dbcaec8e7f443b3b722cc4924a69424767'
if ($Huihui) {
    Build-Model (Join-Path $Folder 'Huihui-Qwen3.5-9B-abliterated.i1-Q4_0.gguf') (1..5 | ForEach-Object { "Huihui-0$_.part" }) '2be6282b8ae49c61a7517011589f2460142ee2a63637390f3b350eb5e17edf98'
}
Write-Host "Done. Copy $pack to the phone's Download folder."

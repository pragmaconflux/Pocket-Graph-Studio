"""Verify a transfer set offline. Supply an APK and a MOSS-S24 folder."""
import hashlib
import struct
import io
import json
from pathlib import Path
import re
import sys
import zipfile
from stream_package import check_engine, check_members, h3_sizes

root = Path(__file__).resolve().parents[1]
src = root / 'app/src/main'
apk, pack = map(Path, sys.argv[1:])


def require(ok, what):
    if not ok:
        raise ValueError(what)


def digest(file):
    with file.open('rb') as f:
        h = hashlib.sha256()
        for block in iter(lambda: f.read(4 << 20), b''):
            h.update(block)
    return h.hexdigest()


raw = (src / 'assets/pocket-moss.json').read_bytes()
manifest = json.loads(raw)
require(len(manifest['files']) == 5, 'Unexpected pack')
require(sum(item['bytes'] for item in manifest['files']) == manifest['total_bytes'], 'Bad manifest length')
with zipfile.ZipFile(apk) as z:
    catalog = (src / "java/com/abrah/nightmare/ModelCatalog.kt").read_text(encoding="utf8")
    check_members(z.infolist(), h3_sizes(catalog) | {item["bytes"] for item in manifest["files"]})
    require(z.testzip() is None, 'APK CRC')
    require(z.read('assets/pocket-moss.json') == raw, 'APK and local model manifests differ')
    kt = src / 'java/com/abrah/nightmare'
    # 0.9.3 restored the manifest only. Model weights still belong outside the APK.
    wan=(src/'assets/pocket-wan.json').read_bytes()
    require(z.read("assets/pocket-wan.json")==wan, "Wan catalog mismatch")
    for part in json.loads(wan)["files"]:
        require(not any(i.file_size==part["bytes"] or i.filename.endswith("/"+part["local"]) for i in z.infolist()),"Unexpected model weights")
    for row in (root/"tools/studio94.sha256").read_text().splitlines():
        sha,name=row.split(maxsplit=1)
        require(hashlib.sha256(z.read("assets/studio94/"+name)).hexdigest()==sha,"Studio 094 asset "+name)
    for name,symbol in (("pocketchat",b"PocketChatNative_generate"),("pocketpixels",b"StudioPixels_copy")):
        require(symbol in z.read("lib/arm64-v8a/lib"+name+".so"), "Missing JNI entry point "+name)
    require(b'qwen35' in z.read("lib/arm64-v8a/libpocketchat.so"), "Missing Qwen3.5 support")
    require("assets/pocket-runtime/negative.zip" not in z.namelist(), "Unexpected old engine")
    with zipfile.ZipFile(io.BytesIO(z.read("assets/pocket-runtime/engine.zip"))) as engine_zip:
        require(engine_zip.namelist()==["libdit_engine.so"], "Invalid native archive")
        lib=engine_zip.read("libdit_engine.so")
        check_engine(lib)
        print("Verified StreamCore draft, replay and prefetch markers and external weight exclusions")
        require(b"PG_H3_AUDIO_F32" in lib, "Missing H3 precision audio decoder")
        require(b"PG_MOSS_CONTEXT_8192" in lib,"Missing extended MOSS prompt support")
        require(b"PG_SUBTRACT_ACK" in lib and b"NM_TE_CACHE" in lib, "Experimental engine missing")
        speed = b"moss_sft_4step_rank_64_lora.safetensors"
        require(speed in raw and speed in lib and b"PG_SFT4" in lib
                and struct.pack('<5f',1,.91,.717,.024,0) in lib, 'Missing four-step schedule')
        require(b'PG_DENOISE4' in lib, 'Missing four-step denoise')
    for row in (root/"tools/studio-detectors.sha256").read_text().splitlines():
        sha,filename=row.split()
        require(hashlib.sha256(z.read("assets/lab/"+Path(filename).name)).hexdigest()==sha,filename)
    for row in (root/"tools/studio-native.sha256").read_text().splitlines():
        sha,filename=row.split()
        require(hashlib.sha256(z.read("lib/arm64-v8a/"+filename)).hexdigest()==sha,filename)
    bridge=z.read("lib/arm64-v8a/liblabmoss.so")
    for row in (root/'tools/studio70.sha256').read_text().splitlines():
        sha,name=row.split(maxsplit=1)
        require(hashlib.sha256(z.read("assets/studio70/"+name)).hexdigest()==sha,"Studio 070 asset "+name)
    for row in (root/'tools/studio60.sha256').read_text().splitlines():
        sha,name=row.split(maxsplit=1)
        require(hashlib.sha256(z.read("assets/studio60/"+name)).hexdigest()==sha,"Studio 060 asset "+name)
    require(all(key in lib for key in (b'PG_REFERENCE',b'PG_COMPACT')), "Missing Studio 060 native features")
    for pinned in (root/'tools/studio54.sha256').read_text().splitlines():
        sha,name=pinned.split()
        require(hashlib.sha256(z.read("assets/studio54/"+name)).hexdigest()==sha, "Studio 054 asset "+name)
    require(all(key in lib for key in (b'PG_CFG_FADE',b'PG_RESCALE',b'PG_LATENT',b'pg_studio_tool',b'PG_COUNT',b'PG_STUDIO_DIR',b'PG_K_CPU')) and b'--studio-tool' in bridge,"Missing Studio 054 native features")
    print("Verified 054 native hooks and offline neural assets")
    require(speed in bridge, "Missing four-step shared path")
    require(all(b"PG_MOSS_FD_DIR" in payload for payload in (bridge,lib)) and b"funopen" in lib,
            "Shared model reader and engine must support descriptor handoff")
    require(all(b"PG_H3_SHARED" in payload and b"audio_vae.safetensors" in payload
                for payload in (bridge,lib)), "Missing FastH3 shared folder support")
    require(b"open model-directory tokenizer" in bridge and b"read model-directory tokenizer" in bridge,
            "Missing native host tokenizer check")
    print("Verified combined MOSS engine, tokenizer check, shared reader, detectors, chat and external model manifests")
    engine = (kt / 'DitEngine.kt').read_text(encoding='utf8')
    qnn = (kt / 'QnnPack.kt').read_text(encoding='utf8')
    hashes = dict(re.findall(r'"(libQnn[^"]+\.so)" to \([\d_]+L to "([0-9a-f]{64})"', qnn))
    hashes.update(re.findall(r'"(libggml-htp-v\d+\.so)" to "([0-9a-f]{64})"', engine))
    hashes['engine.zip'] = re.search(r'NPU_SHA256 = "([0-9a-f]{64})"', engine)[1]
    files = ['assets/pocket-runtime/' + n for n in ('engine.zip', 'libQnnHtp.so', 'libQnnSystem.so')]
    for arch in (75, 81):
        files.append(f'assets/ditlibs/libggml-htp-v{arch}.so')
        files.extend(f'assets/pocket-runtime/libQnnHtpV{arch}{suffix}.so'
                     for suffix in ('', 'Stub', 'Skel'))
    for member in files:
        require(hashlib.sha256(z.read(member)).hexdigest() == hashes[Path(member).name],
                f'{member} does not match the native source pin')
    files += ['lib/arm64-v8a/' + n for n in (
        'libstable_diffusion_core.so', 'libnmjs.so', 'libnmmp3.so', 'libnmqnn.so','liblabmoss.so','liblabblend.so','libpocketchat.so','libpocketpixels.so')]
    for member in files:
        require(z.namelist().count(member) == 1, f'Missing or duplicate entry {member}')
        path = src / member.replace('lib/arm64-v8a/', 'jniLibs/arm64-v8a/')
        require(hashlib.sha256(z.read(member)).hexdigest() == digest(path), member)
    print('Verified APK contents and all', len(files), 'runtime files')
print(digest(apk), apk.name)
for item in manifest['files']:
    file = pack / item['local']
    require(file.stat().st_size == item['bytes'], str(file) + ' size')
    sha = digest(file)
    require(sha == item['sha256'], str(file) + ' checksum')
    print(sha, file.name, flush=True)
print('Verified', manifest['total_bytes'], 'model bytes.')

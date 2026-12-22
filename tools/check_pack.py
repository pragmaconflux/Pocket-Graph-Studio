"""Verify a transfer set offline. Supply an APK and a MOSS-S24 folder."""
import hashlib
import io
import json
from pathlib import Path
import re
import sys
import zipfile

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
    require(z.testzip() is None, 'APK CRC')
    require(z.read('assets/pocket-moss.json') == raw, 'APK and local model manifests differ')
    kt = src / 'java/com/abrah/nightmare'
    require("assets/pocket-wan.json" not in z.namelist(), "Unexpected video pack")
    subtract = (kt / 'StudioSubtract.kt').read_text(encoding='utf8')
    sha = re.search(r'SHA = "([0-9a-f]{64})"', subtract)[1]
    with zipfile.ZipFile(io.BytesIO(z.read('assets/pocket-runtime/negative.zip'))) as exp:
        require(exp.namelist() == ['libdit_engine.so'], 'Experimental engine payload')
        lib = exp.read('libdit_engine.so')
        require(hashlib.sha256(lib).hexdigest() == sha and b'PG_SUBTRACT_ACK' in lib,
                'Negative Subtract native engine mismatch')
    print('Verified subtraction engine and absence of video manifest')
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
        'libstable_diffusion_core.so', 'libnmjs.so', 'libnmmp3.so', 'libnmqnn.so')]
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

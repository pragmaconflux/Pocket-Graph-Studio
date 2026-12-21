"""Verify a transfer set offline. Supply an APK and a MOSS-S24 folder."""
import hashlib
import json
from pathlib import Path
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
    files = ['assets/ditlibs/libggml-htp-v75.so']
    files += ['assets/pocket-runtime/' + n for n in (
        'engine.zip', 'libQnnHtp.so', 'libQnnSystem.so', 'libQnnHtpV75.so',
        'libQnnHtpV75Stub.so', 'libQnnHtpV75Skel.so')]
    files += ['lib/arm64-v8a/' + n for n in (
        'libstable_diffusion_core.so', 'libnmjs.so', 'libnmmp3.so', 'libnmqnn.so')]
    for member in files:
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

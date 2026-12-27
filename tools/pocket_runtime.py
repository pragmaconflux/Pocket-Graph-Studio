"""Stage the ARM64 bridge, shared DiT engine and both offline Hexagon targets."""
from pathlib import Path
import hashlib
import io
import os
import re
import zipfile
import requests

src = Path(__file__).resolve().parents[1] / 'app/src/main'
kt = src / 'java/com/abrah/nightmare'
assets = src / 'assets'
releases = 'https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/'
cache = Path(os.getenv('LOCALAPPDATA', Path.home() / '.cache')) / 'PocketGraph'


def fetch(url, path, digest):
    data = path.read_bytes() if path.exists() else b''
    if hashlib.sha256(data).hexdigest() != digest:
        r = requests.get(url, timeout=100)
        r.raise_for_status()
        data = r.content
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f'Incorrect checksum for {path.name}')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    print('Verified', path.name, flush=True)
    return data


apk = fetch(releases+'v1.6.440/nightmare-1.6.440.apk', cache/'nightmare-1.6.440.apk',
            '100d28b82a0db4ab8fe3b0de1391d8ca15f65c75517094621d13f49b3edfe835')
jni = src / 'jniLibs/arm64-v8a'
jni.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(io.BytesIO(apk)) as z:
    for name in ('libnmjs.so', 'libnmmp3.so', 'libnmqnn.so', 'libstable_diffusion_core.so'):
        (jni / name).write_bytes(z.read('lib/arm64-v8a/'+name))
dit = (kt / 'DitEngine.kt').read_text(encoding='utf8')
url = re.search(r'NPU_URL\s*=\s*"([^"]+)"', dit)[1]
sha = re.search(r'NPU_SHA256 = "(\w+)"', dit)[1]
engine = assets/'pocket-runtime/engine.zip'
if not engine.exists() or hashlib.sha256(engine.read_bytes()).hexdigest()!=sha:
    raise SystemExit("Stage the pinned Studio engine from a matching verified Studio APK first.")
skels = fetch(url.rsplit('/', 1)[0]+'/ditlibs-185.zip', cache/'ditlibs-185.zip',
              '61a278d5c2faa13c8ba5e8c0c1f1a8521c09f0f65519b969c41423e08633584b')
with zipfile.ZipFile(io.BytesIO(skels)) as z:
    (assets/'ditlibs').mkdir(exist_ok=True)
    for arch in (75, 81):
        name = f'libggml-htp-v{arch}.so'
        data = z.read(next(n for n in z.namelist() if Path(n).name == name))
        if hashlib.sha256(data).hexdigest() != re.search(rf'"{re.escape(name)}" to "(\w+)"', dit)[1]:
            raise ValueError(f'Wrong Hexagon v{arch} binary')
        (assets/'ditlibs'/name).write_bytes(data)
        print('Verified', name, flush=True)
qnn = (kt/'QnnPack.kt').read_text(encoding='utf8')
base = re.search(r'const val BASE = "([^"]+)"', qnn)[1]
files = re.findall(r'"(libQnn(?:System|Htp(?:V(?:75|81)(?:Stub|Skel)?)?)\.so)" to \([\d_]+L to "(\w+)"', qnn)
if len(dict(files)) != 8:
    raise ValueError('Review the QNN runtime pins')
for name, sha in files:
    fetch(base+name, assets/'pocket-runtime'/name, sha)

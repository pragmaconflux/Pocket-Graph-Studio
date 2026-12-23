"""Restore Studio 0.3.5 native and detector files offline from a trusted APK."""
from pathlib import Path
import sys
import zipfile
import hashlib
import re

root = Path(__file__).resolve().parents[2]
src = root / "app/src/main"
engine = (src / "java/com/abrah/nightmare/DitEngine.kt").read_text(encoding="utf8")
pins = {"assets/pocket-runtime/engine.zip": re.search(r'NPU_SHA256 = "([0-9a-f]{64})"', engine)[1]}
for row in (root / "tools/studio-detectors.sha256").read_text().splitlines():
    sha,filename = row.split()
    pins["assets/lab/" + Path(filename).name] = sha
for row in (root / "tools/studio-native.sha256").read_text().splitlines():
    sha,filename = row.split()
    pins["lib/arm64-v8a/" + filename] = sha
with zipfile.ZipFile(sys.argv[1]) as apk:
    for path, expected in pins.items():
        data=apk.read(path)
        if hashlib.sha256(data).hexdigest()!=expected:
            raise ValueError("Unexpected Studio payload " + path)
    for path in pins:
        dest=src / path.replace("lib/arm64-v8a/","jniLibs/arm64-v8a/")
        dest.parent.mkdir(parents=True,exist_ok=True)
        temp=dest.with_suffix(".install")
        temp.write_bytes(apk.read(path))
        temp.replace(dest)
print("Staged verified Studio 0.3.5 components.")

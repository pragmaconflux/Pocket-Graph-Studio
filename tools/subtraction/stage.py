"""Stage the pinned optional engine from a local build or a previously verified Studio APK."""
import hashlib
import io
from pathlib import Path
import re
import sys
import zipfile

root = Path(__file__).resolve().parents[2]
assets = root / "app/src/main/assets/pocket-runtime"
source = root / "app/src/main/java/com/abrah/nightmare/StudioSubtract.kt"
name = "libdit_engine.so"
pin = re.search(r'SHA = "([0-9a-f]{64})"', source.read_text(encoding="utf8"))[1]


def stage(path):
    if path.suffix == ".apk":
        with zipfile.ZipFile(path) as apk:
            payload = apk.read("assets/pocket-runtime/negative.zip")
        with zipfile.ZipFile(io.BytesIO(payload)) as archive:
            if archive.namelist() != [name]:
                raise ValueError("Unexpected library entries")
            binary = archive.read(name)
    else:
        binary = path.read_bytes()
        data = io.BytesIO()
        with zipfile.ZipFile(data, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
            archive.writestr(name, binary)
        payload = data.getvalue()
    digest = hashlib.sha256(binary).hexdigest()
    if digest != pin or b"PG_SUBTRACT_ACK" not in binary:
        raise ValueError(f"Unexpected engine SHA-256 {digest}. Review the build before updating the pin.")
    assets.mkdir(parents=True, exist_ok=True)
    target = assets / "negative.zip"
    if not target.exists() or target.read_bytes() != payload:
        temp = target.with_suffix(".install")
        temp.write_bytes(payload)
        temp.replace(target)
    print("Verified and staged", digest)


if __name__ == "__main__":
    stage(Path(sys.argv[1]))

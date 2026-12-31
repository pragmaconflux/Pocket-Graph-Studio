"""Verify the local Studio 1.0.0-rc1 debug artifact before an in-place update."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess

PACKAGE = "app.pocketgraph.studio"
ALLOWED = {
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.WAKE_LOCK",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    PACKAGE + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}


def verify(badging, signature, certificate):
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$", signature, re.M)
    if [item.lower() for item in certs] != [certificate.lower()]:
        raise ValueError("Expected one matching signing certificate")
    package = re.findall(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    if package != [(PACKAGE, "802", "1.0.0-rc1")]:
        raise ValueError("Unexpected package or version")
    if "application-debuggable" not in badging.splitlines():
        raise ValueError("Expected the debug candidate")
    if re.findall(r"^native-code: (.+)$", badging, re.M) != ["'arm64-v8a'"]:
        raise ValueError("Unexpected native architectures")
    for line in badging.splitlines():
        if line.startswith("uses-permission"):
            match = re.match(r"uses-permission[^:]*: name='([^']+)'", line)
            if not match or match[1] not in ALLOWED:
                raise ValueError("Unexpected permission " + line)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--build-tools", type=Path, required=True)
    parser.add_argument("--certificate", required=True, help="Expected SHA-256 certificate fingerprint")
    args = parser.parse_args()
    def run(name, *command):
        return subprocess.check_output([str(args.build_tools / name), *command, str(args.apk)],
                                       encoding="utf8", errors="replace")
    signature = run("apksigner.bat" if os.name == "nt" else "apksigner", "verify", "--verbose", "--print-certs")
    badging = run("aapt.exe" if os.name == "nt" else "aapt", "dump", "badging")
    verify(badging, signature, args.certificate)
    with args.apk.open("rb") as stream:
        digest = hashlib.sha256()
        for block in iter(lambda: stream.read(4 << 20), b""):
            digest.update(block)
    print("Verified Studio 1.0.0-rc1 debug, signing certificate, ARM64 and offline permission allowlist")
    print(digest.hexdigest(), args.apk.name)


if __name__ == "__main__":
    main()

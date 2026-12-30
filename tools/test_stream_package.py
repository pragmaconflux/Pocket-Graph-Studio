from pathlib import Path
import unittest
from check_studio_apk import verify
from zipfile import ZipInfo
from stream_package import REQUIRED, check_engine, check_members, h3_sizes


class StudioPackage(unittest.TestCase):
    def test_update_identity_and_permissions(self):
        cert = "a" * 64
        signed = "Signer #1 certificate SHA-256 digest: " + cert
        info = ("package: name='app.pocketgraph.studio' versionCode='802' versionName='1.0.0-rc1'\n"
                "application-debuggable\nnative-code: 'arm64-v8a'\n"
                "uses-permission: name='android.permission.WAKE_LOCK'\n")
        verify(info, signed, cert)
        for bad in (info.replace("802", "801"), info.replace("arm64-v8a", "x86"),
                    info.replace("WAKE_LOCK", "INTERNET"),
                    info + "uses-permission-sdk-23: name='android.permission.MANAGE_EXTERNAL_STORAGE'"):
            self.assertRaises(ValueError, verify, bad, signed, cert)
        self.assertRaises(ValueError, verify, info, signed, "b" * 64)
        self.assertRaises(ValueError, verify, info, signed + "\n" + signed, cert)

    def test_missing_native_marker(self):
        check_engine(b" ".join(REQUIRED))
        for missing in REQUIRED:
            with self.assertRaises(ValueError):
                check_engine(b" ".join(marker for marker in REQUIRED if marker != missing))

    def test_external_weights_are_rejected_even_if_renamed(self):
        src = Path(__file__).resolve().parents[1] / "app/src/main/java/com/abrah/nightmare/ModelCatalog.kt"
        sizes = h3_sizes(src.read_text(encoding="utf8"))
        self.assertEqual(8, len(sizes))
        for size in sizes:
            entry = ZipInfo("assets/renamed.data")
            entry.file_size = size
            with self.assertRaises(ValueError):
                check_members([entry], sizes)
        for name in ("DIT.GGUF", "assets/vae.safetensors"):
            with self.assertRaises(ValueError):
                check_members([ZipInfo(name)], sizes)

    def test_duplicate_members(self):
        manifest = ZipInfo("assets/pocket-moss.json")
        check_members([manifest], set())
        with self.assertRaises(ValueError):
            check_members([manifest, manifest], set())


if __name__ == "__main__":
    unittest.main()

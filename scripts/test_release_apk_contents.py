"""Fixture checks for the read-only APK contents audit."""

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile

AUDIT = Path(__file__).with_name("audit_release_apk.py")


class ReleaseApkAuditTest(unittest.TestCase):
    def run_audit(self, extra=None, *, add_manifest=True):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "fixture.apk"
            with zipfile.ZipFile(apk, "w") as archive:
                if add_manifest:
                    archive.writestr("AndroidManifest.xml", b"fixture")
                archive.writestr("classes.dex", b"fixture")
                for name, data in (extra or {}).items():
                    archive.writestr(name, data)
            original = apk.read_bytes()
            result = subprocess.run(
                [sys.executable, str(AUDIT), str(apk)], capture_output=True, text=True
            )
            self.assertEqual(original, apk.read_bytes())
            return result

    def test_summarizes_model_assets_without_reading_contents(self):
        result = self.run_audit({
            "assets/test.gguf": b"dummy-data",
            "assets/omni-models/specialists-v1.bin.gz": b"omni-weights",
            "assets/agent-skills/README.md": b"guidance",
            "lib/arm64-v8a/libtest.so": b"native",
            "META-INF/CERT.RSA": b"public signature",
        })
        self.assertEqual(result.returncode, 0, result.stderr)
        report = json.loads(result.stdout)[0]
        self.assertEqual(report["model_assets"], {"entries": 2, "bytes": 22})
        self.assertEqual(report["native_libraries"]["entries"], 1)
        self.assertEqual(report["sensitive_filename_entries"], 0)

    def test_flags_possible_secrets_and_debug_material_without_printing_values(self):
        result = self.run_audit({
            "assets/.ENV.production": b"do-not-print-this",
            "assets/PRIVATE-EXAMPLE.p12": b"do-not-print-this",
            "assets/mapping.txt": b"do-not-print-this",
            "assets/client-secret.json": b"do-not-print-this",
        })
        self.assertEqual(result.returncode, 1, result.stderr)
        self.assertEqual(json.loads(result.stdout)[0]["sensitive_filename_entries"], 4)
        self.assertNotIn("do-not-print-this", result.stdout + result.stderr)
        self.assertNotIn("PRIVATE-EXAMPLE", result.stdout + result.stderr)

    def test_requires_manifest(self):
        result = self.run_audit(add_manifest=False)
        self.assertEqual(result.returncode, 2)
        self.assertNotIn("Traceback", result.stderr)
        self.assertIn("missing AndroidManifest.xml", result.stderr)


if __name__ == "__main__":
    unittest.main()

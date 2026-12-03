"""Read-only filename inventory for APKs built by the Android release pipeline."""

import argparse
import json
from pathlib import Path, PurePosixPath
import sys
import zipfile

KEY_SUFFIXES = {".jks", ".keystore", ".p12", ".pfx", ".key", ".pkcs12"}
SENSITIVE_NAMES = {
    "mapping.txt", "local.properties", "credentials.json", "client_secret.json",
    "client-secret.json", "service-account.json", "service_account.json",
    "id_rsa", "id_ed25519", "private.pem",
}
MODEL_SUFFIXES = {".gguf", ".safetensors", ".onnx", ".tflite", ".pt", ".pth", ".ort"}


def volume(entries):
    return {"entries": len(entries), "bytes": sum(entry.file_size for entry in entries)}


def audit(path):
    with zipfile.ZipFile(path) as archive:
        files = [entry for entry in archive.infolist() if not entry.is_dir()]
    if not any(entry.filename == "AndroidManifest.xml" for entry in files):
        raise ValueError("missing AndroidManifest.xml")
    assets, models, native, suspicious = [], [], [], []
    for entry in files:
        name = entry.filename.lower()
        leaf = PurePosixPath(name).name
        suffix = PurePosixPath(leaf).suffix
        if name.startswith("assets/"):
            assets.append(entry)
        if name.startswith("assets/omni-models/") or (
            name.startswith(("assets/", "res/raw/")) and suffix in MODEL_SUFFIXES
        ):
            models.append(entry)
        if name.startswith("lib/") and suffix == ".so":
            native.append(entry)
        if (leaf == ".env" or leaf.startswith(".env.") or leaf in SENSITIVE_NAMES
                or suffix in KEY_SUFFIXES):
            suspicious.append(entry)
    return {
        "assets": volume(assets),
        "model_assets": volume(models),
        "native_libraries": volume(native),
        "sensitive_filename_entries": len(suspicious),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path, nargs="+")
    args = parser.parse_args()
    reports = []
    for number, apk in enumerate(args.apk, 1):
        try:
            reports.append(audit(apk))
        except ValueError:
            print(f"APK {number}: missing AndroidManifest.xml", file=sys.stderr)
            return 2
        except (OSError, zipfile.BadZipFile):
            print(f"APK {number}: unreadable archive", file=sys.stderr)
            return 2
    print(json.dumps(reports, indent=2))
    return int(any(report["sensitive_filename_entries"] for report in reports))


if __name__ == "__main__":
    sys.exit(main())

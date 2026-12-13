"""Refuse publication if any installer is missing or differs from its upload."""

import hashlib
import json
import sys
from pathlib import Path


def verify(directory, assets, version):
    app = f"Right-Store-{version}"
    required = {
        f"{app}.apk", f"{app}.exe", f"{app}.msi", f"{app}-windows-portable.zip",
        f"right-store-{version}-1-x86_64.pkg.tar.zst", "SHA256SUMS",
        "Right-Store-x86_64.AppImage", "Right-Store-x86_64.AppImage.zsync",
        *(f"{app}-{arch}.{ext}" for arch in ("arm64", "x64") for ext in ("dmg", "pkg")),
    }
    files = {path.name: path for path in directory.iterdir()}
    missing = required - files.keys()
    if missing:
        raise ValueError(f"Missing files: {sorted(missing)}")
    for suffix in ("_amd64.deb", "_amd64-debian12.deb"):
        if not any(name.startswith(f"right-store_{version}-") and name.endswith(suffix) for name in files):
            raise ValueError(f"Missing Debian package {suffix}")
    if files.keys() != {asset["name"] for asset in assets}:
        raise ValueError("Remote asset list does not match the build")
    for asset in assets:
        path = files[asset["name"]]
        with path.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        if (asset["state"] != "uploaded" or not asset["size"] or asset["size"] != path.stat().st_size
                or asset["digest"] != f"sha256:{digest}"):
            raise ValueError(f"Upload verification failed for {path}")


if __name__ == "__main__":
    verify(Path.cwd(), json.loads(Path(sys.argv[1]).read_text())["assets"], sys.argv[2])

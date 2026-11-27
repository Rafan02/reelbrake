"""Validate extension/manifest.json and build a store-ready ZIP for Opera Add-ons / Chrome Web Store."""

from __future__ import annotations

import json
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EXT_DIR = ROOT / "extension"
DIST_DIR = ROOT / "dist"


def main() -> None:
    manifest_path = EXT_DIR / "manifest.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

    name = manifest["name"]
    short_name = manifest.get("short_name", "")
    desc = manifest["description"]
    ver = manifest["version"]

    print(f"name ({len(name)}/45): {name}")
    print(f"short_name ({len(short_name)}/12): {short_name}")
    print(f"description ({len(desc)}/132): {desc}")

    assert len(name) <= 45, f"manifest name exceeds 45 chars ({len(name)})"
    assert len(short_name) <= 12, f"manifest short_name exceeds 12 chars ({len(short_name)})"
    assert len(desc) <= 132, f"manifest description exceeds 132 chars ({len(desc)})"

    DIST_DIR.mkdir(exist_ok=True)
    zip_path = DIST_DIR / f"reelbrake-v{ver}.zip"

    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for file_path in sorted(EXT_DIR.rglob("*")):
            if file_path.is_file() and file_path.name not in (".DS_Store", "Thumbs.db"):
                arcname = file_path.relative_to(EXT_DIR).as_posix()
                zf.write(file_path, arcname)

    with zipfile.ZipFile(zip_path, "r") as zf:
        names = zf.namelist()
        assert "manifest.json" in names, "manifest.json must be at ZIP root"
        print(f"Created: {zip_path} ({zip_path.stat().st_size} bytes, {len(names)} files)")
        for entry in names:
            print(f"  - {entry}")


if __name__ == "__main__":
    main()

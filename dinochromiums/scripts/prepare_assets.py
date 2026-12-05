#!/usr/bin/env python3
"""Prepare the exact Chromium Dino sprites, sound effects, licence and launcher icons."""

from __future__ import annotations

import base64
import shutil
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "dinochromiums" / "app" / "src" / "main"
ASSETS = APP / "assets"
RES = APP / "res"

SPRITES = {
    ROOT / "components/neterror/resources/images/default_100_percent/offline/100-offline-sprite.png":
        ASSETS / "dino/100-offline-sprite.png",
    ROOT / "components/neterror/resources/images/default_200_percent/offline/200-offline-sprite.png":
        ASSETS / "dino/200-offline-sprite.png",
}
SOUNDS = {
    "__PRESS_AUDIO__": ROOT / "components/neterror/resources/sounds/button-press.mp3",
    "__HIT_AUDIO__": ROOT / "components/neterror/resources/sounds/hit.mp3",
    "__SCORE_AUDIO__": ROOT / "components/neterror/resources/sounds/score-reached.mp3",
}


def require_file(path: Path) -> None:
    if not path.is_file():
        raise FileNotFoundError(f"Required Chromium resource was not checked out: {path}")


def copy_chromium_resources() -> None:
    for source, destination in SPRITES.items():
        require_file(source)
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, destination)

    template_path = ASSETS / "index.template.html"
    require_file(template_path)
    html = template_path.read_text(encoding="utf-8")

    for token, source in SOUNDS.items():
        require_file(source)
        encoded = base64.b64encode(source.read_bytes()).decode("ascii")
        html = html.replace(token, encoded)

    if "__PRESS_AUDIO__" in html or "__HIT_AUDIO__" in html or "__SCORE_AUDIO__" in html:
        raise RuntimeError("A Chromium sound placeholder was not replaced")

    (ASSETS / "index.html").write_text(html, encoding="utf-8")

    license_file = ROOT / "LICENSE"
    require_file(license_file)
    shutil.copy2(license_file, ASSETS / "CHROMIUM-LICENSE.txt")


def install_adaptive_icons() -> None:
    archive = ROOT / "dinochromiums-icones-adaptativos.zip"
    require_file(archive)

    with tempfile.TemporaryDirectory(prefix="dinochromiums-icons-") as temp:
        extracted = Path(temp)
        with zipfile.ZipFile(archive) as bundle:
            bad_member = bundle.testzip()
            if bad_member:
                raise RuntimeError(f"Corrupt launcher icon entry: {bad_member}")
            bundle.extractall(extracted)

        candidates = sorted(
            path for path in extracted.rglob("mipmap-anydpi-v26")
            if path.is_dir()
        )
        if not candidates:
            raise RuntimeError(
                "The icon ZIP has no mipmap-anydpi-v26 folder; "
                "the adaptive launcher icon cannot be installed."
            )

        resource_root = candidates[0].parent
        RES.mkdir(parents=True, exist_ok=True)

        # Merge the archive's Android resource folders. Preserve this app's
        # app_name and theme XML if the icon pack happens to contain those names.
        for source in resource_root.iterdir():
            if not source.is_dir():
                continue
            for item in source.rglob("*"):
                if not item.is_file():
                    continue
                relative = item.relative_to(source)
                if source.name == "values" and item.name in {"strings.xml", "styles.xml"}:
                    continue
                destination = RES / source.name / relative
                destination.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(item, destination)

    adaptive = RES / "mipmap-anydpi-v26" / "ic_launcher.xml"
    if not adaptive.is_file():
        raise RuntimeError(
            "Icon ZIP was unpacked, but mipmap-anydpi-v26/ic_launcher.xml is missing."
        )


def main() -> None:
    copy_chromium_resources()
    install_adaptive_icons()
    print("Prepared Chromium Dino sprites, original sounds, BSD licence and adaptive icons.")


if __name__ == "__main__":
    main()

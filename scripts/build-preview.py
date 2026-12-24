#!/usr/bin/env python3
"""Turns the pictures from PreviewTourTest into a web page to tap through, in build/preview-page.

    ./gradlew :app:testDebugUnitTest -Ppreview=light --tests '*PreviewTourTest'
    ./gradlew :app:testDebugUnitTest -Ppreview=dark --tests '*PreviewTourTest'
    python3 scripts/build-preview.py        # needs Pillow
"""
import json, re, shutil
from pathlib import Path
from PIL import Image

root = Path(__file__).resolve().parent.parent
out = root / "build/preview-page"
shutil.rmtree(out, ignore_errors=True)
screens = {}
for theme in ("light", "dark"):
    source = root / "app/build/preview" / theme
    (out / theme).mkdir(parents=True)
    for shot in json.loads((source / "tour.json").read_text()):
        name = shot["image"].replace(".png", ".webp")
        Image.open(source / shot["image"]).convert("RGB").save(out / theme / name, quality=82, method=4)
        if theme == "light":
            screens[shot["route"]] = {"image": name, "height": round(shot["height"], 1), "bar": round(shot["bar"], 1), "spots": [
                [round(s["x"], 1), round(s["y"], 1), round(s["w"], 1), round(s["h"], 1), s["label"], s["to"]] for s in shot["spots"]]}
        elif shot["route"] not in screens or abs(screens[shot["route"]]["height"] - shot["height"]) > 1:
            raise SystemExit(f"{shot['route']} differs between light and dark")
# A screen still on the ComingSoon stand-in says so in the list of screens.
unbuilt = set()
for source in (root / "app/src/main/kotlin/app/harpy/feature").rglob("*.kt"):
    for name in re.findall(r"fun HarpyScope\.(\w+)Screen\([^)]*\) = ComingSoon", source.read_text()):
        unbuilt.add(name[0].lower() + name[1:])
page = (root / "scripts/preview.html").read_text()
(out / "index.html").write_text(page.replace("/*SCREENS*/{}", json.dumps(screens).replace("</", "<\\/")).replace("/*UNBUILT*/[]", json.dumps(sorted(unbuilt))))
print(len(screens), "screens,", sum(f.stat().st_size for f in out.rglob("*") if f.is_file()) // 1024, "KB")

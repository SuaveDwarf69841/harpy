#!/usr/bin/env python3
"""Turns the pictures from PreviewTourTest into a web page to tap through, in build/preview-page.

    ./gradlew :app:testDebugUnitTest -Ppreview=light --tests '*PreviewTourTest'
    ./gradlew :app:testDebugUnitTest -Ppreview=dark --tests '*PreviewTourTest'
    python3 scripts/build-preview.py        # needs Pillow
"""
import base64, io, json, shutil
from pathlib import Path
from PIL import Image

root = Path(__file__).resolve().parent.parent
out = root / "build/preview-page"
shutil.rmtree(out, ignore_errors=True)
out.mkdir(parents=True)
screens = {}
# Pressing a save button makes a new record, whose number can differ from one tour to the next. Those pages are left out.
tours = {theme: json.loads((root / "app/build/preview" / theme / "tour.json").read_text()) for theme in ("light", "dark")}
shared = {shot["route"] for shot in tours["light"]} & {shot["route"] for shot in tours["dark"]}
if len(shared) < max(map(len, tours.values())) - 10:
    raise SystemExit("The light and dark tours went to different places")
for theme in ("light", "dark"):
    source = root / "app/build/preview" / theme
    pictures = {}
    for shot in tours[theme]:
        if shot["route"] not in shared:
            continue
        name = shot["image"].replace(".png", ".webp")
        packed = io.BytesIO()
        Image.open(source / shot["image"]).convert("RGB").save(packed, "WEBP", quality=70, method=4)
        pictures[name] = "data:image/webp;base64," + base64.b64encode(packed.getvalue()).decode()
        if theme == "light":
            screens[shot["route"]] = {"image": name, "height": round(shot["height"], 1), "bar": round(shot["bar"], 1), "spots": [
                [round(s["x"], 1), round(s["y"], 1), round(s["w"], 1), round(s["h"], 1), s["label"], s["to"]] for s in shot["spots"] if s["to"] == "back" or s["to"] in shared]}
        elif abs(screens[shot["route"]]["height"] - shot["height"]) > 1:
            raise SystemExit(f"{shot['route']} differs between light and dark")
    # One file of pictures per theme, a line each, so there is little to publish.
    lines = ",\n".join(f"{json.dumps(k)}:{json.dumps(v)}" for k, v in pictures.items())
    (out / f"{theme}.js").write_text(f"window.{theme}={{\n{lines}\n}};\n")
page = (root / "scripts/preview.html").read_text()
(out / "index.html").write_text(page.replace("/*SCREENS*/{}", json.dumps(screens).replace("</", "<\\/")))
print(len(screens), "screens,", sum(f.stat().st_size for f in out.rglob("*") if f.is_file()) // 1024, "KB")

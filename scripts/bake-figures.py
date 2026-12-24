#!/usr/bin/env python3
"""Makes lining, equal-width figures the normal digits of the app's fonts. Needs fonttools.

Asking for them with the font features "lnum" and "tnum" looks the same, but Android's PDF writer
then loses the link from the drawn digit to the character, so a client could not copy a bank
account number out of an invoice. Run again after replacing a font:  python3 scripts/bake-figures.py
"""
from pathlib import Path
from fontTools.ttLib import TTFont

for path in sorted((Path(__file__).resolve().parent.parent / "app/src/main/res/font").glob("*.ttf")):
    font = TTFont(path)
    gsub = font["GSUB"].table
    lookups = {tag: sorted({i for r in gsub.FeatureList.FeatureRecord if r.FeatureTag == tag for i in r.Feature.LookupListIndex}) for tag in ("lnum", "tnum")}
    # Lookups run in the order they are listed, whichever feature they belong to.
    order = sorted({i for found in lookups.values() for i in found})
    maps = []
    for i in order:
        for sub in gsub.LookupList.Lookup[i].SubTable:
            sub = getattr(sub, "ExtSubTable", sub)
            if hasattr(sub, "mapping"):
                maps.append(sub.mapping)
    changed = set()
    for table in font["cmap"].tables:
        if not table.isUnicode() or not hasattr(table, "cmap"):
            continue
        for code, glyph in list(table.cmap.items()):
            new = glyph
            for mapping in maps:
                new = mapping.get(new, new)
            if new != glyph:
                table.cmap[code] = new
                changed.add(chr(code))
    widths = {font["hmtx"][font.getBestCmap()[ord(d)]][0] for d in "0123456789"}
    assert len(widths) == 1, f"{path.name}: digits differ in width"
    font.save(path)
    print(path.name, "".join(sorted(changed)) or "already done")

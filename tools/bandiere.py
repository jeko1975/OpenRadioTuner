"""Prende da NotoColorEmoji.ttf (quello di Android) le sole bandiere delle nazioni che la radio elenca: Windows non le ha nei suoi caratteri.
Uso:  python tools/bandiere.py <NotoColorEmoji.ttf>     (serve fonttools con brotli)
Carattere: Noto Color Emoji, Google, SIL Open Font License 1.1 (testo in windows/web/bandiere-licenza.txt)."""
import json
import sys
from pathlib import Path

from fontTools import subset

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "windows/web/bandiere.woff2"


def flag(code):
    return "".join(chr(0x1F1E6 + ord(c) - 65) for c in code)


def main(source):
    codes = [c for c in json.loads((ROOT / "windows/web/comuni.json").read_text(encoding="utf-8"))["countries"] if len(c) == 2]
    o = subset.Options(flavor="woff2", layout_features=["*"], name_IDs=[0, 5, 13, 14], notdef_outline=True)
    font = subset.load_font(source, o)
    # Le bandiere sono legature di due lettere: col testo intero resterebbero tutte le coppie, quindi si dicono i disegni uno a uno.
    cmap, wanted = font.getBestCmap(), {}
    for lookup in font["GSUB"].table.LookupList.Lookup:
        for table in lookup.SubTable:
            table = getattr(table, "ExtSubTable", table)
            for first, ligs in getattr(table, "ligatures", {}).items():
                for lig in ligs:
                    wanted[(first, *lig.Component)] = lig.LigGlyph
    keep = {c: wanted.get(tuple(cmap[ord(x)] for x in flag(c))) for c in codes}
    missing = [c for c, g in keep.items() if not g]
    s = subset.Subsetter(o)
    letters = [0x1F1E6 + i for i in range(26)]
    s.populate(glyphs=[g for g in keep.values() if g], unicodes=letters)
    # Senza chiusura delle legature: se no rientrano le bandiere non elencate.
    for lookup in font["GSUB"].table.LookupList.Lookup:
        for table in lookup.SubTable:
            table = getattr(table, "ExtSubTable", table)
            if hasattr(table, "ligatures"):
                good = set(filter(None, keep.values()))
                table.ligatures = {f: k for f, l in table.ligatures.items() if (k := [x for x in l if x.LigGlyph in good])}
    s.subset(font)
    subset.save_font(font, str(OUT), o)
    print(f"{len(codes) - len(missing)} bandiere, {OUT.stat().st_size / 1024:.0f} KB; senza disegno: {' '.join(missing) or 'nessuna'}")


if __name__ == "__main__":
    main(sys.argv[1])

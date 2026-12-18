"""Build the local variable Material Symbols font from icons referenced by the app.
Run from frontend with: python -m pip install fonttools brotli && python scripts/subset-icons.py
"""
from pathlib import Path
import re
from fontTools.ttLib import TTFont
from fontTools import subset
from fontTools.varLib.instancer import instantiateVariableFont

root = Path(__file__).resolve().parents[1]
package = root / "node_modules/@quasar/extras/material-symbols-outlined/web-font"
font = TTFont(next(package.glob("*.woff2")))
sources = [p.read_text(encoding="utf-8-sig") for p in (root / "src").rglob("*")
           if p.suffix in (".vue", ".ts", ".css", ".scss")]
sources.append((root / "node_modules/quasar/icon-set/material-symbols-outlined.js").read_text(encoding="utf-8"))
tokens = set(re.findall(r"[a-z][a-z0-9_]*", "\n".join(sources)))
tokens.update(t.removeprefix("sym_o_") for t in list(tokens))
# Restrict ligatures before subsetting so the ASCII input alphabet cannot expand to every symbol.
# Glyph names such as "underscore" must be translated back to their input characters.
ascii_glyphs = {glyph: chr(codepoint) for codepoint, glyph in font.getBestCmap().items()
                if 32 <= codepoint < 127}
retained = set()
for lookup in font["GSUB"].table.LookupList.Lookup:
    for sub in lookup.SubTable:
        table = getattr(sub, "ExtSubTable", sub)
        if not hasattr(table, "ligatures"):
            continue
        for first, ligatures in list(table.ligatures.items()):
            kept = [lig for lig in ligatures if "".join(ascii_glyphs.get(glyph, glyph)
                                                       for glyph in [first, *lig.Component]) in tokens
                    or lig.LigGlyph in tokens]
            if kept:
                table.ligatures[first] = kept
                retained.update(lig.LigGlyph for lig in kept)
            else:
                del table.ligatures[first]
# The app uses 24px optical size and zero grade, but varies weight and fill.

options = subset.Options()
options.layout_features = ["*"]
options.flavor = "woff2"
subsetter = subset.Subsetter(options=options)
subsetter.populate(unicodes=range(32, 127), glyphs=retained)
subsetter.subset(font)
font = instantiateVariableFont(font, {"opsz": 24, "GRAD": 0}, inplace=True)
font.flavor = "woff2"
target = root / "src/assets/material-symbols-app.woff2"
font.save(target)
print(f"{len(retained)} ligature glyphs, {target.stat().st_size:,} bytes")

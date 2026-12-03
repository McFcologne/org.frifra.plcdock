#!/usr/bin/env python3
"""Builds a TrueType/WOFF2 font from the pixel font of the MFD display (see font-from-screens.py).

Usage: font-to-ttf.py mfd-font-8x16.json out.ttf [out.woff2]
Every code 0-255 is available as U+E000 + code; the codes 0x20-0x7E are also mapped to the same ASCII characters.
One pixel is 64 font units, so 16 rows are one em (1024 units) and a cell is 512 units wide.
"""
import json
import sys

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

UNIT = 64


def main():
    font = json.load(open(sys.argv[1]))
    width, height = font['width'], font['height']
    names, glyphs, cmap, metrics = ['.notdef'], {}, {}, {'.notdef': (width * UNIT, 0)}
    empty = TTGlyphPen(None)
    glyphs['.notdef'] = empty.glyph()
    for code in range(256):
        name = 'c%02x' % code
        rows = font['glyphs'][str(code)]
        pen = TTGlyphPen(None)
        for r, mask in enumerate(rows):
            for b in range(width):
                if mask >> (width - 1 - b) & 1:
                    x0, x1 = b * UNIT, (b + 1) * UNIT
                    # row 0 is the top; the baseline is 3 pixels above the bottom of the cell
                    y1 = (height - 3 - r) * UNIT
                    y0 = y1 - UNIT
                    pen.moveTo((x0, y0)); pen.lineTo((x0, y1)); pen.lineTo((x1, y1)); pen.lineTo((x1, y0)); pen.closePath()
        glyphs[name] = pen.glyph()
        metrics[name] = (width * UNIT, 0)
        names.append(name)
        cmap[0xE000 + code] = name
        if 0x20 <= code <= 0x7E:
            cmap[code] = name
    fb = FontBuilder(height * UNIT, isTTF=True)
    fb.setupGlyphOrder(names)
    fb.setupCharacterMap(cmap)
    fb.setupGlyf(glyphs)
    fb.setupHorizontalMetrics(metrics)
    fb.setupHorizontalHeader(ascent=(height - 3) * UNIT, descent=-3 * UNIT)
    fb.setupNameTable({'familyName': 'PlcDock MFD LCD', 'styleName': 'Regular'})
    fb.setupOS2(sTypoAscender=(height - 3) * UNIT, sTypoDescender=-3 * UNIT, usWinAscent=(height - 3) * UNIT, usWinDescent=3 * UNIT)
    fb.setupPost()
    fb.save(sys.argv[2])
    if len(sys.argv) > 3:
        from fontTools.ttLib import TTFont
        f = TTFont(sys.argv[2]); f.flavor = 'woff2'; f.save(sys.argv[3])


if __name__ == '__main__':
    main()

#!/usr/bin/env python3
"""Draws docs/banner.svg, the README banner of PlcDock and VibeDock, in the style of the application header: dark band,
the cover motif of the manual (square pulse lines for PlcDock, rings for VibeDock) with a dot raster fading toward the
left, the blue-to-amber (violet-to-lime) line at the bottom edge, the product icon, the name with its first part in the
accent color, a thin line and the product subtitle in capitals. The texts are converted to paths with the fonts of
third-party/fonts, so the picture looks the same wherever it is shown.

This file is identical in both repositories (see docs/DESIGN.md); the product is taken from the name of the folder.
  python3 docs/make-banner.py [docs/banner.svg]      needs: pip install fonttools brotli
"""
import re
import sys
from pathlib import Path
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

root = Path(__file__).resolve().parents[1]
fonts = root / 'third-party' / 'fonts'
W, H = 1280, 300

PRODUCTS = {
    'plcdock': dict(
        first='Plc', second='Dock', label='GATEWAY',
        tagline='Gateway, viewer and live monitor for Eaton/Moeller EASY controllers',
        chips=('REST API', 'Web console', 'E60 viewer and editor', 'Docker'),
        band=('#07111f', '#0a1d38'), motif='pulse', dots='rgba(125,180,255,.8)', motif_stroke='#2f7bff',
        accent='#7db4ff', text='#e6ecfa', muted='#9fb2d3', line=('#2f7bff', '#ffb81c'), chip_edge='#7db4ff', chip_text='#bcd3f5'),
    'vibedock': dict(
        first='Vibe', second='Dock', label='ADMINISTRATION',
        tagline='A self-hosted usage display for Codex, Claude, Cursor, Grok and Gemini',
        chips=('ESP8266 and ESP32 displays', 'Web displays', 'Themes', 'Docker'),
        band=('#0a0b14', '#12112c'), motif='rings', dots='rgba(143,140,255,.95)', motif_stroke='#8f8cff',
        accent='#c8ff4a', text='#f4f4fb', muted='#c9cbe2', line=('#5b4bff', '#c8ff4a'), chip_edge='#8f8cff', chip_text='#dcdcf5'),
}
product = next((key for key in PRODUCTS if key in root.name.lower()), None)
if product is None:
    sys.exit('Unknown product: the folder name has to contain plcdock or vibedock')
P = PRODUCTS[product]


def load(name, wght):
    font = TTFont(fonts / name)
    return instancer.instantiateVariableFont(font, {'wght': wght}) if 'fvar' in font else font


def text_path(font, text, size, x, y, spacing=0.0):
    scale = size / font['head'].unitsPerEm
    glyphs, cmap, hmtx = font.getGlyphSet(), font.getBestCmap(), font['hmtx']
    parts, cursor = [], x
    for ch in text:
        name = cmap[ord(ch)]
        pen = SVGPathPen(glyphs)
        glyphs[name].draw(TransformPen(pen, (scale, 0, 0, -scale, cursor, y)))
        parts.append(pen.getCommands())
        cursor += hmtx[name][0] * scale + spacing
    return ' '.join(p for p in parts if p), cursor


grotesk = load('SpaceGrotesk.woff2', 700)
inter = load('Inter.woff2', 400)
inter_medium = load('Inter.woff2', 500)
mono = load('JetBrainsMono.woff2', 500)

# The brand row of the application header, enlarged (logo 38 px, name 27 px, subtitle 12 px there): the logo and the
# name are about equally high, the first part of the name in the accent color, a thin line, then the subtitle
LOGO = 112                    # logo size
CENTER = 104                  # vertical center of the brand row
NAME = round(LOGO * 27 / 38)  # 80
X0 = 70
title_first, end = text_path(grotesk, P['first'], NAME, X0 + LOGO + 26, CENTER + NAME * 0.35, -NAME * 0.03)
title_second, end = text_path(grotesk, P['second'], NAME, end, CENTER + NAME * 0.35, -NAME * 0.03)
line_x = end + 28
LABEL = round(LOGO * 12 / 38) + 2
# the capital letters are centered on the row (cap height of Inter: 0.727 of the size)
label, _ = text_path(inter_medium, P['label'], LABEL, line_x + 26, CENTER + LABEL * 0.727 / 2, 2.6)
tagline, _ = text_path(inter, P['tagline'], 25, X0, 204)
chips = []
x = X0
for text in P['chips']:
    width = sum(mono['hmtx'][mono.getBestCmap()[ord(c)]][0] for c in text) * 16 / mono['head'].unitsPerEm + 34
    path, _ = text_path(mono, text, 16, x + 17, 253)
    chips.append(f'<rect x="{x}" y="232" width="{width:.0f}" height="30" rx="15" fill="#ffffff" fill-opacity=".06" '
                 f'stroke="{P["chip_edge"]}" stroke-opacity=".35"/><path d="{path}" fill="{P["chip_text"]}"/>')
    x += width + 12

if P['motif'] == 'pulse':
    # the square pulse lines of the header, repeated across the banner
    motif = ''.join(
        f'<g transform="translate({tx} {ty})" fill="none" stroke="{P["motif_stroke"]}" stroke-width="1.6">'
        '<path d="M0 78 H42 V50 H84 V78 H126 V50 H168" stroke-opacity=".7"/>'
        '<path d="M0 100 H28 V84 H56 V100 H84 V84 H112 V100 H140 V84 H168" stroke-opacity=".4"/>'
        '<path d="M0 36 H60 V14 H120 V36 H168" stroke-opacity=".3"/></g>'
        for tx in range(0, W + 168, 168) for ty in (0, 120))
else:
    # the rings of the header: the image of 640 x 220 px, scaled to the height of the banner, at the right edge
    k = H / 220
    cx, cy = W - 640 * k + 430 * k, H / 2
    motif = ''.join(
        f'<circle cx="{cx:.0f}" cy="{cy:.0f}" r="{r * k:.0f}" fill="none" stroke="{P["motif_stroke"]}" stroke-width="1.4" stroke-opacity="{o}"/>'
        for r, o in ((60, 1), (110, .75), (170, .55), (240, .38), (320, .22)))

# the product icon, taken from docs/logo.svg (its own gradient ids)
logo_svg = (root / 'docs' / 'logo.svg').read_text(encoding='utf-8')
logo_view = re.search(r'viewBox="0 0 (\d+) (\d+)"', logo_svg)
logo_inner = re.sub(r'^.*?<svg[^>]*>|</svg>\s*$', '', logo_svg, flags=re.S)
logo = (f'<g transform="translate({X0} {CENTER - LOGO // 2}) scale({LOGO / int(logo_view.group(1)):.4f})">{logo_inner}</g>')

svg = f'''<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}" role="img" aria-label="{P['first']}{P['second']}: {P['tagline']}">
<defs>
<linearGradient id="band" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{P['band'][0]}"/><stop offset="1" stop-color="{P['band'][1]}"/></linearGradient>
<linearGradient id="fade" x1="0" y1="0" x2="1" y2="0"><stop offset=".15" stop-color="#000"/><stop offset=".85" stop-color="#fff"/></linearGradient>
<mask id="motif"><rect width="{W}" height="{H}" fill="url(#fade)"/></mask>
<pattern id="dots" width="24" height="24" patternUnits="userSpaceOnUse"><circle cx="1" cy="1" r="1.1" fill="{P['dots']}"/></pattern>
<linearGradient id="rule" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="{P['line'][0]}" stop-opacity="0"/><stop offset=".25" stop-color="{P['line'][0]}"/><stop offset=".75" stop-color="{P['line'][1]}"/><stop offset="1" stop-color="{P['line'][1]}" stop-opacity="0"/></linearGradient>
</defs>
<rect width="{W}" height="{H}" fill="url(#band)"/>
<g mask="url(#motif)"><rect width="{W}" height="{H}" fill="url(#dots)"/>{motif}</g>
{logo}
<path d="{title_first}" fill="{P['accent']}"/><path d="{title_second}" fill="{P['text']}"/>
<rect x="{line_x:.0f}" y="{CENTER - 26}" width="1.5" height="52" fill="#ffffff" fill-opacity=".22"/>
<path d="{label}" fill="{P['muted']}"/>
<path d="{tagline}" fill="{P['muted']}"/>
{''.join(chips)}
<rect y="{H - 3}" width="{W}" height="3" fill="url(#rule)" opacity=".9"/>
</svg>
'''
Path(sys.argv[1] if len(sys.argv) > 1 else root / 'docs' / 'banner.svg').write_text(svg, encoding='utf-8')

#!/usr/bin/env python3
"""Builds the 8x16 pixel font of the MFD display from four screenshots (codes 0-63, 64-127, 128-191, 192-255).

Usage: font-from-screens.py page0.png page1.png page2.png page3.png out.json
The screenshots show the 16x4 display of the vendor software at 128x64 pixels (one pixel is about 4.7 x 5.1 screenshot pixels).
"""
import json
import sys

import numpy as np
from PIL import Image

W, H, CW, CH = 128, 64, 8, 16


def lcd_area(a):
    lime = (abs(a[:, :, 0] - 170) < 12) & (abs(a[:, :, 1] - 189) < 12) & (abs(a[:, :, 2] - 60) < 14)
    cols = np.where(lime.sum(axis=0) > 40)[0]
    rows = np.where(lime.sum(axis=1) > 100)[0]
    return cols.min(), rows.max()


def grid(path):
    a = np.array(Image.open(path).convert('RGB')).astype(int)
    left, bottom = lcd_area(a)
    # the area is 601 x 326 pixels in every screenshot of the series
    top = bottom - 325
    area = a[top:top + 326, left:left + 601]
    dark = area.sum(axis=2) < 250
    px, py = 601 / W, 326 / H
    ex = np.where(dark[:, 1:] != dark[:, :-1])[1] + 1
    ey = np.where(dark[1:, :] != dark[:-1, :])[0] + 1

    def phase(e, p):
        z = np.exp(2j * np.pi * (e % p) / p).mean()
        return (np.angle(z) / (2 * np.pi)) % 1 * p

    fx, fy = phase(ex, px), phase(ey, py)
    g = np.zeros((H, W), int)
    for j in range(H):
        for i in range(W):
            cx, cy = int(round(fx + (i + .5) * px)), int(round(fy + (j + .5) * py))
            if 0 <= cx < 601 and 0 <= cy < 326:
                g[j, i] = dark[cy, cx]
    return g


def main():
    *pages, out = sys.argv[1:]
    glyphs = {}
    for page, path in enumerate(pages):
        g = grid(path)
        for index in range(64):
            row, col = divmod(index, 16)
            cell = g[row * CH:(row + 1) * CH, col * CW:(col + 1) * CW]
            glyphs[str(page * 64 + index)] = [int(''.join(str(v) for v in line), 2) for line in cell]
    json.dump({'width': CW, 'height': CH, 'glyphs': glyphs}, open(out, 'w'), separators=(',', ':'))


if __name__ == '__main__':
    main()

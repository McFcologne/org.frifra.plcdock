// 5x7 dot-matrix glyphs for the PLC display (one byte per column, bit 0 = top row).
// Data from oled-font-5x7, MIT License, Copyright (c) 2014 Suz Hinton (https://github.com/noopkat/oled-font-5x7).
// Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
// documentation files, to deal in the software without restriction, subject to the MIT license terms of that project.
const LCD_GLYPHS = {
  "0": [62,81,73,69,62],
  "1": [0,66,127,64,0],
  "2": [66,97,81,73,70],
  "3": [33,65,69,75,49],
  "4": [24,20,18,127,16],
  "5": [39,69,69,69,57],
  "6": [60,74,73,73,48],
  "7": [1,113,9,5,3],
  "8": [54,73,73,73,54],
  "9": [6,73,73,41,30],
  " ": [0,0,0,0,0],
  "!": [0,0,95,0,0],
  "\"": [0,7,0,7,0],
  "#": [20,127,20,127,20],
  "$": [36,42,127,42,18],
  "%": [35,19,8,100,98],
  "&": [54,73,85,34,80],
  "'": [0,5,3,0,0],
  "(": [0,28,34,65,0],
  ")": [0,65,34,28,0],
  "*": [8,42,28,42,8],
  "+": [8,8,62,8,8],
  ",": [0,80,48,0,0],
  "-": [8,8,8,8,8],
  ".": [0,96,96,0,0],
  "/": [32,16,8,4,2],
  ":": [0,54,54,0,0],
  ";": [0,86,54,0,0],
  "<": [0,8,20,34,65],
  "=": [20,20,20,20,20],
  ">": [65,34,20,8,0],
  "?": [2,1,81,9,6],
  "@": [50,73,121,65,62],
  "A": [126,17,17,17,126],
  "B": [127,73,73,73,54],
  "C": [62,65,65,65,34],
  "D": [127,65,65,34,28],
  "E": [127,73,73,73,65],
  "F": [127,9,9,1,1],
  "G": [62,65,65,81,50],
  "H": [127,8,8,8,127],
  "I": [0,65,127,65,0],
  "J": [32,64,65,63,1],
  "K": [127,8,20,34,65],
  "L": [127,64,64,64,64],
  "M": [127,2,4,2,127],
  "N": [127,4,8,16,127],
  "O": [62,65,65,65,62],
  "P": [127,9,9,9,6],
  "Q": [62,65,81,33,94],
  "R": [127,9,25,41,70],
  "S": [70,73,73,73,49],
  "T": [1,1,127,1,1],
  "U": [63,64,64,64,63],
  "V": [31,32,64,32,31],
  "W": [127,32,24,32,127],
  "X": [99,20,8,20,99],
  "Y": [3,4,120,4,3],
  "Z": [97,81,73,69,67],
  "Ä": [125,18,18,125,0],
  "Ö": [61,66,66,66,61],
  "Ü": [61,64,64,64,61],
  "[": [0,0,127,65,65],
  "\\": [2,4,8,16,32],
  "]": [65,65,127,0,0],
  "^": [4,2,1,2,4],
  "_": [64,64,64,64,64],
  "`": [0,1,2,4,0],
  "a": [32,84,84,84,120],
  "b": [127,72,68,68,56],
  "c": [56,68,68,68,32],
  "d": [56,68,68,72,127],
  "e": [56,84,84,84,24],
  "f": [8,126,9,1,2],
  "g": [8,20,84,84,60],
  "h": [127,8,4,4,120],
  "i": [0,68,125,64,0],
  "j": [32,64,68,61,0],
  "k": [0,127,16,40,68],
  "l": [0,65,127,64,0],
  "m": [124,4,24,4,120],
  "n": [124,8,4,4,120],
  "o": [56,68,68,68,56],
  "p": [124,20,20,20,8],
  "q": [8,20,20,24,124],
  "r": [124,8,4,4,8],
  "s": [72,84,84,84,32],
  "t": [4,63,68,64,32],
  "u": [60,64,64,32,124],
  "v": [28,32,64,32,28],
  "w": [60,64,48,64,60],
  "x": [68,40,16,40,68],
  "y": [12,80,80,80,60],
  "z": [68,100,84,76,68],
  "ä": [32,85,84,85,120],
  "ö": [58,68,68,58,0],
  "ü": [58,64,64,58,0],
  "{": [0,8,54,65,0],
  "|": [0,0,127,0,0],
  "}": [0,65,54,8,0],
  "€": [20,62,85,65,34],
  "†": [8,8,42,28,8],
  "‡": [8,28,42,8,8],
  "°": [0,0,7,5,7]
};

// The pixel font of the display: 8 x 16 pixels per cell, a display of 16 x 4 cells has 128 x 64 pixels. Measured on screenshots
// of the vendor software (tools/font-from-screens.py); the codes 0-255 with the attribute 00. Without the file the dot-matrix
// glyphs below are drawn.
let LCD_FONT = null;
fetch('data/mfd-font-8x16.json').then(response => response.ok ? response.json() : null).then(font => { LCD_FONT = font; }).catch(() => { /* the dot-matrix glyphs stay */ })
  .finally(() => {
    // draw again what was asked for with this font while the file was loading
    document.querySelectorAll('canvas').forEach(canvas => { if (canvas.lcdArguments && canvas.lcdArguments[4] === 'mfd') drawLcd(canvas, ...canvas.lcdArguments); });
  });

// The cells (code and attribute 00) of lines of text, for a display whose answer carries no cell data (an empty or remembered one).
function cellsOfLines(lines, columns) {
  return lines.map(line => {
    const characters = Array.from(line);
    let row = '';
    for (let column = 0; column < columns; column++) {
      const code = (characters[column] || ' ').charCodeAt(0);
      row += (code < 256 ? code : 63).toString(16).padStart(2, '0') + '00';
    }
    return row;
  }).join('');
}

// Draws the cells (code and attribute byte each, as hex) with the pixel font. Attribute bit 0 inverts the cell (seen in the vendor
// software); bit 1 blinks (the colon of the clock carries it in the capture): shown while the answer says "blink".
function drawLcdCells(canvas, raw, columns, rows, blink) {
  const cellWidth = LCD_FONT.width;
  const cellHeight = LCD_FONT.height;
  // Every display pixel is a square dot of 2.4 CSS pixels with a fine gap (the Titan shows its pixels as separate dots);
  // drawn in device pixels, so that all dots have the same size.
  const unit = 2.4;
  const margin = 4;
  const scale = Math.max(2, window.devicePixelRatio || 1);
  const widthUnits = columns * cellWidth + 2 * margin;
  const heightUnits = rows * cellHeight + 2 * margin;
  canvas.width = Math.round(widthUnits * unit * scale);
  canvas.height = Math.round(heightUnits * unit * scale);
  canvas.style.width = widthUnits * unit + 'px';
  canvas.style.height = heightUnits * unit + 'px';
  canvas.style.imageRendering = 'auto';
  const context = canvas.getContext('2d');
  const ink = getComputedStyle(canvas).color;
  const paper = getComputedStyle(canvas.parentElement || canvas).backgroundColor;
  context.clearRect(0, 0, canvas.width, canvas.height);
  context.scale(unit * scale, unit * scale);
  const gap = 0.17; // as the dot grid of the photos of the Titan
  for (let cell = 0; cell < columns * rows; cell++) {
    const code = parseInt(raw.substr(cell * 4, 2), 16);
    const attribute = parseInt(raw.substr(cell * 4 + 2, 2), 16);
    const left = margin + (cell % columns) * cellWidth;
    const top = margin + Math.floor(cell / columns) * cellHeight;
    const inverse = (attribute & 1) !== 0;
    if (inverse) {
      context.fillStyle = ink;
      context.fillRect(left, top, cellWidth, cellHeight);
    }
    if ((attribute & 2) !== 0 && !blink) {
      continue;
    }
    const glyph = LCD_FONT.glyphs[String(code)];
    if (!glyph) {
      continue;
    }
    context.fillStyle = inverse ? paper : ink;
    glyph.forEach((mask, row) => {
      for (let bit = 0; bit < cellWidth; bit++) {
        if (mask >> (cellWidth - 1 - bit) & 1) {
          context.fillRect(left + bit + gap / 2, top + row + gap / 2, 1 - gap, 1 - gap);
        }
      }
    });
  }
}

// The dot font of the EASY 8xx displays: a glyph is 5 dots wide and 7 dots tall (g j p q y , ; reach two rows lower), a cell
// is 6 dots wide, a text line is about 18.4 dot widths high. The dots are rectangles of about 1 : 1.73 (measured on photos of a
// real EASY 819). Source: tools/easy8xx-font.py (18 glyphs read from a photo, the others drawn by hand, see
// THIRD_PARTY_NOTICES.md). Without the file the pixel font below is drawn.
let EASY_FONT = null;
let EASY_FONT_PENDING = true;
// Geometry used for the size of a display before the font file has arrived (same values as in the file), so that the canvas has
// its final size from the first draw and nothing jumps when the dots appear.
const EASY_GEOMETRY = { cellWidth: 6, lineHeight: 18.4, unit: 2.6, margin: { left: 6.6, right: 4.8, top: 9.6, bottom: 4.4 } };
const EASY_GEOMETRY_4XX = { cellWidth: 5.85, lineHeight: 12.8, unit: 3.7, margin: { left: 4.5, right: 3, top: 2.2, bottom: 3.5 } };
// The 400 series (12 columns) has the same glyphs with squarer dots that touch, a different line pitch and no wide margins.
function easyGeometry(font, columns) {
  const base = font || (columns <= 12 ? EASY_GEOMETRY_4XX : EASY_GEOMETRY);
  if (font && columns <= 12 && font.variants && font.variants['4xx']) {
    const variant = font.variants['4xx'];
    return Object.assign({}, font, variant, { glyphs: variant.replaceGlyphs ? variant.glyphs : Object.assign({}, font.glyphs, variant.glyphs) });
  }
  return base;
}
fetch('data/easy8xx-font.json').then(response => response.ok ? response.json() : null).then(font => { EASY_FONT = font; })
  .catch(() => { /* the pixel font stays */ })
  .finally(() => {
    EASY_FONT_PENDING = false;
    // draw again what was asked for while the file was loading
    document.querySelectorAll('canvas').forEach(canvas => { if (canvas.lcdArguments) drawLcd(canvas, ...canvas.lcdArguments); });
  });

// Draws the lines as rectangular dots. Attribute bit 0 inverts a cell, bit 1 blinks (while the answer says "blink"); the height of
// the inverse area is assumed.
function drawLcdDots(canvas, lines, columns, raw, blink) {
  const font = easyGeometry(EASY_FONT, columns);
  const rows = lines.length;
  const margin = font.margin;
  const unit = font.unit || 2.6; // CSS pixels per dot width
  const scale = Math.max(2, window.devicePixelRatio || 1);
  const widthUnits = columns * font.cellWidth + margin.left + margin.right;
  const heightUnits = rows * font.lineHeight + margin.top + margin.bottom;
  canvas.width = Math.round(widthUnits * unit * scale);
  canvas.height = Math.round(heightUnits * unit * scale);
  canvas.style.width = widthUnits * unit + 'px';
  canvas.style.height = heightUnits * unit + 'px';
  canvas.style.imageRendering = 'auto';
  const context = canvas.getContext('2d');
  const ink = getComputedStyle(canvas).color;
  const paper = getComputedStyle(canvas.parentElement || canvas).backgroundColor;
  context.clearRect(0, 0, canvas.width, canvas.height);
  context.scale(unit * scale, unit * scale);
  const aspect = font.pixelAspect;
  const dotWidth = font.dotWidth || 0.86;
  const dotGap = font.dotGap === undefined ? 0.12 : font.dotGap;
  const hasAttributes = raw && raw.length >= columns * rows * 4;
  lines.forEach((line, row) => {
    const characters = Array.from(line);
    const top = margin.top + row * font.lineHeight;
    for (let column = 0; column < columns; column++) {
      const attribute = hasAttributes ? parseInt(raw.substr((row * columns + column) * 4 + 2, 2), 16) : 0;
      const inverse = (attribute & 1) !== 0;
      const left = margin.left + column * font.cellWidth;
      if (inverse) {
        context.fillStyle = ink;
        context.fillRect(left, top - aspect, font.cellWidth, (font.glyphHeight + font.descender + 1) * aspect);
      }
      if ((attribute & 2) !== 0 && !blink) {
        continue;
      }
      // code 0x7F is the pound sign of this font
      const character = characters[column] === '\u007f' ? '£' : (characters[column] || ' ');
      // the code of the cell (from the cell data, else from the character) for the glyphs that have no character of their own
      const code = hasAttributes ? parseInt(raw.substr((row * columns + column) * 4, 2), 16) : (character.length === 1 ? character.charCodeAt(0) : -1);
      let shown;
      let firstRow = 0;
      // The server reports every code outside 32 to 126 as a blank character: such a cell is drawn by its code
      if (hasAttributes && (code < 32 || code > 126)) {
        if (code === 127) {
          shown = font.glyphs['£'];
        } else if (font.codes && font.codes[code]) {
          shown = font.codes[code];
          firstRow = font.codeTop || 0;
        }
      }
      if (!shown) shown = font.glyphs[character];
      if (!shown && font.codes && font.codes[code]) {
        shown = font.codes[code];
        firstRow = font.codeTop || 0; // row 0 of these glyphs lies above the capitals
      }
      if (!shown) {
        // letters with accents fall back to the letter itself where no glyph exists; capitals only on the small displays: lower case letters use the capital
        const base = character.normalize('NFD')[0];
        shown = font.glyphs[base] || (font.upperOnly ? font.glyphs[base.toUpperCase()] : undefined);
        if (font.upperOnly && font.glyphs[character.toUpperCase()] && !font.glyphs[character]) shown = font.glyphs[character.toUpperCase()];
      }
      if (!shown) {
        continue;
      }
      context.fillStyle = inverse ? paper : ink;
      shown.forEach((pattern, dotRow) => {
        for (let dotColumn = 0; dotColumn < pattern.length; dotColumn++) {
          if (pattern[dotColumn] === '#') {
            context.beginPath();
            context.roundRect(left + dotColumn + (1 - dotWidth) / 2, top + (dotRow + firstRow) * aspect + dotGap / 2, dotWidth, aspect - dotGap, dotGap === 0 ? 0 : 0.1);
            context.fill();
          }
        }
      });
    }
  });
}

// Draws the lines of a display as dot-matrix characters on a canvas (cell 38 x 83.5, measured on a screenshot of
// the vendor software; the dots of a character touch horizontally, which makes the strokes look bold).
function drawLcd(canvas, lines, columns, raw, blink, family) {
  // The MFD (Titan) shows its own 8 x 16 pixel font; the EASY 400 to 800 series show the dot fonts.
  if (family === 'mfd') {
    if (!LCD_FONT) {
      canvas.lcdArguments = [lines, columns, raw, blink, family];
      return;
    }
    canvas.lcdArguments = null;
    const cells = raw && raw.length >= columns * lines.length * 4 ? raw : cellsOfLines(lines, columns);
    drawLcdCells(canvas, cells, columns, lines.length, blink);
    return;
  }
  if (EASY_FONT_PENDING) {
    // the font is still loading: keep the final size and draw as soon as it is there
    canvas.lcdArguments = [lines, columns, raw, blink, family];
    const geometry = easyGeometry(null, columns);
    const unit = geometry.unit;
    canvas.style.width = (columns * geometry.cellWidth + geometry.margin.left + geometry.margin.right) * unit + 'px';
    canvas.style.height = (lines.length * geometry.lineHeight + geometry.margin.top + geometry.margin.bottom) * unit + 'px';
    return;
  }
  canvas.lcdArguments = null;
  if (EASY_FONT) {
    drawLcdDots(canvas, lines, columns, raw, blink);
    return;
  }
  if (LCD_FONT && raw && raw.length >= columns * lines.length * 4) {
    drawLcdCells(canvas, raw, columns, lines.length, blink);
    return;
  }
  const cellWidth = 38;
  const cellHeight = 83.5;
  const ratio = window.devicePixelRatio || 1;
  canvas.width = columns * cellWidth * ratio * 0.5;
  canvas.height = lines.length * cellHeight * ratio * 0.5;
  // shown at 0.5 of the drawn size, so that display and keys fit side by side
  canvas.style.width = columns * cellWidth * 0.5 + 'px';
  canvas.style.height = lines.length * cellHeight * 0.5 + 'px';
  const context = canvas.getContext('2d');
  context.scale(ratio * 0.5, ratio * 0.5);
  context.fillStyle = getComputedStyle(canvas).color;
  lines.forEach((line, row) => {
    Array.from(line).slice(0, columns).forEach((character, column) => {
      const glyph = LCD_GLYPHS[character];
      if (!glyph) {
        return;
      }
      glyph.forEach((bits, dotColumn) => {
        for (let dotRow = 0; dotRow < 7; dotRow++) {
          if (bits & (1 << dotRow)) {
            context.fillRect(column * cellWidth + 4 + dotColumn * 6.2, row * cellHeight + 12 + dotRow * 7.1, 7.4, 7.5);
          }
        }
      });
    });
  });
}

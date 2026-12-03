# Fonts of the HTML manual

The typefaces of the PDF manual built with the HTML design (`docs/manual/style-html`, `scripts/manual-pdf.sh`). The fonts are embedded in that PDF; the server and the display firmware do not use them.

| Font | Used for | Version | Copyright | Upstream |
| --- | --- | --- | --- | --- |
| Space Grotesk | Headings, cover, chapter numbers | 2.000 | 2020 The Space Grotesk Project Authors | <https://github.com/floriankarsten/space-grotesk> |
| Inter | Body text | 4.001 | 2016 The Inter Project Authors | <https://github.com/rsms/inter> |
| JetBrains Mono | Code, labels, tables | 2.211 | 2020 The JetBrains Mono Project Authors | <https://github.com/JetBrains/JetBrainsMono> |

| | |
| --- | --- |
| License | [SIL Open Font License 1.1](https://openfontlicense.org), full texts in `OFL-SpaceGrotesk.txt`, `OFL-Inter.txt`, `OFL-JetBrainsMono.txt` |
| Source | The variable TTFs of <https://github.com/google/fonts> at commit `38f49ace70adb7c6cfa5953562eba3fd59a01cb7` (also in `VERSION`), folder `ofl/<family>/` |
| SHA-256 of the source files | Space Grotesk `acad6de1fc93436f5c0f1f4137751ef04f1aea3063e7036535970ffcfbd79f72`, Inter `29160a80ff49ddcab2c97711247e08b1fab27a484a329ce8b813d820dc559031`, JetBrains Mono `48715a42ec242c21e9f02692891e147d022299a52e48d5e413e1a942193ffeda` |
| Changes | Reduced to the Latin characters the manual needs (fontTools `pyftsubset`, Unicode ranges U+0020–007E, U+00A0–00FF, U+2010–2027, arrows, a few symbols) and converted to WOFF2. The design axes (weight, Inter's optical size) and the OpenType features are kept; names and copyright notices are unchanged. |
| SHA-256 of the files here | `SpaceGrotesk.woff2` `99d8208b148102397a8aabdfb67da089302ef47fa85ed38720a92e842bacf50b`, `Inter.woff2` `ef49058dc586355aa8e3487b170ee4c5a4f1095633d566209df54d6bb5ec9034`, `JetBrainsMono.woff2` `90b2659a35aab4721fff9834cb6e42dedd33fa91e37189aa09ff53821ce498b1` |

The OFL allows to use, embed, modify and pass on the fonts, also with software and documents, as long as the copyright
notice and the license stay with them and the fonts are not sold on their own. None of the three declares a Reserved
Font Name. The PDF lists the fonts with their license in the third-party components at the end of the License chapter:
the list is made from the Docker image's inventory, see `scripts/license-inventory.mjs`.

## In the Docker image

The manual stage of the `Dockerfile` copies this directory and prints the PDF with the files, and the runtime stage copies it to
`/app/fonts`, so that `scripts/license-inventory.mjs` adds the three fonts to `components.json`. The licenses page of the
application and the list at the end of the manual's License chapter name them without further changes. The same fonts are used
by VibeDock (`org.frifra.vibedock/third-party/fonts`); keep both copies equal.

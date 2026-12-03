# Shared design of VibeDock and PlcDock

VibeDock (`org.frifra.vibedock`) and PlcDock (`org.frifra.plcdock`) are two independent projects with **one design
language**. The administration pages (portal) and the PDF manual look like the same family. Only the accent colors and the
product icon belong to one product. This file is kept identical in both repositories; change it in both.

## What differs (and only this)

| | VibeDock | PlcDock |
|---|---|---|
| Accent (light / dark) | violet `#5b4bff` / `#a59aff` | blue `#1b66d1` / `#6ea8ff` |
| Second color (highlight) | lime `#c8ff4a` | amber `#ffb81c` |
| Header motif | rings (also lower left of the page) | square pulse lines (also lower left of the page) |
| Product icon, name, subtitle | VibeDock, "Administration" | PlcDock, "Gateway" |

Everything else is the same in both: measures, fonts, components, behavior.

## Where it is defined

- Portal: VibeDock `vibedock-server/src/main/resources/static/app.css`, PlcDock `src/main/resources/static/css/shared.css`
  (page specific parts in the other files of that folder).
- Fonts: Space Grotesk (headings), Inter (text), JetBrains Mono (values), SIL OFL 1.1. Copies in `static/fonts` of each
  application and in `third-party/fonts` for the manual; licenses in the license inventory of both.
- PDF manual: `docs/manual/style-html` (`theme.css` has the colors, `manual.css` the layout, the same in both).

## The rules of the design

- **Header:** dark band with the accent-to-highlight line at the bottom edge, the cover motif of the manual (dot raster and
  rings / pulse lines, fading toward the left) and light text on the dark surface. The logo is the product icon, unchanged.
- **Page:** dot raster behind the page (24 px grid, same origin as the header), strongest at the left, gone toward the right;
  the cover motif again in the lower left corner. The raster must be drawn behind the page, so the background color sits on
  `html`, not on `body` (PlcDock), or on `body` without a covering element (VibeDock).
- **Page heading:** title in Space Grotesk 28 px bold, one subtitle line (13.5 px) with the short accent line in front.
- **Cards:** radius 16, layered shadow, an icon tile (32 px, accent on soft accent) in front of a normal 15 px title. Every
  card has its icon.
- **Sub navigation (tabs):** active tab in accent color, bold, with underline and the light shadow below it.
- **Status:** badges and lamps with glow; running ones breathe slowly (not with `prefers-reduced-motion`).
- **Buttons and fields:** radius 8, white field background; the primary button is flat in the accent color.
- **Messages:** boxes with soft background (green notice, red error, amber warning), the same wording in both products where
  the situation is the same (for example the sign-in messages).
- **Dialogs:** radius 16, the lifted shadow, dimmed and blurred backdrop.
- **Login:** card with the accent-to-highlight line on top, product icon, name and subtitle in capitals, language and theme
  switch below.
- **Footer:** version on the left, README, manual and "Licenses & notices" on the right. README and manual open inside the
  application (the PDF in a new tab).
- **Swagger UI** (PlcDock REST API page) keeps its own layout inside the common header and footer.

## Repository structure and README (the same in both)

- **Root:** only what GitHub and the tools expect: `README.md` (PlcDock also `README.de.md`), `LICENSE`, `SECURITY.md`,
  `CHANGELOG.md`, `AGENTS.md`, the notices (`THIRD_PARTY_NOTICES.md` / `NOTICE`, PlcDock also `TRADEMARKS.md` and
  `CONTRIBUTING.md`) and the build files.
- **`docs/`:** `manual/` (user manual and its layout), `reference/` (formats, protocols, interfaces, evidence),
  `design/` (design notes and studies), `development/` (building, testing, releasing), `DESIGN.md`, `DOCKERHUB.md`, `logo.svg`
  and the README banner.
- **The README is the entry page**, not a second manual: what the product is, features, quick start, safety notes, the
  layout of the repository and the links. Everything else (operation, settings, logs, access protection) is in the user
  manual, so that each fact is kept up to date in one place.
- **Banner:** `docs/banner.svg` is drawn by `docs/make-banner.py` (the same file in both repositories; the product
  comes from the name of the folder; needs `fonttools` and `brotli`): header band, cover motif with dot raster fading
  toward the left, the line at the bottom edge, product icon from `docs/logo.svg`, the name with its first part in the
  accent color, a thin line and the subtitle in capitals, as in the header of the application. Texts are paths of the
  fonts in `third-party/fonts`. Make it again after a change of colors, motif, name or tagline, and commit the SVG.
  The README viewer of the application leaves the banner out (the header shows the brand).
- **Link bar under the banner:** three groups separated by `│`: language or repository, documentation, project documents.
- **Chapter opener pages of the manual:** a chapter with three or more sections gets an opener page with the first
  sentence of its first paragraph (or the whole paragraph when it is short). A chapter that should show a particular
  text starts with one short sentence.

## Keeping them equal

After every change to the design, the manual layout or the shared fonts in one project, check whether it applies to the other
and apply it there or state why not (see `AGENTS.md`). Screens are checked in light and dark.

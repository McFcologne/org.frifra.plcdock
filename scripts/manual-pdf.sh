#!/bin/sh
# Makes the PDF of the user manual and reference in the HTML design of docs/manual/style-html: pandoc 3 makes HTML, Chromium
# prints it with Paged.js (tools/docs/manual-pdf.mjs, fonts in third-party/fonts).
# The book is docs/manual/MANUAL.md, then the REST API reference (docs/manual/API-INTRO.md and the calls generated from
# src/main/resources/static/openapi.yaml by tools/docs/api-reference.mjs, needs node and the npm packages of tools/docs),
# then docs/reference/PROTOCOL.md (the EASY serial protocol) and docs/reference/E60-FORMAT.md (the easySoft project file format), and at the end the third-party components of the build
# (scripts/license-appendix.mjs: target/legal/MAVEN-THIRD-PARTY.txt, LICENSE_REPORT and LICENSE_INVENTORY override). The Docker build runs it in its own stage; scripts/docs.sh runs it after the pictures with DOCS_PDF set.
#   scripts/manual-pdf.sh <output.pdf>
# PLCDOCK_VERSION overrides the version taken from pom.xml; DOCS_COMMIT and DOCS_STAMP (commit time, seconds) make the
# file reproducible and are optional.
set -eu
cd "$(dirname "$0")/.."
out=${1:?output file}
manual=$(pwd)/docs/manual
reference=$(pwd)/docs/reference
version=${PLCDOCK_VERSION:-$(awk '/<\/parent>/ { parent = 1 } parent && /<version>/ { gsub(/.*<version>|<\/version>.*/, ""); print; exit }' pom.xml)}
commit=${DOCS_COMMIT:-$(git -c safe.directory='*' rev-parse HEAD 2>/dev/null || echo unknown)}
stamp=${DOCS_STAMP:-$(git -c safe.directory='*' show -s --format=%ct "$commit" 2>/dev/null || date +%s)}
built=$(date -u -d "@$stamp" +%Y-%m-%d 2>/dev/null || date -u -r "$stamp" +%Y-%m-%d)  # GNU or BSD date
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT INT TERM
mkdir -p "$(dirname "$out")"
# The lead-in before the first chapter is for the Markdown reader and is left out. The chapters on regenerating the manual and the license stay last, so the reference chapters go in front of them.
node tools/docs/api-reference.mjs src/main/resources/static/openapi.yaml > "$work/api.md"
{
    sed -n '/^## /,$p' "$manual/MANUAL.md" | sed '/^## Regenerating this manual/,$d'
    cat "$manual/API-INTRO.md"; echo; cat "$work/api.md"; echo
    sed 's/^#/##/' "$reference/PROTOCOL.md"; echo   # its title is a chapter here, its sections are sections
    # same for the E60 format notes; the link to the examples folder has no target in the PDF
    sed -e 's/^#/##/' -e 's|\[`examples/e60/`\](../../examples/e60/README.md)|`examples/e60/`|' "$reference/E60-FORMAT.md"; echo
    sed -n '/^## Regenerating this manual/,$p' "$manual/MANUAL.md"
    # the third-party components of this build, from the Maven report (and the image inventory, when given)
    node scripts/license-appendix.mjs "${LICENSE_REPORT:-target/legal/MAVEN-THIRD-PARTY.txt}" "${LICENSE_INVENTORY:-}"
} > "$work/book.md"
case "$out" in /*) ;; *) out=$(pwd)/$out ;; esac
# The build id names the file for the download (the application sends plcdock-manual-<id>.pdf): the version, g and the
# commit, and -snapshot when the sources have uncommitted changes. DOCS_STATE (set, empty or "snapshot") gives that for
# the Docker build, which has no working tree to look at.
state=${DOCS_STATE-$(git -c safe.directory='*' -c core.fileMode=false diff --quiet HEAD 2>/dev/null || echo snapshot)}
id="${version%-SNAPSHOT}-g$(echo "$commit" | cut -c1-7)${state:+-$state}"
printf '%s\n' "$id" > "${out%.pdf}.id"
node tools/docs/manual-pdf.mjs --in "$work/book.md" --out "$out" --version "$version" --build "$(echo "$commit" | cut -c1-7), $built" \
    --title "PlcDock Manual" --subtitle "Gateway, viewer and live monitor for EASY controllers"
echo "Manual in $out ($id)"

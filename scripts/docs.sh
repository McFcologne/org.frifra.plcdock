#!/bin/sh
# Rebuilds the pictures of the user manual (the Docker build does this itself, see the Dockerfile; this script is for local work) (docs/manual/images) from a demo server in mock mode with four simulated PLCs (easy800, MFD, easy700, easy400) and the
# synthetic example project of examples/e60. No private data is involved: the demo has its own temporary
# configuration directory. Needs Java 27, Maven, Node 20+ and a Chrome or Chromium (set CHROME to its path if it
# is not found).
#   scripts/docs.sh
#   DOCS_PDF=target/plcdock-manual.pdf scripts/docs.sh   also makes the PDF (scripts/manual-pdf.sh: pandoc 3 and Chromium, HTML design;
#                                                        the Docker build does this itself)
set -eu
cd "$(dirname "$0")/.."
PORT=18083
export BASE="http://127.0.0.1:$PORT" OUT="docs/manual/images" USER_NAME=admin PASSWORD=demo-password
mkdir -p "$OUT"
work=$(mktemp -d)
pids=""
cleanup() { for p in $pids; do kill "$p" 2>/dev/null || true; done; rm -rf "$work"; }
trap cleanup EXIT INT TERM

jar=$(ls target/plcdock-*.jar 2>/dev/null | grep -v original | head -1 || true)
if [ -z "$jar" ]; then
    mvn -B -q -DskipTests package -Drevision="${PLCDOCK_VERSION:-$(sh scripts/version.sh)}"
    jar=$(ls target/plcdock-*.jar | grep -v original | head -1)
fi

if [ -z "${CHROME:-}" ]; then
    for c in google-chrome chromium chromium-browser "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"; do
        if command -v "$c" >/dev/null 2>&1 || [ -x "$c" ]; then CHROME=$(command -v "$c" || echo "$c"); break; fi
    done
fi
export CHROME

mkdir -p "$work/config"
cp tools/docs/demo-settings.json "$work/config/plcdock-settings.json"
PLCDOCK_ADMIN_USER=$USER_NAME PLCDOCK_ADMIN_PASSWORD=$PASSWORD \
    java -Dplcdock.mock=true -Dplcdock.mock.devices=heizung=65,keller=2704,lager=701,werkstatt=3 -Dplcdock.mock.screens=heizung=temperature,keller=pump,lager=counter,werkstatt=fault -Dserver.port=$PORT -Dplcdock.config-dir="$work/config" -jar "$jar" >"$work/server.log" 2>&1 & pids="$pids $!"

for i in $(seq 1 60); do
    curl -fsS -o /dev/null "$BASE/login.html" 2>/dev/null && break
    sleep 1
done

(cd tools/docs && PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 npm install --no-audit --no-fund --silent)
node tools/docs/screenshots.mjs
if [ -n "${DOCS_PDF:-}" ]; then sh scripts/manual-pdf.sh "$DOCS_PDF"; fi
echo "Pictures are in $OUT. Write or update docs/manual/MANUAL.md and commit."

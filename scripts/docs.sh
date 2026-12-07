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
# The documentation task may be run directly or through IntelliJ's Shell configuration. On macOS,
# use the project's installed Java 27 even when IntelliJ supplies another JAVA_HOME; this only
# locates the JDK and does not alter any system setting.
if [ -x /usr/libexec/java_home ]; then
    java27=$(/usr/libexec/java_home -v 27 2>/dev/null || true)
    [ -z "$java27" ] || JAVA_HOME=$java27
fi
[ -z "${JAVA_HOME:-}" ] || export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
# IntelliJ bundles Maven but does not add it to shell-run configuration PATHs.
command -v mvn >/dev/null 2>&1 || for d in /opt/homebrew/bin /usr/local/bin /usr/local/opt/maven/bin "$HOME/.sdkman/candidates/maven/current/bin" \
    "/Applications/IntelliJ IDEA.app/Contents/plugins/maven-plugin/lib/maven3/bin"; do
    [ -x "$d/mvn" ] && PATH="$d:$PATH" && break
done
if [ -n "${DOCS_VERSION:-}" ]; then
    version=$DOCS_VERSION
elif [ -n "${PLCDOCK_VERSION:-}" ]; then
    version=$PLCDOCK_VERSION
elif changelog=$(sed -n -E 's/^## ([0-9]+\.[0-9]+\.[0-9]+)[[:space:]]*$/\1/p' CHANGELOG.md | head -n 1) && [ -n "$changelog" ]; then
    # The newest CHANGELOG section is the version being prepared, also before its tag exists.
    version=$changelog
else
    # The project's version script is the source of truth. Commit distance and hash are useful for
    # development artifacts but would make committed documentation pictures non-reproducible.
    version=$(sh scripts/version.sh | sed -E 's/-[0-9]+-g[0-9a-f]+//')
fi
printf 'Documentation version: %s\n' "$version"
PORT=18083
export BASE="http://127.0.0.1:$PORT" OUT="docs/manual/images" USER_NAME=admin PASSWORD=demo-password
mkdir -p "$OUT"
work=$(mktemp -d)
pids=""
cleanup() { for p in $pids; do kill "$p" 2>/dev/null || true; done; rm -rf "$work"; }
trap cleanup EXIT INT TERM

# Rebuild for the documentation version: an older local JAR would otherwise put its stale version
# into the footer even when the images are freshly generated. Use a private build directory so a
# running local PlcDock process can keep target/plcdock-server.jar open on macOS.
mvn -B -q -DskipTests package -Drevision="$version" -Dplcdock.buildName=plcdock-docs
jar=target/plcdock-docs.jar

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

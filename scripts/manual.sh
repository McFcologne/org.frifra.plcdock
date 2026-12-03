#!/bin/sh
# Makes only the manual (PDF and pictures) in Docker, without the image: the quick way to look at a change of
# docs/manual/MANUAL.md. The same build stages as the image; the layers are cached, so a second run takes about a minute
# (the first one installs Chromium). The result lands in target/manual/: plcdock-manual.pdf and images/.
#   scripts/manual.sh          builds, then opens the PDF on macOS
set -eu
cd "$(dirname "$0")/.."
# IDE run configurations start with a short PATH; Docker Desktop installs its CLI here.
PATH="$PATH:/usr/local/bin:/Applications/Docker.app/Contents/Resources/bin:$HOME/.docker/bin"
mkdir -p target/manual
docker buildx build --target manual-export --build-context git=.git --output type=local,dest=target/manual .
echo "target/manual/plcdock-manual.pdf"
if [ "$(uname)" = Darwin ]; then open target/manual/plcdock-manual.pdf; fi

#!/bin/sh
# Builds the PlcDock image for linux/amd64 and/or linux/arm64 and saves each as a file for another machine
# (Synology: Container Manager > Image > Import; elsewhere: docker load -i <file>).
#   scripts/image.sh              both platforms
#   scripts/image.sh amd64        only amd64 (Intel/AMD NAS), arm64 for ARM servers and Apple Silicon
# Each image is tagged plcdock:<arch> only (the version is in the file name), so an import shows one image and a
# container on plcdock:<arch> takes the new one. Building for the other platform runs the Maven build under
# emulation (Docker Desktop includes it), which takes longer. The image carries the manual: its pictures are taken
# again inside the build, its text is docs/manual/MANUAL.md as it is in this checkout. MANUAL=skip leaves it out:
#   MANUAL=skip scripts/image.sh amd64
# The files land in target/ as plcdock-<version>-<arch>.tar.
set -eu
cd "$(dirname "$0")/.."
# IDE run configurations start with a short PATH; Docker Desktop installs its CLI here.
PATH="$PATH:/usr/local/bin:/Applications/Docker.app/Contents/Resources/bin:$HOME/.docker/bin"
# Version from the Git tag (scripts/version.sh): 0.1.0 on a release, 0.1.0-3-g503ce5c three commits later, -dirty with uncommitted changes
version=$(sh scripts/version.sh)
mkdir -p target
for arch in ${*:-amd64 arm64}; do
    case "$arch" in amd64|arm64) ;; *) echo "Unknown platform: $arch (amd64 or arm64)" >&2; exit 1 ;; esac
    file="target/plcdock-$version-$arch.tar"
    # --load and docker save: the docker driver of Docker Desktop cannot write the file itself (type=docker exporter).
    docker buildx build --build-arg "MANUAL=${MANUAL:-full}" --platform "linux/$arch" --build-context git=.git -t "plcdock:$arch" --load .
    docker save -o "$file" "plcdock:$arch"
    echo "$file"
done

#!/bin/sh
set -eu
cd "$(dirname "$0")/.."

"${MVN_BIN:-mvn}" verify
npm --prefix e2e ci
npm --prefix e2e run install:browser -- "$@"
npm --prefix e2e test

#!/bin/bash
# Builds the zotero/reader fork's Android view ($READER: npm ci, pdf.js's `mobile` build,
# webpack's `android` config), then installs it as the reader module's assets with
# install-reader.sh. Runs inside the `reader-build` container (Node 22), which mounts this
# repository at /project and the fork at /reader: `docker compose run --rm reader-build`.
# Needs the network (npm, and the reader's webpack plugin fetches Zotero's locale files
# from GitHub).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
READER="${READER:?READER must name the reader fork checkout (the reader-build service sets /reader)}"

if [ ! -f "$READER/package.json" ] || [ ! -f "$READER/pdfjs/pdf.js/package.json" ]; then
	echo "No reader (or its pdf.js) at $READER: git submodule update --init --recursive there" >&2
	exit 1
fi

cd "$READER"
export NODE_OPTIONS=--openssl-legacy-provider
# pdf.js's dev dependencies would download a browser for its tests
export PUPPETEER_SKIP_DOWNLOAD=1

npm ci --no-audit --no-fund
PDFJS_CONFIG=mobile bash pdfjs/build
npx webpack --config-name android

"$HERE/install-reader.sh"

#!/bin/bash
# Installs the reader's built `android` view ($READER/build/android, from build-reader.sh)
# as the reader module's assets in readerhost/src/main/assets/reader/: drops source maps,
# minifies the scripts (upstream leaves the Android build unminified), prepends the
# polyfills (readerhost-compat.js beside this script, for the Tab S2's Chrome 119 WebView) and
# records the reader commit in reader-commit.txt. Runs in the `reader-build` container
# (needs the reader's node_modules for terser):
# docker compose run --rm reader-build readerhost/scripts/install-reader.sh
# $DEST installs elsewhere (it must end in /assets/reader: it is emptied first).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
READER="${READER:?READER must name the reader fork checkout (the reader-build service sets /reader)}"
DEST="${DEST:-$ROOT/readerhost/src/main/assets/reader}"
case "$DEST" in */assets/reader) ;; *) echo "DEST must end in /assets/reader (it is emptied first): $DEST" >&2; exit 1 ;; esac

if [ ! -f "$READER/build/android/view.html" ]; then
	echo "No reader build: run readerhost/scripts/build-reader.sh first" >&2
	exit 1
fi

cd "$READER"
rm -rf "$DEST"
mkdir -p "$DEST"
cp -r build/android/. "$DEST/"
find "$DEST" -name '*.map' -delete

# webpack's chunks are plain scripts; pdf.js's are ES modules
for f in "$DEST"/*.js; do
	npx terser "$f" --compress --mangle --output "$f.min" && mv "$f.min" "$f"
done
for f in "$DEST"/pdf/build/*.mjs "$DEST"/pdf/web/viewer.mjs; do
	npx terser "$f" --module --compress --mangle --output "$f.min" && mv "$f.min" "$f"
done

# Polyfills first, in every script that runs on its own (the page, the pdf.js iframe,
# its worker)
COMPAT="$HERE/readerhost-compat.js"
for f in "$DEST/view.js" "$DEST"/pdf/build/pdf.mjs "$DEST"/pdf/build/pdf.worker.mjs "$DEST"/pdf/web/viewer.mjs; do
	{ npx terser "$COMPAT" --compress --mangle; echo; cat "$f"; } > "$f.compat" && mv "$f.compat" "$f"
done

# What the assets were built from. reader-commit.txt is the reader fork's commit, with
# "-dirty" if its tree (submodules included) had changes: the apps' builds compare it with
# the commit it pins (readerhost/reader-pin.txt).
# build-info.txt adds the submodules (pdf.js is Jim's fork) and the polyfills' commit.
dirty() { [ -n "$(git -C "$1" status --porcelain --untracked-files=no 2>/dev/null)" ] && echo "-dirty" || true; }
echo "$(git -C "$READER" rev-parse HEAD)$(dirty "$READER")" > "$DEST/reader-commit.txt"
{
	echo "reader $(cat "$DEST/reader-commit.txt")"
	git -C "$READER" submodule status | awk '{ sub(/^[-+ U]/, ""); print $2, $1 }'
	echo "readerhost-compat.js $(git -C "$ROOT" log -1 --format=%H -- readerhost/scripts/readerhost-compat.js)$( [ -n "$(git -C "$ROOT" status --porcelain -- readerhost/scripts/readerhost-compat.js)" ] && echo -dirty)"
} > "$DEST/build-info.txt"
cat "$DEST/build-info.txt"
du -sh "$DEST"
echo "Reader installed in $DEST"

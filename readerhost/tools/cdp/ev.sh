#!/bin/sh
# ev.sh -e 'JS expression' | ev.sh 'JS prelude' FILE.js : evaluates in the reader page
# over DevTools. CDP=host:port of the adb container's forward (see README).
D=$(dirname "$0"); F=$(mktemp)
if [ "$1" = -e ]; then printf '%s' "$2" > "$F"; else { printf '%s\n' "$1"; cat "$2"; } > "$F"; fi
python3 -I "$D/cdp.py" "${CDP:?set CDP=host:9222}" eval "$F"; rm -f "$F"

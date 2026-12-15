#!/bin/sh
# hdrag.sh start|end PHRASE IDX PAGE : drags that touch-selection handle so the selection ends
# 1 px inside glyph PHRASE[IDX] on page index PAGE (after it for end, before it for start),
# then prints the native and reader selections. Needs CDP (see README) and readerhost-adb.
D=$(dirname "$0")
G=$("$D/ev.sh" "var PHRASE='$2',IDX=$3,PAGE=$4;" "$D/geo.js")
ARGS=$(python3 -I -c "
import json,sys; g=json.loads(sys.argv[1]); which=sys.argv[2]
h=[h for h in g['handles'] if h['which']==which][0]; gl=g['glyph']
tx = gl['right'][0]-1 if which=='end' else gl['left'][0]+1
dx = tx - h['target'][0]; dy = gl['center'][1] - h['target'][1]
cx,cy=h['center']; print(cx,cy,int(cx+dx),int(cy+dy))" "$G" "$1")
"$D/drag.sh" $ARGS

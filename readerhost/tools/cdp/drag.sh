#!/bin/bash
# drag.sh X1 Y1 X2 Y2 : slow drag in device px, then prints native vs reader selection
T=${CDP_TMP:-/tmp}; D=$(dirname "$0")
cmd="input motionevent DOWN $1 $2; sleep 0.3"
for i in 1 2 3 4 5 6 7 8; do
  x=$(( $1 + ($3 - $1) * i / 8 )); y=$(( $2 + ($4 - $2) * i / 8 ))
  cmd="$cmd; input motionevent MOVE $x $y; sleep 0.08"
done
cmd="$cmd; sleep 0.3; input motionevent UP $3 $4"
docker exec readerhost-adb adb -s ${SERIAL:-android-emulator-api34:5555} shell "$cmd"
sleep 1
$D/ev.sh -e "(()=>{let v=window._view._view;let w=v._iframeWindow;return JSON.stringify({native:w.getSelection().toString(),reader:v._selectionRanges.map(r=>r.text).join('|')})})()"

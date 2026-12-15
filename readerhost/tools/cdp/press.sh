#!/bin/bash
# press.sh LABEL X Y : clears the selection, long-presses at device px, prints the selection
T=${CDP_TMP:-/tmp}; D=$(dirname "$0")
$D/ev.sh -e "(()=>{window._view._view._nativeTextSelection.clear();return ''})()" >/dev/null
docker exec readerhost-adb adb -s ${SERIAL:-android-emulator-api34:5555} shell "input motionevent DOWN $2 $3; sleep 1.2; input motionevent UP $2 $3"
sleep 1
echo "$1 -> $($D/ev.sh -e "(()=>{let w=window._view._view._iframeWindow;return JSON.stringify(w.getSelection().toString())})()")"

# DevTools probes for the reader page (debug builds)

A debug build of Zoot Suit enables WebView debugging in the reader. Run from the parent
directory of this repository (the Docker tooling's). One long-lived adb container serves both adb and
the DevTools forward (never a second adb server on the same emulator):

```bash
docker compose run -d --name readerhost-adb build sh -c 'adb -a nodaemon server'   # -a: forwards bind 0.0.0.0
docker exec readerhost-adb adb connect android-emulator-api34:5555
docker exec readerhost-adb sh -c 'S=android-emulator-api34:5555; P=$(adb -s $S shell pidof se.jmwhite.zootsuit.debug);
  adb -s $S forward tcp:9222 localabstract:webview_devtools_remote_$P'
export CDP=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' readerhost-adb):9222
```

- `cdp.py HOST:PORT list|eval FILE.js` — stdlib-only CDP client (the build image has no Python).
- `ev.sh -e 'expr'` — evaluate in the reader page (`window._view._view` is the PDFView).
- `drift.js` — text layer (native selection) vs glyph boxes (highlight), per rendered page:
  per-character offset quantiles, by position in the span, worst spans on page 3.
- `press.sh LABEL X Y`, `drag.sh X1 Y1 X2 Y2` — long press / slow drag in device px via
  `input motionevent`, then print the native and reader selections.
- `geo.js` — device-px positions of the touch-selection handles (centre, tip, drag target)
  and of a glyph found by its text (`var PHRASE='suchasthe',IDX=0,PAGE=2;` prelude).
- `prof.py HOST:PORT SECONDS` — CPU profile of the main thread and the pdf.js worker (attach right after launch for a load); top functions by self time.
- `hdrag.sh start|end PHRASE IDX PAGE` — drags a handle so the selection ends at that glyph.

For a scripted long press at a glyph: `ev.sh` the prelude + `geo.js`, take `glyph.center`, then
`adb shell "input motionevent DOWN X Y; sleep 0.8; input motionevent UP X Y"`. Aim 1 px inside a
glyph's edge at small zoom: a letter can be 4 device px wide, and the caret goes by its halves.

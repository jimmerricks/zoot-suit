# riot: the built-in reader

Zotero's own reader ([zotero/reader](https://github.com/zotero/reader)) in a WebView,
with a native screen around it: PDFs, EPUBs and HTML snapshots, with Zotero's
annotations (highlight, underline, note; on PDFs also text, image, ink and eraser),
contents, search and appearance.

The module is named after Zoot Suit Riot, the separate reader app it began as (its
Kotlin was copied from Riot's `development` at `3a5b9c4`). Riot is retired since December
2026: this module is the only copy, and its build scripts and polyfills moved here
(`scripts/`). Its design notes up to then stay in Riot's repository (`docs/plan.md`).

- `ReaderActivity` is open and declares no activity of its own: the app's subclass
  (not exported) opens its attachments and keeps their annotations
  (`openStore`, a `KeptAnnotationStore`). content:// only, in debug builds too.
- Resources carry a `riot_` prefix (`resourcePrefix`): the app's own of the same name
  would otherwise replace them without a word.
- Framework only: no AndroidX, AppCompat or other libraries, so the module stays the
  reader's size.

## The reader's scripts

`src/main/assets/reader/` is built, not committed (the build refuses to run without
it): the `android` view of a zotero/reader fork (touch text selection, handles and
magnifier, insets for the bars), minified, with the polyfills in
`scripts/riot-compat.js` prepended for Chrome 119 (the Galaxy Tab S2's WebView). The fork
isn't published yet. With the Docker tooling the app is built with (its `reader-build`
service mounts this repository at `/project` and the fork at `/reader`):

```bash
docker compose run --rm reader-build                              # build the fork, then install
docker compose run --rm reader-build riot/scripts/install-reader.sh   # install only
```

`reader-commit.txt` in it names the fork's commit (with `-dirty` if its tree had changes),
`build-info.txt` the pdf.js and other submodule commits and the polyfills' commit.
`reader-pin.txt` (committed) names the fork commit this module expects: a release build
refuses assets of any other commit, a debug build warns. Moving the reader forward is a
commit of this file with the new commit. How the pieces fit, and what each one is
trusted with: [docs/reader-stack.md](../docs/reader-stack.md).

Also here:

- `scripts/icons.py NAME...`: the reader's 20 px toolbar icons as VectorDrawables
  (`riot_ic_NAME.xml`).
- `tools/cdp/`: DevTools probes for the reader page of a debug build on an emulator.
- `tools/compat/`: a Node check of a polyfill. `tools/chrome119/`: a headless Chrome 119
  check of the assets, written but never run.

## Licence

zotero/reader is AGPL-3.0, and so is this module. Zoot Suit is GPL-3.0; GPL-3.0 section 13
lets it be combined with AGPL-3.0 code, whose terms then apply to that part. pdf.js is
Apache-2.0, epub.js BSD-2-Clause.

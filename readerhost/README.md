# readerhost: the built-in reader

Zotero's own reader ([zotero/reader](https://github.com/zotero/reader)) in a WebView,
with a native screen around it: PDFs, EPUBs and HTML snapshots, with Zotero's
annotations (highlight, underline, note; on PDFs also text, image, ink and eraser),
contents, search and appearance.

The module hosts the reader: the page is Zotero's, the screen, bars, dialogs, annotation
storage and reading positions around it are this module's. Until December 2026 it was a
separate app; its build scripts and polyfills are here (`scripts/`).

- `ReaderActivity` is open and declares no activity of its own: the app's subclass
  (not exported) opens its attachments and keeps their annotations
  (`openStore`, a `KeptAnnotationStore`). content:// only, in debug builds too.
- Resources carry a `readerhost_` prefix (`resourcePrefix`): the app's own of the same name
  would otherwise replace them without a word.
- Framework only: no AndroidX, AppCompat or other libraries, so the module stays the
  reader's size.

## The reader's scripts

`src/main/assets/reader/` is built, not committed (the build refuses to run without
it): the `android` view of [jimmerricks/reader](https://github.com/jimmerricks/reader), a
zotero/reader fork (touch text selection, handles and magnifier, insets for the bars) whose
pdf.js is [jimmerricks/pdf.js](https://github.com/jimmerricks/pdf.js), minified, with the
polyfills in `scripts/readerhost-compat.js` prepended for Chrome 119 (the oldest WebView
it supports). To build it you need git, bash and Node.js 22; from beside this repository:

```bash
git clone --recurse-submodules https://github.com/jimmerricks/reader.git
git -C reader checkout "$(cat zoot-suit/readerhost/reader-pin.txt)"
git -C reader submodule update --init --recursive
READER="$PWD/reader" zoot-suit/readerhost/scripts/build-reader.sh   # build, then install here
```

`build-reader.sh` needs the network (npm, and Zotero's locale files from GitHub). Once the
reader is built, `install-reader.sh` alone installs it again.

`reader-commit.txt` in it names the fork's commit (with `-dirty` if its tree had changes),
`build-info.txt` the pdf.js and other submodule commits and the polyfills' commit.
`reader-pin.txt` (committed) names the fork commit this module expects: a release build
refuses assets of any other commit, a debug build warns. Moving the reader forward is a
commit of this file with the new commit. How the pieces fit, and what each one is
trusted with: [docs/reader-stack.md](../docs/reader-stack.md).

Also here:

- `scripts/icons.py NAME...`: the reader's 20 px toolbar icons as VectorDrawables
  (`readerhost_ic_NAME.xml`).
- `tools/cdp/`: DevTools probes for the reader page of a debug build on an emulator.
- `tools/compat/`: a Node check of a polyfill. `tools/chrome119/`: a headless Chrome 119
  check of the assets, written but never run.

## Licence

zotero/reader is AGPL-3.0, and so is this module. Zoot Suit is GPL-3.0; GPL-3.0 section 13
lets it be combined with AGPL-3.0 code, whose terms then apply to that part. pdf.js is
Apache-2.0, epub.js BSD-2-Clause.

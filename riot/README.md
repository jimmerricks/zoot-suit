# riot: the built-in reader

Zotero's own reader ([zotero/reader](https://github.com/zotero/reader)) in a WebView,
with the native screen around it from Zoot Suit Riot, the companion reader app: PDFs,
EPUBs and HTML snapshots, with Zotero's annotations (highlight, underline, note; on PDFs
also text, image, ink and eraser), contents, search and appearance.

The Kotlin here began as a copy of Riot's (its `development` at `3a5b9c4`) and is kept
in step with it: a fix to one goes into the other (last: Riot `71abc8d`, network loads
blocked). Apart from the package and the `riot_` resource names, these differ on purpose:

- `ReaderActivity` is open and declares no activity of its own: the app's subclass
  (not exported) opens its attachments and keeps their annotations
  (`openStore`, a `KeptAnnotationStore`). Riot's provider client (`ZootSuitStore`) and
  start screen are left out. content:// only, in debug builds too.
- Resources carry a `riot_` prefix (`resourcePrefix`): the app's own of the same name
  would otherwise replace them without a word.
- Framework only, as Riot: no AndroidX, AppCompat or other libraries.

## The reader's scripts

`src/main/assets/reader/` is built, not committed (the build refuses to run without
it). It is Riot's: the `android` view of a zotero/reader fork (touch text selection,
handles and magnifier, insets for the bars), minified, with Riot's polyfills for Chrome
119 (the Galaxy Tab S2's WebView) prepended. Riot and the fork aren't published yet.
With the Docker tooling both are built with, after `docker compose run --rm reader-build`
has built the fork:

```bash
docker compose run --rm -e DEST=/zoot-suit/riot/src/main/assets/reader reader-build scripts/install-reader.sh
```

`reader-commit.txt` in it names the fork's commit (with `-dirty` if its tree had changes),
`build-info.txt` the pdf.js and other submodule commits and the polyfills' commit.
`reader-pin.txt` (committed) names the fork commit this module expects: a release build
refuses assets of any other commit, a debug build warns. Moving the reader forward is a
commit of this file with the new commit. How the pieces fit, and what each one is
trusted with: [docs/reader-stack.md](../docs/reader-stack.md).

## Licence

zotero/reader is AGPL-3.0, and so is Riot. Zoot Suit is GPL-3.0; GPL-3.0 section 13
lets it be combined with AGPL-3.0 code, whose terms then apply to that part. pdf.js is
Apache-2.0, epub.js BSD-2-Clause.

# riot: the built-in reader

Zotero's own reader ([zotero/reader](https://github.com/zotero/reader)) in a WebView,
with the native screen around it from Zoot Suit Riot, the companion reader app: PDFs,
EPUBs and HTML snapshots, with Zotero's annotations (highlight, underline, note; on PDFs
also text, image, ink and eraser), contents, search and appearance.

The Kotlin here began as a copy of Riot's (its `development` at `3a5b9c4`), changed
where it lives in Zoot Suit rather than beside it:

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

`reader-commit.txt` in it names the fork's commit.

## Licence

zotero/reader is AGPL-3.0, and so is Riot. Zoot Suit is GPL-3.0; GPL-3.0 section 13
lets it be combined with AGPL-3.0 code, whose terms then apply to that part. pdf.js is
Apache-2.0, epub.js BSD-2-Clause.

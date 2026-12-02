# The reader stack: how the pieces fit

Zoot Suit's built-in reader is four projects deep. Each one is a fork or a copy kept by
this project, not a published library, so the seams between them are ours to keep
working and safe. This page names each seam, what crosses it, what checks it, and what
was found when the seams were reviewed (2026-12-02).

```
pdf.js fork ──(git submodule)──▶ reader fork ──(Docker build: webpack, terser,
                                                 polyfills)──▶ assets/reader/
assets/reader/ ──(copied into)──▶ riot module (Zoot Suit)  and  Zoot Suit Riot (app)
riot module ──(WebView: LocalContent + MessagePort)──▶ reader page
riot module ──(KeptAnnotationStore)──▶ ReaderAnnotations ──▶ Annotation table ──▶ sync
Zoot Suit Riot ──(AnnotationProvider, signature permission + token)──▶ Annotation table
```

## The projects

| Project | What it is | Where it comes from |
|---|---|---|
| pdf.js fork | Zotero's pdf.js with fixes picked from Mozilla's (broken PDFs, teardown, CPU, pinch) | Zotero's `5f95f712`, picks listed in the fork's notes. Never rebased on Mozilla: Mozilla needs Chrome 125, the oldest WebView we support is Chrome 119 |
| reader fork | zotero/reader with touch selection, handles, magnifier, memory release, content insets, Chromium < 128 zoom fix, resource-hint removal | zotero/reader `5581a8da` plus our commits; pdf.js is the submodule above |
| Zoot Suit Riot | The separate reader app; owner of the build scripts (`scripts/build-reader.sh`, `install-reader.sh`) and the polyfills (`scripts/riot-compat.js`) | Our app |
| `riot` module | Riot's Kotlin copied into Zoot Suit (package `com.mickstarify.zooforzotero.riot`), with hooks for the app's attachments | Riot `3a5b9c4`, kept in step since (see `riot/README.md`) |

None of the forks is published yet. Publishing the reader fork and the pdf.js fork, with
their sources, is a release requirement (AGPL-3.0, see the roadmap).

## Seam 1: pdf.js fork → reader fork

- **What crosses:** the pdf.js source, built by the reader's `pdfjs/build` (`mobile`
  config) into the reader's `pdf/` directory.
- **How it's pinned:** the reader fork's submodule gitlink. Its `.gitmodules` URL is
  relative (`../pdf.js`): it resolves against the reader fork's own location, so it
  works where the two sit side by side and must be changed when the reader fork is
  published.
- **The contract:** the reader sets pdf.js viewer options before the document loads
  (`pdf-view.js`): `isEvalSupported: false` (no generated font code), `enableScripting:
  false` (no PDF JavaScript), `enableXfa: false`, and, from Zoot Suit, `maxImageArea` →
  `canvasMaxAreaInBytes` (× 4 bytes per pixel; a pdf.js API option, so it reaches the
  worker's image decoder). The pdf.js tree has the FontMatrix validation
  (`lookupMatrix`) that fixed CVE-2024-4367; with eval off that path is closed twice.
- **Risk to watch:** a picked commit that calls a method this tree lacks. Neither the
  unit tests nor ESLint catch it; the fork's notes say how to check each pick.

## Seam 2: reader fork → assets (the build)

- **What crosses:** `build/android` of the reader, minified, source maps dropped, with
  Riot's polyfills (Chrome 119: the Galaxy Tab S2's WebView) prepended to every script
  that runs on its own (page, pdf.js iframe, pdf.js worker).
- **Where:** the same assets go into Riot (`app/src/main/assets/reader/`) and Zoot Suit
  (`riot/src/main/assets/reader/`), each by its own run of `install-reader.sh`. They are
  built, not committed.
- **Provenance (since 2026-12-02):** `install-reader.sh` writes beside the assets
  - `reader-commit.txt`: the reader fork commit, with `-dirty` if its tree (submodules
    included) had changes;
  - `build-info.txt`: that, the commit of each submodule (pdf.js, epub.js,
    structured-document-text) and the commit of `riot-compat.js`.
- **The pin (since 2026-12-02):** each app commits the reader commit it expects
  (Zoot Suit `riot/reader-pin.txt`, Riot `app/reader-pin.txt`). `preBuild` compares it
  with `reader-commit.txt`: a release build (any task with "release" in its name)
  fails on a mismatch, a debug build warns. Before this, an APK's reader was whatever
  was last installed into the assets, possibly from a different commit in each app, or
  from uncommitted changes. Moving the reader forward is now a one-line commit in each
  app. `./gradlew build` (no "release" in the task name) only warns; release with
  `assembleRelease`.
- **Not pinned:** npm dependencies are fixed by the reader's `package-lock.json`
  (`npm ci`); the Node version by the Docker image tag (`node:22-bookworm`, not a
  digest); Zotero's locale files are fetched from GitHub at build time.

## Seam 3: the riot module ↔ the reader page (WebView)

- **Origin:** everything is served by `LocalContent` from one made-up https origin
  (`appassets.androidplatform.net`): the reader under `/reader/`, the open document at
  `/document`. Every other request is answered 404 by `shouldInterceptRequest`. File and
  content access from the page are off; the page never navigates (links come out as
  `onOpenLink`, shown in a dialog, http/https/mailto only).
- **Network:** Riot has no INTERNET permission; Zoot Suit has it (it syncs). Since
  2026-12-02 the reader's WebView sets `blockNetworkLoads` in both, so the two behave
  alike. Intercepted responses are served before the block applies (checked on an
  emulator with a PDF, two snapshots and two EPUBs: a book's cover image, styles and
  later chapters load from the file).
- **Found in review:** a snapshot's `<link rel="preconnect">` opened a TCP connection to
  the hint's host from Zoot Suit (api34 emulator, WebView 113: an established
  connection in `/proc/net/tcp` from the app's uid). A preconnect or a DNS prefetch is
  not a request: neither the frame's Content Security Policy, nor
  `shouldInterceptRequest`, nor `blockNetworkLoads` sees it. Captured web pages often
  carry such hints (font and analytics hosts), so opening a snapshot could tell those
  hosts the device's address and when the page was read. **Fixed in the reader fork**
  (`78cbe940`): snapshots and EPUB sections lose their dns-prefetch, preconnect,
  prefetch, preload, modulepreload and prerender links before display. Checked after
  the fix: no connection, from a snapshot or from an EPUB chapter carrying the same
  hints.
- **Document frames:** snapshots and EPUB sections render in an iframe with
  `allow-scripts allow-same-origin` (needed for the dark mode, which evaluates code in
  the frame) and a CSP whose `script-src` is only `'unsafe-eval'`: the document's own
  scripts, inline or not, don't run. That CSP is what keeps a snapshot's code away from
  the reader page and its message port; it is set both as the iframe's `csp`
  attribute and as a `<meta>` in the document.
- **Messages:** the app hands the page a `MessagePort` once the page has loaded,
  posted to the reader origin only; the page takes the first port and ignores later
  ones. The app parses every message as JSON and acts only on known events; calls into
  the page pass strings base64-encoded or as JSON literals, never spliced as text.
- **No reflection:** there is no `@JavascriptInterface`, so R8 needs no keep rules for
  the bridge.

## Seam 4: the riot module ↔ Zoot Suit's database

- The app's `AttachmentReaderActivity` (not exported) opens an attachment's file by its
  content URI with the library and attachment key as extras; its annotations go
  through `ReaderAnnotations` into the Annotation table, one write thread, in order.
- `AnnotationStore.save` takes only ids that are Zotero keys (8 characters of Zotero's
  alphabet) and refuses an annotation stored under another attachment or library.
  `AnnotationItems.fromReader` copies a fixed set of fields; the parent item is always
  the attachment the screen was opened on, never what the page says.
- A group library's annotations open read-only, and nothing is written for them.
- Uploads are the sync's (`AnnotationUploader`): new ones with version 0 (create, never
  overwrite), changes as the properties changed, 412 → fetch, merge, retry once.

## Seam 5: Zoot Suit Riot ↔ Zoot Suit (AnnotationProvider)

- Exported, but every method goes through `call()`, which checks the signature-level
  permission `<applicationId>.permission.ANNOTATIONS` itself. Both apps declare it, so
  either can be installed first; a debug build pairs only with a debug build.
- Riot sends a random 128-bit token that Zoot Suit put in the opening intent; the
  provider answers for that attachment only. The token may reach other viewers (the
  chooser), but they can't call the provider.
- Pages of at most 200,000 characters of JSON each way (Binder's 1 MB limit). The
  contract has a version (1); Riot opens read-only when Zoot Suit reports a newer one.
- Another app that defines the same permission name first, with another key, makes
  Android refuse to install Zoot Suit (or Riot): a denial, not a leak.

## Efficiency across the seams

- The PDF is offered with `Accept-Ranges` when its provider gives a file: pdf.js reads
  the parts the first page needs first (a 70 MB PDF parsed in 0.25 s instead of 0.77 s
  on an emulator).
- Annotations go to the page once, in `createView`; later changes go one at a time. The
  provider reads a document's annotations once per open and pages through that copy.
- The reader releases memory when hidden (`trimMemory`, `setSuspended`) and caps PDF
  images at 16 MP below 4 GB of RAM.
- Each APK carries its own 11 MB copy of the assets; that is the price of two apps.

## Left open (from the 2026-12-02 review)

- One annotation larger than a provider page (an ink annotation of more than 200,000
  characters of JSON) is still sent as one page; at about 500,000 characters it would
  pass Binder's limit. Not seen in practice; Zotero's own limits on annotation size
  are unchecked here.
- An annotation Zotero refuses for good (a 400) stays waiting and is tried again at
  every sync; it is never dropped, so nothing is lost, but the error repeats.
- Snapshot and EPUB tops are still under the reader's bars (PDFs have content insets).
- Riot's `reader` submodule still points at upstream zotero/reader `5581a8da`, while
  its builds use the reader fork; the pin above is what counts.

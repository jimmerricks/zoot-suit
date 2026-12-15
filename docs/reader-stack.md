# The reader stack: how the pieces fit

Zoot Suit's built-in reader is three projects deep. Each one is a fork kept by this
project, not a published library, so the seams between them are ours to keep working
and safe. This page names each seam, what crosses it, what checks it, and what was found
when the seams were reviewed (2026-12-02).

```
pdf.js fork ──(git submodule)──▶ reader fork ──(Docker build: webpack, terser,
                                                 polyfills)──▶ readerhost/src/main/assets/reader/
readerhost module ──(WebView: LocalContent + MessagePort)──▶ reader page
readerhost module ──(KeptAnnotationStore)──▶ ReaderAnnotations ──▶ Annotation table ──▶ sync
readerhost module ──(PositionStore)──▶ AttachmentPositions ──▶ ReadingPosition table ⇄ Zotero's lastPageIndex settings
```

Until December 2026 the reader was also a separate app, which read and wrote the
annotations through a content provider here. That app is retired: its Kotlin lives on as
the `readerhost` module, its build scripts and polyfills in `readerhost/scripts/`, and the
provider is gone.

## The projects

| Project | What it is | Where it comes from |
|---|---|---|
| pdf.js fork | Zotero's pdf.js with fixes picked from Mozilla's (broken PDFs, teardown, CPU, pinch) | Zotero's `5f95f712`, picks listed in the fork's notes. Never rebased on Mozilla: Mozilla needs Chrome 125, the oldest WebView we support is Chrome 119 |
| reader fork | zotero/reader with touch selection, handles, magnifier, memory release, content insets, Chromium < 128 zoom fix, resource-hint removal | zotero/reader `5581a8da` plus our commits; pdf.js is the submodule above |
| `readerhost` module | The reader's native screen (package `com.mickstarify.zooforzotero.readerhost`), with hooks for the app's attachments; the build scripts (`readerhost/scripts/build-reader.sh`, `install-reader.sh`) and the polyfills (`readerhost/scripts/readerhost-compat.js`) | Copied from the separate reader app in December 2026; this is the only copy now |

The reader fork is [jimmerricks/reader](https://github.com/jimmerricks/reader) and the
pdf.js fork [jimmerricks/pdf.js](https://github.com/jimmerricks/pdf.js), branch
`development` in both.

## Seam 1: pdf.js fork → reader fork

- **What crosses:** the pdf.js source, built by the reader's `pdfjs/build` (`mobile`
  config) into the reader's `pdf/` directory.
- **How it's pinned:** the reader fork's submodule gitlink. Its `.gitmodules` URL is
  relative (`../pdf.js`): it resolves against the reader fork's own location, so on
  GitHub `jimmerricks/reader` finds `jimmerricks/pdf.js`, and locally the two sit side by
  side.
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
  the polyfills (Chrome 119: the Galaxy Tab S2's WebView) prepended to every script
  that runs on its own (page, pdf.js iframe, pdf.js worker).
- **Where:** `readerhost/src/main/assets/reader/`, by `readerhost/scripts/install-reader.sh` (which
  `build-reader.sh` runs after building). Built, not committed.
- **Provenance (since 2026-12-02):** `install-reader.sh` writes beside the assets
  - `reader-commit.txt`: the reader fork commit, with `-dirty` if its tree (submodules
    included) had changes;
  - `build-info.txt`: that, the commit of each submodule (pdf.js, epub.js,
    structured-document-text) and the commit of `readerhost-compat.js`.
- **The pin (since 2026-12-02):** `readerhost/reader-pin.txt` names the reader commit the
  app expects. `preBuild` compares it with `reader-commit.txt`: a release build (any
  task with "release" in its name) fails on a mismatch, a debug build warns. Before
  this, an APK's reader was whatever was last installed into the assets, possibly from
  uncommitted changes. Moving the reader forward is a one-line commit of the pin.
  `./gradlew build` (no "release" in the task name) only warns; release with
  `assembleRelease`.
- **Not pinned:** npm dependencies are fixed by the reader's `package-lock.json`
  (`npm ci`); the Node version by the Docker image tag (`node:22-bookworm`, not a
  digest); Zotero's locale files are fetched from GitHub at build time.

## Seam 3: the readerhost module ↔ the reader page (WebView)

- **Origin:** everything is served by `LocalContent` from one made-up https origin
  (`appassets.androidplatform.net`): the reader under `/reader/`, the open document at
  `/document`. Every other request is answered 404 by `shouldInterceptRequest`. File and
  content access from the page are off; the page never navigates (links come out as
  `onOpenLink`, shown in a dialog, http/https/mailto only).
- **Network:** Zoot Suit has the INTERNET permission (it syncs); since 2026-12-02 the
  reader's WebView sets `blockNetworkLoads`, so a document can't load from the network
  as it couldn't in the separate app, which had no permission. Intercepted responses are served before the block applies (checked on an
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

## Seam 4: the readerhost module ↔ Zoot Suit's database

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

- The reader's questions (open a link, go to page, a PDF's password) go through
  `ReaderDialogs`: the module's own `Framework` (Android's AlertDialog) when it stands
  alone, the app's `AppReaderDialogs` when hosted, laid out like the library's dialogs
  and themed light or dark by the document's look. The module depends only on the
  Kotlin standard library, so the app's dialog code stays on the app's side.

## Seam 5: reading positions ↔ Zotero's settings

- **What crosses:** one value per attachment, the part of the reader's view state Zotero
  syncs (`readerhost/ReadingPosition`): a PDF's page index, an EPUB's shortened CFI, a
  snapshot's scroll percentage. Zotero keeps it as the user's setting
  `lastPageIndex_u_KEY` (My Library) or `lastPageIndex_g<group>_KEY` (a group's: still
  the user's own setting, so read-only groups share positions too). The full view state
  (scroll inside a page, zoom) stays on the device.
- **Writes** are one setting at a time (`PUT /users/<id>/settings/<name>`) with
  `If-Unmodified-Since-Version` set to that setting's own version, so a place another
  device set is never overwritten unseen: a 412 makes Zotero's the one kept. Checked on
  the scratch account (2026-12-11): a missing header is refused (428), strings and
  decimals are accepted.
- **Reads:** `GET /users/<id>/settings?since=N` beside each complete sync (only what
  changed), and the one setting as a document opens (5 s timeout; the reader waits at
  most a second).
- **The page from a PDF's state:** with the bars' inset at the top, the view state's
  `pageIndex` is the page before the one shown; the position is the view stats' page
  instead (found on the emulator: each open would have moved the shared place back a
  page).
- **Trust:** a value from Zotero only places the reader (`moved`, `navigate` by page
  index or CFI); one of the wrong kind for the type is ignored.

## Efficiency across the seams

- The PDF is offered with `Accept-Ranges` when its provider gives a file: pdf.js reads
  the parts the first page needs first (a 70 MB PDF parsed in 0.25 s instead of 0.77 s
  on an emulator).
- Annotations go to the page once, in `createView`; later changes go one at a time.
- The reader releases memory when hidden (`trimMemory`, `setSuspended`) and caps PDF
  images at 16 MP below 4 GB of RAM.
- The assets are 11 MB of the APK.

## Left open (from the 2026-12-02 review)

- An annotation Zotero refuses for good (a 400) stays waiting and is tried again at
  every sync; it is never dropped, so nothing is lost, but the error repeats.
- Snapshot and EPUB tops are still under the reader's bars (PDFs have content insets).

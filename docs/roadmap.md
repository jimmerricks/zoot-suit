# Roadmap

What is planned or open for Zoot Suit, roughly in order. Bugs and requests go to
[GitHub issues](https://github.com/jimmerricks/zoot-suit/issues); this page covers the
larger work behind them.

## Before 1.0

- **Sign-in with a Zotero account (OAuth), tested to the end.** Requesting a token and
  Zotero's login page work on Android 7.0; authorising and receiving the access token
  have not been tested on a device yet. Signing in with an API key is tested.
- **Android 15 and 16.** The app targets Android 16 (API 36). The library, search,
  filter, sort and sync have been checked on an Android 16 emulator; predictive Back,
  edge-to-edge display, rotation, the item view and attachments still need a
  systematic pass. Android 15 is untested.
- **Editing an item's fields.** The item screen has room for it: a tap on a field could
  edit it in place, recorded as the tags are (the edit kind exists; conflicts would need
  a way to choose).
- **Tablet layouts.** Only the item screen adapts to a wide screen (labels beside their
  values, wider margins). The sidebar overlays the list, and a wide screen could show the
  list and the item screen side by side (the item screen is a fragment over the list, so
  it can move into a second pane).
- **Testing on real devices.** Most testing is on emulators (Android 7.0, 14 and 16);
  on a real device, so far a tablet running Android 7.0.

- **The built-in reader.** Zotero's reader has been tested mostly on emulators (it needs
  WebView 113 or newer to run; the Tab S2's is 119). Documents from other apps don't
  open in it.

## Open work

Smaller items, none blocking a release:

- **Not yet tested:** a WebDAV server that redirects to another host, port or scheme
  (the login now goes only to the address set up, so such a server needs its final
  address entered); opening a linked file;
  leaving a group library (its items are now removed from the device); tag colours
  and kept searches in group libraries; Android 15.
- **Size:** the release APK is about 6.3 MB, most of it the reader's scripts. Keeping only the classes Gson, Room and
  Hilt reach by reflection, instead of all of the app's own, would save a few hundred
  KB more; for now the R8 rules keep all of them, so changes don't need new rules.
- **Code:** RxJava is being replaced by coroutines part by part (the sync is done, see
  Architecture); the library screen's dialogs
  and navigation still go presenter to view rather than through the ViewModel; the
  library list's derived maps are rebuilt just after a new list is published, so they
  can briefly disagree with it; lint reports about 150 warnings (mostly hardcoded text).
  Sign-in uses signpost's Apache HTTP module, which needs Android's legacy Apache
  library; signpost's own HttpURLConnection provider (or OAuth 1.0a on OkHttp) would drop
  both. The Zotero File Storage upload chain (`ZoteroAPI.updateAttachment`) relies on an
  Observer throwing inside a Completable, and the database still allows main-thread
  queries (`allowMainThreadQueries`), which hides any left on the main thread.
  `ZoteroAPI` still pages items (several pages at once), collections and the trash
  (one after another) with their own loops. The list keeps two fallbacks for libraries
  from before database 14: sorting in Kotlin until an item has its stored sort keys,
  and an in-memory search index until it has its search text (`RoomItemSource`); each
  library fills both in when it opens, so they can go a release or two after 0.5.x, as
  can the old App storage path below. Most of the library's text is still in the code
  rather than in string resources (the reader's is in resources).
- **Reader navigation:** Back and Forward are buttons over the page that show with the
  bars (in fullscreen a tap brings both); Android's Back still leaves the reader. A search result isn't a place in the reader's history, so
  Back doesn't return from one.
- **Reader search in EPUBs:** in paginated layout a result in a page's first lines is
  under the bar while it shows (the page can't scroll; a top margin the bars' height
  would fix it, at a few lines less per page). In scrolled layout the search doesn't move
  to a result in another chapter (seen on an emulator, WebView 113).
- **Reading positions:** checked on an emulator only. Not yet seen there: a newer place
  arriving after the file is already shown (the page moves, with a message), a write
  refused because another device moved it meanwhile, a group library's positions.
  Positions Zotero deletes (with an attachment deleted there) aren't fetched; the
  attachment's own deletion removes them here. An EPUB whose file changed keeps its old
  place, as in Zotero desktop.
- **Background sync:** a sync, once started, finishes with the app away (a foreground
  service under a notification), but it is still started only by the app: at its start,
  by the sync button or a pull. Syncing on a schedule with the app closed would need the
  sync to run without the library screen (it reports to it as it goes). A sync has no
  Stop in its notification. Android 15 and later give such services six hours a day;
  past that a sync goes on as plain work, which Android may cut off (an item download
  resumes at the next start).
- **Android conventions, after the normalisation round:** Settings' list choices need Apply, where Android applies a tap at once. The
  reader's list and picker dialogs (contents,
  annotations, colours, appearance) keep Android's button bar, as the library's list
  pickers do. Snackbars offer Undo for one tag and for a note; bulk tag and collection
  changes have none.
- **Storage:** the file provider still shares the pre-0.5.0 App storage folder (the
  app's external cache) so files not yet moved open; it can go once no installs older
  than 0.5.0 are around.
- **Library screen:** it is `singleTask` since 0.5.0 (was `singleInstance`, which left
  Settings in a task of its own). Opening a PDF in an external viewer and coming back
  needs a test on a device.

## Known limitations

- Edits to attachments in group libraries are not uploaded (as in Zoo for Zotero).
  Group libraries are requested read-only.
- No adding items; use Zotero itself.
- Of an item's metadata, only tags and collections (one item or many) can be edited,
  and only in My Library. Edits are kept as operations and
  replayed onto Zotero's copy at sync, 50 items to a request, so editing other fields
  can reuse the same path; it needs an editor and a way to settle a field changed both
  here and elsewhere (detected, not yet shown).
- Notes are edited as plain text, and only notes of plain paragraphs: a note with
  formatting is edited in Zotero.
- The Zotero File Storage upload path has had less testing than WebDAV (uploads and a
  conflict were tested against a test account).

## Architecture

The app is a hybrid of upstream's code and newer layers:

| Area | Now |
|---|---|
| Language, build | Kotlin 2.1, KSP (Room, Hilt), JDK 17+ |
| Reactive | Coroutines for the sync (`SyncManager`, `LibrarySync`, uploads) and in `domain/` and the newer screens; RxJava 3 still in `ZoteroAPI`, Room's queries, downloads and parts of the library screen |
| UI | Views and Fragments (Material Components) throughout; the sign-in screens moved off Jetpack Compose after 0.4.3, which took 1.3 MB of the app |
| Database | Room 2.7 |
| Tests | JUnit 5 (with JUnit 4 via Vintage), Turbine, mockito-kotlin |

The library screen used to run on a ~1,800-line `LibraryActivityModel` behind an MVP
presenter. That class is gone: `LibraryViewModel` holds the screen's state and
logic and outlives the activity, and `LibraryComponents` wires the parts that do the
work, each on its own: `OpenLibrary` (which library is open, the Back stack),
`LibraryLists`, `LibrarySync`, `LibraryAttachments` (with `AttachmentUploader` and
`EditedAttachments`), `LibraryItemEdits`, `LibraryDeviceState` and `LibraryGroups`.
The list's selection is an `ItemSelection` of keys in `LibraryListViewModel`; bulk
downloads run in a WorkManager worker (`ZoteroStorage/Downloads/`) from a queue kept in
files (the list, and a small progress file beside it), so they outlive the screen and
the process.

Planned, one small, behaviour-preserving step at a time, each checked on a device:

1. **RxJava → coroutines**, part by part. Done: the sync. `SyncManager` runs a sync as
   one coroutine (this device's changes first, then items, collections and trash at
   once, then annotations and deletions), owns its status and queue, and is given the
   changes to send (`SyncUpload`); `LibrarySync`, the attachment uploads and an
   attachment's own sync followed. `ZoteroAPI` and Room still return Rx types, awaited
   through `kotlinx-coroutines-rx3`.
   Next, only as code is touched for other reasons: downloads, opening attachments,
   item edits, groups. Removing RxJava altogether means moving `ZoteroAPI` to
   Retrofit's suspend functions; it would drop four dependencies and the bridge, but
   not size: R8 keeps about 60 KB of RxJava in the release build (December 2026, of
   2.7 MB of code), so the case for it is one way of writing asynchronous code, not
   space.
2. **Smaller updates:** Retrofit 2.9 → 2.11; an OkHttp-based OAuth flow to replace
   `oauth.signpost` and its Apache HttpComponents dependency.

Deferred for now: removing `allowMainThreadQueries()` from Room (needs every
blocking query off the main thread first). Release builds are shrunk with R8, keeping
all of the app's own classes (`proguard-rules.pro`).

## Constraints

- **minSdk 24 (Android 7.0).** New platform APIs must be available on API 24 or
  guarded.
- **Zotero Web API v3** compatibility (`Zotero-API-Version: 3`).

## Ideas, not planned

- **The trash, both ways:** only notes can be moved to the trash from the app. The
  selection could move items there too (the edit exists, MOVE_TO_TRASH), and the Trash
  view could restore them (the same edit the other way).
- **Undo for bulk edits:** a tag or collection change on a selection could be undone from
  its message, as one tag's removal is.

For the library screen's search, filter and sort:

- A chip bar under the toolbar while a search or filter is active, each chip
  clearable on its own, replacing the subtitle.
- A "whole library" option in search (it currently narrows the list on screen).
- Back clearing an active search first.

Large libraries: the list, sort and search run in the database (0.2.0); a first sync
fetches four pages at once and opens the library before attachments and notes (0.2.1). Left:
the edit check at each start still looks at every downloaded file once (about 1 ms
each); paging the startup query by key would keep each result within one cursor
window; a snapshot of the loaded library would make the start faster still.

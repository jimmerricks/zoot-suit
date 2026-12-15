# Differences from Zoo for Zotero

Zoot Suit is a modified version of [Zoo for Zotero](https://github.com/mickstar/Zoo-For-Zotero),
forked at v4.0.0. The main differences:

| | Zoo for Zotero 4.0.0 | Zoot Suit |
|---|---|---|
| Minimum Android | 8.0 | 7.0 |
| Reading and annotating | In another app | Zotero's own reader, built in: PDFs, EPUBs and web snapshots with Zotero's annotations; yours go up at the next sync. Files open where you last read them, on any device. Other apps still possible (Settings → Reader) |
| Editing PDFs in other apps | Prompt after each viewer session, one file at a time | Any number of files; uploaded at the next sync |
| Edit detection | Files opened through the app | Every downloaded file |
| Opening a file | Uses the version from the last library sync | Opens the copy on the device at once, then offers Zotero's newer version if there is one; an edited copy it would replace is kept |
| Upload | Overwrites the server copy | Checks for a newer server version first |
| Search | Every field, on each keystroke | Chosen fields (title, creators, year by default), indexed; runs on Search |
| Filtering | One tag at a time | Several tags plus attachment and edit filters |
| Tags | Read only | Add and remove, offline too, on one item or a selection; uploaded at the next sync |
| Collections | Read only | Change an item's or a selection's collections, offline too |
| Notes | Added, edited and deleted (for good) online only, at once | Added, edited and moved to the trash offline too, with Undo; uploaded at the next sync |
| An item | A dialog | A screen: Zotero's field order, tags as chips, citation key; which sections show, and their order, in Settings |
| Large libraries | Whole library held in memory | List, sort and search read from the database |
| Sidebar | Top-level collections; groups in a flat list | Collection tree; groups with their own collections; Settings at its foot |
| Syncing | Sync in the menu; a spinner over the list | A sync button always in the toolbar (or pull the list down); it shows edits waiting (with a dot) and turns while a sync runs. A sync runs in the background under a notification, so it finishes with the app away or the screen off |
| Rotation and restart | Reloads the library; restarts in My Library | Keeps your place |
| Theme | Follows the system | Settings → Theme: auto, light or dark (dark on Android 7–9 too) |
| List rows | Type icon, title, first creator | Settings → Appearance: compact rows, year and publication after the creator, type icons on or off, and Zotero's coloured and emoji tags at the start of the second line |
| Adding items | Zotero Save, ISBN scanner, share target | Removed |
| Downloading many attachments | Attachment Manager: the whole library, while the screen stays open | Manage attachments: the PDFs, snapshots or other files of the items selected or listed, in the background under a notification with Stop; resumes after interruptions |
| Sharing an item | Share button in the item view | Removed |
| Signing out | Clear the app's data | Settings → Sign out, which first lists the edits not synced yet |

The commit history lists every change.

<p align="center"><img src="docs/images/icon.svg" width="96" alt=""></p>

<h1 align="center">Zoot Suit</h1>

<p align="center">An Android app for your Zotero library</p>

<p align="center">
  <a href="docs/changelog.md"><b>What's new</b></a> ·
  <a href="docs/gallery.md"><b>Gallery</b></a> ·
  <a href="https://github.com/jimmerricks/zoot-suit/releases"><b>Download</b></a>
</p>

Zoot Suit keeps your Zotero library on your phone or tablet. Browse and search it, read
and annotate your PDFs, EPUBs and web snapshots, and add notes and tags, with or without a
connection. What you change goes back to Zotero at the next sync. Files come from Zotero
Storage or your own WebDAV server.

## Features

- **Your whole library, offline.** My Library, group libraries and the full collection
  tree, kept on the device. Search, filter by tag or attachment, and sort, with or
  without a connection.
- **Zotero's reader, built in.** PDFs, EPUBs and web snapshots open in the reader Zotero
  itself uses. Highlight, underline, and add notes, text and drawings, beside the
  annotations you made in Zotero.
- **Pick up where you left off.** A file opens at the place you last read it, on this
  device or any other that syncs with Zotero.
- **Edit on the go.** Add and edit notes, tags and collections, even with no connection.
- **It all goes back to Zotero.** Annotations, notes, tags and edited files go up at the
  next sync, without overwriting changes made elsewhere.
- **Your files, your storage.** Zotero Storage or your own WebDAV server. Download or
  remove the files of many items at once, in the background.
- **Built for big libraries.** Tested with 18,000 items: a fast first sync that runs in
  the background, with the app away or the screen off, and carries on where it stopped
  if interrupted.
- **Made for phones and tablets.** Android 7 and later, light and dark themes, and a list
  you can set up: compact rows, year and journal, Zotero's coloured and emoji tags.

## Known limitations

- No adding items or editing their fields (other than tags and collections): use Zotero.
- Edits in group libraries are not uploaded; their annotations are shown read-only.
- Tested on Android 7.0 and 14 with WebDAV; Zotero Storage works but has had less testing.

## Install

1. Download the APK from [Releases](https://github.com/jimmerricks/zoot-suit/releases).
2. Check it (optional): its SHA-256 is listed with each release, and every release is
   signed with the same certificate:
   ```
   SHA-256: FA:92:B9:89:83:CB:8A:21:78:32:FA:8E:3B:E5:D3:E2:25:75:41:5F:67:29:93:91:91:60:36:A4:04:AC:D5:36
   ```
   `apksigner verify --print-certs zoot-suit-*.apk` shows the certificate of a
   downloaded file.
3. Allow installs from your browser or file manager when Android asks, and open the APK.
4. Sign in with your Zotero account or an API key. If your files are on WebDAV, add the
   server in Settings → WebDAV.

A newer release installs over the old one and keeps your library and settings.

## Building

1. Build the reader's scripts first: they come from
   [jimmerricks/reader](https://github.com/jimmerricks/reader) and are not in this
   repository. The steps are in [readerhost/README.md](readerhost/README.md); the app's
   build stops without them.
2. Copy `apikeys.properties.example` to `apikeys.properties` and add a Zotero OAuth
   key and secret from [zotero.org/oauth/apps](https://www.zotero.org/oauth/apps).
   Without them, sign-in works with an API key only.
3. `./gradlew assembleDebug` builds `se.jmwhite.zootsuit.debug`, which installs beside the
   release app.
4. `./gradlew assembleRelease` signs with the keystore named in `keystore.properties`
   (or in the file `$KEYSTORE_PROPERTIES` points to): keys `storeFile`,
   `storePassword`, `keyAlias`, `keyPassword`. Without it the APK is unsigned.

Requires JDK 17 or newer. Planned work is in [docs/roadmap.md](docs/roadmap.md);
signing and releases in [docs/releases.md](docs/releases.md); changes per release in
[docs/changelog.md](docs/changelog.md).

## Reporting problems

Open an issue on [GitHub](https://github.com/jimmerricks/zoot-suit/issues) with your
Android version, device, and whether you use WebDAV or Zotero File Storage.

## Terms, privacy and licence

- [Terms of use](https://jimmerricks.github.io/zoot-suit/terms-of-use.html): no warranty.
  The app changes your Zotero library, so keep backups.
- [Privacy policy](https://jimmerricks.github.io/zoot-suit/privacy-policy.html): nothing is
  collected. The app talks only to Zotero and your WebDAV server.
- Licence: GPLv3 ([LICENSE](LICENSE)). The built-in reader and Zotero's item-type icons
  are AGPLv3.

## Credits

- Zoot Suit began as a fork of [Zoo for Zotero](https://github.com/mickstar/Zoo-For-Zotero)
  by [Michael Johnston](https://github.com/mickstar), taken at v4.0.0 (commit `0261040`) in
  October 2026. Its library list, sync and attachment handling grew from his code; the
  built-in reader, offline editing and much of the interface are new. What changed:
  [Differences from Zoo for Zotero](docs/differences-from-zoo.md).
- Zotero graphical resources: [zotero.org](https://www.zotero.org) (Roy Rosenzweig
  Center for History and New Media)
- Item-type and attachment icons: Zotero 7's, from
  [zotero/zotero](https://github.com/zotero/zotero/tree/main/chrome/skin/default/zotero/item-type)
  (Corporation for Digital Scholarship, AGPLv3), converted to Android vector drawables
- The reader: [zotero/reader](https://github.com/zotero/reader) (Corporation for
  Digital Scholarship, AGPLv3), with [pdf.js](https://github.com/mozilla/pdf.js)
  (Apache-2.0) and [epub.js](https://github.com/futurepress/epub.js) (BSD-2-Clause)

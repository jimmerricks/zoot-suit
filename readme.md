<p align="center"><img src="docs/images/icon.svg" width="96" alt=""></p>

<h1 align="center">Zoot Suit</h1>

<p align="center">An Android app for your Zotero library, with Zotero's own reader built in.</p>

Zoot Suit keeps a copy of your Zotero library on your phone or tablet, so you can browse,
search and read it without a connection, and sends what you change back to Zotero:
highlights and notes made in the reader, notes, tags, collections, and PDFs edited in
other apps. Files sync through Zotero Storage or your own WebDAV server.

**[Gallery](docs/gallery.md)** · **[What's new](docs/changelog.md)** ·
**[Download](https://github.com/jimmerricks/zoot-suit/releases)**

It is a modified version of [Zoo for Zotero](https://github.com/mickstar/Zoo-For-Zotero)
by Michael Johnston: [differences from Zoo for Zotero](docs/differences-from-zoo.md).

## Features

- Your library, group libraries and collections, online or offline: search, filter, sort.
- PDFs, EPUBs and web snapshots in Zotero's reader: highlight, underline, add notes, text
  and drawings; your Zotero annotations shown, yours synced back. Files open where you last
  read them, here or on another device.
- Notes, tags and collections edited on the device, offline too.
- Many items at once: tag them, file them, download or remove their files.
- Built for large libraries (tested with 18,000 items); light and dark themes; Android 7
  and later.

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
4. Sign in with your Zotero account or an API key, then set up WebDAV in Settings if
   you use it.

To edit PDFs you need a PDF app that saves changes back to the file it opened.

## Building

1. The built-in reader's scripts (`riot/src/main/assets/reader/`) are built separately
   and not in this repository; see [riot/README.md](riot/README.md). The build stops
   without them.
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

## Licence and policies

- **Licence:** GPLv3, see [LICENSE](LICENSE). Upstream ships no licence file; its
  author states GPLv3 in its terms of use.
  The item-type icons come from Zotero under the AGPLv3, which section 13 of the GPLv3
  lets this app combine with; they stay under the AGPLv3. So does the built-in reader
  (`riot/`): Zotero's reader and the screen around it are AGPLv3.
- [Privacy policy](https://jimmerricks.github.io/zoot-suit/privacy-policy.html)
- [Terms of use](https://jimmerricks.github.io/zoot-suit/terms-of-use.html)

## Credits

- [Michael Johnston](https://github.com/mickstar): Zoo for Zotero
- Zotero graphical resources: [zotero.org](https://www.zotero.org) (Roy Rosenzweig
  Center for History and New Media)
- Item-type and attachment icons: Zotero 7's, from
  [zotero/zotero](https://github.com/zotero/zotero/tree/main/chrome/skin/default/zotero/item-type)
  (Corporation for Digital Scholarship, AGPLv3), converted to Android vector drawables
- The reader: [zotero/reader](https://github.com/zotero/reader) (Corporation for
  Digital Scholarship, AGPLv3), with [pdf.js](https://github.com/mozilla/pdf.js)
  (Apache-2.0) and [epub.js](https://github.com/futurepress/epub.js) (BSD-2-Clause)

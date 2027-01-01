<div align="center">

<img src="docs/assets/logo.png" width="104" alt="XFiles logo">

# XFiles

**An offline, open-source Android file manager with X-plore's workflow** — dual-pane
tree browsing, archive-as-folder, app manager, APK/AAB/XAPK install, root & Shizuku
access — on the latest Android stack with a Material 3 Expressive UI.

[![Release](https://img.shields.io/github/v/release/Local1stDotApp/XFiles?include_prereleases&sort=semver&label=release)](https://github.com/Local1stDotApp/XFiles/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](#build--run)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](#tech-stack)
[![No network](https://img.shields.io/badge/network-none-success)](#permissions--privacy)

English · [简体中文](README.zh-CN.md)

<img src="docs/assets/demo.gif" width="300" alt="One tour on a OnePlus 7 Pro: copy files, inspect an installed app's components and APK splits, then browse the root-only directories under /data">

<sub>Real capture on a OnePlus 7 Pro (Android 16), sped up. One run: <b>file copy</b> → <b>App manager</b> (an app's components &amp; APK splits) → <b>Root</b> (the real filesystem, <code>/data</code> and all).</sub>

</div>

---

## Why

- **X-plore broke on [Waydroid](https://waydro.id)** over the past half-year; I needed a replacement.
- **It's the LLM era** — if a tool doesn't fit, build your own.
- **Software with dangerous root powers should be open-source, fully offline, and
  collect nothing.** XFiles has no `INTERNET` permission and no analytics.

## Download

Grab an APK from [**Releases**](https://github.com/Local1stDotApp/XFiles/releases):

- **`vX.Y`** — stable, cut whenever `versionName` is bumped.
- **`nightly`** — a single rolling prerelease, refreshed on every push to `main`.

Requires **Android 8.0 (API 26)** or newer. On first launch, grant *All files access*
(the app deep-links to the system page). Or [build it yourself](#build--run).

**Other editions.** This app reaches network locations [through a companion app](#storage--network-locations).
[XFiles for iPhone and iPad](https://apps.apple.com/app/id6796674895) (free download, in-app purchases) and
[XFiles Pro for Android](https://play.google.com/store/apps/details?id=app.local1st.files.pro) (free, experimental)
are separate apps with SFTP, SMB, WebDAV and cloud drives built in. Unlike this one, they are not open source.
See [xfiles.local1st.app](https://xfiles.local1st.app).

## Features

### Dual-pane tree browser

X-plore's signature: two independent panes — side-by-side on wide screens, a swipeable
pager on phones. Folders expand **in place** as a tree with item counts and branch guide
lines along the focused folder, and each pane carries its own floating breadcrumb pill.
On phones, a target chip at the top keeps the hidden pane's folder visible and switches
to that pane when tapped.

Archives sit in the tree like any other folder — the breadcrumb descends straight into
`project.zip`.

### Thumbnails & app icons in the tree

Images and video poster frames render inline. Video frames are extracted once at
thumbnail size and disk-cached, so they are instant after a restart, with a play badge
and an icon fallback while loading. `.apk` files and split bundles (`.apks` / `.apkm` /
`.xapk`) wear the launcher icon of the package inside (also disk-cached), and app
folders under `Android/data` show their owning app's icon.

### File operations

Multi-select via right-edge checkmarks. **The other pane is the destination** for
copy, move, zip and extract: set its folder, return to the source pane, then run the
operation directly. The long-press menu works the same way.

Deleting on internal storage, an SD card, or a USB drive moves files to the volume's
**Recycle Bin** for easy restore; emptying the bin — or deleting under Root or a network
location — removes them permanently. Also supports rename, new folder, and new text file.

A background engine drives it all with progress (the wavy Expressive indicator),
cancellation, and Skip / Overwrite / Keep-both conflict resolution. Long copy, move, zip
and extract operations keep running in a **foreground service** when the app is
backgrounded, shown in an ongoing notification with a Cancel action and a wake lock; the
service self-stops when idle.

### Tablets, mouse & keyboard

With both panes side by side, a long press opens the menu right beside the row, and moving
the finger on from there drags the row into the other pane. A mouse has the menu at the
pointer with a right click, in a window of any size, and drags as soon as it moves.

A drop on a folder's row goes into that folder, anywhere else into the folder the pane has
open; the label at the pointer says which. Dragging copies, or moves while **Shift** is
held, and takes the whole selection along when the row is part of it.

A file opens over the other pane, so the tree it came from stays in view. In a window from
about 1200 dp wide it opens in a third column instead, beside both trees.

On a tablet (Android 12L+), in split screen or on a desktop, **Open in new window** in a file's
menu gives a text file, PDF, picture or video a window of its own, for the system to place and
resize.

| Keys | |
|---|---|
| Ctrl + click | Add a row to the selection, or take it out |
| Shift + click | Select up to a row (Ctrl + Shift + click adds to the selection) |
| Ctrl + A | Select the whole folder |
| Delete, F2 | Delete the selection, rename the selected file |
| Esc | Back: clears the selection, closes a menu, a file or a page |

### Details: sizes, metadata & checksums

**Details** in the long-press menu counts what is in a folder as you watch: its size, and
how many files and folders it holds, subfolders included. It reads several folders at a
time. On the device's own storage the count runs to the end; on a network location it
pauses after ten seconds and leaves it to you whether to go on, so a look at the details
never turns into a walk through the whole server.

Pictures, videos and songs have more to show there. A photo: its dimensions and color
space, when and where it was taken (a tap opens the place in your map app), the camera and
lens, exposure, focal length, flash and white balance. A video: duration, frame rate,
codec, HDR and bit rate, and the languages of its audio tracks and subtitles. A song: its
tags, with old GBK and Shift_JIS ones read by the language of your device, its bit rate
and its sample rate. Only a small part of the file is read for this, so it is quick on a
network location as well.

For any file, one tap works out its **MD5, SHA-1 and SHA-256**. Copy them, or paste a
checksum from a download page (SHA-512 works too) and see whether it matches.

### Storage & network locations

Mounted USB OTG drives appear as pane roots next to internal storage and SD cards, and
the list updates automatically when a drive is plugged or unplugged. On Android 8–10,
writes to SD cards, USB drives and other secondary volumes work through a one-time SAF
grant.

**Add location** (at the bottom of each pane or in Settings) grants a document tree from
another app — RSAF (rclone), CIFS Documents Provider, Nextcloud, or any
`DocumentsProvider` — and pins it as a pane root. Copy and move then stream through the
system; XFiles still has no `INTERNET` permission, so the other app is what actually
talks to the network. A tree that is already local storage is pinned as a favorite
instead of a duplicate root. Step-by-step:
[Add a network location](https://xfiles.local1st.app/add-location)
([source](docs/add-location.md)).

### Archives as folders

Browse read-only, and extract in one pass: zip and its relatives (jar, apk, zipx, split-APK
bundles), 7z, rar, iso, cpio, ar/deb, tar compressed or not (gz, bz2, xz, zst, lz4, lz, lzma, Z),
and single compressed files of each of those kinds. A native library reads them all; zip entries
can be stored, deflated, Deflate64, bzip2, LZMA, XZ, zstd, PPMd, or one of the old PKZIP methods
(shrink, implode). Encrypted entries aren't supported. The F-Droid build can't open archives made
by RAR 1.x, from the mid-1990s; see [docs/fdroid.md](docs/fdroid.md).
Anything installable installs from right there — see below.

### High-performance zip

Creation deflates entries across all CPU cores and STOREs already-compressed media, which goes
straight from its source into the zip without being staged anywhere. Extraction parses the
central directory once, then runs one native entry stream per worker off a shared queue, each
reading its own entries at their own offsets. Every entry's CRC is checked. Zip-Slip guarded;
creation falls back to single-threaded streaming when temp space is tight.

### App manager

Installed and system apps in two groups, with real icons, version/package badges and
rich details. Install, launch, uninstall, or copy an APK out to share an app as a file.

Expand an app and you get everything that belongs to it in one place: a **Components**
node broken down into activities / providers / receivers / services, plus `base.apk` and
every `split_config.*` APK — each one expandable, because an APK is just a zip.

Drill into a category and each component shows its class name and its real manifest
state — `exported` / `not exported`, `enabled` / `disabled`. Launch activities, create
shortcuts, and enable/disable components where the system permits.

### Package installer

APKs install with a tap — and so does everything APK-shaped: split bundles
(`.apks` / `.apkm` / `.xapk`, with XAPK **OBB** expansion files placed where the game
expects them) and even raw **`.aab`** files. The app converts the bundle itself, straight
into the install session: the modules, native code and textures for this device, with
every language, signed with a key of its own. A 150 MB bundle takes about two seconds —
no PC, no Play Store. Installs run in the foreground service, so backgrounding the app
mid-install doesn't kill the session.

### Root & Shizuku

On by default. A **Root** entry (`/`) sits with the storage roots — turn **Root access**
off in Settings to hide it. A separate **Read-only** switch (also on by default) blocks
anything needing privilege to write, so you can go look without being able to break your
system.

Two interchangeable transports power it, and Settings lets you pick (or leave it on
auto):

- **`su`** — full superuser on rooted devices. `/data` opens up to `adb`, `anr`, `app`,
  `app-private`, `dalvik-cache` — directories a normal app can't even list — with
  list/read/write/mkdir/rename/delete under `/data`, `/system`, …
- **[Shizuku](https://shizuku.rikka.app/)** — no root required: XFiles binds a Shizuku
  user service running at shell (ADB) privilege that hands over real file descriptors.
  Settings walks you through setup and permission. Without `su`, Shizuku can still list
  `/` and browse what the adb shell can see (`/system`, `/proc`, `/storage`,
  `Android/data`), while `/data` and `/data/data` stay closed until superuser is granted.

Whichever transport is live also kicks in transparently where plain file access is
denied — most notably **`Android/data`** and **`Android/obb`**, which open like any
other folder. Thumbnails, viewers and even video playback work on privileged paths.
On Android 11, where Shizuku cannot always read those two, XFiles can also open them
through the system's folder picker, with no Shizuku or root at all.

### Viewers

Built-in **PDF viewer** (long-press to select and copy text on Android 15+, and on
Android 12–14 with recent system updates), **image viewer** (pager + pinch zoom),
**hex viewer** with on-demand paging, **audio player**, **text viewer & editor** (loads
large files in on-demand stretches rather than all at once, with undo/redo, line wrap and
GBK detection), and a **video player** (Media3/ExoPlayer) with **frame-accurate stepping**.

The **More** menu of each one opens the file in another app, shows its details, or deletes
it, with Undo wherever there is a Recycle Bin. Delete a picture, a video or a song, and the
next one in the folder follows. The video and audio players can repeat one file or the
whole folder.

In the video player, tap the time readout to swap it for a frame counter — current frame,
total, and the real frame rate — then step ±1 frame, swipe on the picture to scrub by
time or frames with live preview, drag the compact control card out of the way, or go
fullscreen immersive.

### Search

Live streaming recursive search with `*`/`?` wildcards. Descends into archives and
network folders; tap a result to jump to it in the tree, where it stays highlighted. A long search pauses after
each ten-second round and asks whether to keep going or search to the end. Switch
from the current folder to **All storage** to search every volume; on Android 11+
that reads the system's file index instead of walking each folder, so results arrive
almost at once.

### Open with another app

**Open with…** in a file's menu lists the apps that can open it, XFiles among them if it has a
viewer for it. Tick **Always use the chosen app for … files** there and a tap opens every file
with that extension in the app you pick: `.mkv` in your video player, `.mp4` still in XFiles.
To undo it, remove it under **Remembered apps** in Settings, or pick XFiles the same way.

### Open from other apps

Off by default so XFiles never hijacks anything. Five opt-in toggles in Settings
register XFiles with the system resolver for **archives**, **images**, **videos**,
**PDFs** and **text files** — after that, "open with XFiles" from any app lands in the
archive tree or the right viewer.

### Save from other apps

XFiles is in Android's share sheet. Share files, a link or text to it from any app, open
the folder you want in the tree and tap **Save to …**. A link or text is saved as a
`.txt` file.

### Material 3 Expressive

`MaterialExpressiveTheme` + expressive motion, dynamic color (Android 12+),
light/dark/system, floating bottom toolbar, `LoadingIndicator` /
`LinearWavyProgressIndicator`, and Activity-style predictive back (`Navigation 3`).
True edge-to-edge: no top app bar — content scrolls under the status bar behind a
progressive blur (a gradient scrim before Android 13), with a floating breadcrumb
pill. Settings also covers hidden files, folders-first, sort key and direction; a
long-press gives one folder an order of its own.

### 18 languages

The UI follows the system language: English plus Arabic, Chinese (Simplified and
Traditional), Dutch, French, German, Hindi, Indonesian, Italian, Japanese, Korean,
Polish, Portuguese (Brazil), Russian, Spanish, Turkish and Vietnamese.

## Permissions & privacy

No network permission, no telemetry, no accounts, no ads. Every permission the app
declares, and why:

| Permission | Why |
|---|---|
| `MANAGE_EXTERNAL_STORAGE` | Browse and modify all of shared storage — the whole point of an X-plore-style manager |
| `READ_EXTERNAL_STORAGE` *(≤ API 32)* | Legacy read path on older Android |
| `WRITE_EXTERNAL_STORAGE` *(≤ API 29)* | Legacy write path on older Android |
| `QUERY_ALL_PACKAGES` | The App manager lists what is installed |
| `REQUEST_DELETE_PACKAGES` | Uninstall from the App manager |
| `REQUEST_INSTALL_PACKAGES` | The package installer: APKs, split bundles (`.apks`/`.apkm`/`.xapk`), AABs |
| `POST_NOTIFICATIONS` | Show the progress notification for long operations |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Keep a copy/move or install running when backgrounded |
| `WAKE_LOCK` | Don't sleep mid-operation |
| **`INTERNET`** | **Not requested.** The app cannot talk to the network at all |

That last row is enforced by the OS, not by policy — verify it yourself in
[`app-common/src/main/AndroidManifest.xml`](app-common/src/main/AndroidManifest.xml),
which declares the permissions above, and in
[`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml), which strips
`INTERNET` and `ACCESS_NETWORK_STATE` even if a library adds them, or with
`aapt dump permissions` on the APK.

## Tech stack

| Layer | Choice |
|---|---|
| Language / UI | Kotlin, Jetpack Compose (BOM 2026.12.00), material3 1.5.0 (Expressive APIs), Navigation 3 (predictive back) |
| Build | AGP 9.5.2 (built-in Kotlin, no KGP), Gradle 9.9.2, compileSdk 37.2 / target 37 / min 26, Baseline Profile (`:baselineprofile` + `ProfileInstaller`) |
| Architecture | MVVM + StateFlow, manual DI composition root (`di/Graph`); the core library (`:app-common`) and the app module (`:app`) |
| Persistence | DataStore Preferences |
| Media/Images | Coil 3 (GIF, custom fetchers: app icons, APK/bundle icons, disk-cached video thumbnails), Media3 ExoPlayer |
| Archives | libxfarchive (`app-common/src/main/cpp`, NDK): a read-only libarchive 3.8 subset with zstd, liblzma, bzip2 and lz4 decoders, plus our own random-access zip reader; zip writing on the platform's zlib. junrar for RAR 1.x archives (`full` flavor) |
| Privileged access | Shizuku 13.1.5 (user service, real fds) · `su` shell |
| Package install | PackageInstaller sessions · own app bundle converter (protobuf resources to binary ones, APK signature scheme v2), tested against aapt2 and bundletool 1.18.3 |

## Project layout

```
app-common/src/main/java/app/local1st/files/
├── core/
│   ├── aab/       app bundle → APKs: modules and targeting, resources.arsc and binary XML, APK signing
│   ├── fs/        XEntry model, XId id scheme, XFileSystem + FsRegistry,
│   │   │          Local/Archive/Apps/Root/Saf/Trash filesystems, storage roots, legacy SAF writes
│   │   └── priv/  privileged transports — su shell & Shizuku user service (real fds)
│   ├── ops/       OperationEngine (copy/move/delete/compress + conflicts), OpsService
│   ├── search/    recursive SearchEngine
│   ├── prefs/     DataStore settings
│   ├── thumb/     Coil fetchers: app & APK/bundle icons, disk-cached video thumbnails
│   └── util/      formatters, mime/category mapping, intents; package install —
│                  PackageInstaller sessions, AAB, XAPK/OBB, self-signed certificate
├── di/            Graph (composition root) + GraphInit wiring
└── ui/
    ├── browser/   PaneController (tree state machine), PaneView, EntryRow, FolderMotion
    ├── components/ shared Compose bits (tooltips, predictive back)
    ├── main/      MainViewModel, MainScreen (dual pane + floating toolbar), PermissionGate
    ├── dialogs/   rename/new-folder/new-file/delete/zip/details, ops progress + conflicts
    ├── viewer/    PDF / image / text / hex viewers, audio player, frame-accurate video player
    ├── window/    single-file window
    ├── search/    search overlay
    ├── settings/  settings screen
    ├── appinfo/   app details overlay
    └── theme/     MaterialExpressiveTheme setup

app-common/src/main/cpp/    libxfarchive: CMake project, JNI, zip reader; third_party/ holds the
                            vendored libarchive, zstd, xz, bzip2 and lz4 sources (README there)
app-common/src/full/        RarArchives: junrar for RAR 1.x archives: full flavor (GitHub, Play)
app-common/src/fdroid/      RarArchives: no fallback: fdroid flavor (docs/fdroid.md)
app/                        the app module: flavors, signing, and a manifest that strips
                            INTERNET and ACCESS_NETWORK_STATE
baselineprofile/            Baseline Profile generator (:baselineprofile) for AOT compilation
```

Entry ids are URI-like strings: `file:///abs/path`,
`zip:///abs/archive.zip!/inner/path`, `apps://package.name`, `root:///abs/path`,
`saf://{locationId}/…`, `trash://{volumeId}/…`.

## Build & run

```bash
./gradlew :app:assembleFullDebug
adb install -r app/build/outputs/apk/full/debug/app-full-debug.apk
```

Requires JDK 17+ and an Android SDK with platform 37. The first build installs NDK 29.0.14206865
and CMake 3.31.6 into the SDK for the native archive library; the JVM unit tests build the same
library for the host and need a C compiler. On first launch grant "All files access" (the app
deep-links to the system page).

GitHub releases and Google Play ship the `full` flavor. `fdroid` (`:app:assembleFdroidDebug`) is
what F-Droid builds: the same app without junrar, so without archives made by RAR 1.x
([why](docs/fdroid.md)).

## Releases

A GitHub Actions workflow ([`.github/workflows/release.yml`](.github/workflows/release.yml))
builds a signed APK on every push to `main` on GitHub-hosted Ubuntu runners:

- `versionName` and `versionCode` live in `version.properties`. While `versionName` is
  unchanged, each push just refreshes a single rolling **`nightly`** prerelease, whose
  `versionCode` adds the number of commits since the last release.
- To cut a new stable `vX.Y` release, bump `versionName`. In the same commit, raise
  `versionCode` above the nightly's build number; CI refuses a lower one. The tag then builds
  to exactly that `versionCode`, which is how F-Droid picks up releases.
- Signing keys/passwords come from repo secrets: `KEYSTORE_BASE64`,
  `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

## License

[GPL-3.0-only](LICENSE). A file manager that can be handed root deserves a licence that
keeps every future copy open — if you ship a modified XFiles, ship its source too.

---

*This is a study/clone project inspired by X-plore File Manager; it shares no
code or assets with the original.*

# Bookee

A private Android app that streams your audiobooks and reads your ebooks straight from your own Google Drive. There is no server, no account system and no subscription. Everything the app needs to remember (progress, bookmarks, highlights, hidden books) is kept in a hidden area of your own Drive, so it follows you between devices.

- Package: `com.claybird.driveshelf`
- Version: 0.10.0 (versionCode 25)
- Android 8.0 (API 26) or newer; built against API 35
- Written in Kotlin with Jetpack Compose (Material 3) and Media3 / ExoPlayer

> Bookee is a personal project, not a Play Store app. It is installed by sideloading the APK, and it talks only to Google (Drive and Play Services sign-in) plus a few optional cover-art lookups.

---

## Contents

1. [Quick start](#quick-start)
2. [One-time Google setup](#one-time-google-setup)
3. [How the library is built](#how-the-library-is-built)
4. [Audiobooks](#audiobooks)
5. [The library screen](#the-library-screen)
6. [The player](#the-player)
7. [Artwork](#artwork)
8. [Offline listening](#offline-listening)
9. [Audio quality and the stutter fix](#audio-quality-and-the-stutter-fix)
10. [Android Auto](#android-auto)
11. [Media notification and lock screen](#media-notification-and-lock-screen)
12. [Ebooks](#ebooks)
13. [Settings reference](#settings-reference)
14. [Sync, storage and privacy](#sync-storage-and-privacy)
15. [Permissions and Google scopes](#permissions-and-google-scopes)
16. [Building and releasing](#building-and-releasing)
17. [Code map](#code-map)
18. [Known limitations](#known-limitations)
19. [Not planned](#not-planned)

---

## Quick start

1. Do the [one-time Google setup](#one-time-google-setup) (about five minutes, only once).
2. Download the newest build: <https://github.com/nortonp47/Bookee/releases/download/latest/Bookee.apk>
3. Open the file on your phone and allow installs from that source when Android asks.
4. Open Bookee, sign in with your Google account, approve read access to Drive, and pick the Drive folder that holds your books.
5. Your library appears. Tap a book to play it.

Updates install over the top of the previous version because every build is signed with the same committed debug key.

---

## One-time Google setup

Bookee has no backend, so it needs an OAuth client of your own that identifies the app to Google.

1. Go to console.cloud.google.com and create a new project (for example "DriveShelf").
2. APIs & Services, Library: enable the **Google Drive API**.
3. OAuth consent screen: choose **External** and add your Google account as a **test user**.
   - In Testing mode Google asks you to sign in again about every 7 days. Moving the app to **In production** (unverified) avoids that and is fine for personal use.
4. Credentials, Create credentials, **OAuth client ID**, type **Android**:
   - Package name: `com.claybird.driveshelf`
   - SHA-1: `91:D3:E2:20:03:74:C2:C0:DE:7C:0E:CA:85:A3:39:E3:F8:A2:DA:C7`
   - That fingerprint belongs to the committed `app/debug.keystore`, which is why builds from GitHub Actions and from Android Studio both work.
5. No `google-services.json` and no client secret ever goes into the app.

If you fork the repo and use your own keystore, register that keystore's SHA-1 instead.

---

## How the library is built

You choose one Drive folder. Bookee scans it (up to four levels deep) and applies these rules:

- A loose audio file inside the chosen folder is one audiobook.
- Any folder that contains audio files is one audiobook; its files are played in natural order (so `Chapter 2` comes before `Chapter 10`).
- Ebook files found in the same tree show up on the Books tab.
- Books can be hidden from the library. Hiding is stored by book id and is shared across your devices, and it applies to both audiobooks and ebooks.

Durations are read from the files themselves (including MP4/M4B headers) so totals and "time left" are accurate before anything is played. M4B/MP4 chapter markers are read and shown as chapters in the player.

A background indexer fills in durations, covers and ebook metadata without blocking the screen. Ebook background indexing can be switched off in Settings.

---

## Audiobooks

### Streaming and resume

- Playback uses HTTP Range requests against the Drive API, so seeking works and nothing is downloaded unless you pin a book for offline use.
- Position is saved every 5 seconds and when you pause or leave.
- When you resume, Bookee backs up 3 seconds so you do not lose the thread.
- Progress is stored per book and synced through your Drive (see [Sync](#sync-storage-and-privacy)).

### Playback controls

- Play/pause, configurable skip back and forward (set the seconds in Settings), previous/next file, and a draggable seek bar.
- Playback speed is remembered per book.
- Sleep timer.
- Bookmarks per book.
- Chapter list for M4B/MP4 books with chapter markers.
- Bluetooth, headset buttons and lock-screen controls work through the media session.

### Finished and unplayed

Long-press a book (tile view) or use its menu (list view) to:

- **Mark as finished**: sets the position to the end.
- **Mark as unplayed**: clears the saved position so the book returns to a fresh, never-started state.

A book that finishes by itself is handled the same as one you mark finished, including the offline clean-up described below.

---

## The library screen

### List view and tile view

A toggle in the top bar switches between:

- **List**: a compact row per book with cover, title, progress and time left.
- **Tile (bookshelf)**: a grid of covers, like Apple Books. The choice is remembered.

### Flip cards (tile view)

- Tap a cover and the card flips over. The back shows the book or file name and a button that says **Play** if the book has not been started, or **Resume** if it has.
- Started books show only a small percentage played number in the bottom corner of the cover. There is no progress bar under each card.
- Tap the card again, or tap another one, to flip back.

### Sorting

Sort by most recently played, by title, or **custom** order. Custom order is whatever you drag the books into, and it is remembered.

### Reordering

- Press and hold a book to pick it up and drag it. In tile view a pop-up menu offers mark finished / mark unplayed at the same time.
- Dragging near the top or bottom edge auto-scrolls the library so you can move a book a long way without letting go.
- Dropping onto the edge of another item reorders; dropping onto the middle of another item stacks them (below).
- Reordering switches the sort to custom.

### Stacks (folders for series)

Drag one book onto the middle of another to make a **stack**, which is how you group a series (for example a set of Harry Potter books) or clear clutter.

- Works in both list and tile view.
- Tap a stack to open it. Stacks open as a bookshelf of tiles, matching tile view.
- Drag more books onto an existing stack to add them.
- Stacks can be renamed. Removing a book from a stack returns it to the main library.
- Stack membership is stored on the device. It does not move or rename anything in your Drive.
- Stack contents are not yet reorderable by drag (see [Known limitations](#known-limitations)).

### Library mini player

When something is playing, a mini player floats over the bottom of the library:

- The bar itself is transparent. Only the round play/pause button, the skip buttons and a small card are drawn.
- The skip buttons are large and sit well clear of the bottom edge.
- The card in the bottom right shows a small cover and the book name. Tapping it opens the full player, the same as opening the book from the library.
- The list scrolls behind the controls and fades out through a light frosted wash. The wash is a translucent gradient, not a real blur.

---

## The player

The full-screen player is designed to show everything without scrolling, including the sleep timer and bookmarks.

- **Colours from the artwork.** The player's colour scheme is derived from the cover of whatever is playing (using AndroidX Palette), so every book looks different.
- **Large controls.** Play/pause, skip and seek are sized for easy tapping.
- **No "Now playing" title.** The top bar is just the back arrow.
- **Full-page artwork mode.** A toggle makes the artwork fill the page with the controls centred over it. Turn it off to go back to the standard layout.
- Speed, sleep timer, bookmarks and chapters are all reachable on the same page.

Changing artwork is no longer done by holding the cover in the player (that triggered by accident). It lives in Settings, see below.

---

## Artwork

Where covers come from, in rough order of precedence:

1. A cover you chose yourself (see below).
2. Cover art embedded in the audio file.
3. A shared cover saved to Drive by any of your devices (the newest one wins).
4. Online lookups, if enabled in Settings (iTunes and audiobookcovers.net).

To change a book's cover, open **Settings, Change artwork** and choose from:

- Online search results
- An image already in your Drive folder
- A photo from your phone

### Save for everyone

When picking a cover you can tick **Save for everyone**. The chosen image is uploaded into the book's own Drive folder so all your devices (and other people you share the folder with) use it. Details:

- The image is never kept on the phone; it is read, uploaded and discarded.
- This is the only feature that needs more than read access. Bookee asks for Drive write access only at that moment, with a separate token. If you decline, everything else keeps working.
- When several covers exist, the newest by modified time is used.

---

## Offline listening

You can pin a book so it plays with no connection.

- Pinned audio is kept in a dedicated cache (Media3 `SimpleCache` with no automatic eviction), so a pinned book is never silently discarded.
- Books you have not pinned are never stored on the device.
- **Automatic removal when finished.** When a pinned book reaches the end, or you mark it finished, Bookee shows a prompt with a checkbox to remove the offline copy. In Settings, **Finished offline copies** can be set to:
  - **Ask** (default): show the prompt.
  - **Always remove**: delete the offline copy without asking.
  - **Never remove**: keep it.
- Marking a book unplayed does not delete anything.

---

## Audio quality and the stutter fix

Some people (including the author) hear stuttering on phone speakers with high-quality files such as Opus. The cause that was identified is multichannel audio: Opus 5.1 files (for example a surround-encoded audiobook) are being decoded to six channels and then squeezed to the phone's two speakers by the system, which is expensive and prone to glitches. Bookee addresses this in several ways:

- **Mix surround to stereo** (Settings, on by default): a custom Media3 `ChannelMixingAudioProcessor` folds 5.1 down to stereo inside the app before it reaches the audio system. For stereo and mono files it does nothing.
- **System audio effects** (Settings, on by default): plays the stream with the music content type and automatic spatialization, so Android's effects (including Dolby processing on devices that have it) are allowed to run.
- **Bigger buffers.** ExoPlayer keeps at least 120 seconds buffered and up to 600 seconds, and prefers time over size, which hides brief network hiccups when streaming.

Honest status: the downmix is a hypothesis for the stutter and has not yet been confirmed on a real device. The 6-to-2 mixing matrix assumes the standard Android channel order. If you turn on Dolby, remember Dolby processing only does something for Dolby-encoded files (such as E-AC-3); it cannot add a Dolby effect to Opus.

---

## Android Auto

Audiobooks appear in the car's media list.

- The list is flat, most recently played first, with cover art (embedded as a small 320 px JPEG).
- Tap a book to resume where you left off (with the usual 3-second backup).
- Say "play <title>" to start a book by voice.
- Ebooks are not shown in the car.

Android Auto only lists Play Store apps by default. To allow a sideloaded app: in the Android Auto app, open Settings, tap **Version** ten times to unlock developer settings, open the developer settings and turn on **Unknown sources**.

Under the hood, playback is owned by a `MediaLibraryService`, so the phone app, the notification and the car all control one player.

---

## Media notification and lock screen

- Tapping the media card in the notification shade or lock screen opens Bookee.
- The card **persists** while the app is alive, even when paused or when you swipe the app to the background (home button).
- You can **dismiss the card** at any time, even with the app running. It comes back the next time Bookee is brought onto the screen.
- If you remove the app from the recent-apps list (swipe it away) or force stop it, playback stops and the card is removed.

---

## Ebooks

Ebooks live in a **Books** tab in the same library, scanned from the same Drive folder.

### Supported formats

EPUB, PDF, MOBI / AZW / AZW3 (best effort for KF8), FB2 / FBZ, CBZ / CBR comics, DOCX, ODT, TXT, Markdown, RTF and HTML.

Not supported: DRM-protected files, DjVu and KFX.

### Reader

- Paged or scrolling layout.
- Themes, fonts, font size, line and paragraph spacing, margins, justification and hyphenation.
- Brightness control, tap zones and swipes for turning pages.
- The volume keys are never used by the reader, so they keep controlling an audiobook that is playing.
- Table of contents, in-book search, bookmarks, colour highlights with notes.
- Read aloud.
- Audiobook mini-controls inside the reader.
- Whole-book progress and time left.
- Comics (CBZ/CBR) and PDFs have their own page viewer.

### Storage

- Ebooks you open are cached on the device and trimmed automatically to about 600 MB, removing the least recently opened first.
- Ebooks you pin are kept permanently in a separate folder and are never trimmed.
- The reader loads book content in a WebView served from the virtual address `https://bookee.local`, so books render the same way regardless of source file.

### Sync

Reading position, bookmarks and highlights sync through your Drive app data (`ebooks.json`).

---

## Settings reference

| Setting | What it does |
| --- | --- |
| Skip back / forward seconds | Length of the skip buttons. |
| Change artwork | Pick a cover for the current book (online, Drive, or phone), optionally saved for everyone. |
| Finished offline copies | Ask, always remove, or never remove a pinned book's offline copy when it is finished. |
| Mix surround to stereo | Downmix 5.1 files to stereo inside the app. On by default. |
| System audio effects | Let Android and the device apply their audio effects (music type, spatialization). On by default. |
| Online covers | Allow cover lookups on iTunes and audiobookcovers.net. |
| Ebook background indexing | Let the indexer read ebooks in the background to fill in metadata. |

Other preferences are remembered without a settings entry: list vs tile view, sort mode, custom book order, stacks, hidden books, per-book speed and the full-page artwork toggle.

---

## Sync, storage and privacy

### What is stored in your Drive

Only two small JSON files, in the app's hidden `appDataFolder` (invisible in the normal Drive UI and readable only by this app):

- `progress.json`: position, finished/unplayed state, speed, bookmarks.
- `ebooks.json`: ebook position, bookmarks, highlights and notes.

Conflicts are resolved newest-wins, with tombstones so deletions propagate. Hidden-book flags are shared by book id.

If you use **Save for everyone**, a cover image is also written to the book's folder in your normal Drive.

### What is stored on the phone

- Sign-in state, preferences, library index and stacks.
- Ebook cache (about 600 MB, automatic) and anything you pinned.
- Pinned audiobook audio.
- Small cover thumbnails for the library and Android Auto.

Audio you only stream is not saved.

### Third parties

The app talks to Google (sign-in and the Drive API). If online covers are enabled it also queries iTunes Search and audiobookcovers.net. There is no analytics and no Bookee server.

---

## Permissions and Google scopes

Android permissions: internet, foreground service for media playback, and notification posting. Nothing about contacts, location, microphone or storage.

Google scopes:

| Scope | Why |
| --- | --- |
| `drive.readonly` | List and read your books and covers. |
| `drive.appdata` | Keep sync data in the hidden app folder. |
| `drive` (full) | Requested only on demand, only for **Save for everyone**, and kept as a separate token. |

---

## Building and releasing

### Continuous integration

Every push runs the GitHub Actions workflow **Build APK** (`.github/workflows/build.yml`): JDK 17, Gradle 8.9, `gradle assembleDebug`. The result is uploaded as the `Bookee-apk` artifact.

Pushes to `main` also refresh a single rolling release tagged `latest`. It is deleted and recreated each time so this link always points at the newest build:

<https://github.com/nortonp47/Bookee/releases/download/latest/Bookee.apk>

### Local build

Open the project in Android Studio and run, or from a shell with the Android SDK installed run `gradle assembleDebug`. The debug keystore is committed at `app/debug.keystore` on purpose so every build has the same signature.

### Versioning

Bump `versionCode` and `versionName` in `app/build.gradle.kts` for each release. The current build is 0.10.0.

### Main dependencies

- Media3 1.5.1 (ExoPlayer, session, `MediaLibraryService`)
- Jetpack Compose with Material 3
- AndroidX Palette 1.0.0 (artwork colours)
- Google Play Services Auth (`AuthorizationClient`)
- Jsoup 1.18.1 (HTML and ebook parsing)
- junrar 7.5.5 (CBR comics)

---

## Code map

All sources are in `app/src/main/java/com/claybird/driveshelf/`.

| File | Responsibility |
| --- | --- |
| `MainActivity.kt` | Entry point, Drive write-access launcher, app visibility callbacks (used to restore the media card). |
| `AppModel.kt` | Central view-model: play, mark finished/unplayed, progress, finish prompts, cover changes, write-access requests. |
| `Store.kt` | All persisted state: preferences, progress, stacks, sort order, hidden books, audio options, finish-prompt queue. |
| `Auth.kt` | Google sign-in and Drive token handling, including the on-demand write scope. |
| `DriveApi.kt` | Drive REST calls: listing, ranged downloads, uploads, app data. |
| `Library.kt` | Turns a Drive tree into books and picks the newest shared cover. |
| `Indexer.kt` | Background indexing of durations, covers and ebook metadata. |
| `Mp4Meta.java` | MP4 / M4B header, duration and chapter parsing. |
| `Covers.kt` | Cover lookup, caching and removal. |
| `PlaybackService.kt` | The `MediaLibraryService` that owns ExoPlayer: audio sink and stereo downmix, buffering, Android Auto browse tree, notification behaviour, progress saving. |
| `Offline.kt` | Pin and unpin, refresh, and cleanup when a book finishes. |
| `Ui.kt` | Compose UI: library (list, tiles, flip cards, drag, stacks, auto-scroll), mini player, full-screen player and colour scheme, settings, artwork picker, dialogs. |
| `Ebooks.kt` | Ebook discovery, download, caching and cache trimming. |
| `Pub.kt` | Ebook format parsing and normalisation into a common structure. |
| `ReaderSession.kt` | Reader state: position, search, bookmarks, highlights. |
| `ReaderUi.kt` / `ReaderJs.kt` | Reader screen and the JavaScript that runs inside the WebView. |
| `PdfUi.kt` | PDF and comic page viewer. |
| `Util.kt` | Small helpers. |
| `res/xml/automotive_app_desc.xml` | Declares the app as a media app for Android Auto. |

---

## Known limitations

- Nothing in the latest versions has been tested on a physical device by the author yet. The code compiles in CI but behaviour such as the stereo downmix, Android Auto and drag interactions still needs real-world confirmation.
- The 5.1 to stereo matrix assumes the standard Android channel order and may sound off for files with an unusual layout.
- Dolby effects only apply to Dolby-encoded files and only on devices with Dolby support.
- The frosted effect behind the mini player is a gradient wash, not a true blur.
- Dragging after scrolling a very long way, and hit-testing on a card mid-flip, are the most likely places for small glitches.
- Books inside a stack cannot yet be reordered by dragging.
- Stacks, sort order and view mode are per device, not synced.
- MOBI/AZW3 support is best effort; DRM, DjVu and KFX are not supported.
- Android Auto requires the Unknown sources developer option for a sideloaded app.
- The Testing-mode Google consent expires roughly weekly unless the OAuth app is moved to production.

## Not planned

- Google TV / Android TV interface.
- Integrations with piracy sites or scrapers. Bookee is meant for books you own or that are free to use.

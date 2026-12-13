# Bookee+ feature inventory and improvement list

Written 2026-12-12 from reading the code on `main` (before the volume-button PR). Items marked *(check)* were not
verified in code and need a look on the phone before relying on them.

## What the app does today

### Library
- Audiobooks and ebooks from your Google Drive folder, plus "Shared with me"; no server.
- Grid and list views; sort by recently played, title, or your own order; search; rescan.
- Stacks (group books into a series/stack), drag onto a book to make one, rename, ungroup.
- Tap flips the card, hold opens a menu: mark read/unread, change artwork, move, delete from Drive, remove from library.
- Hide books you don't want shown; per-book progress, percent and time left.
- Artwork: automatic (Audible, Apple, audiobookcovers.com), picker per book, "Fix missing artwork", artwork saved for everyone or only this phone.
- Tidy a Drive folder (rename/move into one folder per book from file names).
- Offline: pin a book for offline listening; choose what happens to the offline copy when a book finishes.
- Send ebooks to Kindle (EPUB, PDF, DOCX, TXT, RTF, HTML).

### Audiobook player
- Streams from Drive through ExoPlayer with an offline cache; keeps playing with the app closed.
- Speed menu, sleep timer (minutes or end of the current file), bookmarks, chapter list, previous/next chapter or file.
- Skip back (10/15/30 s) and forward (15/30/60 s) set separately.
- Resume rewinds a fixed 30 s when a book is reopened.
- Progress saved in Drive per Google account, so it follows you between devices.
- Notification and headset buttons; browse tree for media controllers (Android Auto *(check)*).
- Audio options: mix surround to stereo, FFmpeg software decoder, let system effects (Dolby/EQ) apply.
- Player colors taken from the cover; read-along link to the matching ebook.

### Ebook reader
- Formats: EPUB, PDF, MOBI/AZW3, FB2, CBZ/CBR, DOCX/ODT, TXT/MD/RTF/HTML.
- Themes (auto, paper, sepia, book, gray, dark, black), fonts, text size, line and paragraph spacing, margins, alignment, hyphenation, "override the book's styles".
- Pages or scrolling; two pages side by side in landscape; page animation; swap tap zones; right-to-left for manga.
- Tap edges or swipe to turn, tap the middle for controls; volume buttons turn pages (new, can be switched off).
- Contents, in-book search, bookmarks, highlights, copy, define (web search), read aloud with speed control.
- Brightness control, keep screen on, full screen behind the camera cutout with chapter title and progress in the header.
- PDF viewer with zoom, spreads, jump-to-page, bookmarks. Reading position syncs through Drive.

### Getting books in
- Discover: AudiobookBay (with remembered login), Z-Library, your own Torznab/Jackett/Prowlarr feed.
- Built-in torrent client with automatic upload to Drive.
- Unpacks zip, 7z and RAR4 downloads; sorts multi-book downloads into one folder per book however they are numbered.
- Review screen before upload: edit names, move files between books, pick artwork, upload or skip.
- Names and covers from Audible's catalog, embedded file tags, your search, and the listing's description.

## What good readers and players have that we don't

Sources for this list are at the end. Ranked by how much I think each would matter for this library.

### Audiobook player
1. **Smart rewind.** Rewinds more the longer you were paused (a few seconds after a minute, more after a night). We only rewind a fixed 30 s on reopening a book.
2. **Better sleep timer.** Add "end of chapter", a gentle fade-out, shake-to-extend, and an optional automatic night timer. We have minutes and end-of-file only.
3. **Skip silence and volume boost/normalization.** Useful for quiet or uneven torrent rips.
4. **Auto-continue to the next book in a series/stack.** Fits how this library is organized.
5. **Listening statistics** (daily/monthly time, finished books). We have per-book progress only.
6. **Home-screen widget and lock-screen resume.**
7. **Timeline with bookmarks pinned, and bookmark notes.** A "back to where I was" button after a big seek.
8. **Touch lock** so a pocket can't change things.
9. **Equalizer presets for voice** (vocal clarity, bass cut) instead of only handing off to system effects.

### Ebook reader
1. **Export highlights and notes** (to Drive as Markdown, or share). Nothing exports today.
2. **In-app dictionary popup** (offline) instead of opening a web search.
3. **Reading statistics and time left in chapter/book.** We show percent and time left for the book overall.
4. **Footnote popups, image zoom, "go back" after following a link** *(check what exists)*.
5. **Ebook series grouping** like audiobooks have (stacks exist for audiobooks).
6. **Link audiobook and ebook positions** so you can switch between listening and reading at the same spot *(check how far read-along goes)*.

### App-wide
- Back up and restore settings, bookmarks and highlights outside Drive progress.
- Library-wide search across audiobooks and ebooks together.

## Sources
- Clio Audiobook Player (F-Droid): https://f-droid.org/packages/de.clio.audiobook/
- AudioSilo (Google Play): https://play.google.com/store/apps/details?id=app.audiosilo
- Audiobook Reader with Smart Rewind (App Store): https://apps.apple.com/cd/app/audiobook-reader/id6758897043
- Android Authority, best ebook reader apps: https://www.androidauthority.com/best-ebook-reader-apps-3581520
- iTechGuides, best ebook readers for Android: https://www.itechguides.com/10-best-ebook-readers-on-android-app-guide-for-2026/

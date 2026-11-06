# Bookee

Audiobook player that streams from your Google Drive. No server, nothing stored on the phone.

- Streams with HTTP Range requests (seeking works, no download)
- Resumes exactly where you stopped (backs up 3 s)
- Progress syncs between devices through a hidden file in your own Drive (appDataFolder)
- Background playback, lock-screen/Bluetooth controls, speed, sleep timer
- Library rules: a loose audio file in the chosen folder = one book; any folder containing audio = one book (files in natural order); nested up to 4 levels

## One-time Google setup (about 5 minutes)

1. console.cloud.google.com -> new project (e.g. "DriveShelf")
2. APIs & Services -> Library -> enable **Google Drive API**
3. OAuth consent screen -> External -> add your Google account as a **test user**.
   (Testing mode makes you re-consent about every 7 days. Setting the app to "In production"
   unverified avoids that and is fine for personal use.)
4. Credentials -> Create credentials -> **OAuth client ID** -> type **Android**
   - Package name: `com.claybird.driveshelf`
   - SHA-1: `91:D3:E2:20:03:74:C2:C0:DE:7C:0E:CA:85:A3:39:E3:F8:A2:DA:C7`
     (from the committed `app/debug.keystore`, so GitHub Actions builds match)
5. No google-services.json and no client secret goes in the app.

## Build

Push to GitHub; the Actions workflow builds `app-debug.apk` (Artifacts). Or open in Android Studio and run.

## Not done yet

Google TV UI (not planned).

## Ebooks (v0.5)

Books tab in the same library, scanned from the same Drive folder.

- Formats: EPUB, PDF, MOBI/AZW/AZW3 (best effort for KF8), FB2/FBZ, CBZ/CBR comics, DOCX, ODT, TXT, Markdown, RTF, HTML. DRM-protected files, DjVu and KFX are not supported.
- Reader: paged or scrolling, themes, fonts, size, spacing, margins, justification, hyphenation, brightness, tap zones and swipes. The volume keys are never used, so they keep controlling an audiobook.
- Contents, in-book search, bookmarks, colour highlights with notes, read aloud, audiobook mini-controls in the reader, whole-book progress and time left.
- Position, bookmarks and highlights sync through your own Drive app data (ebooks.json). Hiding works for both books and audiobooks.

## Android Auto

Audiobooks appear in the car's media list (most recently played first) with cover art; tap one to resume where you left off, or say "play <title>". Android Auto only lists apps from the Play Store unless you enable it: in the Android Auto app open Settings, tap Version ten times to unlock developer settings, then turn on **Unknown sources**. Ebooks are not shown in the car.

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

Cover art, bookmarks, per-book speed, offline pin, Google TV UI.

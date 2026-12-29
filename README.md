# Anime Drive Android (`Lumiere0101/anime-drive-android`)

Native Android offline companion app (Kotlin + Jetpack Compose, Material 3 Dark Mode default, Min SDK 26, Target SDK 35) for [`Lumiere0101/anime-auto-uploader`](https://github.com/Lumiere0101/anime-auto-uploader).

## Features
- **Google Drive Sync (`drive.readonly`)**: Automatically locates `Anime_MKV/_meta/download_history.json` & `last_run.json`, caches catalog in Room DB for offline browsing, and supports optional Folder ID / manual OAuth2 token override in Settings.
- **Latest (7 Days)**: Recent episodes with `720p`/`1080p`, `MKV`/`MP4`, file size, and live `Online` / `Downloading %` / `Offline Ready` badges.
- **Library**: Grouped by anime title with Jikan API v4 posters & synopses cached locally (Room + Coil 64 MB disk cache) to stay well under rate limits.
- **Offline Tab**: Displays total local storage used, **Play Built-in (Media3 ExoPlayer)**, **Open in External Player (MPV/VLC/MX)** via `FileProvider`, and **Delete Local File**.
- **Status Tab**: Displays `_meta/last_run.json` telemetry (last sync WIB, active mirror, Drive free/used space) + Sync Catalog button.
- **Background Resumable Downloader**: WorkManager `CoroutineWorker` with `dataSync` Foreground Service, 128 KB streaming buffer, safe HTTP `Range` resume (`206` vs `200` vs `416`), atomic `.part` -> `.mkv`/`.mp4` rename, stored in Scoped Storage (`getExternalFilesDir(null)/offline_anime/<Anime>/<Filename>`).

## Setup Google Drive Sign-In (SHA-1)
1. Open [Google Cloud Console](https://console.cloud.google.com/) -> enable **Google Drive API**.
2. Configure **OAuth consent screen** (External -> add your Gmail as a Test User, scope `https://www.googleapis.com/auth/drive.readonly`).
3. Create **OAuth 2.0 Client ID** -> **Android**:
   - Package name: `com.lumiere.animedrive`
   - SHA-1 fingerprint: copy from the `Print Debug APK Signing SHA-1` step in GitHub Actions logs (or your release keystore).
4. Alternatively, you can paste a temporary OAuth2 access token in **Status -> Drive Settings** to test immediately without SHA-1 setup.

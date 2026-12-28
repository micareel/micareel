<p align="center">
  <img src="docs/favicon.png" alt="MicaReel Icon" width="84" />
</p>

<h1 align="center">MicaReel</h1>

<p align="center">
  <strong>Windows 11 Fluent &amp; Android Media &amp; Extension Player</strong><br />
  Hardware-accelerated <code>libmpv</code> (Windows) &amp; <code>Media3/ExoPlayer</code> (Android) playback, <code>.cs3</code> extension support, Cloud Sync, DNS-over-HTTPS, and external download manager integration.
</p>

<p align="center">
  <a href="https://micareel.github.io/micareel/">Website</a> •
  <a href="https://github.com/micareel/micareel/releases/latest">Download Windows (.exe) • Android (.apk) • Linux (.deb)</a> •
  <a href="https://buymeacoffee.com/bughimer">Buy Me a Coffee</a>
</p>

> **Note:** By default, MicaReel does not bundle any video sources. Install repositories or local `.cs3` extensions to browse and stream content.

---

## Features

### Cross-Platform (Windows 11 & Android)
- **`.cs3` Extensions & Repositories** — Add repositories by URL/shortcode or import local `.cs3` files, filter by website genres/categories, paginate with per-section **Load More**, and use **`Install All`** on Android.
- **Full Content Support** — Movies, TV Series (with multi-season filters), Anime (**Sub / Dub**), and Live TV channels (`Watch Live`).
- **Cloud Sync & Account** — Sync your Watchlist, Favorites, Watch History (with exact resume timestamps), Watched Episodes, and Repositories across Windows 11 and Android.
- **All-Source Search** — Parallel search across all installed sources with live suggestions, recent searches, and type/source filters.
- **DNS-over-HTTPS (DoH)** — Switch between Cloudflare, Google, and AdGuard encrypted DNS in Settings.
- **Subtitles** — Embedded tracks, local `.srt` / `.vtt` files, online OpenSubtitles search, subtitle timing sync (`-0.5s / +0.5s`), size, color, and background box styling.

### Windows 11 Desktop
- **Fluent Windows 11 UI** — Custom integrated title bar with native DWM rounded corners, collapsible NavigationView sidebar, and Dark / AMOLED Light / Dracula / Lavender / Silent Blue / System themes.
- **Built-in `libmpv` Video Player** — Hardware-accelerated Direct3D11 playback tuned for smooth 4K/HEVC/HDR/HLS playback.
- **External Downloaders** — Send streams directly to **IDM**, **FDM**, or any custom `.exe` downloader.

### Android App
- **Material 3 UI & Cinematic Details** — Full-screen backdrop details page with rating, genre tags, cast, trailer button, `More Like This` recommendations, and smart **`Resume`** button.
- **Media3 / ExoPlayer Gestures** — Horizontal swipe-to-seek, vertical swipe for Brightness (left) & Volume (right), double-tap `-10s/+10s`, hold-for-`2x` speed, `+85s` skip intro, Picture-in-Picture (`PiP`), Sleep Timer, Audio Boost (`100%–200%`), and 5s Auto-Next episode countdown.
- **External Download Managers** — Send streams with headers & referer to **1DM**, **ADM**, **IDM+**, **VLC**, or browser.
- **Inbuilt APK Updater** — Auto-checks GitHub Releases on startup with live download progress and one-tap install.

---

## Download & Install

- **Windows 11:** Download **`MicaReel-Setup.exe`** from [GitHub Releases](https://github.com/micareel/micareel/releases/latest) or [micareel.github.io/micareel](https://micareel.github.io/micareel/) and double-click to install.
- **Android &amp; Android TV / FireStick:** Download **`MicaReel-Android.apk`** from [GitHub Releases](https://github.com/micareel/micareel/releases/latest) and install (includes Leanback TV banner + D-Pad remote navigation; allow *Install unknown apps* when prompted).
- **Linux (Ubuntu / Debian / Mint / Pop!_OS):** Download **`MicaReel-Linux.deb`** from [GitHub Releases](https://github.com/micareel/micareel/releases/latest) and install with `libmpv`:
  ```bash
  sudo apt install ./MicaReel-Linux-*.deb libmpv2
  ```

---

## Adding Extensions

1. Copy a repository URL, shortcode, or download a local `.cs3` extension file.
2. Open **MicaReel → Extensions**.
3. Click **`+ Add Repo` / `+ Repo`** to add a repository, or **`+ Local .cs3` / `+ .cs3`** to import a local `.cs3` file.

---

## Keyboard Shortcuts (Windows 11)

| Action | Shortcut |
| --- | --- |
| Switch Tabs (Home / Search / Extensions / Library / Settings) | `Ctrl + 1` – `Ctrl + 5` |
| Quick Search | `Ctrl + F` |
| Toggle Sidebar | `Ctrl + B` |
| Play / Pause | `Space` / `K` |
| Seek Backward / Forward (10s) | `←` / `→` |
| Volume Up / Down | `↑` / `↓` |
| Fullscreen / Mute / Close Player | `F` / `M` / `Esc` |

---

## Build from Source

Requires **JDK 17** (optional: copy `.env.example` to `.env` or set `FIREBASE_PROJECT_ID` & `FIREBASE_WEB_API_KEY` env vars for Cloud Sync):

```powershell
# Run Windows Desktop app
.\gradlew.bat :desktopApp:run --no-daemon

# Build Windows installer (.exe) (requires Inno Setup 6)
powershell -ExecutionPolicy Bypass -File .\scripts\build_oneclick_exe.ps1

# Install Android debug app to connected ADB device
.\gradlew.bat :androidApp:installDebug --no-daemon

# Build Android release APK
.\gradlew.bat :androidApp:assembleRelease --no-daemon
```

---

## Support

If you enjoy using **MicaReel**, consider supporting development:

[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-FFDD00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=000000)](https://buymeacoffee.com/bughimer)

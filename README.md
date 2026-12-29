<p align="center">
  <img src="docs/favicon.png" alt="MicaReel Icon" width="84" />
</p>

<h1 align="center">MicaReel</h1>

<p align="center">
  <strong>Cross-Platform Media Player for Windows 11, Linux, Android &amp; Android TV</strong><br />
  Hardware-accelerated <code>libmpv</code> (Windows &amp; Linux) and <code>Media3/ExoPlayer</code> (Android &amp; TV) playback, real-time <strong>Watch Together</strong>, Cloud Auto-Sync, DNS-over-HTTPS, and external download manager integration.
</p>

<p align="center">
  <a href="https://micareel.github.io/micareel/">Website</a> •
  <a href="https://github.com/micareel/micareel/releases/latest">Download Windows (.exe) • Android / TV (.apk) • Linux (.deb)</a> •
  <a href="https://discord.gg/eZ4xN6TCF">Discord</a> •
  <a href="https://buymeacoffee.com/bughimer">Buy Me a Coffee</a>
</p>

> **Note:** MicaReel does not host, bundle, or link any video sources or extensions. Add your own repository URL or shortcode inside the app.

---

## Features

### Cross-Platform (Windows 11, Linux, Android & Android TV)
- **Watch Together (Real-Time Party Sync)** — Create a 6-character room code right next to the **Play** button and watch in real-time sync with friends across Windows, Linux, and Android (play/pause + auto drift correction + full stream headers).
- **Cloud Auto-Sync & Account** — Automatically pulls on launch and syncs Watchlist, Favorites, Watch History (with exact resume timestamps), Watched Episodes, and Repositories across all your devices.
- **Direct `.cs3` File Association** — Tap or double-click any `.cs3` file on Windows or Android to open and import it straight into MicaReel.
- **Grouped All-Source Search** — Parallel search across all installed sources grouped into clean per-source sections (`15 found`, `View all →`) with live suggestions, recent searches, and type filters. Results stay preserved when navigating back.
- **Full Content Support** — Movies, TV Series (multi-season filters), Anime (**Sub / Dub**), and Live TV channels (`Watch Live`).
- **Optional App Lock / Parental PIN** — Protect app launch with a 4–6 digit PIN from Settings.
- **DNS-over-HTTPS (DoH)** — Switch between Cloudflare, Google, and AdGuard encrypted DNS in Settings.
- **Subtitles** — Embedded tracks (defaulting to English), local `.srt` / `.vtt` files, online OpenSubtitles search, timing sync (`-0.5s / +0.5s`), size, color, and background box styling.

### Windows 11 & Linux Desktop
- **Fluent Desktop UI** — Custom integrated title bar (native DWM rounded corners on Windows 11), collapsible NavigationView sidebar with extension update badges, and Dark / AMOLED Light / Dracula / Lavender / Silent Blue / System themes.
- **Built-in `libmpv` Video Player** — Hardware-accelerated 4K playback, **`+85s` Skip Intro (`I`)**, in-player source switcher, episode switcher, Always-on-Top pin, snapshot (`F12`), and hardware media keys support.
- **External Downloaders** — Send streams (with headers/referer via local proxy) directly to **IDM**, **FDM**, or any custom `.exe` downloader.
- **Extension Auto-Update Safety** — Validates extension manifests before replacing existing files and tracks repository origins so updates never overwrite another repo's plugin.

### Android & Android TV / FireStick
- **Android TV Optimized** — Leanback 16:9 TV banner, D-Pad focus highlights on posters, and full TV remote controls inside the video player (OK, Left/Right seek, Back).
- **Material 3 UI & Cinematic Details** — Full-screen backdrop details page with rating, genres, cast, trailer button, `More Like This` recommendations, smart **`Resume`** button, and pull-to-refresh on Home.
- **Media3 / ExoPlayer Player** — Swipe-to-seek, vertical Brightness/Volume gestures (with system edge-zone guards), double-tap `-10s/+10s`, hold-for-`2x`, `+85s` skip intro, live **battery percentage** indicator, Picture-in-Picture (`PiP`), Sleep Timer, Audio Boost (`100%–200%`), Netflix-style Episodes picker, and 5s Auto-Next countdown.
- **External Download Managers** — Send streams with headers & referer to **1DM**, **ADM**, **IDM+**, **VLC**, or browser.
- **Inbuilt APK Updater** — Auto-checks GitHub Releases on startup with live download progress and one-tap install.

---

## Download & Install

- **Windows 11:** Download **`MicaReel-Setup.exe`** from [GitHub Releases](https://github.com/micareel/micareel/releases/latest) or [micareel.github.io/micareel](https://micareel.github.io/micareel/) and double-click to install.
- **Android & Android TV / FireStick:** Download **`MicaReel-Android.apk`** from [GitHub Releases](https://github.com/micareel/micareel/releases/latest) and install (allow *Install unknown apps* when prompted).
- **Linux (Ubuntu / Debian / Mint / Pop!_OS):** Download **`MicaReel-Linux.deb`** from [GitHub Releases](https://github.com/micareel/micareel/releases/latest) and install with `libmpv2`:
  ```bash
  sudo apt install ./MicaReel-Linux-*.deb libmpv2
  ```

---

## Adding Extensions

1. Find a repository URL or shortcode on your own (e.g., via Google search).
2. Open **MicaReel → Extensions** and click **`+ Add Repo` / `+ Repo`**.
3. Paste the URL/shortcode, add the repository, and install any plugin you need.
*(You can also double-click/tap any local `.cs3` file directly to import it into MicaReel.)*

---

## Keyboard Shortcuts (Desktop)

| Action | Shortcut |
| --- | --- |
| Switch Tabs (Home / Search / Extensions / Library / Settings) | `Ctrl + 1` – `Ctrl + 5` |
| Quick Search | `Ctrl + F` |
| Toggle Sidebar | `Ctrl + B` |
| Play / Pause | `Space` / `K` / Media Play-Pause |
| Seek Backward / Forward (10s) | `←` / `→` |
| Skip Intro (+85s) | `I` |
| Volume Up / Down | `↑` / `↓` |
| Sources / Episodes / Audio & Subs | `S` / `E` / `C` |
| Subtitle Sync (-0.5s / +0.5s) | `G` / `B` |
| Pin Always on Top / Snapshot | `T` / `F12` |
| Fullscreen / Mute / Close Player | `F` / `M` / `Esc` |

---

## Build from Source

Requires **JDK 17** (optional: copy `.env.example` to `.env` or set `FIREBASE_PROJECT_ID` & `FIREBASE_WEB_API_KEY` env vars for Cloud Sync & Watch Together):

```powershell
# Run Desktop app (Windows / Linux)
.\gradlew.bat :desktopApp:run --no-daemon

# Build Windows installer (.exe) (requires Inno Setup 6)
powershell -ExecutionPolicy Bypass -File .\scripts\build_oneclick_exe.ps1

# Build Linux package (.deb)
./gradlew :desktopApp:packageDeb --no-daemon

# Install Android debug app to connected ADB device
.\gradlew.bat :androidApp:installDebug --no-daemon

# Build Android release APK
.\gradlew.bat :androidApp:assembleRelease --no-daemon
```

---

## Support

MicaReel is free and open-source. We have a **$200/month** development goal — if you enjoy using MicaReel, consider buying a coffee to support ongoing updates:

[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-FFDD00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=000000)](https://buymeacoffee.com/bughimer)

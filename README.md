<p align="center">
  <img src="docs/favicon.png" alt="MicaReel Icon" width="84" />
</p>

<h1 align="center">MicaReel</h1>

<p align="center">
  <strong>Windows 11 Fluent Desktop Media &amp; Extension Player</strong><br />
  Hardware-accelerated VLCJ playback, <code>.cs3</code> extension support, DNS-over-HTTPS, and IDM/FDM download integration.
</p>

<p align="center">
  <a href="https://micareel.github.io/micareel/">Website</a> •
  <a href="https://github.com/micareel/micareel/releases/latest/download/MicaReel-Setup-1.0.0.exe">Download Installer (.exe)</a> •
  <a href="https://cloudstream.miraheze.org/wiki/List_of_extensions">Extensions List</a> •
  <a href="https://buymeacoffee.com/bughimer">Buy Me a Coffee</a>
</p>

> **Note:** By default, MicaReel does not bundle any video sources. Install repositories or local `.cs3` extensions to browse and stream content.

---

## Features

- **Windows 11 Fluent UI** — Custom integrated title bar with native DWM rounded corners & animations, collapsible NavigationView sidebar, and Dark / AMOLED Light / Silent Blue / System themes.
- **Inbuilt VLCJ Video Player** — Direct one-click playback with local HLS `.m3u8` & HTTP Range proxy, auto-resume, auto-hide controls, and VLC / Browser fallback via the `⋮` menu.
- **Extensions & Repositories** — Add repositories by URL or shortcode, install local `.cs3` files, filter by status or language, with persistent plugin preferences and automatic `DexCache` cleanup.
- **External Downloaders** — Send streams directly to **IDM**, **FDM**, or any custom `.exe` downloader.
- **DNS-over-HTTPS (DoH)** — Switch between Cloudflare, Google, and AdGuard encrypted DNS in Settings.
- **Library & Watch History** — Bookmarks, Continue Watching, and All-Sources search.

---

## Download & Install (Windows 11)

1. Download **`MicaReel-Setup-1.0.0.exe`** from [Releases](https://github.com/micareel/micareel/releases/latest/download/MicaReel-Setup-1.0.0.exe) (or via [micareel.github.io/micareel](https://micareel.github.io/micareel/)).
2. Double-click the `.exe` — it installs automatically in one click and launches **MicaReel** right away.
3. *(Recommended)* Install [VLC Media Player](https://www.videolan.org/vlc/) for hardware-accelerated inbuilt playback.

---

## Adding Extensions

1. Browse community repositories on the [List of Extensions](https://cloudstream.miraheze.org/wiki/List_of_extensions) and copy a repository URL or shortcode.
2. Open **MicaReel → Extensions** (`Ctrl + 3`).
3. Click **`+ Add Repo`** → **`Paste`** → **`Add Repository`**, or click **`+ Local .cs3`** to install a `.cs3` file from your PC.

---

## Keyboard Shortcuts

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

Requires **JDK 17** (and **Inno Setup 6** for packaging the one-click `.exe` installer):

```powershell
# Run desktop app
.\gradlew.bat :desktopApp:run --no-daemon

# Build one-click Windows installer (.exe)
powershell -ExecutionPolicy Bypass -File .\scripts\build_oneclick_exe.ps1
```

---

## Support

If you enjoy using **MicaReel**, consider supporting development:

[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-FFDD00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=000000)](https://buymeacoffee.com/bughimer)

---

## Code Signing Policy

Free code signing provided by [SignPath.io](https://signpath.io/), certificate by [SignPath Foundation](https://signpath.org/).

- **Maintainers & Authors:** [micareel](https://github.com/micareel)
- **Build & Signing:** Official Windows releases are built automatically via GitHub Actions and submitted to SignPath.io without manual intervention.

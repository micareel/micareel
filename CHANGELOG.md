# MicaReel Changelog

## v2.0.0

### Highlights
- **Multi-Profile Support (Desktop & Android):** Create, switch, edit name/avatar, and delete profiles with separate history, watchlist, and playback progress (`library_<id>.json`). Includes **8 built-in illustrated vector avatars** (`Classic`, `Cool`, `Kitty`, `Bot`, `Cinema`, `Gamer`, `Chill`, `VIP`).
- **Dedicated Inbuilt Offline Downloads (Desktop & Android):**
  - New **Downloads** tab with **Series Folders** (expandable/collapsible, progress bar, green tick `✓`, total folder size, `Delete Folder`).
  - **Direct MP4 & Native HLS (`.m3u8`)** downloading with **4x parallel segment downloads** and **256 KB** MP4 buffer for faster speeds.
  - Live download speed (`MB/s`), exact segment progress (`parts`), resolution & language/source label, **`Play Offline`** (plus online `Play` while downloading), and **`Change` / `Switch Source`** with a scrollable list and live **link health & latency (`ms`)**.
  - **Download Queue:** Configurable max simultaneous downloads (`1` / `2` / `3 at a time`) in Settings.
  - **`⬇ Download All`** button on Series episodes; clicking **`⬇`** starts inbuilt download immediately without popup (external downloaders like IDM/FDM moved to **`⋮` → `Download with...`** on Desktop).
- **YouTube / Netflix-Style Seek Bar (Desktop & Android):**
  - Shows **unloaded track**, **buffered/loaded-ahead bar**, **played progress bar**, and a **floating scrub timestamp preview**.
  - Displays `+XXs loaded` ahead indicator when buffered.
- **Multi-Source Health Indicator:** Green (`< 600 ms`), Yellow (`≥ 600 ms`), and Red (`Down`) dots + latency inside player **Sources** lists and **Switch Download Source** popups.
- **Smart Next-Episode Pre-Load:** Automatically pre-loads next episode links and subtitles in memory when the current episode reaches **70%** with healthy buffer — zero disk usage, instant Next playback.
- **Android / TV Polish:**
  - **Auto Picture-in-Picture (PiP)** when pressing Home during playback.
  - **Double-Back to Exit** protection on the main screen.
  - **Storage & Cache** size readout with 1-click **Clear Cache** in Settings.
- **Desktop Upgrades:**
  - **`Install All (N)`** button in Extensions toolbar.
  - **Categorized Settings** filter tabs (`All`, `Appearance`, `Downloads`, `Network`, `Security`, `Storage`, `Support`).
  - Selected source is always pinned first on the top **Website / Source** bar on both Desktop and Android.
- **4-Step Interactive Onboarding Wizard:** Pure black full-screen setup guide with progress dots and shortcode/URL repository resolution.
- **App Lock & Biometrics:** Full-screen PIN lock on Desktop & Android with **Fingerprint / Face Unlock** support on Android.
- **Bug Fixes:**
  - Fixed stale download job overwriting progress/size after switching source.
  - Fixed false `0.0 MB` completed downloads on HLS/webpage responses.
  - Fixed background extraction cancelling when switching to the Downloads tab.
  - Fixed `StandaloneCoroutine was cancelled` notice popup on Android.
  - Blocked third-party extension donation popups inside MicaReel.

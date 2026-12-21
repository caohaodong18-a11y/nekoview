<div align="center">

# 🐾 Nekoview · 喵映

### A Stylized Zine & Sticker-Collage Video Player for Android

**`libmpv (Vulkan / gpu-next)` · 120Hz Integer-Multiple Refresh Matching · 19 Built-in GLSL Shaders · GPU Debanding & Real-Time Color Tuning · Native Cloud Drives & WebDAV · Android 15/16/17 16KB Page-Aligned**

<p>
  <a href="https://github.com/caohaodong18-a11y/nekoview/releases/latest"><img src="https://img.shields.io/github/v/release/caohaodong18-a11y/nekoview?style=for-the-badge&color=E8FF3B&labelColor=0F1016" alt="Latest Release" /></a>
  <a href="https://github.com/caohaodong18-a11y/nekoview/actions"><img src="https://img.shields.io/github/actions/workflow/status/caohaodong18-a11y/nekoview/android-build.yml?style=for-the-badge&color=FF2E88&labelColor=0F1016" alt="CI Build" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(16KB%20Aligned)-00F0FF?style=for-the-badge&labelColor=0F1016" alt="Android 16KB" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MITNC--1.0%20(No%20Claude)-FF2E88?style=for-the-badge&labelColor=0F1016" alt="MITNC-1.0 (No Claude)" /></a>
</p>

<p>
  <b>English</b> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <a href="README.ja.md">日本語</a>
</p>

<p>
  <a href="https://github.com/caohaodong18-a11y/nekoview/releases/latest"><b>⬇️ Download Latest APK (arm64-v8a)</b></a>
</p>

</div>

---

## ✨ Why Nekoview?

Most mobile video players look like cold file managers. **Nekoview** combines **enthusiast-grade `libmpv` playback** with a bold, tactile **Cyberpunk Cat × Zine Sticker-Collage UI** built in Jetpack Compose:

- 🎨 **Ultra-Stylized Zine & Sticker UI**
  - **Dual Themes**: Switch instantly between **Night Zine** (deep charcoal print canvas + acid yellow / cyber magenta) and **Daylight Paper** (warm Japanese zine paper + crisp ink borders & offset shadows).
  - **Open Palette Studio**: 4 curated street-zine color schemes **plus a full custom HSV primary/secondary color tuner** — make the entire player truly yours.
  - **Tactile Micro-Interactions**: Die-cut sticker cards with washi tape strips, cinema ticket hero cards, spring press physics + haptics, clickable blinking black cat mascot, `"WATCHED ✓"` fluorescent episode stamps, and a **tilting cat-ear film-strip progress scrubber** in the player HUD.
  - **Adaptive Tablet & Phone Shell**: Automatic `NavigationRail` on tablets / foldables and `NavigationBar` on phones.

- ⚡ **`libmpv` (`gpu-next` / Vulkan / `libplacebo` / `libass`) + Judder-Free Refresh Matching**
  - **Enthusiast Visual Pipeline**: 3 GPU rendering quality profiles (Performance / Balanced HQ `ewa_lanczos` / Reference `ewa_lanczossharp` + `SSimDownscaler`), toggleable **GPU Debanding**, `fruit` dithering, Wide Color Gamut / HDR window support, real-time contrast/saturation/gamma/sharpen sliders, native-res ASS/SSA subtitles, HDR tone mapping (`Spline`, `BT.2446a`, `Hable`), persistent GPU shader cache, A-B loop, frame stepping, and night dialogue compression.
  - **Zero-Jelly Integer-Multiple Refresh Matching**: Automatically switches Android display refresh rate to an exact integer multiple of the video frame rate (e.g. `23.976 / 24 fps → 120 Hz` 5×, `30 fps → 60 / 120 Hz`) with async `DisplayListener` sync and `display-resample` pacing — eliminating 60Hz 3:2 pulldown judder with zero interpolation artifacts.

- 🔥 **19 Built-in GLSL Super-Resolution, Denoise & Sharpening Shaders**
  - **Anime4K v4.0.1** complete official multi-stage presets (Mode A / A+ / B / C Denoise, with smart auto-activation for anime)
  - **FSRCNNX** (`x2 8-0-4-1` & `x2 16-0-4-1`), **AMD FSR**, **SSimSuperRes**, **SSimDownscaler**, **CAS**, **Adaptive Sharpen**, **KrigBilateral** chroma upscaling, plus a custom external `.glsl` slot.

- ☁️ **Built-in Multi-Connection Range Proxy & Cloud Drives**
  - Native **Quark Drive** (QR code login), **Baidu Netdisk**, and **WebDAV / Alist / OpenList**.
  - **In-Process Parallel HTTP Range Proxy (`127.0.0.1`)**: Breaks single-connection cloud throttling with 4/8/12 parallel chunk streams, 32-request-per-host OkHttp pool, single-flight 401/403 link renewal, and real-time throughput reporting.
  - **Smart Poster Wall & Scraper**: Zero-key **Bangumi v0** anime scraping (with multi-bracket subgroup parsing, bilingual title splitting, CJK folder priority, and strict relevance threshold) + optional **TMDB (v3/v4)** for movies & TV series, plus automatic same-folder external subtitle matching.

---

## 🏗️ Architecture Overview

```text
app/src/main/java/io/nekoview/player/
├── core/
│   ├── engine/       # PlayerEngine abstraction, MpvEngine,
│   │                 # FrameInterpolationPlanner, DisplayRefreshController, PlaybackSessionCoordinator
│   ├── cloud/        # QuarkDriveProvider, QuarkQrAuth, BaiduDriveProvider, WebDavProvider, LocalRangeProxyServer
│   ├── media/        # FilenameParser (multi-bracket subgroup parser), SubtitleMatcher
│   ├── scraper/      # DualSourceScraper (Bangumi v0 + TMDB), MediaLibraryStore (atomic JSON)
│   ├── shaders/      # 19 bundled GLSL shaders + custom shader chain builder
│   └── store/        # AppPreferences (themes, custom palette, watch history, engine prefs)
└── ui/
    ├── theme/        # ZineTheme (Day/Night + HSV customizer), StickerCard, TicketCard, InteractiveNekoMascot
    ├── home/         # Scrapbook HomeScreen (cinema ticket hero, quick stickers, surprise episode dice)
    ├── library/      # Poster Zine LibraryScreen, Cloud SourcesScreen, Palette Studio SettingsScreen
    └── player/       # PlayerActivity, PlayerGestures, PlayerControls (translucent cat-ear film scrubber HUD)
```

---

## 🚀 Installation & Verification

1. Download `app-arm64-v8a-debug.apk` from [**GitHub Releases**](https://github.com/caohaodong18-a11y/nekoview/releases/latest).
2. Install directly on any `arm64-v8a` Android 8.0+ device (fully verified **11/11 `OK-16KB`** ELF page alignment for Android 15/16/17).
3. *(Optional)* For movies & live-action TV metadata, grab a free API key or Read Access Token at [TMDB Settings](https://www.themoviedb.org/settings/api) and paste it into **Settings → TMDB API Key**. Anime scraping via Bangumi works out of the box with **zero API key**.

---

## 🛠️ Building from Source

```bash
git clone https://github.com/caohaodong18-a11y/nekoview.git
cd nekoview
# Run JVM unit tests
gradle :app:testDebugUnitTest
# Build arm64-v8a APK
gradle :app:assembleDebug
```

> Note: GitHub Actions (`.github/workflows/android-build.yml`) automatically downloads all 19 upstream GLSL shaders into `app/src/main/assets/shaders/`, executes all unit tests, builds the `arm64-v8a` APK, and enforces 16KB ELF `PT_LOAD` alignment checks.

---

## ❤️ Credits & Open-Source Ecosystem

- [mpv-android-lib](https://github.com/abdallahmehiz/mpv-android-lib) / [mpv](https://mpv.io/)
- [Anime4K](https://github.com/bloc97/Anime4K), [FSRCNNX](https://github.com/igv/FSRCNN-TensorFlow), [KrigBilateral](https://gist.github.com/igv/a015fc885d5c22e6891820ad89555637), [Bangumi API](https://bangumi.github.io/api/), [TMDB](https://www.themoviedb.org/)

---

## 📄 License

Original source code, assets, and documentation in this repository are licensed under **[MITNC-1.0 (MIT + NO CLAUDE)](LICENSE)** (`LicenseRef-MITNC-1.0`). It grants permissive MIT-style rights to everyone **except** Anthropic, PBC, its affiliates, crawlers, and products (e.g. Claude / Claude Code / ClaudeBot).

> Third-party dependencies (including `mpv-android-lib` / `libmpv` and upstream GLSL shaders downloaded during build) remain subject to their respective upstream licenses.

---

<div align="center">
  <b>If Nekoview makes watching anime & movies more fun, consider giving it a ⭐ Star or Fork!</b>
</div>

# WeLoad — Antigravity Project Instructions & Architecture Rules

You are working on **WeLoad** (`v1.6.0`), the unified cross-platform 4K Video, Best Audio, 1:1 Cover Art, Playlist & Batch Downloader for **Android** (`com.weload.app`) and **Windows** (`WeLoad.exe` / `WeLoad-Setup.exe`).

## Architecture Overview
- `android/`: Pure Kotlin + Jetpack Compose + Material 3 app (`namespace = "com.weload.app"`, `applicationId = "com.weload.app"`).
  - Zero native `.so` binaries so APKs pass Google Play Protect and OEM security scanners cleanly.
  - `engine/NewPipeEngine.kt`: 5-client YouTube cascade (`VISIONOS` + `ANDROID_VR 1.60.19` + `ANDROID 20.10.38` + `IOS 20.03.02` + `NewPipeExtractor v0.26.5`) with `visitorData` (`X-Goog-Visitor-Id`), automatic cross-client stream fallback on HTTP 403, `MediaMuxer` MP4+M4A muxing, `extractAdtsAudioFromMp4` ADTS AAC frame conversion + ID3v2.3 (`TIT2`, `TPE1`, `TALB`, `APIC` 1:1 square cover) tagging, and Android 10–15 `MediaStore.Downloads` actual path resolution.
  - `engine/SocialMediaEngine.kt`: Facebook (Watch/Video/Reels `progressive_url`), Instagram (Polaris GraphQL + Embed + Mobile), TikTok (`tikwm`), X/Twitter, Threads, LinkedIn, Spotify (`open.spotify.com/track/`), SoundCloud, Bandcamp, Reddit, Pinterest, Vimeo, Dailymotion, and universal HTML5/HLS `.m3u8` downloader.
  - `browser/BrowserTabManager.kt` & `engine/WebViewExtractorEngine.kt`: Built-in Multi-Tab Mobile Browser with Web AdBlocker Shield and Live HTML5/HLS Video Fetcher.
  - Storage: `Download/WeLoad/Video`, `Download/WeLoad/Audio`, `Download/WeLoad/Covers`.
  - Signing: Reads `android/keystore.properties` or `WELOAD_KEYSTORE_*` env vars (never hardcode secrets in Gradle files).
- `windows/`: C# (.NET Framework 4.x WinForms) desktop app & single-file installer.
  - `WeLoad.cs`: Main application with Multi-Link Batch Download (`EnqueueBatchUrls`), 1:1 square cover cropping, browser cookie support, FFmpeg auto-discovery & single-stream MP4 fallback, persistent queue & history (`%LocalAppData%\WeLoadWindows`), and Electric Blue dark theme.
  - `Installer.cs`: Single-file Setup Wizard (`%LocalAppData%\Programs\WeLoad`) with verified `Uninstall.bat` (`WeLoad.exe`, `WeLoad.lnk`, `HKCU\...\Uninstall\WeLoad`).
  - `QaTests.cs`: 10 automated QA tests invoked via `WeLoad.exe --qa-test`.
  - Build: Run `cmd /c build.bat` inside `windows/`.
- `releases/`: Distributable release binaries (`WeLoad.exe`, `WeLoad-Setup.exe`, and `WeLoad-v1.6.0.apk`).

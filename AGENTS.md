# WeLoad — Antigravity Project Instructions & Architecture Rules

You are working on **WeLoad** (`v1.7.1` unified for Android & Windows), the unified cross-platform 4K Video, Best Audio, 1:1 Cover Art, Playlist & Batch Downloader for **Android** (`com.weload.app`) and **Windows** (`WeLoad.exe` / `WeLoad-Setup.exe`).

## Architecture Overview
- `android/`: Pure Kotlin + Jetpack Compose + Material 3 app (`namespace = "com.weload.app"`, `applicationId = "com.weload.app"`).
  - Zero custom native media `.so` binaries (APK contains only 4 AndroidX `libandroidx.graphics.path.so` files).
  - `engine/NewPipeEngine.kt`: 5-client YouTube cascade (`ANDROID_VR 1.65.10` + `ANDROID 20.10.38` + `IOS 20.03.02` + `VISIONOS 0.1` + `NewPipeExtractor v0.27.2`) with `visitorData` (`X-Goog-Visitor-Id`), YouTube Music `WEB_REMIX` artist/album/playlist/continuation support, automatic cross-client stream fallback on HTTP 403, `MediaMuxer` MP4+M4A muxing, `extractAdtsAudioFromMp4` ADTS AAC frame conversion + ID3v2.3 (`TIT2`, `TPE1`, `TALB`, `APIC` 1:1 square cover) tagging, and Android 10–15 `MediaStore.Downloads` actual path resolution.
  - `engine/SocialMediaEngine.kt`: Facebook (Watch/Video/Reels `progressive_url`, `browser_native_*`, embedded `dash_manifest` MPD + `MediaMuxer`), Instagram (JSON-guarded GraphQL + Embed + WebView), TikTok (`tikwm` + HTML fallback), X/Twitter (`api.fxtwitter.com` primary), Threads, LinkedIn, Spotify (`open.spotify.com/track|playlist|album` & `spotify.link` via embed `__NEXT_DATA__`), SoundCloud, Bandcamp, Reddit (`<shreddit-player>` + DASH `MediaMuxer`), Pinterest, Vimeo (`player.vimeo.com/video/{id}/config`), Dailymotion (`player/metadata` + `dai.ly/`), and universal HTML5/HLS `.m3u8` downloader.
  - `browser/BrowserTabManager.kt` & `engine/WebViewExtractorEngine.kt`: Built-in Multi-Tab Mobile Browser with Web AdBlocker Shield, optional `AppSettings.keepBrowserCookies` persistence toggle (default `false`), and Live HTML5/HLS Video Fetcher.
  - Storage: `Download/WeLoad/Video`, `Download/WeLoad/Audio`, `Download/WeLoad/Covers`.
  - Signing: Reads `android/keystore.properties` or `WELOAD_KEYSTORE_*` env vars (never hardcode secrets in Gradle files).
- `windows/`: C# (.NET Framework 4.x WinForms) desktop app & single-file installer.
  - `WeLoad.cs`: Main application (`v1.7.1`) with bundled `yt-dlp 2026.12.12`, auto JS runtime detection (`deno`/`node`/`bun`), non-media thumbnail URL rejection & corrupted job auto-healing, native fallback APIs (Vimeo, Dailymotion/`dai.ly`, FxTwitter/VxTwitter, TikWM, Spotify Track/Playlist/Album/`spotify.link`, Facebook, Instagram), Multi-Link Batch Download (`EnqueueBatchUrls`), 1:1 square cover cropping, `cookies.txt` & browser cookie support (including YouTube retry), Built-in WebView2 browser with optional `Keep Login` toggle, In-App GitHub Release Updater (with SHA-256 verification), FFmpeg auto-discovery & single-stream MP4 fallback, persistent queue & history (`%LocalAppData%\WeLoadWindows`), and Electric Blue dark theme.
  - `Installer.cs`: Single-file Setup Wizard (`%LocalAppData%\Programs\WeLoad`) with verified `Uninstall.bat` (`WeLoad.exe`, `WeLoad.lnk`, `HKCU\...\Uninstall\WeLoad`).
  - `QaTests.cs`: 11 automated QA tests invoked via `WeLoad.exe --qa-test`.
  - Build: Run `cmd /c build.bat` inside `windows/`.
- `releases/`: Distributable release binaries (`WeLoad.exe`, `WeLoad-Setup.exe`, and `WeLoad-v1.7.1-release.apk`).

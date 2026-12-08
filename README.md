# WeLoad — Universal 4K Video, Best Audio & Playlist Downloader

> **App Name:** WeLoad  
> **Version:** `v1.5.0` (Unified Evolution of Social Downloader, Sociaload v2.5 & Videoload PHDownloader v1.5)  
> **Platforms:** Android 7.0–15+ (`com.weload.app` — Kotlin / Jetpack Compose / Material 3) & Windows 10/11 (`.NET` C# WinForms + Single-File Setup Wizard)

---

## ✨ মূল বৈশিষ্ট্যসমূহ (Key Features)

1. **৫-ক্লায়েন্ট YouTube ও YouTube Music ইঞ্জিন (Zero Native Binary, Play Protect Safe):**
   - `VISIONOS` (`0.1` + `visitorData` `X-Goog-Visitor-Id`) + `ANDROID_VR` (`1.60.19`) + `ANDROID` (`20.10.38` প্রি-মাক্সড `itag=18`) + `IOS` (`20.03.02`) + `NewPipeExtractor` (`v0.26.5`) ক্যাসকেড।
   - ডাউনলোড চলাকালীন কোনো এক ক্লায়েন্টের স্ট্রিম URL মোবাইল নেটওয়ার্কে `HTTP 403` দিলে স্বয়ংক্রিয়ভাবে বিকল্প ক্লায়েন্টের স্ট্রিমে সুইচ করে ডাউনলোড সম্পন্ন করে।
2. **কন্টেইনার-সেফ MP3 (ADTS AAC) + ১:১ স্কয়ার মিউজিক কভার আর্ট ও ID3v2.3 ট্যাগ:**
   - Android-এ `extractAdtsAudioFromMp4()` দিয়ে MP4/M4A অডিওকে খাঁটি ADTS ফ্রেম স্ট্রিমে (`0xFF 0xF1`) রূপান্তর করে **ID3v2.3 (`TIT2`, `TPE1`, `TALB`, `APIC` ১:১ কভার আর্ট)** এমবেড করা হয়।
   - Windows-এ `--embed-thumbnail` ও `ThumbnailsConvertor:-vf crop=ih:ih` দিয়ে ১:১ কভার আর্ট এমবেড হয়।
3. **সর্বজনীন সাইট সাপোর্ট (Universal Social, Audio & Web Downloader):**
   - **ভিডিও ও সোশ্যাল:** YouTube, Facebook (Watch / Video / Reels `progressive_url`), Instagram (Polaris GraphQL + Embed), TikTok (HD নো-ওয়াটারমার্ক), X (Twitter), Threads, LinkedIn, Reddit, Pinterest।
   - **সর্বজনীন Adult ও Tube সাইট সাপোর্ট + Headless Chromium WebView Extractor:** Pornhub, RedTube, YouPorn, Tube8, Thumbzilla, XVideos, XNXX, xHamster (MP4 ও HLS মাস্টার প্লেলিস্ট), SpankBang (4K–240p), Eporner (4K–240p XHR + Direct), Beeg, Motherless, HQPorner, PornTrex, TnaFlix, SxyPrn, MissAV, Jable, সব ধরনের KVS টিউব প্লেয়ার, JSON-LD `VideoObject` এবং যেকোনো সাধারণ HTML5 `<video>` / fMP4 ও AES-128 HLS `.m3u8` ওয়েবপেজ (সেশন কুকি ও User-Agent ফরওয়ার্ডিংসহ)।
   - **বিল্ট-ইন মাল্টি-ট্যাব AdBlock মোবাইল ব্রাউজার ও লাইভ ভিডিও ফেচার (Android):** ৩-সুইচ AdBlocker Shield (অ্যাড নেটওয়ার্ক, পপআপ/ক্যাম রিডাইরেক্ট ও VAST প্রি-রোল স্কিপার), ইন-পেজ `⬇ Download` ব্যাজ ও প্লেয়ার ফেচার বার, লাইভ `.mp4`/`.m3u8` স্ট্রিম স্নিফার, ইন-ব্রাউজার কোয়ালিটি সিলেক্টর শিট, বুকমার্ক/হিস্ট্রি, ইনকগনিটো ও ডেস্কটপ মোড এবং DuckDuckGo / Pornhub / Google / YouTube কুইক সার্চ।
   - **অডিও ও মিউজিক:** YouTube Music, Spotify Track (`open.spotify.com/track/...` অফিশিয়াল কভার + অডিও রেজোলিউশন), SoundCloud (ট্র্যাক ও `/sets/`), Bandcamp (ট্র্যাক ও `/album/`)।
4. **মাল্টি-লিংক ব্যাচ ডাউনলোড ও প্লেলিস্ট পাওয়ার কন্ট্রোল (Android ও Windows উভয়ই):**
   - একসাথে একাধিক লিংক পেস্ট করলে স্বয়ংক্রিয়ভাবে শনাক্ত করে এক ক্লিকেই **Batch Download (`⚡ একসাথে ডাউনলোড`)** কিউতে যোগ করে।
   - প্লেলিস্টে তাৎক্ষণিক সার্চ/ফিল্টার, `01 - Title` অটোমেটিক ট্র্যাক নাম্বারিং, **Invert Selection** এবং ১-ট্যাপ সিঙ্গেল ট্র্যাক ডাউনলোড।
5. **স্মার্ট কিউ, ফেইল্ড-লিংক সেভ ও Android 10–15 Scoped Storage সাপোর্ট:**
   - নেটওয়ার্ক ড্রপ হলে HTTP 206 বাইট-রেঞ্জ রিজিউম এবং ফেইল হওয়া লিংক স্বয়ংক্রিয়ভাবে সেভ থাকে।
   - Android 10–15 `MediaStore.Downloads`-এ প্রকৃত ফাইল পাথ রেজোলিউশন, রিনেম ও ডিলিট সাপোর্ট (`Download/WeLoad/`)।
6. **নতুন WeLoad ব্র্যান্ডিং ও সম্পূর্ণ বাংলা/ইংরেজি অনুবাদ:**
   - নতুন ইলেকট্রিক ব্লু-ইন্ডিগো **WeLoad** আইকন ও ডার্ক/লাইট থিম।
   - নতুন অ্যান্ড্রয়েড প্যাকেজ আইডি `com.weload.app` — আগের পুরোনো অ্যাপ মুছে না ফেলেই পাশাপাশি ইনস্টল করা যাবে।

---

## 📂 প্রজেক্ট কাঠামো (Directory Structure)

```text
WeLoad/
├── README.md                        <- এই প্রজেক্ট গাইড
├── AGENTS.md                        <- Antigravity AI মেমোরি ও ডেভেলপমেন্ট রুলস
├── GEMINI.md                        <- Gemini / Antigravity কনটেক্সট রুলস
├── assets/
│   └── weload_logo.png              <- অফিশিয়াল 512x512 WeLoad লোগো
├── android/                         <- WeLoad Android অ্যাপ (Kotlin + Jetpack Compose)
│   ├── app/build.gradle.kts         <- Package ID: com.weload.app (v1.0.0)
│   ├── keystore.properties.example  <- রিলিজ সাইনিং কী-স্টোর টেমপ্লেট (হার্ডকোড মুক্ত)
│   ├── app/src/main/                <- UI, ইঞ্জিন ও আইকন রিসোর্স
│   └── app/src/test/                <- অটোমেটেড ইউনিট ও লাইভ নেটওয়ার্ক টেস্ট
├── windows/                         <- WeLoad Windows ডেস্কটপ অ্যাপ ও ইনস্টলার (C# / .NET)
│   ├── WeLoad.cs                    <- মূল উইন্ডোজ অ্যাপ কোড (মাল্টি-লিংক ব্যাচসহ)
│   ├── Installer.cs                 <- সিঙ্গেল-ফাইল WeLoad Setup ও ফিক্সড Uninstaller
│   ├── QaTests.cs                   <- ১০টি অটোমেটেড QA টেস্ট
│   ├── build.bat                    <- ১-ক্লিক কম্পাইলার স্ক্রিপ্ট
│   └── bin/                         <- yt-dlp.exe ও ffmpeg.exe
└── releases/                        <- সরাসরি ইনস্টল ও ব্যবহারের জন্য বিল্ড করা ফাইল
    ├── WeLoad-v1.5.0.apk            <- সাইন্ড অ্যান্ড্রয়েড রিলিজ APK (com.weload.app v1.5.0)
    ├── WeLoad.exe                   <- পোর্টেবল উইন্ডোজ অ্যাপ
    └── WeLoad-Setup.exe             <- ফুল উইন্ডোজ সেটআপ ইনস্টলার (yt-dlp + FFmpeg সহ)
```

---

## 🛠️ বিল্ড ও রান করার নিয়ম (Build & Run)

### ১. Windows ডেস্কটপ অ্যাপ ও ইনস্টলার
কোনো আলাদা IDE ছাড়াই উইন্ডোজের বিল্ট-ইন `.NET` কম্পাইলার দিয়ে বিল্ড হবে:
```cmd
cd windows
build.bat
```
QA টেস্ট চালাতে:
```cmd
WeLoad.exe --qa-test
```

### ২. Android অ্যাপ (`com.weload.app`)
Android Studio-তে `WeLoad/android` ফোল্ডারটি ওপেন করুন অথবা JDK 17 ও Android SDK সহ টার্মিনালে চালান:
```powershell
cd android
.\gradlew.bat testDebugUnitTest assembleRelease -x lintVitalRelease -x lintVitalAnalyzeRelease
```
*(নিজস্ব রিলিজ কী-স্টোর ব্যবহার করতে `android/keystore.properties.example` কপি করে `android/keystore.properties` তৈরি করুন; না থাকলে স্বয়ংক্রিয়ভাবে লোকাল সাইনিং কনফিগ ব্যবহৃত হবে।)*

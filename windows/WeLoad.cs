using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace WeLoadWindows
{
    public static class Program
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        private static bool nativeLoaderConfigured = false;
        private static readonly object loaderLock = new object();

        [STAThread]
        public static void Main(string[] args)
        {
            AppDomain.CurrentDomain.AssemblyResolve += ResolveEmbeddedAssembly;
            try { SetProcessDPIAware(); } catch { }
            ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
            RunApp(args);
        }

        private static void RunApp(string[] args)
        {
            if (args != null && args.Any(a => string.Equals(a, "--qa-test", StringComparison.OrdinalIgnoreCase)))
            {
                Environment.Exit(QaTests.RunAllTests());
                return;
            }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm());
        }

        private static Assembly ResolveEmbeddedAssembly(object sender, ResolveEventArgs args)
        {
            try
            {
                string simpleName = new AssemblyName(args.Name).Name;
                string binCandidate = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "bin", simpleName + ".dll");
                if (File.Exists(binCandidate))
                {
                    return Assembly.LoadFrom(binCandidate);
                }
                string resName = "WeLoadWindows." + simpleName + ".dll";
                using (Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream(resName))
                {
                    if (s == null) return null;
                    byte[] raw = new byte[s.Length];
                    int read = 0;
                    while (read < raw.Length)
                    {
                        int n = s.Read(raw, read, raw.Length - read);
                        if (n <= 0) break;
                        read += n;
                    }
                    return Assembly.Load(raw);
                }
            }
            catch
            {
                return null;
            }
        }

        internal static void EnsureWebView2NativeLoader()
        {
            lock (loaderLock)
            {
                if (nativeLoaderConfigured) return;
                try
                {
                    string binDir = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "bin");
                    string binLoader = Path.Combine(binDir, "WebView2Loader.dll");
                    if (File.Exists(binLoader))
                    {
                        CoreWebView2Environment.SetLoaderDllFolderPath(binDir);
                        nativeLoaderConfigured = true;
                        return;
                    }

                    string extractDir = Path.Combine(
                        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                        "WeLoad", "wv2_native_158");
                    Directory.CreateDirectory(extractDir);
                    string targetDll = Path.Combine(extractDir, "WebView2Loader.dll");
                    if (!File.Exists(targetDll))
                    {
                        using (Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream("WeLoadWindows.WebView2Loader.dll"))
                        {
                            if (s != null)
                            {
                                using (FileStream fs = new FileStream(targetDll, FileMode.Create, FileAccess.Write))
                                {
                                    s.CopyTo(fs);
                                }
                            }
                        }
                    }
                    if (File.Exists(targetDll))
                    {
                        CoreWebView2Environment.SetLoaderDllFolderPath(extractDir);
                        nativeLoaderConfigured = true;
                    }
                }
                catch { }
            }
        }
    }

    public enum SocialPlatform
    {
        YouTube,
        Facebook,
        Instagram,
        Threads,
        LinkedIn,
        TwitterX,
        TikTokOrOther
    }

    public class LanguageItem
    {
        public string Code { get; set; }
        public string DisplayName { get; set; }
        public override string ToString() { return DisplayName; }
    }

    public static class I18n
    {
        public static readonly List<LanguageItem> SupportedLanguages = new List<LanguageItem>
        {
            new LanguageItem { Code = "en", DisplayName = "English (Default)" },
            new LanguageItem { Code = "bn", DisplayName = "বাংলা (Bengali)" },
            new LanguageItem { Code = "hi", DisplayName = "हिन्दी (Hindi)" },
            new LanguageItem { Code = "ur", DisplayName = "اردو (Urdu)" },
            new LanguageItem { Code = "ar", DisplayName = "العربية (Arabic)" },
            new LanguageItem { Code = "es", DisplayName = "Español (Spanish)" },
            new LanguageItem { Code = "pt", DisplayName = "Português (Portuguese)" },
            new LanguageItem { Code = "ru", DisplayName = "Русский (Russian)" },
            new LanguageItem { Code = "id", DisplayName = "Bahasa Indonesia" }
        };

        public static string CurrentLang = "en";

        private static readonly Dictionary<string, Dictionary<string, string>> Dict =
            new Dictionary<string, Dictionary<string, string>>
        {
            {
                "en", new Dictionary<string, string>
                {
                    { "app_subtitle", "Universal Playlist, 1:1 Music Cover, Best Audio & 4K Video Downloader for YT Music, YouTube, Spotify, SoundCloud, FB, IG, X, TikTok & Any Site" },
                    { "btn_downloads_folder", "📂 Downloads" },
                    { "btn_update_engine", "🔄 Update Engine" },
                    { "btn_app_update", "🚀 App Update" },
                    { "engine_checking", "Checking engine..." },
                    { "auto_grab_chk", "⚡ Auto-grab & download copied links" },
                    { "cookies_chk", "Browser Cookies (private/login):" },
                    { "prompt_unified", "🔗 Paste Any Playlist, YT Music, Spotify, Audio, Social, Web or Multiple Batch Links:" },
                    { "chk_mix", "Full YT Mix Playlist (&list=RD...)" },
                    { "btn_paste", "📋 Paste" },
                    { "btn_search", "🔍 Search" },
                    { "btn_batch_download", "⚡ Batch Download" },
                    { "btn_searching", "⏳ Searching..." },
                    { "rb_video", "🎬 Video (MP4)" },
                    { "rb_audio", "🎵 Audio + Music Cover" },
                    { "best_mp4", "Best Resolution (MP4)" },
                    { "save_to", "Save Folder:" },
                    { "btn_browse", "Change Folder..." },
                    { "btn_download_now", "⬇ Start Download" },
                    { "playlist_header", "Playlist / Album Tracks (Select items to download):" },
                    { "btn_select_all", "Select All" },
                    { "btn_select_none", "Select None" },
                    { "col_title", "Title" },
                    { "col_channel", "Channel / Page" },
                    { "col_duration", "Duration" },
                    { "tab_queue", "⬇ Active Downloads (Queue)" },
                    { "tab_history", "📜 Download History" },
                    { "tab_monetize", "💰 Monetization & Ads" },
                    { "no_active_dl", "No active downloads" },
                    { "btn_play_file", "▶ Play" },
                    { "btn_open_folder", "📂 Folder" },
                    { "btn_pause_resume", "⏸ Pause / ▶ Resume" },
                    { "btn_retry_link", "🔄 Retry / Link" },
                    { "btn_rename", "✏️ Rename" },
                    { "btn_save_cover", "🖼 Save Cover" },
                    { "btn_copy_name", "📋 Copy Name" },
                    { "btn_copy_link", "🔗 Copy Link" },
                    { "btn_cancel", "✖ Cancel" },
                    { "dlg_rename_title", "Rename Video / File" },
                    { "dlg_rename_prompt", "Enter new video / file name:" },
                    { "msg_copied_name", "Copied name to clipboard!" },
                    { "msg_copied_link", "Copied link to clipboard!" },
                    { "msg_failed_link_saved", "\n\n✔ This link has been automatically saved to Queue & History.\nWould you like to queue a Direct Download from this link right now?" },
                    { "col_format", "Platform & Quality" },
                    { "col_status", "Status" },
                    { "col_progress", "Progress" },
                    { "col_speed", "Speed" },
                    { "col_eta", "ETA" },
                    { "lbl_search_hist", "🔍 Search History:" },
                    { "btn_clear_hist", "🗑 Clear History" },
                    { "col_date", "Date & Time" },
                    { "col_size", "Size" },
                    { "col_path", "File Path" },
                    { "status_queued", "Queued" },
                    { "status_starting", "Starting..." },
                    { "status_downloading", "Downloading..." },
                    { "status_paused", "⏸ Paused" },
                    { "status_processing", "Merging / Processing..." },
                    { "status_done", "✔ Completed" },
                    { "status_canceled", "✖ Canceled" },
                    { "status_failed", "⚠ Failed: " },
                    { "msg_enter_url", "Please paste a valid YouTube, Facebook, or Instagram link." },
                    { "msg_no_info", "Could not retrieve video info. Please check the URL." },
                    { "msg_cookie_hint", "\n\nTip: Enable 'Use Browser Cookies' at the top for private or age-restricted Facebook/Instagram videos." },
                    { "msg_select_one", "Please select at least one video from the playlist." },
                    { "msg_engine_updated", "yt-dlp engine has been updated to the latest version!" },
                    { "msg_confirm_clear_hist", "Are you sure you want to clear all download history?" },
                    { "mon_header", "Configure your Website (Google AdSense page), Direct Ad Link (Adsterra / PropellerAds) or Sponsor Banner:" },
                    { "mon_headline", "Banner Headline Text:" },
                    { "mon_btn_text", "Banner Button Text:" },
                    { "mon_target_url", "Target Website / Ad URL:" },
                    { "mon_chk_first", "Automatically open my Website / Ad URL in browser on user's first download" },
                    { "mon_btn_save", "💾 Save Ad Settings" },
                    { "mon_saved_msg", "Monetization and banner settings saved successfully!" }
                }
            },
            {
                "bn", new Dictionary<string, string>
                {
                    { "app_subtitle", "হাই-স্পিড YouTube, Facebook, Instagram, Threads, LinkedIn, X, TikTok ও অডিও ডাউনলোডার" },
                    { "btn_downloads_folder", "📂 ডাউনলোড ফোল্ডার" },
                    { "btn_update_engine", "🔄 ইঞ্জিন আপডেট" },
                    { "btn_app_update", "🚀 অ্যাপ আপডেট" },
                    { "engine_checking", "ইঞ্জিন চেক করা হচ্ছে..." },
                    { "auto_grab_chk", "⚡ লিংক কপি করলেই অটো-ডাউনলোড হবে" },
                    { "cookies_chk", "Browser কুকিজ (প্রাইভেট/লগইন):" },
                    { "prompt_unified", "🔗 যেকোনো সোশ্যাল মিডিয়া লিংক পেস্ট বা কপি করুন (YouTube, FB, IG, Threads, LinkedIn, X, TikTok):" },
                    { "chk_mix", "YT Mix (&list=RD...) পুরো প্লেলিস্ট" },
                    { "btn_paste", "📋 পেস্ট" },
                    { "btn_search", "🔍 খুঁজুন (Search)" },
                    { "btn_batch_download", "⚡ একসাথে ডাউনলোড" },
                    { "btn_searching", "⏳ খোঁজা হচ্ছে..." },
                    { "rb_video", "🎬 ভিডিও (MP4)" },
                    { "rb_audio", "🎵 শুধু অডিও" },
                    { "best_mp4", "সর্বোচ্চ রেজোলিউশন (Best MP4)" },
                    { "save_to", "সেভ ফোল্ডার:" },
                    { "btn_browse", "ফোল্ডার পরিবর্তন..." },
                    { "btn_download_now", "⬇ ডাউনলোড শুরু করুন" },
                    { "playlist_header", "প্লেলিস্টের ভিডিওসমূহ (টিক দিয়ে নির্বাচন করুন):" },
                    { "btn_select_all", "সব নির্বাচন" },
                    { "btn_select_none", "সব বাতিল" },
                    { "col_title", "শিরোনাম (Title)" },
                    { "col_channel", "চ্যানেল / পেজ" },
                    { "col_duration", "সময়কাল" },
                    { "tab_queue", "⬇ চলমান ডাউনলোড (Queue)" },
                    { "tab_history", "📜 ডাউনলোড হিস্ট্রি (History)" },
                    { "tab_monetize", "💰 মনিটাইজেশন ও অ্যাড সেটআপ" },
                    { "no_active_dl", "কোনো ডাউনলোড চলছে না" },
                    { "btn_play_file", "▶ চালান" },
                    { "btn_open_folder", "📂 ফোল্ডার" },
                    { "btn_pause_resume", "⏸ বিরতি / ▶ চালু" },
                    { "btn_retry_link", "🔄 আবার চেষ্টা / লিংক" },
                    { "btn_rename", "✏️ রিনেম" },
                    { "btn_save_cover", "🖼 কভার সেভ" },
                    { "btn_copy_name", "📋 নাম কপি" },
                    { "btn_copy_link", "🔗 লিংক কপি" },
                    { "btn_cancel", "✖ বাতিল করুন" },
                    { "dlg_rename_title", "নাম পরিবর্তন করুন (Rename)" },
                    { "dlg_rename_prompt", "নতুন নাম লিখুন:" },
                    { "msg_copied_name", "নাম কপি হয়েছে!" },
                    { "msg_copied_link", "লিংক কপি হয়েছে!" },
                    { "msg_failed_link_saved", "\n\n✔ এই লিংকটি অটোমেটিক Queue এবং History-তে সেভ করা হয়েছে।\nআপনি কি এখনই সরাসরি এই লিংক থেকে ডাউনলোড শুরু করতে চান?" },
                    { "col_format", "প্ল্যাটফর্ম ও কোয়ালিটি" },
                    { "col_status", "অবস্থা (Status)" },
                    { "col_progress", "অগ্রগতি (%)" },
                    { "col_speed", "স্পিড (Speed)" },
                    { "col_eta", "বাকি সময় (ETA)" },
                    { "lbl_search_hist", "🔍 হিস্ট্রি খুঁজুন:" },
                    { "btn_clear_hist", "🗑 হিস্ট্রি মুছুন" },
                    { "col_date", "তারিখ ও সময়" },
                    { "col_size", "সাইজ" },
                    { "col_path", "ফাইল পাথ" },
                    { "status_queued", "অপেক্ষমাণ (Queued)" },
                    { "status_starting", "শুরু হচ্ছে..." },
                    { "status_downloading", "ডাউনলোড হচ্ছে..." },
                    { "status_paused", "⏸ বিরতি (Paused)" },
                    { "status_processing", "প্রসেসিং / একত্র করা হচ্ছে..." },
                    { "status_done", "✔ সম্পন্ন (Done)" },
                    { "status_canceled", "✖ বাতিল (Canceled)" },
                    { "status_failed", "⚠ ব্যর্থ: " },
                    { "msg_enter_url", "অনুগ্রহ করে YouTube, Facebook বা Instagram-এর একটি লিংক পেস্ট করুন।" },
                    { "msg_no_info", "ভিডিওর তথ্য পাওয়া যায়নি। লিংকটি সঠিক কিনা তা যাচাই করুন।" },
                    { "msg_cookie_hint", "\n\nটিপস: প্রাইভেট বা রিলস ভিডিওর ক্ষেত্রে উপরের 'Browser কুকিজ' অপশনে টিক দিয়ে আবার চেষ্টা করুন।" },
                    { "msg_select_one", "তালিকা থেকে অন্তত একটি ভিডিও নির্বাচন করুন।" },
                    { "msg_engine_updated", "yt-dlp ইঞ্জিন সর্বশেষ সংস্করণে আপডেট করা হয়েছে!" },
                    { "msg_confirm_clear_hist", "আপনি কি সমস্ত ডাউনলোড হিস্ট্রি মুছে ফেলতে চান?" },
                    { "mon_header", "অ্যাপের ভেতরে আপনার ওয়েবসাইট (Google AdSense পেজ), Direct Ad Link বা অ্যাফিলিয়েট ব্যানার সেট করুন:" },
                    { "mon_headline", "ব্যানার হেডলাইন টেক্সট:" },
                    { "mon_btn_text", "বাটনের টেক্সট:" },
                    { "mon_target_url", "টার্গেট ওয়েবসাইট / Ad URL:" },
                    { "mon_chk_first", "ব্যবহারকারী প্রথমবার ডাউনলোড করার সময় স্বয়ংক্রিয়ভাবে আমার ওয়েবসাইট/অ্যাড পেজ ব্রাউজারে ওপেন হবে" },
                    { "mon_btn_save", "💾 অ্যাড সেটিংস সেভ করুন" },
                    { "mon_saved_msg", "মনিটাইজেশন ও ব্যানার সেটিংস সফলভাবে সেভ হয়েছে!" }
                }
            },
            {
                "hi", new Dictionary<string, string>
                {
                    { "app_subtitle", "हाई-स्पीड YouTube (4K/1080p/Playlist), Facebook, Instagram और ऑडियो (MP3/M4A) डाउनलोडर" },
                    { "btn_downloads_folder", "📂 डाउनलोड फ़ोल्डर" },
                    { "btn_update_engine", "🔄 इंजन अपडेट" },
                    { "engine_checking", "इंजन की जाँच हो रही है..." },
                    { "platform_label", "प्लेटफ़ॉर्म:" },
                    { "pill_other", "🎵 TikTok / अन्य" },
                    { "cookies_chk", "ब्राउज़र कुकीज़ (FB/Insta लॉगिन वीडियो के लिए):" },
                    { "prompt_yt", "▶ YouTube वीडियो, Shorts या प्लेलिस्ट लिंक पेस्ट करें:" },
                    { "prompt_fb", "📘 Facebook वीडियो, Watch, Reels या Share लिंक पेस्ट करें:" },
                    { "prompt_ig", "📸 Instagram Reels, वीडियो या पोस्ट लिंक पेस्ट करें:" },
                    { "prompt_other", "🎵 TikTok, X (Twitter) या कोई अन्य वीडियो लिंक पेस्ट करें:" },
                    { "chk_mix", "YouTube Radio Mix (&list=RD...) की पूरी प्लेलिस्ट लोड करें" },
                    { "btn_paste", "📋 पेस्ट" },
                    { "btn_search", "🔍 खोजें (Search)" },
                    { "btn_searching", "⏳ खोजा जा रहा है..." },
                    { "rb_video", "🎬 वीडियो (MP4)" },
                    { "rb_audio", "🎵 केवल ऑडियो" },
                    { "best_mp4", "सर्वश्रेष्ठ रेज़ोल्यूशन (Best MP4)" },
                    { "save_to", "सेव फ़ोल्डर:" },
                    { "btn_browse", "फ़ोल्डर बदलें..." },
                    { "btn_download_now", "⬇ डाउनलोड शुरू करें" },
                    { "playlist_header", "प्लेलिस्ट वीडियो (डाउनलोड के लिए चुनें):" },
                    { "btn_select_all", "सभी चुनें" },
                    { "btn_select_none", "कोई नहीं" },
                    { "col_title", "शीर्षक (Title)" },
                    { "col_channel", "चैनल / पेज" },
                    { "col_duration", "अवधि" },
                    { "tab_queue", "⬇ चालू डाउनलोड (Queue)" },
                    { "tab_history", "📜 डाउनलोड हिस्ट्री (History)" },
                    { "tab_monetize", "💰 मोनेटाइजेशन और विज्ञापन" },
                    { "no_active_dl", "कोई डाउनलोड नहीं चल रहा है" },
                    { "btn_play_file", "▶ फ़ाइल चलाएँ" },
                    { "btn_open_folder", "📂 फ़ोल्डर में देखें" },
                    { "btn_cancel", "✖ रद्द करें" },
                    { "col_format", "प्लेटफ़ॉर्म और क्वालिटी" },
                    { "col_status", "स्थिति (Status)" },
                    { "col_progress", "प्रगति (%)" },
                    { "col_speed", "गति (Speed)" },
                    { "col_eta", "शेष समय (ETA)" },
                    { "lbl_search_hist", "🔍 हिस्ट्री खोजें:" },
                    { "btn_clear_hist", "🗑 हिस्ट्री मिटाएँ" },
                    { "col_date", "दिनांक और समय" },
                    { "col_size", "आकार" },
                    { "col_path", "फ़ाइल पथ" },
                    { "status_queued", "कतार में (Queued)" },
                    { "status_starting", "शुरू हो रहा है..." },
                    { "status_downloading", "डाउनलोड हो रहा है..." },
                    { "status_processing", "प्रोसेसिंग / मर्ज हो रहा है..." },
                    { "status_done", "✔ पूर्ण (Done)" },
                    { "status_canceled", "✖ रद्द (Canceled)" },
                    { "status_failed", "⚠ विफल: " },
                    { "msg_enter_url", "कृपया YouTube, Facebook या Instagram का लिंक पेस्ट करें।" },
                    { "msg_no_info", "वीडियो जानकारी नहीं मिली। कृपया लिंक की जाँच करें।" },
                    { "msg_cookie_hint", "\n\nसुझाव: प्राइवेट या रील्स वीडियो के लिए ऊपर 'ब्राउज़र कुकीज़' विकल्प चुनें।" },
                    { "msg_select_one", "कृपया प्लेलिस्ट से कम से कम एक वीडियो चुनें।" },
                    { "msg_engine_updated", "yt-dlp इंजन नवीनतम संस्करण में अपडेट हो गया है!" },
                    { "msg_confirm_clear_hist", "क्या आप संपूर्ण डाउनलोड हिस्ट्री मिटाना चाहते हैं?" },
                    { "mon_header", "ऐप के अंदर अपनी वेबसाइट (Google AdSense पेज), Direct Ad Link या स्पॉन्सर बैनर सेट करें:" },
                    { "mon_headline", "बैनर हेडलाइन टेक्स्ट:" },
                    { "mon_btn_text", "बटन टेक्स्ट:" },
                    { "mon_target_url", "टारगेट वेबसाइट / Ad URL:" },
                    { "mon_chk_first", "पहले डाउनलोड पर मेरी वेबसाइट/विज्ञापन पेज ब्राउज़र में स्वतः खोलें" },
                    { "mon_btn_save", "💾 सेटिंग्स सेव करें" },
                    { "mon_saved_msg", "मोनेटाइजेशन और बैनर सेटिंग्स सफलतापूर्वक सेव हो गईं!" }
                }
            },
            {
                "es", new Dictionary<string, string>
                {
                    { "app_subtitle", "Descargador rápido de YouTube (4K/1080p/Playlist), Facebook, Instagram y Audio (MP3/M4A)" },
                    { "btn_downloads_folder", "📂 Descargas" },
                    { "btn_update_engine", "🔄 Actualizar" },
                    { "engine_checking", "Verificando motor..." },
                    { "platform_label", "Plataforma:" },
                    { "pill_other", "🎵 TikTok / Otros" },
                    { "cookies_chk", "Usar Cookies del navegador (para FB/Insta):" },
                    { "prompt_yt", "▶ Pegue el enlace de YouTube Video, Shorts o Playlist:" },
                    { "prompt_fb", "📘 Pegue el enlace de Facebook Video, Watch o Reels:" },
                    { "prompt_ig", "📸 Pegue el enlace de Instagram Reels o Post:" },
                    { "prompt_other", "🎵 Pegue el enlace de TikTok, X o cualquier video:" },
                    { "chk_mix", "Cargar lista completa para YouTube Radio Mix (&list=RD...)" },
                    { "btn_paste", "📋 Pegar" },
                    { "btn_search", "🔍 Buscar" },
                    { "btn_searching", "⏳ Buscando..." },
                    { "rb_video", "🎬 Video (MP4)" },
                    { "rb_audio", "🎵 Solo Audio" },
                    { "best_mp4", "Mejor Resolución (MP4)" },
                    { "save_to", "Carpeta:" },
                    { "btn_browse", "Cambiar..." },
                    { "btn_download_now", "⬇ Descargar Ahora" },
                    { "playlist_header", "Videos de la lista (Seleccione para descargar):" },
                    { "btn_select_all", "Todos" },
                    { "btn_select_none", "Ninguno" },
                    { "tab_queue", "⬇ Descargas Activas (Queue)" },
                    { "tab_history", "📜 Historial de Descargas" },
                    { "tab_monetize", "💰 Monetización y Anuncios" },
                    { "no_active_dl", "Sin descargas activas" },
                    { "btn_play_file", "▶ Reproducir" },
                    { "btn_open_folder", "📂 Mostrar en Carpeta" },
                    { "btn_cancel", "✖ Cancelar" }
                }
            },
            {
                "ar", new Dictionary<string, string>
                {
                    { "app_subtitle", "برنامج تحميل الفيديو والصوت من يوتيوب وفيسبوك وإنستغرام وتيك توك بجودة عالية" },
                    { "btn_downloads_folder", "📂 المجلد" },
                    { "btn_update_engine", "🔄 تحديث المحرك" },
                    { "platform_label", "المنصة:" },
                    { "pill_other", "🎵 TikTok / أخرى" },
                    { "cookies_chk", "استخدام كوكيز المتصفح (لفيديوهات فيسبوك/إنستغرام):" },
                    { "prompt_yt", "▶ الصق رابط فيديو أو قائمة تشغيل يوتيوب:" },
                    { "prompt_fb", "📘 الصق رابط فيديو أو ريلز فيسبوك:" },
                    { "prompt_ig", "📸 الصق رابط ريلز أو منشور إنستغرام:" },
                    { "prompt_other", "🎵 الصق رابط تيك توك أو أي موقع آخر:" },
                    { "btn_paste", "📋 لصق" },
                    { "btn_search", "🔍 بحث" },
                    { "btn_searching", "⏳ جاري البحث..." },
                    { "rb_video", "🎬 فيديو (MP4)" },
                    { "rb_audio", "🎵 صوت فقط" },
                    { "best_mp4", "أفضل دقة (MP4)" },
                    { "save_to", "مجلد الحفظ:" },
                    { "btn_browse", "تغيير المجلد..." },
                    { "btn_download_now", "⬇ بدء التحميل" },
                    { "tab_queue", "⬇ التحميلات الجارية" },
                    { "tab_history", "📜 سجل التحميلات" },
                    { "tab_monetize", "💰 الإعلانات والأرباح" },
                    { "btn_play_file", "▶ تشغيل" },
                    { "btn_open_folder", "📂 فتح المجلد" },
                    { "btn_cancel", "✖ إلغاء" }
                }
            },
            {
                "ur", new Dictionary<string, string>
                {
                    { "app_subtitle", "یوٹیوب، فیس بک، انسٹاگرام اور آڈیو (MP3/M4A) کے لیے تیز رفتار ڈاؤن لوڈر" },
                    { "btn_downloads_folder", "📂 ڈاؤن لوڈ فولڈر" },
                    { "btn_update_engine", "🔄 انجن اپ ڈیٹ" },
                    { "platform_label", "پلیٹ فارم:" },
                    { "pill_other", "🎵 TikTok / دیگر" },
                    { "cookies_chk", "براؤزر کوکیز استعمال کریں (FB/Insta کے لیے):" },
                    { "prompt_yt", "▶ یوٹیوب ویڈیو، شارٹس یا پلے لسٹ کا لنک پیسٹ کریں:" },
                    { "prompt_fb", "📘 فیس بک ویڈیو یا ریلز کا لنک پیسٹ کریں:" },
                    { "prompt_ig", "📸 انسٹاگرام ریلز یا پوسٹ کا لنک پیسٹ کریں:" },
                    { "prompt_other", "🎵 ٹک ٹاک یا کسی بھی ویڈیو کا لنک پیسٹ کریں:" },
                    { "btn_paste", "📋 پیسٹ" },
                    { "btn_search", "🔍 تلاش کریں" },
                    { "btn_searching", "⏳ تلاش جاری ہے..." },
                    { "rb_video", "🎬 ویڈیو (MP4)" },
                    { "rb_audio", "🎵 صرف آڈیو" },
                    { "best_mp4", "بہترین کوالٹی (MP4)" },
                    { "save_to", "فولڈر:" },
                    { "btn_browse", "فولڈر بدلیں..." },
                    { "btn_download_now", "⬇ ڈاؤن لوڈ شروع کریں" },
                    { "tab_queue", "⬇ جاری ڈاؤن لوڈز" },
                    { "tab_history", "📜 ڈاؤن لوڈ ہسٹری" },
                    { "tab_monetize", "💰 مونیٹائزیشن اور اشتہارات" },
                    { "btn_play_file", "▶ فائل چلائیں" },
                    { "btn_open_folder", "📂 فولڈر کھولیں" },
                    { "btn_cancel", "✖ منسوخ کریں" }
                }
            },
            {
                "pt", new Dictionary<string, string>
                {
                    { "app_subtitle", "Baixador rápido de vídeos do YouTube (4K/1080p), Facebook, Instagram e Áudio (MP3/M4A)" },
                    { "btn_downloads_folder", "📂 Pasta Downloads" },
                    { "btn_update_engine", "🔄 Atualizar Motor" },
                    { "platform_label", "Plataforma:" },
                    { "pill_other", "🎵 TikTok / Outros" },
                    { "prompt_yt", "▶ Cole o link do vídeo ou playlist do YouTube:" },
                    { "prompt_fb", "📘 Cole o link do vídeo ou Reels do Facebook:" },
                    { "prompt_ig", "📸 Cole o link do Reels ou Post do Instagram:" },
                    { "prompt_other", "🎵 Cole o link do TikTok ou outro site:" },
                    { "btn_paste", "📋 Colar" },
                    { "btn_search", "🔍 Buscar" },
                    { "btn_download_now", "⬇ Iniciar Download" },
                    { "tab_queue", "⬇ Downloads Ativos" },
                    { "tab_history", "📜 Histórico" },
                    { "tab_monetize", "💰 Monetização e Anúncios" }
                }
            },
            {
                "ru", new Dictionary<string, string>
                {
                    { "app_subtitle", "Быстрое скачивание видео с YouTube (4K/1080p), Facebook, Instagram и аудио (MP3/M4A)" },
                    { "btn_downloads_folder", "📂 Папка загрузок" },
                    { "btn_update_engine", "🔄 Обновить" },
                    { "platform_label", "Платформа:" },
                    { "pill_other", "🎵 TikTok / Другие" },
                    { "prompt_yt", "▶ Вставьте ссылку на видео или плейлист YouTube:" },
                    { "prompt_fb", "📘 Вставьте ссылку на видео или Reels Facebook:" },
                    { "prompt_ig", "📸 Вставьте ссылку на Reels или пост Instagram:" },
                    { "prompt_other", "🎵 Вставьте ссылку на TikTok или другой сайт:" },
                    { "btn_paste", "📋 Вставить" },
                    { "btn_search", "🔍 Найти" },
                    { "btn_download_now", "⬇ Скачать сейчас" },
                    { "tab_queue", "⬇ Активные загрузки" },
                    { "tab_history", "📜 История загрузок" },
                    { "tab_monetize", "💰 Монетизация и реклама" }
                }
            },
            {
                "id", new Dictionary<string, string>
                {
                    { "app_subtitle", "Pengunduh Cepat Video YouTube (4K/1080p), Facebook, Instagram & Audio (MP3/M4A)" },
                    { "btn_downloads_folder", "📂 Folder Unduhan" },
                    { "btn_update_engine", "🔄 Perbarui Mesin" },
                    { "platform_label", "Platform:" },
                    { "pill_other", "🎵 TikTok / Lainnya" },
                    { "prompt_yt", "▶ Tempel tautan Video, Shorts, atau Playlist YouTube:" },
                    { "prompt_fb", "📘 Tempel tautan Video atau Reels Facebook:" },
                    { "prompt_ig", "📸 Tempel tautan Reels atau Postingan Instagram:" },
                    { "prompt_other", "🎵 Tempel tautan TikTok atau video lainnya:" },
                    { "btn_paste", "📋 Tempel" },
                    { "btn_search", "🔍 Cari" },
                    { "btn_download_now", "⬇ Mulai Unduh" },
                    { "tab_queue", "⬇ Unduhan Aktif" },
                    { "tab_history", "📜 Riwayat Unduhan" },
                    { "tab_monetize", "💰 Monetisasi & Iklan" }
                }
            }
        };

        public static string T(string key)
        {
            Dictionary<string, string> langMap;
            if (Dict.TryGetValue(CurrentLang, out langMap) && langMap.ContainsKey(key))
            {
                return langMap[key];
            }
            if (Dict["en"].ContainsKey(key))
            {
                return Dict["en"][key];
            }
            return key;
        }
    }

    public class PlaylistEntryItem
    {
        public string Id { get; set; }
        public string Title { get; set; }
        public string Url { get; set; }
        public long DurationSec { get; set; }
        public string Uploader { get; set; }
        public string Thumbnail { get; set; }
    }

    public class MediaMetadata
    {
        public string Url { get; set; }
        public string RawInputUrl { get; set; }
        public string Title { get; set; }
        public string Uploader { get; set; }
        public string Thumbnail { get; set; }
        public long DurationSec { get; set; }
        public bool IsPlaylist { get; set; }
        public bool IsAudioCentric { get; set; }
        public SocialPlatform Platform { get; set; }
        public List<int> VideoHeights { get; set; }
        public Dictionary<int, string> StreamByHeight { get; set; }
        public List<PlaylistEntryItem> Entries { get; set; }
        public string CookieFilePath { get; set; }
        public string CustomUserAgent { get; set; }

        public MediaMetadata()
        {
            Platform = SocialPlatform.YouTube;
            VideoHeights = new List<int>();
            StreamByHeight = new Dictionary<int, string>();
            Entries = new List<PlaylistEntryItem>();
        }
    }

    public class DownloadJob
    {
        public string Id { get; set; }
        public string Url { get; set; }
        public string RawInputUrl { get; set; }
        public string Title { get; set; }
        public string CustomTitle { get; set; }
        public string Uploader { get; set; }
        public string PlaylistTitle { get; set; }
        public SocialPlatform Platform { get; set; }
        public bool IsAudio { get; set; }
        public string AudioFormat { get; set; }
        public int? VideoHeight { get; set; }
        public string OutputDir { get; set; }
        public string BrowserCookies { get; set; }
        public string CookieFilePath { get; set; }
        public string CustomUserAgent { get; set; }
        public string Status { get; set; }
        public float Progress { get; set; }
        public string Speed { get; set; }
        public string Eta { get; set; }
        public string OutputFilePath { get; set; }
        [ScriptIgnore]
        public Process RunningProcess { get; set; }
        public bool Canceled { get; set; }
        public bool Paused { get; set; }
        public bool Finished { get; set; }
        public bool Failed { get; set; }
        public long RunGeneration;
        public bool IsActive { get; set; }

        public DownloadJob()
        {
            Id = Guid.NewGuid().ToString("N");
            Status = I18n.T("status_queued");
            Progress = 0f;
            Speed = "-";
            Eta = "-";
            OutputFilePath = "";
            Platform = SocialPlatform.YouTube;
        }

        public string PlatformName
        {
            get
            {
                switch (Platform)
                {
                    case SocialPlatform.Facebook: return "Facebook";
                    case SocialPlatform.Instagram: return "Instagram";
                    case SocialPlatform.Threads: return "Threads";
                    case SocialPlatform.LinkedIn: return "LinkedIn";
                    case SocialPlatform.TwitterX: return "X (Twitter)";
                    case SocialPlatform.TikTokOrOther: return "TikTok/Social";
                    default: return "YouTube";
                }
            }
        }

        public string QualityLabel
        {
            get
            {
                if (IsAudio) return PlatformName + " • AUDIO " + (AudioFormat ?? "mp3").ToUpperInvariant();
                return PlatformName + " • " + (VideoHeight.HasValue ? (VideoHeight.Value + "p MP4") : "Best MP4");
            }
        }
    }

    public class HistoryRecord
    {
        public string Id { get; set; }
        public string DateStr { get; set; }
        public string Title { get; set; }
        public string Uploader { get; set; }
        public string Quality { get; set; }
        public string FilePath { get; set; }
        public string Url { get; set; }
        public long SizeBytes { get; set; }
        public string Status { get; set; }
    }

    public class AdConfig
    {
        public string BannerHeadline { get; set; }
        public string BannerButtonText { get; set; }
        public string TargetUrl { get; set; }
        public bool OpenSponsorOnFirstDownload { get; set; }

        public AdConfig()
        {
            BannerHeadline = "🔥 Visit our website for free tools, updates & pro guides — Configure your own AdSense / Ad URL in Monetization tab!";
            BannerButtonText = "🌐 Visit Now";
            TargetUrl = "https://www.google.com/adsense/start/";
            OpenSponsorOnFirstDownload = false;
        }
    }

    public class MainForm : Form
    {
        // Theme Colors (WeLoad Electric Blue & Deep Indigo Dark Theme)
        private readonly Color BgDark = Color.FromArgb(15, 19, 30);
        private readonly Color CardDark = Color.FromArgb(24, 30, 46);
        private readonly Color CardInput = Color.FromArgb(34, 42, 62);
        private readonly Color AccentRed = Color.FromArgb(37, 99, 235);
        private readonly Color AccentFbBlue = Color.FromArgb(24, 119, 242);
        private readonly Color AccentInstaPink = Color.FromArgb(225, 48, 108);
        private readonly Color AccentTikTokTeal = Color.FromArgb(0, 175, 160);
        private readonly Color InactivePill = Color.FromArgb(44, 46, 58);
        private readonly Color TextPrimary = Color.FromArgb(245, 245, 250);
        private readonly Color TextSecondary = Color.FromArgb(170, 172, 185);
        private readonly Color SuccessGreen = Color.FromArgb(46, 204, 113);

        // Version
        internal const string AppVersion = "1.7.1";

        // Paths
        private readonly string AppDir;
        private readonly string BinDir;
        private readonly string YtDlpPath;
        private readonly string FfmpegPath;
        private readonly string DataDir;
        private readonly string HistoryFilePath;
        private readonly string SavedJobsFilePath;
        private readonly string AdConfigFilePath;
        private readonly string LangConfigFilePath;
        private string DownloadFolder;

        // UI Controls
        private Label lblAppSubtitle;
        private Label lblEngineStatus;
        private ComboBox cmbLanguage;
        private Button btnOpenDownloadsHeader;
        private Button btnUpdateEngine;
        private Button btnCheckAppUpdate;

        private CheckBox chkAutoClipboard;
        private System.Windows.Forms.Timer clipboardTimer;
        private System.Windows.Forms.Timer pasteDebounceTimer;
        private string lastAutoGrabbedUrl = "";
        private string lastAutoCheckedInputUrl = "";
        private Label lblUrlPrompt;
        private TextBox txtUrl;
        private Button btnBuiltInBrowser;
        private Button btnDuckDuckGo;
        private Button btnFetch;
        private Button btnPaste;
        private Button btnClearUrl;
        private CheckBox chkAllowMixPlaylist;
        private CheckBox chkUseBrowserCookies;
        private ComboBox cmbCookieBrowser;
        private Button btnBrowseCookiesTxt;
        private ToolTip uiToolTip;
        private string CookieSettingsFilePath;
        private string customCookiesTxtPath;
        private bool suppressCookieComboEvent = false;

        // Media Preview Card
        private Panel pnlMediaCard;
        private PictureBox picThumbnail;
        private Label lblPlatformBadge;
        private Label lblMediaTitle;
        private TextBox txtCustomTitle;
        private Button btnPreviewSaveCover;
        private Button btnPreviewCopyName;
        private Button btnPreviewCopyLink;
        private Label lblMediaSub;
        private RadioButton rbVideo;
        private RadioButton rbAudio;
        private ComboBox cmbVideoQuality;
        private ComboBox cmbAudioFormat;
        private Label lblSaveTo;
        private TextBox txtOutputFolder;
        private Button btnBrowseFolder;
        private Button btnDownloadNow;

        // Playlist Selection Panel
        private Panel pnlPlaylist;
        private Label lblPlaylistCount;
        private Button btnSelectAll;
        private Button btnSelectInvert;
        private Button btnSelectNone;
        private CheckBox chkNumberTracks;
        private TextBox txtPlaylistFilter;
        private ListView lvPlaylist;

        // Bottom Tabs (Queue + History + Monetization)
        private TabControl tabBottom;
        private TabPage tabQueue;
        private TabPage tabHistory;
        private TabPage tabMonetize;

        private ListView lvQueue;
        private ProgressBar pbActive;
        private Label lblActiveProgress;
        private Button btnRetrySelected;
        private Button btnRenameSelected;
        private Button btnCopyNameSelected;
        private Button btnCopyLinkSelected;
        private Button btnPauseResumeSelected;
        private Button btnCancelSelected;
        private Button btnClearCompletedQueue;
        private Button btnOpenSelectedFile;
        private Button btnOpenSelectedFolder;

        private Label lblSearchHist;
        private TextBox txtHistorySearch;
        private ListView lvHistory;
        private Button btnHistoryRedownload;
        private Button btnHistoryRename;
        private Button btnHistoryCopyName;
        private Button btnHistoryCopyLink;
        private Button btnHistoryPlay;
        private Button btnHistoryFolder;
        private Button btnHistoryClear;

        // Monetization Controls
        private Label lblMonHeader;
        private Label lblMon1;
        private Label lblMon2;
        private Label lblMon3;
        private CheckBox chkMonFirstDl;
        private Button btnMonSave;

        // Sponsor / Ad Banner Bar
        private Panel pnlAdBanner;
        private Label lblAdBannerText;
        private Button btnAdBannerAction;

        // State
        private SocialPlatform selectedPlatform = SocialPlatform.YouTube;
        private MediaMetadata currentMedia;
        private AdConfig adConfig = new AdConfig();
        private bool sponsorOpenedThisSession = false;
        private BuiltInBrowserForm activeBrowserForm = null;
        private readonly List<string> ephemeralCookieFiles = new List<string>();
        private readonly HashSet<string> autoBrowserPromptedUrls = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        private readonly List<DownloadJob> jobs = new List<DownloadJob>();
        private readonly List<HistoryRecord> history = new List<HistoryRecord>();
        private readonly SemaphoreSlim downloadLock = new SemaphoreSlim(2, 2);
        private CancellationTokenSource fetchCts;
        private long fetchSequence = 0;
        private Task engineInitTask;

        public MainForm(string customDataDir = null)
        {
            AppDir = AppDomain.CurrentDomain.BaseDirectory;
            DataDir = !string.IsNullOrWhiteSpace(customDataDir)
                ? customDataDir
                : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "WeLoadWindows");
            Directory.CreateDirectory(DataDir);

            BinDir = ResolveBinDirectory(AppDir, DataDir);
            YtDlpPath = Path.Combine(BinDir, "yt-dlp.exe");
            FfmpegPath = Path.Combine(BinDir, "ffmpeg.exe");

            HistoryFilePath = Path.Combine(DataDir, "history.json");
            SavedJobsFilePath = Path.Combine(DataDir, "saved_jobs_v21.json");
            AdConfigFilePath = Path.Combine(DataDir, "ad_config.json");
            LangConfigFilePath = Path.Combine(DataDir, "language.cfg");
            CookieSettingsFilePath = Path.Combine(DataDir, "cookie_settings.cfg");

            string userDownloads = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
            DownloadFolder = Path.Combine(userDownloads, "WeLoad");
            Directory.CreateDirectory(DownloadFolder);

            LoadLanguageSetting();
            LoadAdConfig();
            InitializeUi();
            LoadCookieSettings();
            ApplyLanguageToUi();
            LoadHistory();
            LoadSavedJobs();
            InitClipboardAutoGrabTimer();
            engineInitTask = CheckEngineAsync();
        }

        private static string ResolveBinDirectory(string appDir, string dataDir)
        {
            string primary = Path.Combine(appDir, "bin");
            if (File.Exists(Path.Combine(primary, "yt-dlp.exe"))) return primary;

            string localProg = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs");
            string[] fallbacks = new string[]
            {
                Path.Combine(appDir, "windows", "bin"),
                Path.Combine(localProg, "WeLoad", "bin"),
                Path.Combine(localProg, "SocialDownloader", "bin"),
                Path.Combine(localProg, "YTDownloader", "bin"),
                Path.Combine(dataDir, "bin")
            };
            foreach (string candidate in fallbacks)
            {
                try
                {
                    if (File.Exists(Path.Combine(candidate, "yt-dlp.exe")))
                    {
                        try
                        {
                            Directory.CreateDirectory(primary);
                            File.Copy(Path.Combine(candidate, "yt-dlp.exe"), Path.Combine(primary, "yt-dlp.exe"), true);
                            if (File.Exists(Path.Combine(candidate, "ffmpeg.exe")) && !File.Exists(Path.Combine(primary, "ffmpeg.exe")))
                            {
                                File.Copy(Path.Combine(candidate, "ffmpeg.exe"), Path.Combine(primary, "ffmpeg.exe"), true);
                            }
                            return primary;
                        }
                        catch
                        {
                            return candidate;
                        }
                    }
                }
                catch { }
            }
            return primary;
        }

        private void LoadLanguageSetting()
        {
            try
            {
                // 1. Check user DataDir language.cfg (written by Installer or App)
                if (File.Exists(LangConfigFilePath))
                {
                    string code = File.ReadAllText(LangConfigFilePath, Encoding.UTF8).Trim().ToLowerInvariant();
                    if (I18n.SupportedLanguages.Any(l => l.Code == code))
                    {
                        I18n.CurrentLang = code;
                        return;
                    }
                }
                // 2. Check AppDir language.cfg (written by Installer into installation folder)
                string appLangFile = Path.Combine(AppDir, "language.cfg");
                if (File.Exists(appLangFile))
                {
                    string code = File.ReadAllText(appLangFile, Encoding.UTF8).Trim().ToLowerInvariant();
                    if (I18n.SupportedLanguages.Any(l => l.Code == code))
                    {
                        I18n.CurrentLang = code;
                        return;
                    }
                }
            }
            catch { }
            // Default to English ("en")
            I18n.CurrentLang = "en";
        }

        private void SaveLanguageSetting(string code)
        {
            I18n.CurrentLang = code;
            try { File.WriteAllText(LangConfigFilePath, code, Encoding.UTF8); } catch { }
            try { File.WriteAllText(Path.Combine(AppDir, "language.cfg"), code, Encoding.UTF8); } catch { }
        }

        private void LoadCookieSettings()
        {
            suppressCookieComboEvent = true;
            try
            {
                if (!string.IsNullOrEmpty(CookieSettingsFilePath) && File.Exists(CookieSettingsFilePath))
                {
                    string[] lines = File.ReadAllLines(CookieSettingsFilePath, Encoding.UTF8);
                    if (lines.Length >= 1 && chkUseBrowserCookies != null)
                        chkUseBrowserCookies.Checked = lines[0].Trim() == "1";
                    if (lines.Length >= 2 && cmbCookieBrowser != null)
                    {
                        string mode = lines[1].Trim();
                        for (int i = 0; i < cmbCookieBrowser.Items.Count; i++)
                        {
                            if (string.Equals(cmbCookieBrowser.Items[i].ToString(), mode, StringComparison.OrdinalIgnoreCase))
                            {
                                cmbCookieBrowser.SelectedIndex = i;
                                break;
                            }
                        }
                    }
                    if (lines.Length >= 3 && !string.IsNullOrWhiteSpace(lines[2]))
                        customCookiesTxtPath = lines[2].Trim();
                }
                else if (!string.IsNullOrEmpty(ResolveCookiesTxtFilePath()))
                {
                    if (cmbCookieBrowser != null) cmbCookieBrowser.SelectedIndex = 0;
                }
            }
            catch { }
            finally
            {
                suppressCookieComboEvent = false;
                RefreshCookiesTxtButtonUi();
            }
        }

        private void SaveCookieSettings()
        {
            try
            {
                if (string.IsNullOrEmpty(CookieSettingsFilePath)) return;
                string enabled = (chkUseBrowserCookies != null && chkUseBrowserCookies.Checked) ? "1" : "0";
                string mode = (cmbCookieBrowser != null && cmbCookieBrowser.SelectedItem != null)
                    ? cmbCookieBrowser.SelectedItem.ToString()
                    : "edge";
                File.WriteAllLines(CookieSettingsFilePath, new string[] { enabled, mode, customCookiesTxtPath ?? "" }, Encoding.UTF8);
            }
            catch { }
        }

        private void RefreshCookiesTxtButtonUi()
        {
            if (btnBrowseCookiesTxt == null) return;
            string resolved = ResolveCookiesTxtFilePath();
            bool hasFile = !string.IsNullOrEmpty(resolved) && File.Exists(resolved);
            btnBrowseCookiesTxt.Text = hasFile ? "✓ cookies.txt" : "📂 cookies.txt";
            btnBrowseCookiesTxt.BackColor = hasFile ? Color.FromArgb(38, 134, 82) : Color.FromArgb(46, 118, 185);
            if (uiToolTip != null)
            {
                uiToolTip.SetToolTip(btnBrowseCookiesTxt, hasFile
                    ? ("Active cookies.txt: " + resolved + " (click to replace)")
                    : "Import Netscape cookies.txt exported from your browser");
            }
        }

        private void PromptSelectCookiesTxtFile()
        {
            try
            {
                string startDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
                if (!string.IsNullOrWhiteSpace(customCookiesTxtPath))
                {
                    try
                    {
                        string prevDir = Path.GetDirectoryName(customCookiesTxtPath);
                        if (!string.IsNullOrEmpty(prevDir) && Directory.Exists(prevDir)) startDir = prevDir;
                    }
                    catch { }
                }
                using (var dlg = new OpenFileDialog())
                {
                    dlg.Title = "Select Netscape cookies.txt file exported from your browser";
                    dlg.Filter = "Cookies File (*.txt)|*.txt|All Files (*.*)|*.*";
                    if (Directory.Exists(startDir)) dlg.InitialDirectory = startDir;
                    if (dlg.ShowDialog(this) == DialogResult.OK && File.Exists(dlg.FileName))
                    {
                        customCookiesTxtPath = dlg.FileName;
                        try
                        {
                            File.Copy(dlg.FileName, Path.Combine(DataDir, "cookies.txt"), true);
                        }
                        catch { }
                        suppressCookieComboEvent = true;
                        try
                        {
                            if (chkUseBrowserCookies != null) chkUseBrowserCookies.Checked = true;
                            if (cmbCookieBrowser != null) cmbCookieBrowser.SelectedIndex = 0; // "cookies.txt"
                        }
                        finally
                        {
                            suppressCookieComboEvent = false;
                        }
                        SaveCookieSettings();
                        RefreshCookiesTxtButtonUi();
                    }
                }
            }
            catch { }
        }

        internal string ResolveCookiesTxtFilePath()
        {
            try
            {
                string dataCopy = !string.IsNullOrEmpty(DataDir) ? Path.Combine(DataDir, "cookies.txt") : null;
                if (!string.IsNullOrWhiteSpace(customCookiesTxtPath) && File.Exists(customCookiesTxtPath))
                {
                    if (!string.IsNullOrEmpty(dataCopy) && File.Exists(dataCopy))
                    {
                        return File.GetLastWriteTimeUtc(customCookiesTxtPath) >= File.GetLastWriteTimeUtc(dataCopy)
                            ? customCookiesTxtPath
                            : dataCopy;
                    }
                    return customCookiesTxtPath;
                }
                if (!string.IsNullOrEmpty(dataCopy) && File.Exists(dataCopy)) return dataCopy;
                string appCopy = !string.IsNullOrEmpty(AppDir) ? Path.Combine(AppDir, "cookies.txt") : null;
                if (!string.IsNullOrEmpty(appCopy) && File.Exists(appCopy)) return appCopy;
                string dlCopy = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads", "cookies.txt");
                if (File.Exists(dlCopy)) return dlCopy;
            }
            catch { }
            return null;
        }

        internal string GetActiveCookieSpec(bool promptIfMissing)
        {
            if (chkUseBrowserCookies == null || !chkUseBrowserCookies.Checked) return null;
            string sel = (cmbCookieBrowser != null && cmbCookieBrowser.SelectedItem != null)
                ? cmbCookieBrowser.SelectedItem.ToString()
                : "edge";
            if (string.Equals(sel, "cookies.txt", StringComparison.OrdinalIgnoreCase))
            {
                string path = ResolveCookiesTxtFilePath();
                if (string.IsNullOrEmpty(path) && promptIfMissing)
                {
                    SafeUiInvoke(() => PromptSelectCookiesTxtFile());
                    path = ResolveCookiesTxtFilePath();
                }
                return !string.IsNullOrEmpty(path) ? ("file:" + path) : null;
            }
            return sel;
        }

        internal static string BuildYtDlpCookieArgString(string cookieSpec)
        {
            if (string.IsNullOrWhiteSpace(cookieSpec)) return "";
            if (cookieSpec.StartsWith("file:", StringComparison.OrdinalIgnoreCase))
            {
                string fp = cookieSpec.Substring(5);
                return File.Exists(fp) ? string.Format("--cookies \"{0}\"", fp) : "";
            }
            return "--cookies-from-browser " + cookieSpec;
        }

        internal static int LoadNetscapeCookiesTxtIntoJar(string filePath, CookieContainer jar)
        {
            if (string.IsNullOrWhiteSpace(filePath) || jar == null || !File.Exists(filePath)) return 0;
            int loaded = 0;
            try
            {
                foreach (string rawLine in File.ReadAllLines(filePath, Encoding.UTF8))
                {
                    string line = (rawLine ?? "").Trim();
                    if (string.IsNullOrEmpty(line)) continue;
                    bool httpOnly = false;
                    if (line.StartsWith("#HttpOnly_", StringComparison.OrdinalIgnoreCase))
                    {
                        httpOnly = true;
                        line = line.Substring("#HttpOnly_".Length);
                    }
                    else if (line.StartsWith("#"))
                    {
                        continue;
                    }
                    string[] parts = line.Split('\t');
                    if (parts.Length < 7) continue;
                    string domain = parts[0].Trim();
                    string path = string.IsNullOrWhiteSpace(parts[2]) ? "/" : parts[2].Trim();
                    bool secure = string.Equals(parts[3].Trim(), "TRUE", StringComparison.OrdinalIgnoreCase);
                    string name = parts[5].Trim();
                    string val = parts[6].Trim();
                    if (string.IsNullOrEmpty(domain) || string.IsNullOrEmpty(name)) continue;
                    try
                    {
                        var c = new Cookie(name, val, path, domain)
                        {
                            Secure = secure,
                            HttpOnly = httpOnly
                        };
                        long expUnix;
                        if (long.TryParse(parts[4].Trim(), out expUnix) && expUnix > 0)
                        {
                            var epoch = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc);
                            long maxSafe = (long)(DateTime.MaxValue.ToUniversalTime() - epoch).TotalSeconds - 60;
                            if (expUnix < maxSafe) c.Expires = epoch.AddSeconds(expUnix).ToLocalTime();
                        }
                        jar.Add(c);
                        loaded++;
                    }
                    catch { }
                }
            }
            catch { }
            return loaded;
        }

        private void InitializeUi()
        {
            Text = "WeLoad";
            Size = new Size(1120, 860);
            MinimumSize = new Size(1020, 720);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = BgDark;
            ForeColor = TextPrimary;
            Font = new Font("Segoe UI", 10f, FontStyle.Regular);

            string icoPath = Path.Combine(AppDir, "app_icon.ico");
            if (File.Exists(icoPath))
            {
                try { Icon = new Icon(icoPath); } catch { }
            }

            // 1. Top Header Panel
            Panel pnlHeader = new Panel
            {
                Dock = DockStyle.Top,
                Height = 68,
                BackColor = CardDark,
                Padding = new Padding(18, 10, 18, 10)
            };

            PictureBox picLogo = new PictureBox
            {
                Size = new Size(46, 46),
                Location = new Point(18, 11),
                SizeMode = PictureBoxSizeMode.Zoom
            };
            string logoPath = Path.Combine(AppDir, "app_logo.png");
            if (File.Exists(logoPath))
            {
                try { picLogo.Image = Image.FromFile(logoPath); } catch { }
            }
            pnlHeader.Controls.Add(picLogo);

            Label lblAppTitle = new Label
            {
                Text = "WeLoad v" + AppVersion,
                Font = new Font("Segoe UI Semibold", 15f, FontStyle.Bold),
                ForeColor = TextPrimary,
                AutoSize = true,
                Location = new Point(74, 8)
            };
            pnlHeader.Controls.Add(lblAppTitle);

            lblAppSubtitle = new Label
            {
                Text = I18n.T("app_subtitle"),
                Font = new Font("Segoe UI", 8.8f),
                ForeColor = TextSecondary,
                AutoSize = true,
                Location = new Point(76, 38)
            };
            pnlHeader.Controls.Add(lblAppSubtitle);

            // Language Dropdown in Header
            cmbLanguage = new ComboBox
            {
                Width = 150,
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                Font = new Font("Segoe UI", 9.2f),
                Anchor = AnchorStyles.Top | AnchorStyles.Right,
                Location = new Point(Width - 185, 20)
            };
            foreach (var lang in I18n.SupportedLanguages)
            {
                cmbLanguage.Items.Add(lang);
            }
            int langIdx = I18n.SupportedLanguages.FindIndex(l => l.Code == I18n.CurrentLang);
            cmbLanguage.SelectedIndex = langIdx >= 0 ? langIdx : 0;
            cmbLanguage.SelectedIndexChanged += (s, e) =>
            {
                var item = cmbLanguage.SelectedItem as LanguageItem;
                if (item != null && item.Code != I18n.CurrentLang)
                {
                    SaveLanguageSetting(item.Code);
                    ApplyLanguageToUi();
                }
            };
            pnlHeader.Controls.Add(cmbLanguage);

            btnOpenDownloadsHeader = CreateStyledButton(I18n.T("btn_downloads_folder"), Color.FromArgb(48, 50, 64), 140, 34);
            btnOpenDownloadsHeader.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnOpenDownloadsHeader.Location = new Point(Width - 335, 17);
            btnOpenDownloadsHeader.Click += (s, e) => OpenFolder(DownloadFolder);
            pnlHeader.Controls.Add(btnOpenDownloadsHeader);

            btnUpdateEngine = CreateStyledButton(I18n.T("btn_update_engine"), Color.FromArgb(48, 50, 64), 128, 34);
            btnUpdateEngine.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnUpdateEngine.Location = new Point(Width - 468, 17);
            btnUpdateEngine.Click += async (s, e) => await UpdateEngineAsync();
            pnlHeader.Controls.Add(btnUpdateEngine);

            btnCheckAppUpdate = CreateStyledButton(I18n.T("btn_app_update"), Color.FromArgb(37, 99, 235), 118, 34);
            btnCheckAppUpdate.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnCheckAppUpdate.Location = new Point(Width - 592, 17);
            btnCheckAppUpdate.Click += async (s, e) => await CheckForAppUpdateAsync();
            pnlHeader.Controls.Add(btnCheckAppUpdate);

            lblEngineStatus = new Label
            {
                Text = I18n.T("engine_checking"),
                Font = new Font("Segoe UI", 8.8f),
                ForeColor = SuccessGreen,
                AutoSize = true,
                Anchor = AnchorStyles.Top | AnchorStyles.Right,
                Location = new Point(Width - 780, 24)
            };
            pnlHeader.Controls.Add(lblEngineStatus);

            pnlHeader.Resize += (s, e) =>
            {
                int right = pnlHeader.ClientSize.Width - 18;
                cmbLanguage.Location = new Point(right - cmbLanguage.Width, 20);
                right = cmbLanguage.Left - 8;
                btnOpenDownloadsHeader.Location = new Point(right - btnOpenDownloadsHeader.Width, 17);
                right = btnOpenDownloadsHeader.Left - 8;
                btnUpdateEngine.Location = new Point(right - btnUpdateEngine.Width, 17);
                right = btnUpdateEngine.Left - 8;
                btnCheckAppUpdate.Location = new Point(right - btnCheckAppUpdate.Width, 17);
                right = btnCheckAppUpdate.Left - 12;
                lblEngineStatus.Location = new Point(Math.Max(260, right - lblEngineStatus.Width), 24);
            };

            // Bottom Sponsor / Monetization Banner
            pnlAdBanner = new Panel
            {
                Dock = DockStyle.Bottom,
                Height = 42,
                BackColor = Color.FromArgb(24, 26, 34),
                Padding = new Padding(18, 6, 18, 6)
            };

            lblAdBannerText = new Label
            {
                Text = adConfig.BannerHeadline,
                Font = new Font("Segoe UI Semibold", 9.2f),
                ForeColor = Color.FromArgb(255, 215, 110),
                AutoSize = true,
                Location = new Point(18, 11),
                Cursor = Cursors.Hand
            };
            lblAdBannerText.Click += (s, e) => OpenSponsorLink();
            pnlAdBanner.Controls.Add(lblAdBannerText);

            btnAdBannerAction = CreateStyledButton(adConfig.BannerButtonText, Color.FromArgb(215, 130, 20), 130, 28);
            btnAdBannerAction.Font = new Font("Segoe UI Semibold", 8.8f, FontStyle.Bold);
            btnAdBannerAction.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnAdBannerAction.Location = new Point(Width - 165, 7);
            btnAdBannerAction.Click += (s, e) => OpenSponsorLink();
            pnlAdBanner.Controls.Add(btnAdBannerAction);

            pnlAdBanner.Resize += (s, e) =>
            {
                btnAdBannerAction.Left = pnlAdBanner.ClientSize.Width - 148;
            };

            // 2. Main Container
            Panel pnlMain = new Panel
            {
                Dock = DockStyle.Fill,
                Padding = new Padding(18, 12, 18, 10),
                BackColor = BgDark
            };

            // URL Input & Auto-Grab Options Card (Unified — No separate platform buttons needed)
            Panel pnlUrlCard = new Panel
            {
                Dock = DockStyle.Top,
                Height = 166,
                BackColor = CardDark,
                Padding = new Padding(16)
            };

            chkAutoClipboard = new CheckBox
            {
                Text = I18n.T("auto_grab_chk"),
                Font = new Font("Segoe UI Semibold", 9.2f, FontStyle.Bold),
                ForeColor = Color.FromArgb(255, 215, 110),
                AutoSize = true,
                Location = new Point(16, 12),
                Checked = false
            };
            pnlUrlCard.Controls.Add(chkAutoClipboard);

            chkUseBrowserCookies = new CheckBox
            {
                Text = I18n.T("cookies_chk"),
                Font = new Font("Segoe UI", 8.8f),
                ForeColor = TextSecondary,
                AutoSize = true,
                Location = new Point(340, 13),
                Checked = false
            };
            chkUseBrowserCookies.CheckedChanged += (s, e) =>
            {
                if (!suppressCookieComboEvent)
                {
                    if (chkUseBrowserCookies.Checked &&
                        cmbCookieBrowser != null &&
                        cmbCookieBrowser.SelectedItem != null &&
                        string.Equals(cmbCookieBrowser.SelectedItem.ToString(), "cookies.txt", StringComparison.OrdinalIgnoreCase) &&
                        string.IsNullOrEmpty(ResolveCookiesTxtFilePath()))
                    {
                        PromptSelectCookiesTxtFile();
                    }
                    SaveCookieSettings();
                    RefreshCookiesTxtButtonUi();
                }
            };
            pnlUrlCard.Controls.Add(chkUseBrowserCookies);

            cmbCookieBrowser = new ComboBox
            {
                Location = new Point(635, 10),
                Width = 88,
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                Font = new Font("Segoe UI", 8.8f)
            };
            cmbCookieBrowser.Items.AddRange(new object[] { "cookies.txt", "edge", "chrome", "firefox", "brave" });
            cmbCookieBrowser.SelectedIndex = 1;
            cmbCookieBrowser.SelectedIndexChanged += (s, e) =>
            {
                if (!suppressCookieComboEvent)
                {
                    if (cmbCookieBrowser.SelectedItem != null &&
                        string.Equals(cmbCookieBrowser.SelectedItem.ToString(), "cookies.txt", StringComparison.OrdinalIgnoreCase) &&
                        string.IsNullOrEmpty(ResolveCookiesTxtFilePath()))
                    {
                        PromptSelectCookiesTxtFile();
                    }
                    SaveCookieSettings();
                    RefreshCookiesTxtButtonUi();
                }
            };
            pnlUrlCard.Controls.Add(cmbCookieBrowser);

            btnBrowseCookiesTxt = CreateStyledButton("📂 cookies.txt", Color.FromArgb(46, 118, 185), 96, 24);
            btnBrowseCookiesTxt.Font = new Font("Segoe UI Semibold", 8.0f, FontStyle.Bold);
            btnBrowseCookiesTxt.Location = new Point(728, 10);
            btnBrowseCookiesTxt.Click += (s, e) => PromptSelectCookiesTxtFile();
            pnlUrlCard.Controls.Add(btnBrowseCookiesTxt);

            uiToolTip = new ToolTip();
            uiToolTip.SetToolTip(btnBrowseCookiesTxt, "Import Netscape cookies.txt exported from your browser");

            chkAllowMixPlaylist = new CheckBox
            {
                Text = I18n.T("chk_mix"),
                Font = new Font("Segoe UI", 8.8f),
                ForeColor = TextSecondary,
                AutoSize = true,
                Location = new Point(834, 13),
                Checked = false
            };
            pnlUrlCard.Controls.Add(chkAllowMixPlaylist);

            pnlUrlCard.Resize += (s, e) => LayoutTopOptionRow();
            LayoutTopOptionRow();

            lblUrlPrompt = new Label
            {
                Text = I18n.T("prompt_unified"),
                Font = new Font("Segoe UI Semibold", 9.8f, FontStyle.Bold),
                ForeColor = TextPrimary,
                AutoSize = true,
                Location = new Point(16, 46)
            };
            pnlUrlCard.Controls.Add(lblUrlPrompt);

            pasteDebounceTimer = new System.Windows.Forms.Timer { Interval = 350 };
            pasteDebounceTimer.Tick += (s, e) =>
            {
                pasteDebounceTimer.Stop();
                string raw = txtUrl.Text.Trim();
                if (string.IsNullOrEmpty(raw)) return;
                string extracted = ExtractSupportedUrlFromText(raw);
                if (string.IsNullOrEmpty(extracted)) return;
                if (string.Equals(raw, lastAutoCheckedInputUrl, StringComparison.OrdinalIgnoreCase)) return;
                if (btnFetch != null && !btnFetch.Enabled) return;
                lastAutoCheckedInputUrl = raw;
                var t = FetchMediaInfoAsync(chkAutoClipboard.Checked);
            };

            txtUrl = new TextBox
            {
                Font = new Font("Segoe UI", 11f),
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle,
                Multiline = true,
                Location = new Point(16, 74),
                Size = new Size(650, 34),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            txtUrl.TextChanged += (s, e) =>
            {
                string u = txtUrl.Text.Trim();
                if (!string.IsNullOrEmpty(u))
                {
                    var batchCandidates = ExtractAllSupportedUrlsFromText(u);
                    if (batchCandidates.Count > 1)
                    {
                        pasteDebounceTimer.Stop();
                        if (btnFetch != null)
                        {
                            btnFetch.Text = string.Format("{0} ({1})", I18n.T("btn_batch_download"), batchCandidates.Count);
                        }
                        return;
                    }
                    if (btnFetch != null && btnFetch.Enabled)
                    {
                        btnFetch.Text = I18n.T("btn_search");
                    }
                    selectedPlatform = DetectPlatform(u);
                    string candidate = ExtractSupportedUrlFromText(u);
                    if (!string.IsNullOrEmpty(candidate) &&
                        u.Length > 8 &&
                        !string.Equals(u, lastAutoCheckedInputUrl, StringComparison.OrdinalIgnoreCase))
                    {
                        pasteDebounceTimer.Stop();
                        pasteDebounceTimer.Start();
                    }
                }
                else
                {
                    pasteDebounceTimer.Stop();
                    lastAutoCheckedInputUrl = "";
                    if (btnFetch != null && btnFetch.Enabled)
                    {
                        btnFetch.Text = I18n.T("btn_search");
                    }
                }
            };
            txtUrl.KeyDown += (s, e) =>
            {
                if (e.KeyCode == Keys.Enter)
                {
                    e.SuppressKeyPress = true;
                    var t = FetchMediaInfoAsync(false);
                }
            };
            pnlUrlCard.Controls.Add(txtUrl);

            btnPaste = CreateStyledButton(I18n.T("btn_paste"), Color.FromArgb(52, 54, 68), 95, 34);
            btnPaste.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnPaste.Location = new Point(pnlUrlCard.Width - 345, 74);
            btnPaste.Click += (s, e) =>
            {
                if (Clipboard.ContainsText())
                {
                    string clip = Clipboard.GetText().Trim();
                    lastAutoGrabbedUrl = clip;
                    txtUrl.Text = clip;
                    var clipBatch = ExtractAllSupportedUrlsFromText(clip);
                    if (clipBatch.Count > 1)
                    {
                        if (chkAutoClipboard.Checked)
                        {
                            EnqueueBatchUrls(clipBatch, true);
                        }
                    }
                    else
                    {
                        var t = FetchMediaInfoAsync(chkAutoClipboard.Checked);
                    }
                }
            };
            pnlUrlCard.Controls.Add(btnPaste);

            btnClearUrl = CreateStyledButton("✖", Color.FromArgb(52, 54, 68), 40, 34);
            btnClearUrl.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnClearUrl.Location = new Point(pnlUrlCard.Width - 468, 74);
            btnClearUrl.Click += (s, e) =>
            {
                ClearUrlInputAndPreview();
                txtUrl.Focus();
            };
            pnlUrlCard.Controls.Add(btnClearUrl);

            btnBuiltInBrowser = CreateStyledButton("🌐 Browser", Color.FromArgb(22, 130, 96), 108, 34);
            btnBuiltInBrowser.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnBuiltInBrowser.Location = new Point(pnlUrlCard.Width - 422, 74);
            btnBuiltInBrowser.Click += (s, e) =>
            {
                string raw = (txtUrl.Text ?? "").Trim();
                string target = string.IsNullOrEmpty(raw) ? "https://duckduckgo.com/" : BuildDuckDuckGoSearchUrl(ExtractSupportedUrlFromText(raw) ?? raw);
                OpenBuiltInBrowser(target);
            };
            pnlUrlCard.Controls.Add(btnBuiltInBrowser);

            btnDuckDuckGo = CreateStyledButton("🦆 Search", Color.FromArgb(62, 66, 86), 106, 34);
            btnDuckDuckGo.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnDuckDuckGo.Location = new Point(pnlUrlCard.Width - 308, 74);
            btnDuckDuckGo.Click += (s, e) => OpenBuiltInBrowser(BuildDuckDuckGoSearchUrl(txtUrl.Text));
            pnlUrlCard.Controls.Add(btnDuckDuckGo);

            btnFetch = CreateStyledButton(I18n.T("btn_search"), AccentRed, 180, 34);
            btnFetch.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnFetch.Location = new Point(pnlUrlCard.Width - 196, 74);
            btnFetch.Click += async (s, e) => await FetchMediaInfoAsync(false);
            pnlUrlCard.Controls.Add(btnFetch);

            // Quick Launch Sites & Search Engines Row
            FlowLayoutPanel flpQuickSites = new FlowLayoutPanel
            {
                Location = new Point(16, 118),
                Size = new Size(pnlUrlCard.Width - 32, 34),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
                WrapContents = false,
                BackColor = Color.Transparent
            };
            Tuple<string, string>[] quickSites = new Tuple<string, string>[]
            {
                Tuple.Create("🦆 DuckDuckGo", "https://duckduckgo.com/"),
                Tuple.Create("▶ YouTube", "https://www.youtube.com"),
                Tuple.Create("🎵 YT Music", "https://music.youtube.com"),
                Tuple.Create("📘 Facebook", "https://www.facebook.com"),
                Tuple.Create("📸 Instagram", "https://www.instagram.com"),
                Tuple.Create("🎵 TikTok", "https://www.tiktok.com"),
                Tuple.Create("𝕏 X / Twitter", "https://x.com"),
                Tuple.Create("☁ SoundCloud", "https://soundcloud.com"),
                Tuple.Create("🎬 Vimeo", "https://vimeo.com"),
                Tuple.Create("📺 Dailymotion", "https://www.dailymotion.com")
            };
            foreach (var qs in quickSites)
            {
                var qBtn = CreateStyledButton(qs.Item1, Color.FromArgb(38, 44, 62), 95, 26);
                qBtn.Font = new Font("Segoe UI Semibold", 8.0f);
                qBtn.Margin = new Padding(0, 0, 6, 0);
                string targetSite = qs.Item2;
                qBtn.Click += (s, e) => OpenBuiltInBrowser(targetSite);
                flpQuickSites.Controls.Add(qBtn);
            }
            pnlUrlCard.Controls.Add(flpQuickSites);

            pnlUrlCard.Resize += (s, e) =>
            {
                btnFetch.Left = pnlUrlCard.ClientSize.Width - 196;
                btnDuckDuckGo.Left = btnFetch.Left - 112;
                btnBuiltInBrowser.Left = btnDuckDuckGo.Left - 114;
                btnClearUrl.Left = btnBuiltInBrowser.Left - 46;
                btnPaste.Left = btnClearUrl.Left - 101;
                txtUrl.Width = Math.Max(160, btnPaste.Left - 24);
                flpQuickSites.Width = Math.Max(200, pnlUrlCard.ClientSize.Width - 32);
            };

            // 3. Media Info & Format Selection Card
            pnlMediaCard = new Panel
            {
                Dock = DockStyle.Top,
                Height = 250,
                BackColor = CardDark,
                Padding = new Padding(16),
                Visible = false
            };

            picThumbnail = new PictureBox
            {
                Location = new Point(16, 16),
                Size = new Size(220, 124),
                BackColor = Color.FromArgb(14, 14, 18),
                SizeMode = PictureBoxSizeMode.Zoom
            };
            pnlMediaCard.Controls.Add(picThumbnail);

            lblPlatformBadge = new Label
            {
                Text = "YOUTUBE",
                Font = new Font("Segoe UI Semibold", 8.5f, FontStyle.Bold),
                BackColor = AccentRed,
                ForeColor = Color.White,
                AutoSize = true,
                Padding = new Padding(6, 2, 6, 2),
                Location = new Point(252, 14)
            };
            pnlMediaCard.Controls.Add(lblPlatformBadge);

            lblMediaTitle = new Label
            {
                Text = "Video Title",
                Visible = false
            };
            pnlMediaCard.Controls.Add(lblMediaTitle);

            txtCustomTitle = new TextBox
            {
                Text = "Video Title",
                Font = new Font("Segoe UI Semibold", 10.5f, FontStyle.Bold),
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle,
                Location = new Point(345, 11),
                Size = new Size(470, 27),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            txtCustomTitle.TextChanged += (s, e) =>
            {
                lblMediaTitle.Text = txtCustomTitle.Text;
                if (currentMedia != null && !string.IsNullOrWhiteSpace(txtCustomTitle.Text))
                {
                    currentMedia.Title = txtCustomTitle.Text.Trim();
                }
            };
            pnlMediaCard.Controls.Add(txtCustomTitle);

            btnPreviewSaveCover = CreateStyledButton(I18n.T("btn_save_cover"), Color.FromArgb(46, 134, 90), 106, 27);
            btnPreviewSaveCover.Font = new Font("Segoe UI", 8.5f);
            btnPreviewSaveCover.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnPreviewSaveCover.Location = new Point(710, 11);
            btnPreviewSaveCover.Click += (s, e) => SaveCurrentMusicCover();
            pnlMediaCard.Controls.Add(btnPreviewSaveCover);

            btnPreviewCopyName = CreateStyledButton(I18n.T("btn_copy_name"), Color.FromArgb(52, 54, 68), 112, 27);
            btnPreviewCopyName.Font = new Font("Segoe UI", 8.5f);
            btnPreviewCopyName.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnPreviewCopyName.Location = new Point(822, 11);
            btnPreviewCopyName.Click += (s, e) =>
            {
                string name = !string.IsNullOrWhiteSpace(txtCustomTitle.Text) ? txtCustomTitle.Text.Trim() : lblMediaTitle.Text;
                CopyTextSafe(name, I18n.T("msg_copied_name"));
            };
            pnlMediaCard.Controls.Add(btnPreviewCopyName);

            btnPreviewCopyLink = CreateStyledButton(I18n.T("btn_copy_link"), Color.FromArgb(52, 54, 68), 108, 27);
            btnPreviewCopyLink.Font = new Font("Segoe UI", 8.5f);
            btnPreviewCopyLink.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnPreviewCopyLink.Location = new Point(940, 11);
            btnPreviewCopyLink.Click += (s, e) =>
            {
                if (currentMedia != null) CopyTextSafe(currentMedia.Url, I18n.T("msg_copied_link"));
            };
            pnlMediaCard.Controls.Add(btnPreviewCopyLink);

            lblMediaSub = new Label
            {
                Text = "Channel • Duration",
                Font = new Font("Segoe UI", 9.5f),
                ForeColor = TextSecondary,
                Location = new Point(252, 44),
                Size = new Size(740, 22),
                AutoEllipsis = true,
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            pnlMediaCard.Controls.Add(lblMediaSub);

            rbVideo = new RadioButton
            {
                Text = I18n.T("rb_video"),
                Font = new Font("Segoe UI Semibold", 10f, FontStyle.Bold),
                ForeColor = TextPrimary,
                Location = new Point(252, 74),
                AutoSize = true,
                Checked = true
            };
            rbVideo.CheckedChanged += (s, e) =>
            {
                cmbVideoQuality.Enabled = rbVideo.Checked;
                cmbAudioFormat.Enabled = rbAudio.Checked;
            };
            pnlMediaCard.Controls.Add(rbVideo);

            cmbVideoQuality = new ComboBox
            {
                Location = new Point(390, 72),
                Width = 175,
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                Font = new Font("Segoe UI", 10f)
            };
            cmbVideoQuality.Items.AddRange(new object[] {
                I18n.T("best_mp4"),
                "2160p (4K Ultra HD)",
                "1440p (2K QHD)",
                "1080p (Full HD)",
                "720p (HD)",
                "480p (Standard)",
                "360p (Data Saver)"
            });
            cmbVideoQuality.SelectedIndex = 0;
            pnlMediaCard.Controls.Add(cmbVideoQuality);

            rbAudio = new RadioButton
            {
                Text = I18n.T("rb_audio"),
                Font = new Font("Segoe UI Semibold", 10f, FontStyle.Bold),
                ForeColor = TextPrimary,
                Location = new Point(585, 74),
                AutoSize = true
            };
            pnlMediaCard.Controls.Add(rbAudio);

            cmbAudioFormat = new ComboBox
            {
                Location = new Point(745, 72),
                Width = 175,
                DropDownStyle = ComboBoxStyle.DropDownList,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                Font = new Font("Segoe UI", 10f),
                Enabled = false
            };
            cmbAudioFormat.Items.AddRange(new object[] {
                "MP3 (320kbps Best Quality)",
                "M4A (Original AAC Best)",
                "OPUS (Hi-Fi Best)",
                "FLAC (Lossless Audio)",
                "WAV (Uncompressed Studio)"
            });
            cmbAudioFormat.SelectedIndex = 0;
            pnlMediaCard.Controls.Add(cmbAudioFormat);

            lblSaveTo = new Label
            {
                Text = I18n.T("save_to"),
                Font = new Font("Segoe UI", 9.5f),
                ForeColor = TextSecondary,
                Location = new Point(252, 114),
                AutoSize = true
            };
            pnlMediaCard.Controls.Add(lblSaveTo);

            txtOutputFolder = new TextBox
            {
                Text = DownloadFolder,
                Location = new Point(342, 111),
                Width = 355,
                ReadOnly = true,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Segoe UI", 9.5f)
            };
            pnlMediaCard.Controls.Add(txtOutputFolder);

            btnBrowseFolder = CreateStyledButton(I18n.T("btn_browse"), Color.FromArgb(52, 54, 68), 130, 30);
            btnBrowseFolder.Location = new Point(705, 109);
            btnBrowseFolder.Click += (s, e) =>
            {
                using (var dlg = new FolderBrowserDialog())
                {
                    dlg.SelectedPath = DownloadFolder;
                    if (dlg.ShowDialog() == DialogResult.OK && !string.IsNullOrWhiteSpace(dlg.SelectedPath))
                    {
                        DownloadFolder = dlg.SelectedPath;
                        txtOutputFolder.Text = DownloadFolder;
                    }
                }
            };
            pnlMediaCard.Controls.Add(btnBrowseFolder);

            btnDownloadNow = CreateStyledButton(I18n.T("btn_download_now"), AccentRed, 195, 38);
            btnDownloadNow.Font = new Font("Segoe UI Semibold", 10.5f, FontStyle.Bold);
            btnDownloadNow.Location = new Point(855, 104);
            btnDownloadNow.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnDownloadNow.Click += (s, e) => EnqueueCurrentMedia();
            pnlMediaCard.Controls.Add(btnDownloadNow);

            // Playlist Checklist inside MediaCard
            pnlPlaylist = new Panel
            {
                Location = new Point(16, 148),
                Size = new Size(990, 140),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
                Visible = false
            };

            lblPlaylistCount = new Label
            {
                Text = I18n.T("playlist_header"),
                Font = new Font("Segoe UI Semibold", 9.5f, FontStyle.Bold),
                ForeColor = TextPrimary,
                Location = new Point(0, 4),
                AutoSize = true
            };
            pnlPlaylist.Controls.Add(lblPlaylistCount);

            btnSelectAll = CreateStyledButton(I18n.T("btn_select_all"), Color.FromArgb(48, 50, 64), 85, 26);
            btnSelectAll.Font = new Font("Segoe UI", 8.5f);
            btnSelectAll.Location = new Point(315, 0);
            btnSelectAll.Click += (s, e) =>
            {
                foreach (ListViewItem item in lvPlaylist.Items) item.Checked = true;
            };
            pnlPlaylist.Controls.Add(btnSelectAll);

            btnSelectInvert = CreateStyledButton("Invert", Color.FromArgb(48, 50, 64), 72, 26);
            btnSelectInvert.Font = new Font("Segoe UI", 8.5f);
            btnSelectInvert.Location = new Point(406, 0);
            btnSelectInvert.Click += (s, e) =>
            {
                foreach (ListViewItem item in lvPlaylist.Items) item.Checked = !item.Checked;
            };
            pnlPlaylist.Controls.Add(btnSelectInvert);

            btnSelectNone = CreateStyledButton(I18n.T("btn_select_none"), Color.FromArgb(48, 50, 64), 85, 26);
            btnSelectNone.Font = new Font("Segoe UI", 8.5f);
            btnSelectNone.Location = new Point(484, 0);
            btnSelectNone.Click += (s, e) =>
            {
                foreach (ListViewItem item in lvPlaylist.Items) item.Checked = false;
            };
            pnlPlaylist.Controls.Add(btnSelectNone);

            chkNumberTracks = new CheckBox
            {
                Text = "🔢 Number Tracks (01, 02...)",
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = TextSecondary,
                Location = new Point(580, 4),
                AutoSize = true,
                Checked = true
            };
            pnlPlaylist.Controls.Add(chkNumberTracks);

            txtPlaylistFilter = new TextBox
            {
                Location = new Point(775, 2),
                Width = 210,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Segoe UI", 8.8f)
            };
            txtPlaylistFilter.TextChanged += (s, e) => FilterPlaylistListView();
            pnlPlaylist.Controls.Add(txtPlaylistFilter);

            lvPlaylist = new ListView
            {
                Location = new Point(0, 30),
                Size = new Size(990, 108),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right | AnchorStyles.Bottom,
                View = View.Details,
                CheckBoxes = true,
                FullRowSelect = true,
                GridLines = false,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle
            };
            lvPlaylist.Columns.Add("#", 52);
            lvPlaylist.Columns.Add(I18n.T("col_title"), 560);
            lvPlaylist.Columns.Add(I18n.T("col_channel"), 210);
            lvPlaylist.Columns.Add(I18n.T("col_duration"), 110);
            pnlPlaylist.Controls.Add(lvPlaylist);

            pnlMediaCard.Controls.Add(pnlPlaylist);
            pnlMediaCard.Resize += (s, e) =>
            {
                btnDownloadNow.Left = pnlMediaCard.ClientSize.Width - 210;
                btnPreviewCopyLink.Left = pnlMediaCard.ClientSize.Width - 122;
                btnPreviewCopyName.Left = btnPreviewCopyLink.Left - 118;
                if (btnPreviewSaveCover != null)
                {
                    btnPreviewSaveCover.Left = btnPreviewCopyName.Left - 112;
                    txtCustomTitle.Width = Math.Max(160, btnPreviewSaveCover.Left - txtCustomTitle.Left - 8);
                }
                else
                {
                    txtCustomTitle.Width = Math.Max(180, btnPreviewCopyName.Left - txtCustomTitle.Left - 8);
                }
                pnlPlaylist.Width = pnlMediaCard.ClientSize.Width - 32;
                lvPlaylist.Width = pnlPlaylist.Width;
            };

            // 4. Bottom Tabs (Active Queue, History, Monetization)
            tabBottom = new TabControl
            {
                Dock = DockStyle.Fill,
                Font = new Font("Segoe UI Semibold", 10f)
            };

            tabQueue = new TabPage(I18n.T("tab_queue"))
            {
                BackColor = CardDark,
                ForeColor = TextPrimary,
                Padding = new Padding(12)
            };

            Panel pnlQueueBottom = new Panel
            {
                Dock = DockStyle.Bottom,
                Height = 46,
                BackColor = CardDark
            };

            pbActive = new ProgressBar
            {
                Location = new Point(4, 12),
                Size = new Size(155, 24),
                Style = ProgressBarStyle.Continuous
            };
            pnlQueueBottom.Controls.Add(pbActive);

            lblActiveProgress = new Label
            {
                Text = I18n.T("no_active_dl"),
                Font = new Font("Segoe UI", 8.8f),
                ForeColor = TextSecondary,
                Location = new Point(165, 14),
                AutoSize = true
            };
            pnlQueueBottom.Controls.Add(lblActiveProgress);

            btnOpenSelectedFile = CreateStyledButton(I18n.T("btn_play_file"), Color.FromArgb(46, 134, 90), 82, 32);
            btnOpenSelectedFile.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnOpenSelectedFile.Font = new Font("Segoe UI Semibold", 8.5f);
            btnOpenSelectedFile.Click += (s, e) => PlaySelectedQueueItem();
            pnlQueueBottom.Controls.Add(btnOpenSelectedFile);

            btnOpenSelectedFolder = CreateStyledButton(I18n.T("btn_open_folder"), Color.FromArgb(52, 54, 68), 88, 32);
            btnOpenSelectedFolder.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnOpenSelectedFolder.Font = new Font("Segoe UI Semibold", 8.5f);
            btnOpenSelectedFolder.Click += (s, e) => OpenSelectedQueueFolder();
            pnlQueueBottom.Controls.Add(btnOpenSelectedFolder);

            btnRetrySelected = CreateStyledButton(I18n.T("btn_retry_link"), Color.FromArgb(36, 118, 195), 118, 32);
            btnRetrySelected.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnRetrySelected.Font = new Font("Segoe UI Semibold", 8.5f);
            btnRetrySelected.Click += (s, e) => RetryOrDownloadSelectedQueueItem();
            pnlQueueBottom.Controls.Add(btnRetrySelected);

            btnRenameSelected = CreateStyledButton(I18n.T("btn_rename"), Color.FromArgb(95, 72, 165), 92, 32);
            btnRenameSelected.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnRenameSelected.Font = new Font("Segoe UI Semibold", 8.5f);
            btnRenameSelected.Click += (s, e) => RenameSelectedQueueItem();
            pnlQueueBottom.Controls.Add(btnRenameSelected);

            btnCopyNameSelected = CreateStyledButton(I18n.T("btn_copy_name"), Color.FromArgb(52, 54, 68), 104, 32);
            btnCopyNameSelected.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnCopyNameSelected.Font = new Font("Segoe UI Semibold", 8.5f);
            btnCopyNameSelected.Click += (s, e) => CopySelectedQueueName();
            pnlQueueBottom.Controls.Add(btnCopyNameSelected);

            btnCopyLinkSelected = CreateStyledButton(I18n.T("btn_copy_link"), Color.FromArgb(52, 54, 68), 98, 32);
            btnCopyLinkSelected.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnCopyLinkSelected.Font = new Font("Segoe UI Semibold", 8.5f);
            btnCopyLinkSelected.Click += (s, e) => CopySelectedQueueLink();
            pnlQueueBottom.Controls.Add(btnCopyLinkSelected);

            btnPauseResumeSelected = CreateStyledButton(I18n.T("btn_pause_resume"), Color.FromArgb(205, 135, 25), 130, 32);
            btnPauseResumeSelected.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnPauseResumeSelected.Font = new Font("Segoe UI Semibold", 8.5f);
            btnPauseResumeSelected.Click += (s, e) => TogglePauseResumeSelectedQueueItem();
            pnlQueueBottom.Controls.Add(btnPauseResumeSelected);

            btnCancelSelected = CreateStyledButton(I18n.T("btn_cancel"), Color.FromArgb(170, 40, 48), 88, 32);
            btnCancelSelected.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnCancelSelected.Font = new Font("Segoe UI Semibold", 8.5f);
            btnCancelSelected.Click += (s, e) => CancelSelectedQueueItem();
            pnlQueueBottom.Controls.Add(btnCancelSelected);

            btnClearCompletedQueue = CreateStyledButton("🧹 Clear Done", Color.FromArgb(62, 66, 86), 102, 32);
            btnClearCompletedQueue.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnClearCompletedQueue.Font = new Font("Segoe UI Semibold", 8.5f);
            btnClearCompletedQueue.Click += (s, e) => ClearCompletedQueueItems();
            pnlQueueBottom.Controls.Add(btnClearCompletedQueue);

            Action layoutQueueButtons = () =>
            {
                int right = pnlQueueBottom.ClientSize.Width - 4;
                btnClearCompletedQueue.Location = new Point(right - btnClearCompletedQueue.Width, 8);
                right = btnClearCompletedQueue.Left - 5;
                btnCancelSelected.Location = new Point(right - btnCancelSelected.Width, 8);
                right = btnCancelSelected.Left - 5;
                btnPauseResumeSelected.Location = new Point(right - btnPauseResumeSelected.Width, 8);
                right = btnPauseResumeSelected.Left - 5;
                btnRetrySelected.Location = new Point(right - btnRetrySelected.Width, 8);
                right = btnRetrySelected.Left - 5;
                btnRenameSelected.Location = new Point(right - btnRenameSelected.Width, 8);
                right = btnRenameSelected.Left - 5;
                btnCopyNameSelected.Location = new Point(right - btnCopyNameSelected.Width, 8);
                right = btnCopyNameSelected.Left - 5;
                btnCopyLinkSelected.Location = new Point(right - btnCopyLinkSelected.Width, 8);
                right = btnCopyLinkSelected.Left - 5;
                btnOpenSelectedFolder.Location = new Point(right - btnOpenSelectedFolder.Width, 8);
                right = btnOpenSelectedFolder.Left - 5;
                btnOpenSelectedFile.Location = new Point(right - btnOpenSelectedFile.Width, 8);
            };
            pnlQueueBottom.Resize += (s, e) => layoutQueueButtons();

            lvQueue = new ListView
            {
                Dock = DockStyle.Fill,
                View = View.Details,
                FullRowSelect = true,
                GridLines = false,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Segoe UI", 9.5f)
            };
            lvQueue.Columns.Add(I18n.T("col_title"), 370);
            lvQueue.Columns.Add(I18n.T("col_format"), 170);
            lvQueue.Columns.Add(I18n.T("col_status"), 150);
            lvQueue.Columns.Add(I18n.T("col_progress"), 95);
            lvQueue.Columns.Add(I18n.T("col_speed"), 105);
            lvQueue.Columns.Add(I18n.T("col_eta"), 95);
            lvQueue.DoubleClick += (s, e) => PlaySelectedQueueItem();

            var queueMenu = new ContextMenuStrip();
            queueMenu.Items.Add("▶ Play / Open File", null, (s, e) => PlaySelectedQueueItem());
            queueMenu.Items.Add("📂 Show in Folder", null, (s, e) => OpenSelectedQueueFolder());
            queueMenu.Items.Add(new ToolStripSeparator());
            queueMenu.Items.Add("🔄 Retry Download Now", null, (s, e) => RetryOrDownloadSelectedQueueItem());
            queueMenu.Items.Add("🔄 Retry All Failed", null, (s, e) => RetryAllFailedQueueItems());
            queueMenu.Items.Add("🔗 Load Link in Search Box (Choose Quality)", null, (s, e) => LoadSelectedQueueLinkToHome());
            queueMenu.Items.Add("⏸ Pause / ▶ Resume", null, (s, e) => TogglePauseResumeSelectedQueueItem());
            queueMenu.Items.Add(new ToolStripSeparator());
            queueMenu.Items.Add("▲ Move Up", null, (s, e) => MoveSelectedQueueItem(-1));
            queueMenu.Items.Add("▼ Move Down", null, (s, e) => MoveSelectedQueueItem(1));
            queueMenu.Items.Add("🧹 Clear Completed / Canceled", null, (s, e) => ClearCompletedQueueItems());
            queueMenu.Items.Add(new ToolStripSeparator());
            queueMenu.Items.Add("✏️ Rename File / Title", null, (s, e) => RenameSelectedQueueItem());
            queueMenu.Items.Add("🌐 Open Video Page in Browser", null, (s, e) => OpenSelectedQueueInBrowser());
            queueMenu.Items.Add("📋 Copy Name", null, (s, e) => CopySelectedQueueName());
            queueMenu.Items.Add("🔗 Copy Link", null, (s, e) => CopySelectedQueueLink());
            queueMenu.Items.Add(new ToolStripSeparator());
            queueMenu.Items.Add("✖ Cancel", null, (s, e) => CancelSelectedQueueItem());
            queueMenu.Items.Add("🗑 Remove from Queue", null, (s, e) => RemoveSelectedQueueItem());
            lvQueue.ContextMenuStrip = queueMenu;

            tabQueue.Controls.Add(lvQueue);
            tabQueue.Controls.Add(pnlQueueBottom);
            layoutQueueButtons();

            // Tab 2: Download History
            tabHistory = new TabPage(I18n.T("tab_history"))
            {
                BackColor = CardDark,
                ForeColor = TextPrimary,
                Padding = new Padding(12)
            };

            Panel pnlHistoryTop = new Panel
            {
                Dock = DockStyle.Top,
                Height = 42,
                BackColor = CardDark
            };

            lblSearchHist = new Label
            {
                Text = I18n.T("lbl_search_hist"),
                Location = new Point(4, 10),
                AutoSize = true,
                ForeColor = TextSecondary
            };
            pnlHistoryTop.Controls.Add(lblSearchHist);

            txtHistorySearch = new TextBox
            {
                Location = new Point(135, 7),
                Width = 200,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle
            };
            txtHistorySearch.TextChanged += (s, e) => RefreshHistoryListView();
            pnlHistoryTop.Controls.Add(txtHistorySearch);

            btnHistoryPlay = CreateStyledButton(I18n.T("btn_play_file"), Color.FromArgb(46, 134, 90), 82, 30);
            btnHistoryPlay.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnHistoryPlay.Font = new Font("Segoe UI Semibold", 8.5f);
            btnHistoryPlay.Click += (s, e) => PlaySelectedHistoryItem();
            pnlHistoryTop.Controls.Add(btnHistoryPlay);

            btnHistoryFolder = CreateStyledButton(I18n.T("btn_open_folder"), Color.FromArgb(52, 54, 68), 88, 30);
            btnHistoryFolder.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnHistoryFolder.Font = new Font("Segoe UI Semibold", 8.5f);
            btnHistoryFolder.Click += (s, e) => OpenSelectedHistoryFolder();
            pnlHistoryTop.Controls.Add(btnHistoryFolder);

            btnHistoryRedownload = CreateStyledButton(I18n.T("btn_retry_link"), Color.FromArgb(36, 118, 195), 118, 30);
            btnHistoryRedownload.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnHistoryRedownload.Font = new Font("Segoe UI Semibold", 8.5f);
            btnHistoryRedownload.Click += (s, e) => RedownloadSelectedHistoryItem();
            pnlHistoryTop.Controls.Add(btnHistoryRedownload);

            btnHistoryRename = CreateStyledButton(I18n.T("btn_rename"), Color.FromArgb(95, 72, 165), 92, 30);
            btnHistoryRename.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnHistoryRename.Font = new Font("Segoe UI Semibold", 8.5f);
            btnHistoryRename.Click += (s, e) => RenameSelectedHistoryItem();
            pnlHistoryTop.Controls.Add(btnHistoryRename);

            btnHistoryCopyName = CreateStyledButton(I18n.T("btn_copy_name"), Color.FromArgb(52, 54, 68), 104, 30);
            btnHistoryCopyName.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnHistoryCopyName.Font = new Font("Segoe UI Semibold", 8.5f);
            btnHistoryCopyName.Click += (s, e) => CopySelectedHistoryName();
            pnlHistoryTop.Controls.Add(btnHistoryCopyName);

            btnHistoryCopyLink = CreateStyledButton(I18n.T("btn_copy_link"), Color.FromArgb(52, 54, 68), 98, 30);
            btnHistoryCopyLink.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnHistoryCopyLink.Font = new Font("Segoe UI Semibold", 8.5f);
            btnHistoryCopyLink.Click += (s, e) => CopySelectedHistoryLink();
            pnlHistoryTop.Controls.Add(btnHistoryCopyLink);

            btnHistoryClear = CreateStyledButton(I18n.T("btn_clear_hist"), Color.FromArgb(140, 42, 48), 112, 30);
            btnHistoryClear.Anchor = AnchorStyles.Top | AnchorStyles.Right;
            btnHistoryClear.Font = new Font("Segoe UI Semibold", 8.5f);
            btnHistoryClear.Click += (s, e) =>
            {
                if (MessageBox.Show(I18n.T("msg_confirm_clear_hist"), "Confirm", MessageBoxButtons.YesNo, MessageBoxIcon.Question) == DialogResult.Yes)
                {
                    history.Clear();
                    SaveHistory();
                    RefreshHistoryListView();
                }
            };
            pnlHistoryTop.Controls.Add(btnHistoryClear);

            Action layoutHistoryButtons = () =>
            {
                int right = pnlHistoryTop.ClientSize.Width - 4;
                btnHistoryClear.Location = new Point(right - btnHistoryClear.Width, 6);
                right = btnHistoryClear.Left - 5;
                btnHistoryCopyLink.Location = new Point(right - btnHistoryCopyLink.Width, 6);
                right = btnHistoryCopyLink.Left - 5;
                btnHistoryCopyName.Location = new Point(right - btnHistoryCopyName.Width, 6);
                right = btnHistoryCopyName.Left - 5;
                btnHistoryRename.Location = new Point(right - btnHistoryRename.Width, 6);
                right = btnHistoryRename.Left - 5;
                btnHistoryRedownload.Location = new Point(right - btnHistoryRedownload.Width, 6);
                right = btnHistoryRedownload.Left - 5;
                btnHistoryFolder.Location = new Point(right - btnHistoryFolder.Width, 6);
                right = btnHistoryFolder.Left - 5;
                btnHistoryPlay.Location = new Point(right - btnHistoryPlay.Width, 6);
            };
            pnlHistoryTop.Resize += (s, e) => layoutHistoryButtons();

            lvHistory = new ListView
            {
                Dock = DockStyle.Fill,
                View = View.Details,
                FullRowSelect = true,
                GridLines = false,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle,
                Font = new Font("Segoe UI", 9.5f)
            };
            lvHistory.Columns.Add(I18n.T("col_date"), 145);
            lvHistory.Columns.Add(I18n.T("col_title"), 360);
            lvHistory.Columns.Add(I18n.T("col_channel"), 145);
            lvHistory.Columns.Add(I18n.T("col_format"), 140);
            lvHistory.Columns.Add(I18n.T("col_size"), 90);
            lvHistory.Columns.Add(I18n.T("col_path"), 230);
            lvHistory.DoubleClick += (s, e) => PlaySelectedHistoryItem();

            var histMenu = new ContextMenuStrip();
            histMenu.Items.Add("▶ Play / Open File", null, (s, e) => PlaySelectedHistoryItem());
            histMenu.Items.Add("📂 Show in Folder", null, (s, e) => OpenSelectedHistoryFolder());
            histMenu.Items.Add(new ToolStripSeparator());
            histMenu.Items.Add("🔄 Retry / Download from Link", null, (s, e) => RedownloadSelectedHistoryItem());
            histMenu.Items.Add("✏️ Rename File / Title", null, (s, e) => RenameSelectedHistoryItem());
            histMenu.Items.Add("🌐 Open Video Page in Browser", null, (s, e) => OpenSelectedHistoryInBrowser());
            histMenu.Items.Add("📋 Copy Name", null, (s, e) => CopySelectedHistoryName());
            histMenu.Items.Add("🔗 Copy Link", null, (s, e) => CopySelectedHistoryLink());
            lvHistory.ContextMenuStrip = histMenu;

            tabHistory.Controls.Add(lvHistory);
            tabHistory.Controls.Add(pnlHistoryTop);
            layoutHistoryButtons();

            // Tab 3: Monetization & Ad Setup
            tabMonetize = BuildMonetizationTab();

            tabBottom.TabPages.Add(tabQueue);
            tabBottom.TabPages.Add(tabHistory);
            tabBottom.TabPages.Add(tabMonetize);

            // Spacers
            Panel sp1 = new Panel { Dock = DockStyle.Top, Height = 10, BackColor = BgDark };
            Panel sp2 = new Panel { Dock = DockStyle.Top, Height = 10, BackColor = BgDark };

            pnlMain.Controls.Add(tabBottom);
            pnlMain.Controls.Add(sp2);
            pnlMain.Controls.Add(pnlMediaCard);
            pnlMain.Controls.Add(sp1);
            pnlMain.Controls.Add(pnlUrlCard);

            Controls.Add(pnlMain);
            Controls.Add(pnlAdBanner);
            Controls.Add(pnlHeader);
        }

        private TabPage BuildMonetizationTab()
        {
            TabPage tab = new TabPage(I18n.T("tab_monetize"))
            {
                BackColor = CardDark,
                ForeColor = TextPrimary,
                Padding = new Padding(16)
            };

            lblMonHeader = new Label
            {
                Text = I18n.T("mon_header"),
                Font = new Font("Segoe UI Semibold", 10.2f, FontStyle.Bold),
                ForeColor = Color.FromArgb(255, 215, 110),
                Location = new Point(16, 14),
                AutoSize = true
            };
            tab.Controls.Add(lblMonHeader);

            lblMon1 = new Label { Text = I18n.T("mon_headline"), Location = new Point(16, 52), AutoSize = true, ForeColor = TextSecondary };
            tab.Controls.Add(lblMon1);

            TextBox txtHeadline = new TextBox
            {
                Text = adConfig.BannerHeadline,
                Location = new Point(220, 49),
                Width = 650,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle
            };
            tab.Controls.Add(txtHeadline);

            lblMon2 = new Label { Text = I18n.T("mon_btn_text"), Location = new Point(16, 88), AutoSize = true, ForeColor = TextSecondary };
            tab.Controls.Add(lblMon2);

            TextBox txtBtn = new TextBox
            {
                Text = adConfig.BannerButtonText,
                Location = new Point(220, 85),
                Width = 220,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle
            };
            tab.Controls.Add(txtBtn);

            lblMon3 = new Label { Text = I18n.T("mon_target_url"), Location = new Point(16, 124), AutoSize = true, ForeColor = TextSecondary };
            tab.Controls.Add(lblMon3);

            TextBox txtTarget = new TextBox
            {
                Text = adConfig.TargetUrl,
                Location = new Point(220, 121),
                Width = 650,
                BackColor = CardInput,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle
            };
            tab.Controls.Add(txtTarget);

            chkMonFirstDl = new CheckBox
            {
                Text = I18n.T("mon_chk_first"),
                Location = new Point(220, 156),
                AutoSize = true,
                Checked = adConfig.OpenSponsorOnFirstDownload,
                ForeColor = TextPrimary
            };
            tab.Controls.Add(chkMonFirstDl);

            btnMonSave = CreateStyledButton(I18n.T("mon_btn_save"), SuccessGreen, 210, 36);
            btnMonSave.Location = new Point(220, 190);
            btnMonSave.Click += (s, e) =>
            {
                adConfig.BannerHeadline = txtHeadline.Text.Trim();
                adConfig.BannerButtonText = txtBtn.Text.Trim();
                adConfig.TargetUrl = txtTarget.Text.Trim();
                adConfig.OpenSponsorOnFirstDownload = chkMonFirstDl.Checked;
                SaveAdConfig();
                lblAdBannerText.Text = adConfig.BannerHeadline;
                btnAdBannerAction.Text = adConfig.BannerButtonText;
                MessageBox.Show(I18n.T("mon_saved_msg"), "Saved", MessageBoxButtons.OK, MessageBoxIcon.Information);
            };
            tab.Controls.Add(btnMonSave);

            return tab;
        }

        private void ApplyLanguageToUi()
        {
            lblAppSubtitle.Text = I18n.T("app_subtitle");
            btnOpenDownloadsHeader.Text = I18n.T("btn_downloads_folder");
            btnUpdateEngine.Text = I18n.T("btn_update_engine");
            if (btnCheckAppUpdate != null) btnCheckAppUpdate.Text = I18n.T("btn_app_update");
            chkAutoClipboard.Text = I18n.T("auto_grab_chk");
            chkUseBrowserCookies.Text = I18n.T("cookies_chk");
            chkAllowMixPlaylist.Text = I18n.T("chk_mix");
            lblUrlPrompt.Text = I18n.T("prompt_unified");
            btnPaste.Text = I18n.T("btn_paste");
            if (btnFetch.Enabled) btnFetch.Text = I18n.T("btn_search");

            rbVideo.Text = I18n.T("rb_video");
            rbAudio.Text = I18n.T("rb_audio");
            lblSaveTo.Text = I18n.T("save_to");
            btnBrowseFolder.Text = I18n.T("btn_browse");
            btnDownloadNow.Text = I18n.T("btn_download_now");
            if (btnPreviewCopyName != null) btnPreviewCopyName.Text = I18n.T("btn_copy_name");
            if (btnPreviewCopyLink != null) btnPreviewCopyLink.Text = I18n.T("btn_copy_link");
            lblPlaylistCount.Text = I18n.T("playlist_header");
            btnSelectAll.Text = I18n.T("btn_select_all");
            btnSelectNone.Text = I18n.T("btn_select_none");

            if (lvPlaylist.Columns.Count >= 4)
            {
                lvPlaylist.Columns[1].Text = I18n.T("col_title");
                lvPlaylist.Columns[2].Text = I18n.T("col_channel");
                lvPlaylist.Columns[3].Text = I18n.T("col_duration");
            }

            tabQueue.Text = I18n.T("tab_queue");
            tabHistory.Text = I18n.T("tab_history");
            tabMonetize.Text = I18n.T("tab_monetize");

            if (jobs.Count == 0) lblActiveProgress.Text = I18n.T("no_active_dl");
            btnOpenSelectedFile.Text = I18n.T("btn_play_file");
            btnOpenSelectedFolder.Text = I18n.T("btn_open_folder");
            if (btnRetrySelected != null) btnRetrySelected.Text = I18n.T("btn_retry_link");
            if (btnRenameSelected != null) btnRenameSelected.Text = I18n.T("btn_rename");
            if (btnCopyNameSelected != null) btnCopyNameSelected.Text = I18n.T("btn_copy_name");
            if (btnCopyLinkSelected != null) btnCopyLinkSelected.Text = I18n.T("btn_copy_link");
            if (btnPauseResumeSelected != null) btnPauseResumeSelected.Text = I18n.T("btn_pause_resume");
            btnCancelSelected.Text = I18n.T("btn_cancel");

            if (lvQueue.Columns.Count >= 6)
            {
                lvQueue.Columns[0].Text = I18n.T("col_title");
                lvQueue.Columns[1].Text = I18n.T("col_format");
                lvQueue.Columns[2].Text = I18n.T("col_status");
                lvQueue.Columns[3].Text = I18n.T("col_progress");
                lvQueue.Columns[4].Text = I18n.T("col_speed");
                lvQueue.Columns[5].Text = I18n.T("col_eta");
            }

            lblSearchHist.Text = I18n.T("lbl_search_hist");
            btnHistoryPlay.Text = I18n.T("btn_play_file");
            btnHistoryFolder.Text = I18n.T("btn_open_folder");
            if (btnHistoryRedownload != null) btnHistoryRedownload.Text = I18n.T("btn_retry_link");
            if (btnHistoryRename != null) btnHistoryRename.Text = I18n.T("btn_rename");
            if (btnHistoryCopyName != null) btnHistoryCopyName.Text = I18n.T("btn_copy_name");
            if (btnHistoryCopyLink != null) btnHistoryCopyLink.Text = I18n.T("btn_copy_link");
            btnHistoryClear.Text = I18n.T("btn_clear_hist");

            if (lvHistory.Columns.Count >= 6)
            {
                lvHistory.Columns[0].Text = I18n.T("col_date");
                lvHistory.Columns[1].Text = I18n.T("col_title");
                lvHistory.Columns[2].Text = I18n.T("col_channel");
                lvHistory.Columns[3].Text = I18n.T("col_format");
                lvHistory.Columns[4].Text = I18n.T("col_size");
                lvHistory.Columns[5].Text = I18n.T("col_path");
            }

            lblMonHeader.Text = I18n.T("mon_header");
            lblMon1.Text = I18n.T("mon_headline");
            lblMon2.Text = I18n.T("mon_btn_text");
            lblMon3.Text = I18n.T("mon_target_url");
            chkMonFirstDl.Text = I18n.T("mon_chk_first");
            btnMonSave.Text = I18n.T("mon_btn_save");
            LayoutTopOptionRow();
        }

        private void LayoutTopOptionRow()
        {
            if (chkAutoClipboard == null || chkUseBrowserCookies == null || cmbCookieBrowser == null || btnBrowseCookiesTxt == null || chkAllowMixPlaylist == null)
                return;
            int yText = 13;
            int yCtrl = 10;
            int x = 16;
            chkAutoClipboard.Location = new Point(x, yText);
            x = chkAutoClipboard.Right + 14;
            chkUseBrowserCookies.Location = new Point(x, yText);
            x = chkUseBrowserCookies.Right + 6;
            cmbCookieBrowser.Location = new Point(x, yCtrl);
            x = cmbCookieBrowser.Right + 6;
            btnBrowseCookiesTxt.Location = new Point(x, yCtrl);
            x = btnBrowseCookiesTxt.Right + 12;
            chkAllowMixPlaylist.Location = new Point(x, yText);
        }

        private void InitClipboardAutoGrabTimer()
        {
            try
            {
                if (Clipboard.ContainsText())
                {
                    string initial = ExtractSupportedUrlFromText(Clipboard.GetText());
                    if (!string.IsNullOrEmpty(initial)) lastAutoGrabbedUrl = initial;
                }
            }
            catch { }

            clipboardTimer = new System.Windows.Forms.Timer();
            clipboardTimer.Interval = 1200;
            clipboardTimer.Tick += (s, e) =>
            {
                if (btnFetch == null || !btnFetch.Enabled) return;
                try
                {
                    if (!Clipboard.ContainsText()) return;
                    string raw = Clipboard.GetText();
                    string url = ExtractSupportedUrlFromText(raw, true);
                    if (string.IsNullOrEmpty(url)) return;
                    if (string.Equals(url, lastAutoGrabbedUrl, StringComparison.OrdinalIgnoreCase)) return;

                    lastAutoGrabbedUrl = url;
                    lastAutoCheckedInputUrl = url;
                    txtUrl.Text = url;
                    var t = FetchMediaInfoAsync(chkAutoClipboard != null && chkAutoClipboard.Checked);
                }
                catch { }
            };
            clipboardTimer.Start();
        }

        internal static bool IsAudioCentricUrl(string url)
        {
            if (string.IsNullOrWhiteSpace(url)) return false;
            string low = url.Trim().ToLowerInvariant();
            string clean = low.Split('?')[0].Split('#')[0];
            return low.Contains("music.youtube.com") ||
                   low.Contains("soundcloud.com") || low.Contains("on.soundcloud.com") ||
                   low.Contains("bandcamp.com") ||
                   low.Contains("audiomack.com") || low.Contains("mixcloud.com") || low.Contains("open.spotify.com") || low.Contains("spotify.link") ||
                   clean.EndsWith(".mp3") || clean.EndsWith(".m4a") || clean.EndsWith(".flac") ||
                   clean.EndsWith(".wav") || clean.EndsWith(".opus") || clean.EndsWith(".ogg") || clean.EndsWith(".aac");
        }

        private static readonly string[] NonMediaWebHosts = new string[]
        {
            "wa.me", "whatsapp.com", "t.me", "telegram.me",
            "github.com", "gitlab.com", "bitbucket.org",
            "google.com", "docs.google.com", "drive.google.com",
            "duckduckgo.com", "bing.com", "localhost", "127.0.0.1"
        };

        private static bool IsExplicitNonMediaHost(string host)
        {
            if (string.IsNullOrWhiteSpace(host)) return false;
            string h = host.ToLowerInvariant();
            for (int i = 0; i < NonMediaWebHosts.Length; i++)
            {
                string nh = NonMediaWebHosts[i];
                if (h == nh || h.EndsWith("." + nh)) return true;
            }
            return false;
        }

        internal string ExtractSupportedUrlFromText(string text, bool strictMediaOnly = false)
        {
            if (string.IsNullOrWhiteSpace(text)) return null;
            var m = Regex.Match(text, @"https?://\S+", RegexOptions.IgnoreCase);
            string u = null;
            if (m.Success)
            {
                u = m.Value.TrimEnd('.', ',', ')', ']', '"', '\'', ';', '>', '`');
                if (u.StartsWith("HTTP://", StringComparison.Ordinal) || u.StartsWith("Http://", StringComparison.Ordinal))
                    u = "http://" + u.Substring(7);
                else if (u.StartsWith("HTTPS://", StringComparison.Ordinal) || u.StartsWith("Https://", StringComparison.Ordinal))
                    u = "https://" + u.Substring(8);
            }
            else
            {
                var bareMatch = Regex.Match(
                    text,
                    @"(?:^|\s)((?:www\.|m\.|(?:music\.youtube\.com|youtube\.com|youtu\.be|soundcloud\.com|on\.soundcloud\.com|bandcamp\.com|audiomack\.com|mixcloud\.com|open\.spotify\.com|spotify\.link|facebook\.com|fb\.watch|instagram\.com|instagr\.am|threads\.net|threads\.com|linkedin\.com|x\.com|twitter\.com|tiktok\.com|reddit\.com|vimeo\.com|dailymotion\.com|dai\.ly)/)\S+)",
                    RegexOptions.IgnoreCase);
                if (bareMatch.Success)
                {
                    u = "https://" + bareMatch.Groups[1].Value.TrimEnd('.', ',', ')', ']', '"', '\'', ';', '>', '`');
                }
            }
            if (string.IsNullOrEmpty(u)) return null;

            string low = u.ToLowerInvariant();
            string cleanPath = low.Split('?')[0].Split('#')[0];
            if (cleanPath.EndsWith(".mp4") || cleanPath.EndsWith(".m3u8") || cleanPath.EndsWith(".webm") || cleanPath.EndsWith(".mov") || cleanPath.EndsWith(".mkv") ||
                IsAudioCentricUrl(u))
                return u;

            string host = "";
            string absPath = "";
            try
            {
                var uri = new Uri(u);
                host = uri.Host ?? "";
                absPath = uri.AbsolutePath ?? "";
            }
            catch { return null; }

            if (IsExplicitNonMediaHost(host)) return null;

            string[] hosts = new string[]
            {
                "youtube.com/", "youtu.be/", "music.youtube.com/",
                "soundcloud.com/", "on.soundcloud.com/", "bandcamp.com/", "audiomack.com/", "mixcloud.com/", "open.spotify.com/", "spotify.link/",
                "facebook.com/", "fb.watch/", "fb.gg/", "fb.com/",
                "instagram.com/", "instagr.am/",
                "threads.net/", "threads.com/",
                "linkedin.com/", "lnkd.in/",
                "x.com/", "twitter.com/", "t.co/",
                "tiktok.com/",
                "reddit.com/", "redd.it/",
                "pinterest.com/", "pin.it/",
                "vimeo.com/", "dailymotion.com/", "dai.ly/", "twitch.tv/", "bilibili.com/", "rumble.com/", "odysee.com/", "bitchute.com/", "streamable.com/", "vk.com/", "ok.ru/"
            };
            foreach (string h in hosts)
            {
                if (low.Contains(h)) return u;
            }
            if (low.Contains("/video") || low.Contains("/view_video") || low.Contains("/watch") || low.Contains("/reel") ||
                low.Contains("/shorts/") || low.Contains("/embed/") || low.Contains("viewkey=") || low.Contains("/track/") || low.Contains("/clip/"))
            {
                return u;
            }
            if (!strictMediaOnly && host.Contains(".") && absPath.Length > 1)
            {
                return u;
            }
            return null;
        }

        internal static bool IsValidYtDlpJsonOutput(string jsonOut)
        {
            return !string.IsNullOrWhiteSpace(jsonOut) && jsonOut.IndexOf('{') >= 0;
        }

        internal List<string> ExtractAllSupportedUrlsFromText(string text)
        {
            var list = new List<string>();
            if (string.IsNullOrWhiteSpace(text)) return list;
            foreach (Match m in Regex.Matches(text, @"https?://\S+", RegexOptions.IgnoreCase))
            {
                string candidate = ExtractSupportedUrlFromText(m.Value);
                if (!string.IsNullOrEmpty(candidate) && !list.Any(u => string.Equals(u, candidate, StringComparison.OrdinalIgnoreCase)))
                {
                    list.Add(candidate);
                }
            }
            return list;
        }

        internal static string FormatNumberedTrackTitle(int trackNumber, string rawTitle, bool enabled)
        {
            if (!enabled || string.IsNullOrWhiteSpace(rawTitle)) return rawTitle;
            if (Regex.IsMatch(rawTitle.Trim(), @"^\d{1,3}[\s._-]+")) return rawTitle.Trim();
            return string.Format("{0:00} - {1}", trackNumber, rawTitle.Trim());
        }

        internal static byte[] CropCenterSquareJpeg(byte[] imageBytes)
        {
            if (imageBytes == null || imageBytes.Length < 64) return imageBytes;
            try
            {
                using (var msIn = new MemoryStream(imageBytes))
                using (var srcBmp = new Bitmap(msIn))
                {
                    int w = srcBmp.Width;
                    int h = srcBmp.Height;
                    if (w <= 0 || h <= 0 || w == h) return imageBytes;
                    int size = Math.Min(w, h);
                    int x = (w - size) / 2;
                    int y = (h - size) / 2;
                    using (var dstBmp = new Bitmap(size, size))
                    {
                        using (var g = Graphics.FromImage(dstBmp))
                        {
                            g.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.HighQualityBicubic;
                            g.DrawImage(srcBmp, new Rectangle(0, 0, size, size), new Rectangle(x, y, size, size), GraphicsUnit.Pixel);
                        }
                        using (var msOut = new MemoryStream())
                        {
                            dstBmp.Save(msOut, System.Drawing.Imaging.ImageFormat.Jpeg);
                            byte[] cropped = msOut.ToArray();
                            return cropped.Length > 256 ? cropped : imageBytes;
                        }
                    }
                }
            }
            catch
            {
                return imageBytes;
            }
        }

        private void ClearUrlInputAndPreview()
        {
            if (pasteDebounceTimer != null) pasteDebounceTimer.Stop();
            lastAutoCheckedInputUrl = "";
            txtUrl.Clear();
            currentMedia = null;
            pnlMediaCard.Visible = false;
        }

        internal SocialPlatform DetectPlatform(string url)
        {
            string u = (url ?? "").ToLowerInvariant();
            if (u.Contains("facebook.com") || u.Contains("fb.watch") || u.Contains("fb.gg") || u.Contains("fb.com"))
                return SocialPlatform.Facebook;
            if (u.Contains("instagram.com") || u.Contains("instagr.am"))
                return SocialPlatform.Instagram;
            if (u.Contains("threads.net") || u.Contains("threads.com"))
                return SocialPlatform.Threads;
            if (u.Contains("linkedin.com") || u.Contains("lnkd.in"))
                return SocialPlatform.LinkedIn;
            if (u.Contains("x.com/") || u.Contains("twitter.com/") || u.Contains("t.co/"))
                return SocialPlatform.TwitterX;
            if (u.Contains("youtube.com") || u.Contains("youtu.be"))
                return SocialPlatform.YouTube;
            return SocialPlatform.TikTokOrOther;
        }

        private Button CreateStyledButton(string text, Color bg, int width, int height)
        {
            var btn = new Button
            {
                Text = text,
                Size = new Size(width, height),
                BackColor = bg,
                ForeColor = Color.White,
                FlatStyle = FlatStyle.Flat,
                Cursor = Cursors.Hand,
                Font = new Font("Segoe UI Semibold", 9.5f)
            };
            btn.FlatAppearance.BorderSize = 0;
            return btn;
        }

        private void SafeUiInvoke(Action action)
        {
            if (action == null) return;
            try
            {
                if (!IsDisposed && IsHandleCreated)
                {
                    if (InvokeRequired) Invoke(action);
                    else action();
                }
            }
            catch { }
        }

        private bool HasFfmpegAvailable()
        {
            if (File.Exists(FfmpegPath)) return true;
            try
            {
                string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
                string[] candidateBins = new string[]
                {
                    Path.Combine(localAppData, "Programs", "WeLoad", "bin"),
                    Path.Combine(localAppData, "Programs", "SocialDownloader", "bin"),
                    Path.Combine(localAppData, "Programs", "YTDownloader", "bin")
                };
                foreach (string dir in candidateBins)
                {
                    string candidate = Path.Combine(dir, "ffmpeg.exe");
                    if (File.Exists(candidate))
                    {
                        try
                        {
                            Directory.CreateDirectory(BinDir);
                            File.Copy(candidate, FfmpegPath, true);
                            string probeCandidate = Path.Combine(dir, "ffprobe.exe");
                            string probeDest = Path.Combine(BinDir, "ffprobe.exe");
                            if (File.Exists(probeCandidate) && !File.Exists(probeDest))
                                File.Copy(probeCandidate, probeDest, true);
                            return true;
                        }
                        catch
                        {
                            return true;
                        }
                    }
                }
                string sysVer = RunShortCommand("ffmpeg", "-version");
                if (!string.IsNullOrWhiteSpace(sysVer) && sysVer.IndexOf("ffmpeg version", StringComparison.OrdinalIgnoreCase) >= 0)
                    return true;
            }
            catch { }
            return false;
        }

        private static bool _jsRuntimeResolved = false;
        private static string _cachedJsRuntimeSpec = null;

        internal static bool IsNonMediaAssetUrl(string url)
        {
            if (string.IsNullOrWhiteSpace(url)) return false;
            string low = url.Trim().ToLowerInvariant();
            if (low.IndexOf("i.ytimg.com/", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("i9.ytimg.com/", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("yt3.ggpht.com/", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("yt3.googleusercontent.com/", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("img.youtube.com/", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("/vi_webp/", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("/maxresdefault.", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("/hqdefault.", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("/sddefault.", StringComparison.Ordinal) >= 0 ||
                low.IndexOf("/mqdefault.", StringComparison.Ordinal) >= 0)
            {
                return true;
            }
            string pathOnly = low.Split('?')[0].Split('#')[0];
            string[] badExts = new string[]
            {
                ".jpg", ".jpeg", ".png", ".webp", ".gif", ".svg", ".ico", ".avif", ".bmp", ".tif", ".tiff",
                ".css", ".js", ".woff", ".woff2", ".ttf", ".eot", ".json", ".xml", ".html", ".htm", ".txt", ".vtt", ".srt"
            };
            for (int i = 0; i < badExts.Length; i++)
            {
                if (pathOnly.EndsWith(badExts[i], StringComparison.Ordinal)) return true;
            }
            return false;
        }

        internal static bool HealJobUrlIfCorrupted(DownloadJob job)
        {
            if (job == null) return false;
            if (IsNonMediaAssetUrl(job.Url) &&
                !string.IsNullOrWhiteSpace(job.RawInputUrl) &&
                !IsNonMediaAssetUrl(job.RawInputUrl))
            {
                job.Url = job.RawInputUrl;
                if (job.Failed) job.Progress = 0f;
                return true;
            }
            return false;
        }

        private static string ResolveJsRuntimeSpec()
        {
            if (_jsRuntimeResolved) return _cachedJsRuntimeSpec;
            _jsRuntimeResolved = true;
            try
            {
                string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
                string userProfile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
                Tuple<string, string>[] known = new Tuple<string, string>[]
                {
                    Tuple.Create("deno", Path.Combine(userProfile, ".deno", "bin", "deno.exe")),
                    Tuple.Create("node", @"C:\Program Files\nodejs\node.exe"),
                    Tuple.Create("node", @"C:\Program Files (x86)\nodejs\node.exe"),
                    Tuple.Create("node", Path.Combine(localAppData, "Programs", "nodejs", "node.exe")),
                    Tuple.Create("bun", Path.Combine(userProfile, ".bun", "bin", "bun.exe"))
                };
                for (int i = 0; i < known.Length; i++)
                {
                    if (File.Exists(known[i].Item2))
                    {
                        _cachedJsRuntimeSpec = known[i].Item1 + ":" + known[i].Item2;
                        return _cachedJsRuntimeSpec;
                    }
                }
                string pathEnv = Environment.GetEnvironmentVariable("PATH") ?? "";
                string[] dirs = pathEnv.Split(new char[] { ';' }, StringSplitOptions.RemoveEmptyEntries);
                Tuple<string, string>[] exes = new Tuple<string, string>[]
                {
                    Tuple.Create("deno", "deno.exe"),
                    Tuple.Create("node", "node.exe"),
                    Tuple.Create("bun", "bun.exe")
                };
                for (int j = 0; j < exes.Length; j++)
                {
                    for (int k = 0; k < dirs.Length; k++)
                    {
                        try
                        {
                            string candidate = Path.Combine(dirs[k].Trim().Trim('"'), exes[j].Item2);
                            if (File.Exists(candidate))
                            {
                                _cachedJsRuntimeSpec = exes[j].Item1 + ":" + candidate;
                                return _cachedJsRuntimeSpec;
                            }
                        }
                        catch { }
                    }
                }
            }
            catch { }
            return null;
        }

        private async Task CheckEngineAsync()
        {
            await Task.Run(() =>
            {
                Directory.CreateDirectory(BinDir);
                if (!File.Exists(YtDlpPath))
                {
                    if (IsHandleCreated) Invoke(new Action(() => lblEngineStatus.Text = "Downloading yt-dlp.exe..."));
                    string tmpPath = YtDlpPath + ".tmp";
                    try
                    {
                        using (var wc = new WebClient())
                        {
                            wc.DownloadFile("https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe", tmpPath);
                        }
                        if (File.Exists(YtDlpPath)) File.Delete(YtDlpPath);
                        File.Move(tmpPath, YtDlpPath);
                    }
                    catch
                    {
                        try { if (File.Exists(tmpPath)) File.Delete(tmpPath); } catch { }
                    }
                }
                string ver = RunShortCommand(YtDlpPath, "--version");
                bool hasFfmpeg = HasFfmpegAvailable();
                SafeUiInvoke(() =>
                {
                    lblEngineStatus.Text = string.Format("✔ yt-dlp {0} • FFmpeg {1}",
                        string.IsNullOrWhiteSpace(ver) ? "Ready" : ver.Trim(),
                        hasFfmpeg ? "Ready" : "Built-in MP4");
                });
            });
        }

        internal static bool IsNewerVersion(string remoteVersion, string localVersion)
        {
            string rClean = (remoteVersion ?? "").Trim().TrimStart('v', 'V');
            string lClean = (localVersion ?? "").Trim().TrimStart('v', 'V');
            string[] rParts = rClean.Split('.');
            string[] lParts = lClean.Split('.');
            int maxLen = Math.Max(rParts.Length, lParts.Length);
            for (int i = 0; i < maxLen; i++)
            {
                int rv = 0;
                int lv = 0;
                if (i < rParts.Length)
                {
                    string digits = Regex.Replace(rParts[i], @"\D", "");
                    int.TryParse(digits, out rv);
                }
                if (i < lParts.Length)
                {
                    string digits = Regex.Replace(lParts[i], @"\D", "");
                    int.TryParse(digits, out lv);
                }
                if (rv != lv) return rv > lv;
            }
            return false;
        }

        private async Task CheckForAppUpdateAsync()
        {
            if (btnCheckAppUpdate == null) return;
            btnCheckAppUpdate.Enabled = false;
            string origText = btnCheckAppUpdate.Text;
            btnCheckAppUpdate.Text = "⏳ Checking...";
            try
            {
                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
                string apiJson = await Task.Run(() =>
                {
                    var req = (HttpWebRequest)WebRequest.Create("https://api.github.com/repos/bistardigital/WeDown/releases/latest");
                    req.Method = "GET";
                    req.UserAgent = "WeLoad-Windows-Updater";
                    req.Accept = "application/vnd.github+json";
                    req.Timeout = 15000;
                    using (var resp = (HttpWebResponse)req.GetResponse())
                    using (var sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
                    {
                        return sr.ReadToEnd();
                    }
                });

                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                var root = ser.Deserialize<Dictionary<string, object>>(apiJson);
                string tagName = GetStr(root, "tag_name") ?? "";
                string remoteVer = tagName.TrimStart('v', 'V');
                if (!IsNewerVersion(remoteVer, AppVersion))
                {
                    MessageBox.Show(
                        string.Format("You are already running the latest version (v{0}).", AppVersion),
                        "WeLoad Up to Date",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Information);
                    return;
                }

                string setupUrl = null;
                string expectedSha256 = null;
                if (root != null && root.ContainsKey("assets"))
                {
                    var assets = root["assets"] as System.Collections.ArrayList;
                    if (assets != null)
                    {
                        foreach (var obj in assets)
                        {
                            var a = obj as Dictionary<string, object>;
                            if (a == null) continue;
                            string name = GetStr(a, "name") ?? "";
                            if (string.Equals(name, "WeLoad-Setup.exe", StringComparison.OrdinalIgnoreCase))
                            {
                                string dl = GetStr(a, "browser_download_url") ?? "";
                                if (dl.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                                {
                                    setupUrl = dl;
                                    string digest = (GetStr(a, "digest") ?? "").Trim();
                                    if (digest.StartsWith("sha256:", StringComparison.OrdinalIgnoreCase))
                                    {
                                        expectedSha256 = digest.Substring(7).Trim().ToLowerInvariant();
                                    }
                                    break;
                                }
                            }
                        }
                    }
                }

                if (string.IsNullOrEmpty(setupUrl))
                {
                    MessageBox.Show(
                        string.Format("New version {0} is available on GitHub!\nNo WeLoad-Setup.exe asset was found.", tagName),
                        "Update Available",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Information);
                    return;
                }

                string prompt = string.Format(
                    "New version {0} is available (Current: v{1}).\n\nDownload and run WeLoad-Setup.exe now?",
                    tagName, AppVersion);
                if (MessageBox.Show(prompt, "WeLoad Update Available", MessageBoxButtons.YesNo, MessageBoxIcon.Information) != DialogResult.Yes)
                {
                    return;
                }

                btnCheckAppUpdate.Text = "⬇ Downloading...";
                string safeVer = SanitizeFileName(remoteVer.Length > 0 ? remoteVer : "latest");
                string tempSetup = Path.Combine(Path.GetTempPath(), "WeLoad-Setup-" + safeVer + ".exe");
                await Task.Run(() =>
                {
                    using (var wc = new WebClient())
                    {
                        wc.Headers.Add("User-Agent", "WeLoad-Windows-Updater");
                        wc.DownloadFile(setupUrl, tempSetup);
                    }
                    if (!string.IsNullOrEmpty(expectedSha256) && expectedSha256.Length == 64)
                    {
                        using (var sha = System.Security.Cryptography.SHA256.Create())
                        using (var fs = File.OpenRead(tempSetup))
                        {
                            byte[] hash = sha.ComputeHash(fs);
                            var sb = new StringBuilder();
                            for (int i = 0; i < hash.Length; i++) sb.Append(hash[i].ToString("x2"));
                            if (!string.Equals(sb.ToString(), expectedSha256, StringComparison.OrdinalIgnoreCase))
                            {
                                try { File.Delete(tempSetup); } catch { }
                                throw new Exception("Installer integrity check failed (SHA-256 mismatch).");
                            }
                        }
                    }
                });

                Process.Start(new ProcessStartInfo(tempSetup) { UseShellExecute = true });
                Close();
            }
            catch (Exception ex)
            {
                MessageBox.Show("Could not check/download app update:\n" + ex.Message, "Update Error", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
            finally
            {
                if (!IsDisposed && btnCheckAppUpdate != null)
                {
                    btnCheckAppUpdate.Enabled = true;
                    btnCheckAppUpdate.Text = origText;
                }
            }
        }

        private async Task UpdateEngineAsync()
        {
            lblEngineStatus.Text = I18n.T("engine_checking");
            await Task.Run(() =>
            {
                RunShortCommand(YtDlpPath, "-U");
            });
            await CheckEngineAsync();
            MessageBox.Show(I18n.T("msg_engine_updated"), "Engine Update", MessageBoxButtons.OK, MessageBoxIcon.Information);
        }

        internal string NormalizeMediaUrl(string rawUrl)
        {
            string url = (rawUrl ?? "").Trim();
            if (string.IsNullOrEmpty(url)) return url;

            string extracted = ExtractSupportedUrlFromText(url);
            if (!string.IsNullOrEmpty(extracted))
            {
                url = extracted;
            }
            else if (!url.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
                     !url.StartsWith("https://", StringComparison.OrdinalIgnoreCase) &&
                     url.Contains(".") && url.Contains("/"))
            {
                url = "https://" + url;
            }

            if ((chkAllowMixPlaylist == null || !chkAllowMixPlaylist.Checked) && url.Contains("watch?v=") && url.Contains("list=RD"))
            {
                try
                {
                    var uri = new Uri(url);
                    var query = uri.Query.TrimStart('?').Split('&');
                    string v = query.FirstOrDefault(p => p.StartsWith("v="));
                    if (!string.IsNullOrEmpty(v))
                    {
                        return "https://www.youtube.com/watch?" + v;
                    }
                }
                catch { }
            }

            if (url.Contains("instagram.com/reels/"))
            {
                url = url.Replace("instagram.com/reels/", "instagram.com/reel/");
            }

            return url;
        }

        internal bool IsSingleVideoUrl(string url, SocialPlatform platform)
        {
            string u = (url ?? "").ToLowerInvariant();
            if (u.Contains("/sets/") || u.Contains("/album/") || u.Contains("/playlist") ||
                u.Contains("/browse/") || u.Contains("/channel/") || u.Contains("/@") ||
                u.Contains("/c/") || u.Contains("/user/") ||
                (u.Contains("open.spotify.com/") && (u.Contains("/playlist/") || u.Contains("/album/"))))
            {
                return false;
            }
            if (platform != SocialPlatform.YouTube)
            {
                return true;
            }
            if (u.Contains("list=pl") || u.Contains("list=ol") || u.Contains("list=uu") || u.Contains("list=fl"))
            {
                return false;
            }
            if (chkAllowMixPlaylist != null && chkAllowMixPlaylist.Checked && u.Contains("list=")) return false;
            return (u.Contains("youtube.com") && u.Contains("v=")) || u.Contains("youtu.be/") || u.Contains("/shorts/") || u.Contains("/live/");
        }

        internal int EnqueueBatchFromText(string multiText, bool startImmediately = true)
        {
            var urls = ExtractAllSupportedUrlsFromText(multiText);
            return EnqueueBatchUrls(urls, startImmediately);
        }

        internal int EnqueueBatchUrls(List<string> urls, bool startImmediately = true)
        {
            if (urls == null || urls.Count == 0) return 0;
            string cookieBrowser = GetActiveCookieSpec(false);

            int added = 0;
            foreach (string raw in urls)
            {
                string cleanUrl = NormalizeMediaUrl(raw);
                if (string.IsNullOrWhiteSpace(cleanUrl)) continue;
                SocialPlatform platform = DetectPlatform(cleanUrl);
                bool audioItem = IsAudioCentricUrl(cleanUrl) || (rbAudio != null && rbAudio.Checked);
                string audioFmt = GetSelectedAudioFormatCode();

                var existing = jobs.FirstOrDefault(j =>
                    !j.Canceled && !j.Finished &&
                    string.Equals(j.Url, cleanUrl, StringComparison.OrdinalIgnoreCase) &&
                    j.IsAudio == audioItem);
                if (existing != null) continue;

                string title = platform.ToString() + " Media (" + (cleanUrl.Length > 45 ? cleanUrl.Substring(0, 45) + "..." : cleanUrl) + ")";
                var job = new DownloadJob
                {
                    Url = cleanUrl,
                    RawInputUrl = raw,
                    Platform = platform,
                    Title = title,
                    Uploader = platform.ToString(),
                    IsAudio = audioItem,
                    AudioFormat = audioFmt,
                    VideoHeight = null,
                    OutputDir = DownloadFolder,
                    BrowserCookies = cookieBrowser
                };
                jobs.Insert(0, job);
                if (lvQueue != null)
                {
                    var lvi = new ListViewItem(job.Title) { Tag = job };
                    lvi.SubItems.Add(job.QualityLabel);
                    lvi.SubItems.Add(job.Status);
                    lvi.SubItems.Add("0%");
                    lvi.SubItems.Add("-");
                    lvi.SubItems.Add("-");
                    lvQueue.Items.Insert(0, lvi);
                }
                added++;
                if (startImmediately)
                {
                    var t = RunDownloadJobAsync(job);
                }
            }

            ClearUrlInputAndPreview();
            SaveJobs();
            if (tabBottom != null) tabBottom.SelectedIndex = 0;
            return added;
        }

        private async Task FetchMediaInfoAsync(bool autoDownloadOnSuccess = false)
        {
            string rawUrl = txtUrl.Text.Trim();
            if (string.IsNullOrWhiteSpace(rawUrl))
            {
                MessageBox.Show(I18n.T("msg_enter_url"), "URL Required", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }

            var batchLinks = ExtractAllSupportedUrlsFromText(rawUrl);
            if (batchLinks.Count > 1)
            {
                EnqueueBatchUrls(batchLinks, true);
                return;
            }

            // If user typed keywords rather than a URL/domain, open DuckDuckGo search
            if (!rawUrl.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
                !rawUrl.StartsWith("https://", StringComparison.OrdinalIgnoreCase) &&
                string.IsNullOrEmpty(ExtractSupportedUrlFromText(rawUrl)) &&
                (!rawUrl.Contains(".") || rawUrl.Contains(" ")))
            {
                OpenDuckDuckGoSearch(rawUrl);
                return;
            }

            if (pasteDebounceTimer != null) pasteDebounceTimer.Stop();
            lastAutoGrabbedUrl = rawUrl;
            lastAutoCheckedInputUrl = rawUrl;
            long mySeq = Interlocked.Increment(ref fetchSequence);
            if (fetchCts != null) fetchCts.Cancel();
            fetchCts = new CancellationTokenSource();
            var token = fetchCts.Token;

            string url = NormalizeMediaUrl(rawUrl);
            SocialPlatform platform = DetectPlatform(url);
            selectedPlatform = platform;

            string activeCookieSpec = GetActiveCookieSpec(true);
            bool useCookies = !string.IsNullOrEmpty(activeCookieSpec);
            string browserName = cmbCookieBrowser.SelectedItem != null && !string.Equals(cmbCookieBrowser.SelectedItem.ToString(), "cookies.txt", StringComparison.OrdinalIgnoreCase)
                ? cmbCookieBrowser.SelectedItem.ToString()
                : "edge";

            btnFetch.Text = I18n.T("btn_searching");

            try
            {
                if (!File.Exists(YtDlpPath) && engineInitTask != null)
                {
                    await engineInitTask;
                }
                bool single = IsSingleVideoUrl(url, platform);
                string cookieArg = useCookies ? BuildYtDlpCookieArgString(activeCookieSpec) : "";
                string jsSpec = ResolveJsRuntimeSpec();
                string jsArg = !string.IsNullOrEmpty(jsSpec) ? string.Format("--js-runtimes \"{0}\"", jsSpec) : "";
                string args = string.Format("--dump-single-json --flat-playlist --no-warnings --no-check-certificates --socket-timeout 15 {0} {1} {2} \"{3}\"",
                    single ? "--no-playlist" : "", jsArg, cookieArg, url);

                string jsonOut = null;
                Exception firstEx = null;
                try
                {
                    jsonOut = await Task.Run(() => RunCommandCaptureStdout(YtDlpPath, args, token), token);
                }
                catch (Exception ex1)
                {
                    firstEx = ex1;
                }

                if (firstEx != null)
                {
                    // Auto-retry with cookies.txt (if available — including YouTube), installed browser cookies, or generic cookie header
                    string autoCookiesTxt = ResolveCookiesTxtFilePath();
                    if (!token.IsCancellationRequested && (useCookies || !string.IsNullOrEmpty(autoCookiesTxt) || platform != SocialPlatform.YouTube))
                    {
                        string fallbackExtraArg;
                        if (useCookies)
                        {
                            fallbackExtraArg = "--add-header \"Cookie:age_verified=1; accessAgeDisclaimerPH=1; accessAgeDisclaimerUK=1; age_pass=1; platform=pc\"";
                        }
                        else if (!string.IsNullOrEmpty(autoCookiesTxt))
                        {
                            fallbackExtraArg = BuildYtDlpCookieArgString("file:" + autoCookiesTxt);
                        }
                        else
                        {
                            fallbackExtraArg = "--cookies-from-browser " + browserName;
                        }
                        string fallbackArgs = string.Format("--dump-single-json --flat-playlist --no-warnings --no-check-certificates --socket-timeout 15 {0} {1} {2} \"{3}\"",
                            single ? "--no-playlist" : "", jsArg, fallbackExtraArg, url);
                        try
                        {
                            jsonOut = await Task.Run(() => RunCommandCaptureStdout(YtDlpPath, fallbackArgs, token), token);
                            firstEx = null;
                        }
                        catch { }
                    }
                }

                if (token.IsCancellationRequested || mySeq != Interlocked.Read(ref fetchSequence)) return;

                MediaMetadata meta = null;
                if (firstEx == null && IsValidYtDlpJsonOutput(jsonOut))
                {
                    int idx = jsonOut.IndexOf('{');
                    var serializer = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                    var root = serializer.Deserialize<Dictionary<string, object>>(jsonOut.Substring(idx));
                    if (mySeq != Interlocked.Read(ref fetchSequence)) return;
                    meta = ParseMetadata(url, rawUrl, platform, root);
                }
                else
                {
                    meta = await Task.Run(() => TryExtractUniversalWebMetadata(url, rawUrl, platform));
                    if (meta == null)
                    {
                        if (firstEx != null) throw firstEx;
                        throw new Exception(I18n.T("msg_no_info"));
                    }
                }

                currentMedia = meta;
                DisplayMediaMetadata(meta);

                if (autoDownloadOnSuccess && (!meta.IsPlaylist || (meta.Entries != null && meta.Entries.Count > 0 && meta.Entries.Count <= 50)))
                {
                    EnqueueCurrentMedia();
                }
            }
            catch (OperationCanceledException) { }
            catch (Exception ex)
            {
                if (mySeq == Interlocked.Read(ref fetchSequence))
                {
                    string errLine = FirstLine(ex.Message);
                    SaveFailedLink(url, rawUrl, platform, null, errLine);

                    bool needsInteractiveBrowser =
                        ex.Message.IndexOf("PhantomJS", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("Cannot parse data", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("login", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("logged-in", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("Sign in to confirm", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("Sign in", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("cookies", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("age", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("private", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("403", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("No downloadable", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        string.Equals(errLine, I18n.T("msg_no_info"), StringComparison.OrdinalIgnoreCase);

                    if (needsInteractiveBrowser && !string.IsNullOrWhiteSpace(rawUrl) && rawUrl.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                    {
                        string bMsg = errLine +
                            "\n\n🌐 This page requires interactive browser loading.\nOpen it in WeLoad's Built-in Browser now so you can view the page and click '⬇ Download Now'?";
                        if (MessageBox.Show(bMsg, "Open in Built-in Browser", MessageBoxButtons.YesNo, MessageBoxIcon.Information) == DialogResult.Yes)
                        {
                            OpenBuiltInBrowser(rawUrl);
                            return;
                        }
                    }

                    bool isTimeoutOrBlocked = ex.Message.IndexOf("timed out", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("10060", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("ConnectError", StringComparison.OrdinalIgnoreCase) >= 0 ||
                        ex.Message.IndexOf("Connection refused", StringComparison.OrdinalIgnoreCase) >= 0;
                    string vpnNotice = isTimeoutOrBlocked
                        ? "\n\n🌐 নোট: এই সাইটটি আপনার ISP নেটওয়ার্কে ব্লক থাকতে পারে। শুধু ব্রাউজারের VPN এক্সটেনশন অন্য অ্যাপে কাজ করে না — পিসিতে সিস্টেম VPN অ্যাপ (যেমন 1.1.1.1 WARP বা ProtonVPN) চালু করে আবার চেষ্টা করুন।"
                        : "";
                    string hint = (platform != SocialPlatform.YouTube)
                        ? I18n.T("msg_cookie_hint")
                        : "";
                    string msg = errLine + vpnNotice + hint + I18n.T("msg_failed_link_saved");
                    if (MessageBox.Show(msg, "Link Saved — Retry / Direct Download", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) == DialogResult.Yes)
                    {
                        EnqueueDirectFromUrl(rawUrl);
                    }
                }
            }
            finally
            {
                if (mySeq == Interlocked.Read(ref fetchSequence))
                {
                    btnFetch.Enabled = true;
                    btnFetch.Text = I18n.T("btn_search");
                }
            }
        }

        private MediaMetadata ParseMetadata(string url, string rawUrl, SocialPlatform platform, Dictionary<string, object> root)
        {
            string defaultPlatformName = platform == SocialPlatform.Facebook ? "Facebook Video"
                : platform == SocialPlatform.Instagram ? "Instagram Reel/Post"
                : platform == SocialPlatform.Threads ? "Threads Video"
                : platform == SocialPlatform.LinkedIn ? "LinkedIn Video"
                : platform == SocialPlatform.TwitterX ? "X (Twitter) Video"
                : platform == SocialPlatform.TikTokOrOther ? "Social Video"
                : "YouTube Media";

            string title = GetStr(root, "title") ?? GetStr(root, "description") ?? defaultPlatformName;
            title = Regex.Replace(title, @"\s+", " ").Trim();
            if (title.Length > 140) title = title.Substring(0, 140) + "...";

            var meta = new MediaMetadata
            {
                Url = GetStr(root, "webpage_url") ?? url,
                RawInputUrl = rawUrl,
                Platform = platform,
                Title = title,
                Uploader = GetStr(root, "uploader") ?? GetStr(root, "channel") ?? GetStr(root, "uploader_id") ?? defaultPlatformName,
                Thumbnail = GetStr(root, "thumbnail") ?? ExtractLastThumbnail(root),
                DurationSec = GetLong(root, "duration"),
                IsAudioCentric = IsAudioCentricUrl(rawUrl) || IsAudioCentricUrl(url)
            };

            string type = GetStr(root, "_type");
            if (type == "playlist" || root.ContainsKey("entries"))
            {
                var rawEntries = root["entries"] as System.Collections.ArrayList;
                if (rawEntries != null && (type == "playlist" || platform == SocialPlatform.YouTube || rawEntries.Count > 1))
                {
                    meta.IsPlaylist = true;
                    bool isYtMusic = (rawUrl ?? "").IndexOf("music.youtube.com", StringComparison.OrdinalIgnoreCase) >= 0;
                    var seenUrls = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

                    Action<System.Collections.ArrayList> collectEntries = null;
                    collectEntries = list =>
                    {
                        if (list == null) return;
                        foreach (var itemObj in list)
                        {
                            var e = itemObj as Dictionary<string, object>;
                            if (e == null) continue;
                            // Flatten nested channel/artist tabs (e.g. Videos / Releases / Shorts tabs from youtube.com/@handle)
                            if (e.ContainsKey("entries") && e["entries"] is System.Collections.ArrayList)
                            {
                                collectEntries(e["entries"] as System.Collections.ArrayList);
                                continue;
                            }
                            string id = GetStr(e, "id");
                            string eTitle = GetStr(e, "title") ?? (defaultPlatformName + " " + (meta.Entries.Count + 1));
                            if (eTitle == "[Private video]" || eTitle == "[Deleted video]")
                                continue;
                            string entryUrl = GetStr(e, "url");
                            if (string.IsNullOrWhiteSpace(entryUrl) || !entryUrl.StartsWith("http"))
                            {
                                string ytHost = isYtMusic ? "https://music.youtube.com/watch?v=" : "https://www.youtube.com/watch?v=";
                                entryUrl = GetStr(e, "webpage_url") ?? (!string.IsNullOrWhiteSpace(id) && platform == SocialPlatform.YouTube ? ytHost + id : url);
                            }
                            if (string.IsNullOrWhiteSpace(entryUrl) || !seenUrls.Add(entryUrl)) continue;

                            meta.Entries.Add(new PlaylistEntryItem
                            {
                                Id = id,
                                Title = eTitle,
                                Url = entryUrl,
                                DurationSec = GetLong(e, "duration"),
                                Uploader = GetStr(e, "uploader") ?? GetStr(e, "channel") ?? meta.Uploader,
                                Thumbnail = GetStr(e, "thumbnail") ?? ExtractLastThumbnail(e)
                            });
                        }
                    };

                    collectEntries(rawEntries);
                    if (string.IsNullOrWhiteSpace(meta.Thumbnail) && meta.Entries.Count > 0)
                    {
                        meta.Thumbnail = meta.Entries[0].Thumbnail;
                    }
                    return meta;
                }
            }

            var heights = new HashSet<int>();
            var formats = root.ContainsKey("formats") ? root["formats"] as System.Collections.ArrayList : null;
            if (formats != null)
            {
                foreach (var fObj in formats)
                {
                    var f = fObj as Dictionary<string, object>;
                    if (f == null) continue;
                    string vcodec = GetStr(f, "vcodec");
                    if (vcodec == "none") continue;
                    int h = (int)GetLong(f, "height");
                    int w = (int)GetLong(f, "width");
                    int side = (w > 0 && h > 0) ? Math.Min(w, h) : h;
                    if (side >= 144) heights.Add(SnapStandardHeight(side));
                }
            }
            meta.VideoHeights = heights.OrderByDescending(x => x).ToList();
            return meta;
        }

        private int SnapStandardHeight(int h)
        {
            int[] std = { 4320, 2160, 1440, 1080, 720, 480, 360, 240, 144 };
            foreach (int s in std)
            {
                if (h >= s * 0.9) return s;
            }
            return h;
        }

        private void DisplayMediaMetadata(MediaMetadata meta)
        {
            lblPlatformBadge.ForeColor = Color.White;
            btnDownloadNow.ForeColor = Color.White;
            string lowUrl = (meta.RawInputUrl ?? meta.Url ?? "").ToLowerInvariant();
            switch (meta.Platform)
            {
                case SocialPlatform.Facebook:
                    lblPlatformBadge.Text = "FACEBOOK";
                    lblPlatformBadge.BackColor = AccentFbBlue;
                    btnDownloadNow.BackColor = AccentFbBlue;
                    break;
                case SocialPlatform.Instagram:
                    lblPlatformBadge.Text = "INSTAGRAM";
                    lblPlatformBadge.BackColor = AccentInstaPink;
                    btnDownloadNow.BackColor = AccentInstaPink;
                    break;
                case SocialPlatform.Threads:
                    lblPlatformBadge.Text = "THREADS";
                    lblPlatformBadge.BackColor = Color.FromArgb(40, 42, 52);
                    btnDownloadNow.BackColor = AccentInstaPink;
                    break;
                case SocialPlatform.LinkedIn:
                    lblPlatformBadge.Text = "LINKEDIN";
                    lblPlatformBadge.BackColor = Color.FromArgb(10, 102, 194);
                    btnDownloadNow.BackColor = Color.FromArgb(10, 102, 194);
                    break;
                case SocialPlatform.TwitterX:
                    lblPlatformBadge.Text = "X / TWITTER";
                    lblPlatformBadge.BackColor = Color.FromArgb(29, 155, 240);
                    btnDownloadNow.BackColor = Color.FromArgb(29, 155, 240);
                    break;
                case SocialPlatform.TikTokOrOther:
                    lblPlatformBadge.Text = lowUrl.Contains("tiktok.com") ? "TIKTOK"
                        : lowUrl.Contains("soundcloud") ? "SOUNDCLOUD AUDIO"
                        : lowUrl.Contains("bandcamp") ? "BANDCAMP AUDIO"
                        : (meta.IsAudioCentric || IsAudioCentricUrl(lowUrl)) ? "BEST AUDIO"
                        : "ANY SITE / WEB VIDEO";
                    lblPlatformBadge.BackColor = AccentTikTokTeal;
                    btnDownloadNow.BackColor = AccentTikTokTeal;
                    break;
                default:
                    lblPlatformBadge.Text = lowUrl.Contains("music.youtube.com") ? "YT MUSIC (BEST AUDIO)" : "YOUTUBE";
                    lblPlatformBadge.BackColor = AccentRed;
                    btnDownloadNow.BackColor = AccentRed;
                    break;
            }

            lblMediaTitle.Left = lblPlatformBadge.Right + 10;
            lblMediaTitle.Text = meta.Title;
            if (txtCustomTitle != null)
            {
                txtCustomTitle.Left = lblPlatformBadge.Right + 10;
                txtCustomTitle.Text = meta.Title;
                txtCustomTitle.ReadOnly = false;
                int rightLimit = btnPreviewSaveCover != null ? btnPreviewSaveCover.Left : (btnPreviewCopyName != null ? btnPreviewCopyName.Left : 800);
                txtCustomTitle.Width = Math.Max(160, rightLimit - txtCustomTitle.Left - 8);
            }

            bool defaultAudio = meta.IsAudioCentric || IsAudioCentricUrl(lowUrl);
            rbVideo.Checked = !defaultAudio;
            rbAudio.Checked = defaultAudio;
            cmbVideoQuality.Enabled = !defaultAudio;
            cmbAudioFormat.Enabled = defaultAudio;

            if (meta.IsPlaylist)
            {
                lblMediaSub.Text = string.Format("📂 {0} • {1} items", meta.Uploader, meta.Entries.Count);
                pnlPlaylist.Visible = true;
                pnlMediaCard.Height = 305;

                if (txtPlaylistFilter != null) txtPlaylistFilter.Text = "";
                FilterPlaylistListView(meta);
            }
            else
            {
                lblMediaSub.Text = string.Format("🎬 {0} • {1}", meta.Uploader, FormatDuration(meta.DurationSec));
                pnlPlaylist.Visible = false;
                pnlMediaCard.Height = 156;

                cmbVideoQuality.Items.Clear();
                cmbVideoQuality.Items.Add(I18n.T("best_mp4"));
                var heights = meta.VideoHeights.Count > 0 ? meta.VideoHeights : new List<int> { 1080, 720, 480, 360 };
                int preferredIdx = 0;
                for (int i = 0; i < heights.Count; i++)
                {
                    int h = heights[i];
                    string tag = h == 2160 ? " (4K)" : h == 1440 ? " (2K)" : h == 1080 ? " (Full HD)" : h == 720 ? " (HD)" : "";
                    cmbVideoQuality.Items.Add(h + "p" + tag);
                    if (h == 1080 || (preferredIdx == 0 && i == 0))
                    {
                        preferredIdx = i + 1;
                    }
                }
                cmbVideoQuality.SelectedIndex = preferredIdx;
            }

            pnlMediaCard.Visible = true;

            picThumbnail.Image = null;
            if (!string.IsNullOrWhiteSpace(meta.Thumbnail))
            {
                string thumbUrl = meta.Thumbnail;
                Task.Run(() =>
                {
                    try
                    {
                        using (var wc = new WebClient())
                        {
                            wc.Headers.Add("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
                            byte[] bytes = wc.DownloadData(thumbUrl);
                            using (var ms = new MemoryStream(bytes))
                            {
                                var img = Image.FromStream(ms);
                                SafeUiInvoke(() => picThumbnail.Image = img);
                            }
                        }
                    }
                    catch { }
                });
            }
        }

        private void FilterPlaylistListView(MediaMetadata metaOverride = null)
        {
            var meta = metaOverride ?? currentMedia;
            if (meta == null || !meta.IsPlaylist || lvPlaylist == null) return;
            string q = (txtPlaylistFilter != null ? txtPlaylistFilter.Text : "").Trim().ToLowerInvariant();
            lvPlaylist.BeginUpdate();
            lvPlaylist.Items.Clear();
            for (int i = 0; i < meta.Entries.Count; i++)
            {
                var entry = meta.Entries[i];
                if (!string.IsNullOrEmpty(q))
                {
                    bool matchTitle = !string.IsNullOrEmpty(entry.Title) && entry.Title.ToLowerInvariant().Contains(q);
                    bool matchUploader = !string.IsNullOrEmpty(entry.Uploader) && entry.Uploader.ToLowerInvariant().Contains(q);
                    if (!matchTitle && !matchUploader) continue;
                }
                var lvi = new ListViewItem((i + 1).ToString()) { Checked = true, Tag = entry };
                lvi.SubItems.Add(entry.Title);
                lvi.SubItems.Add(entry.Uploader ?? "");
                lvi.SubItems.Add(FormatDuration(entry.DurationSec));
                lvPlaylist.Items.Add(lvi);
            }
            lvPlaylist.EndUpdate();
        }

        private void SaveCurrentMusicCover()
        {
            var meta = currentMedia;
            if (meta == null) return;
            string thumbUrl = meta.Thumbnail;
            if (string.IsNullOrWhiteSpace(thumbUrl) && meta.Entries != null && meta.Entries.Count > 0)
            {
                thumbUrl = meta.Entries[0].Thumbnail;
            }
            if (string.IsNullOrWhiteSpace(thumbUrl))
            {
                MessageBox.Show("No Music Cover / Thumbnail available for this item.", "Save Cover", MessageBoxButtons.OK, MessageBoxIcon.Information);
                return;
            }
            string title = (txtCustomTitle != null && !string.IsNullOrWhiteSpace(txtCustomTitle.Text))
                ? txtCustomTitle.Text.Trim()
                : meta.Title;
            string safeBase = SanitizeFileName(title);
            string coversDir = Path.Combine(DownloadFolder, "Covers");
            Directory.CreateDirectory(coversDir);
            string destPath = Path.Combine(coversDir, safeBase + " [Cover].jpg");
            bool cropSquare = (rbAudio != null && rbAudio.Checked) || meta.IsAudioCentric;

            Task.Run(() =>
            {
                try
                {
                    byte[] bytes = null;
                    using (var wc = new WebClient())
                    {
                        wc.Headers.Add("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
                        if (thumbUrl.Contains("ytimg.com/vi/") && !thumbUrl.Contains("maxresdefault.jpg"))
                        {
                            string hiRes = Regex.Replace(thumbUrl, @"/(?:hqdefault|mqdefault|sddefault|default)\.jpg", "/maxresdefault.jpg");
                            try { bytes = wc.DownloadData(hiRes); } catch { bytes = null; }
                        }
                        if (bytes == null || bytes.Length < 512)
                        {
                            bytes = wc.DownloadData(thumbUrl);
                        }
                    }
                    if (cropSquare)
                    {
                        bytes = CropCenterSquareJpeg(bytes);
                    }
                    File.WriteAllBytes(destPath, bytes);
                    Invoke(new Action(() =>
                    {
                        MessageBox.Show("Music Cover saved to:\n" + destPath, "Music Cover Saved", MessageBoxButtons.OK, MessageBoxIcon.Information);
                    }));
                }
                catch (Exception ex)
                {
                    Invoke(new Action(() =>
                    {
                        MessageBox.Show("Could not save cover image: " + ex.Message, "Save Cover Error", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                    }));
                }
            });
        }

        private string GetSelectedAudioFormatCode()
        {
            if (cmbAudioFormat == null) return "mp3";
            switch (cmbAudioFormat.SelectedIndex)
            {
                case 1: return "m4a";
                case 2: return "opus";
                case 3: return "flac";
                case 4: return "wav";
                default: return "mp3";
            }
        }

        private void EnqueueCurrentMedia()
        {
            var media = Interlocked.Exchange(ref currentMedia, null);
            if (media == null) return;

            bool isAudio = rbAudio.Checked;
            string audioFmt = GetSelectedAudioFormatCode();
            int? videoHeight = null;
            if (!isAudio && cmbVideoQuality.SelectedIndex > 0)
            {
                string sel = cmbVideoQuality.SelectedItem.ToString();
                var m = Regex.Match(sel, @"^(\d+)p");
                if (m.Success) videoHeight = int.Parse(m.Groups[1].Value);
            }

            string cookieBrowser = GetActiveCookieSpec(true);

            var newJobs = new List<DownloadJob>();
            if (media.IsPlaylist)
            {
                bool numberTracks = chkNumberTracks != null && chkNumberTracks.Checked;
                foreach (ListViewItem item in lvPlaylist.Items)
                {
                    if (!item.Checked) continue;
                    var entry = item.Tag as PlaylistEntryItem;
                    if (entry == null) continue;

                    int trackNum = 1;
                    int.TryParse(item.Text, out trackNum);
                    string formattedTitle = FormatNumberedTrackTitle(trackNum, entry.Title, numberTracks);
                    string plFolder = Path.Combine(DownloadFolder, SanitizeFileName(media.Title));
                    newJobs.Add(new DownloadJob
                    {
                        Url = entry.Url,
                        RawInputUrl = media.RawInputUrl,
                        Platform = media.Platform,
                        Title = formattedTitle,
                        CustomTitle = formattedTitle,
                        Uploader = entry.Uploader,
                        PlaylistTitle = media.Title,
                        IsAudio = isAudio,
                        AudioFormat = audioFmt,
                        VideoHeight = videoHeight,
                        OutputDir = plFolder,
                        BrowserCookies = cookieBrowser,
                        CookieFilePath = media.CookieFilePath,
                        CustomUserAgent = media.CustomUserAgent
                    });
                }
                if (newJobs.Count == 0)
                {
                    currentMedia = media;
                    MessageBox.Show(I18n.T("msg_select_one"), "Selection Required", MessageBoxButtons.OK, MessageBoxIcon.Information);
                    return;
                }
            }
            else
            {
                string customTitle = (txtCustomTitle != null && !string.IsNullOrWhiteSpace(txtCustomTitle.Text))
                    ? txtCustomTitle.Text.Trim()
                    : null;
                string targetStreamUrl = media.Url;
                if (!isAudio && videoHeight.HasValue && media.StreamByHeight != null && media.StreamByHeight.Count > 0)
                {
                    var ordered = media.StreamByHeight.OrderByDescending(kv => kv.Key).ToList();
                    var picked = ordered.FirstOrDefault(kv => kv.Key <= videoHeight.Value);
                    targetStreamUrl = !string.IsNullOrEmpty(picked.Value) ? picked.Value : ordered.Last().Value;
                }
                newJobs.Add(new DownloadJob
                {
                    Url = targetStreamUrl,
                    RawInputUrl = media.RawInputUrl,
                    Platform = media.Platform,
                    Title = customTitle ?? media.Title,
                    CustomTitle = customTitle,
                    Uploader = media.Uploader,
                    IsAudio = isAudio,
                    AudioFormat = audioFmt,
                    VideoHeight = videoHeight,
                    OutputDir = DownloadFolder,
                    BrowserCookies = cookieBrowser,
                    CookieFilePath = media.CookieFilePath,
                    CustomUserAgent = media.CustomUserAgent
                });
            }

            // Immediately clear URL box and hide preview so old link never stays in input box
            ClearUrlInputAndPreview();

            if (adConfig.OpenSponsorOnFirstDownload && !sponsorOpenedThisSession)
            {
                sponsorOpenedThisSession = true;
                OpenSponsorLink();
            }

            foreach (var job in newJobs)
            {
                // Deduplicate against already queued/active/paused jobs with identical URL & format
                var existing = jobs.FirstOrDefault(j =>
                    !j.Canceled && !j.Finished &&
                    string.Equals(j.Url, job.Url, StringComparison.OrdinalIgnoreCase) &&
                    j.IsAudio == job.IsAudio &&
                    j.VideoHeight == job.VideoHeight &&
                    string.Equals(j.AudioFormat, job.AudioFormat, StringComparison.OrdinalIgnoreCase));
                if (existing != null)
                {
                    if ((existing.Paused || existing.Failed) && !existing.IsActive)
                    {
                        existing.Paused = false;
                        existing.Failed = false;
                        UpdateJobUi(existing, I18n.T("status_starting"), existing.Progress, "-", "-");
                        var tr = RunDownloadJobAsync(existing);
                    }
                    continue;
                }

                jobs.Add(job);
                var lvi = new ListViewItem(job.Title) { Tag = job };
                lvi.SubItems.Add(job.QualityLabel);
                lvi.SubItems.Add(job.Status);
                lvi.SubItems.Add("0%");
                lvi.SubItems.Add("-");
                lvi.SubItems.Add("-");
                lvQueue.Items.Add(lvi);

                var t = RunDownloadJobAsync(job);
            }

            SaveJobs();
            tabBottom.SelectedIndex = 0;
        }

        private async Task RunDownloadJobAsync(DownloadJob job)
        {
            long myGen = Interlocked.Increment(ref job.RunGeneration);
            job.IsActive = true;
            await downloadLock.WaitAsync();
            if (job.Canceled || job.Paused || Interlocked.Read(ref job.RunGeneration) != myGen)
            {
                if (Interlocked.Read(ref job.RunGeneration) == myGen) job.IsActive = false;
                downloadLock.Release();
                return;
            }

            try
            {
                if (!File.Exists(YtDlpPath) && engineInitTask != null)
                {
                    await engineInitTask;
                }
                Directory.CreateDirectory(job.OutputDir);
                UpdateJobUi(job, I18n.T("status_starting"), Math.Max(1f, job.Progress), "-", "-");

                string pathFile = Path.Combine(Path.GetTempPath(), "ytdl_path_" + job.Id + ".txt");
                if (File.Exists(pathFile)) File.Delete(pathFile);

                bool hasCookies = !string.IsNullOrEmpty(job.BrowserCookies);
                bool retryWithoutCookies = false;
                try
                {
                    await Task.Run(() => ExecuteYtDlpDownloadProcess(job, pathFile, hasCookies));
                }
                catch (OperationCanceledException)
                {
                    throw;
                }
                catch
                {
                    if (hasCookies && !job.Canceled && !job.Paused)
                    {
                        retryWithoutCookies = true;
                    }
                    else
                    {
                        throw;
                    }
                }

                if (retryWithoutCookies)
                {
                    if (File.Exists(pathFile)) try { File.Delete(pathFile); } catch { }
                    await Task.Run(() => ExecuteYtDlpDownloadProcess(job, pathFile, false));
                }

                if (Interlocked.Read(ref job.RunGeneration) != myGen) return;

                job.Finished = true;
                job.Paused = false;
                job.Failed = false;
                UpdateJobUi(job, I18n.T("status_done"), 100f, "-", "00:00");

                long sizeBytes = 0;
                if (!string.IsNullOrEmpty(job.OutputFilePath) && File.Exists(job.OutputFilePath))
                {
                    sizeBytes = new FileInfo(job.OutputFilePath).Length;
                }

                SafeUiInvoke(() =>
                {
                    string currentBox = txtUrl.Text.Trim();
                    if (!string.IsNullOrEmpty(currentBox) &&
                        (string.Equals(currentBox, job.Url, StringComparison.OrdinalIgnoreCase) ||
                         string.Equals(currentBox, job.RawInputUrl, StringComparison.OrdinalIgnoreCase)))
                    {
                        ClearUrlInputAndPreview();
                    }

                    history.RemoveAll(h => h.Id == job.Id || (h.Status == "FAILED" && string.Equals(h.Url, job.Url, StringComparison.OrdinalIgnoreCase)));
                    history.Insert(0, new HistoryRecord
                    {
                        Id = job.Id,
                        DateStr = DateTime.Now.ToString("yyyy-MM-dd HH:mm"),
                        Title = job.Title,
                        Uploader = job.Uploader ?? "",
                        Quality = job.QualityLabel,
                        FilePath = job.OutputFilePath,
                        Url = job.Url,
                        SizeBytes = sizeBytes,
                        Status = "DONE"
                    });
                    SaveHistory();
                    SaveJobs();
                    RefreshHistoryListView();
                });
            }
            catch (OperationCanceledException)
            {
                if (Interlocked.Read(ref job.RunGeneration) == myGen)
                {
                    if (job.Paused && !job.Canceled)
                    {
                        UpdateJobUi(job, I18n.T("status_paused"), job.Progress, "-", "-");
                    }
                    else
                    {
                        UpdateJobUi(job, I18n.T("status_canceled"), 0f, "-", "-");
                    }
                    SaveJobs();
                }
            }
            catch (Exception ex)
            {
                if (Interlocked.Read(ref job.RunGeneration) == myGen)
                {
                    job.Failed = true;
                    string errShort = FirstLine(ex.Message);
                    bool phantomOrChallenge = errShort.IndexOf("PhantomJS", StringComparison.OrdinalIgnoreCase) >= 0;
                    if (phantomOrChallenge)
                    {
                        UpdateJobUi(job, "🌐 Browser Required — Opening in Built-in Browser...", job.Progress, "-", "-");
                    }
                    else
                    {
                        UpdateJobUi(job, I18n.T("status_failed") + errShort, job.Progress, "-", "-");
                    }
                    SafeUiInvoke(() =>
                    {
                        history.RemoveAll(h => h.Id == job.Id);
                        history.Insert(0, new HistoryRecord
                        {
                            Id = job.Id,
                            DateStr = DateTime.Now.ToString("yyyy-MM-dd HH:mm"),
                            Title = job.Title,
                            Uploader = job.Uploader ?? "Saved Link",
                            Quality = "Failed • " + job.QualityLabel,
                            FilePath = "Failed: " + errShort,
                            Url = job.Url,
                            SizeBytes = 0,
                            Status = "FAILED"
                        });
                        SaveHistory();
                        SaveJobs();
                        RefreshHistoryListView();

                        if (phantomOrChallenge)
                        {
                            string targetPage = !string.IsNullOrWhiteSpace(job.RawInputUrl) ? job.RawInputUrl : job.Url;
                            if (!string.IsNullOrWhiteSpace(targetPage) && !autoBrowserPromptedUrls.Contains(targetPage))
                            {
                                autoBrowserPromptedUrls.Add(targetPage);
                                OpenBuiltInBrowser(targetPage);
                            }
                        }
                    });
                }
            }
            finally
            {
                if (Interlocked.Read(ref job.RunGeneration) == myGen)
                {
                    job.IsActive = false;
                }
                downloadLock.Release();
            }
        }

        private void ExecuteYtDlpDownloadProcess(DownloadJob job, string pathFile, bool useCookies, bool skipThumbnailEmbed = false)
        {
            HealJobUrlIfCorrupted(job);
            string outTemplate = !string.IsNullOrWhiteSpace(job.CustomTitle)
                ? (SanitizeFileName(job.CustomTitle) + ".%(ext)s")
                : "%(title).95B [%(id)s].%(ext)s";
            var args = new List<string>
            {
                "--no-playlist",
                "--continue",
                "--concurrent-fragments", "4",
                "--retries", "10",
                "--fragment-retries", "10",
                "--socket-timeout", "30",
                "--no-mtime",
                "--no-check-certificates",
                "--windows-filenames",
                "--newline",
                "--encoding", "utf-8",
                "-o", string.Format("\"{0}\"", Path.Combine(job.OutputDir, outTemplate)),
                "--print-to-file", "after_move:filepath", string.Format("\"{0}\"", pathFile)
            };

            string jsRuntimeSpec = ResolveJsRuntimeSpec();
            if (!string.IsNullOrEmpty(jsRuntimeSpec))
            {
                args.Add("--js-runtimes");
                args.Add(string.Format("\"{0}\"", jsRuntimeSpec));
            }

            bool hasCookieFile = !string.IsNullOrWhiteSpace(job.CookieFilePath) && File.Exists(job.CookieFilePath);
            if (!hasCookieFile && useCookies && !string.IsNullOrEmpty(job.BrowserCookies) && job.BrowserCookies.StartsWith("file:", StringComparison.OrdinalIgnoreCase))
            {
                string specFile = job.BrowserCookies.Substring(5);
                if (File.Exists(specFile))
                {
                    job.CookieFilePath = specFile;
                    hasCookieFile = true;
                }
            }
            if (hasCookieFile)
            {
                args.Add("--cookies");
                args.Add(string.Format("\"{0}\"", job.CookieFilePath));
            }
            else if (useCookies && !string.IsNullOrEmpty(job.BrowserCookies) && !job.BrowserCookies.StartsWith("file:", StringComparison.OrdinalIgnoreCase))
            {
                args.Add("--cookies-from-browser");
                args.Add(job.BrowserCookies);
            }

            string uaToUse = !string.IsNullOrWhiteSpace(job.CustomUserAgent)
                ? job.CustomUserAgent
                : "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

            string refUrl = !string.IsNullOrWhiteSpace(job.RawInputUrl) ? job.RawInputUrl : job.Url;
            if (!string.IsNullOrWhiteSpace(refUrl) &&
                refUrl.StartsWith("http", StringComparison.OrdinalIgnoreCase) &&
                (hasCookieFile || !string.Equals(refUrl, job.Url, StringComparison.OrdinalIgnoreCase)))
            {
                args.Add("--referer");
                args.Add(string.Format("\"{0}\"", refUrl));
                args.Add("--user-agent");
                args.Add(string.Format("\"{0}\"", uaToUse.Replace("\"", "")));
            }
            else if (job.Platform == SocialPlatform.TikTokOrOther && !hasCookieFile && !(useCookies && !string.IsNullOrEmpty(job.BrowserCookies)))
            {
                args.Add("--add-header");
                args.Add("\"Cookie:age_verified=1; accessAgeDisclaimerPH=1; accessAgeDisclaimerUK=1; age_pass=1; platform=pc\"");
            }

            bool hasFfmpeg = HasFfmpegAvailable();
            if (File.Exists(FfmpegPath))
            {
                args.Add("--ffmpeg-location");
                args.Add(string.Format("\"{0}\"", BinDir));
            }

            if (job.IsAudio)
            {
                args.Add("-f");
                if (job.AudioFormat == "m4a" || !hasFfmpeg)
                    args.Add("ba[ext=m4a]/ba[acodec*=mp4a]/ba/b");
                else if (job.AudioFormat == "opus")
                    args.Add("ba[acodec*=opus]/ba/b");
                else
                    args.Add("ba[acodec*=opus]/ba[ext=m4a]/ba/b");

                if (hasFfmpeg)
                {
                    args.Add("-x");
                    args.Add("--audio-format");
                    args.Add(job.AudioFormat ?? "mp3");
                    args.Add("--audio-quality");
                    args.Add("0");
                    args.Add("--embed-metadata");
                    if (!skipThumbnailEmbed && !string.Equals(job.AudioFormat, "wav", StringComparison.OrdinalIgnoreCase))
                    {
                        args.Add("--embed-thumbnail");
                        args.Add("--convert-thumbnails");
                        args.Add("jpg");
                        args.Add("--ppa");
                        args.Add("\"ThumbnailsConvertor:-vf crop=ih:ih\"");
                    }
                }
            }
            else
            {
                string resSort = job.VideoHeight.HasValue ? ("res:" + job.VideoHeight.Value + ",") : "";
                if (hasFfmpeg)
                {
                    args.Add("-f");
                    args.Add("bv*+ba/b");
                    args.Add("-S");
                    args.Add(resSort + "vcodec:h264,acodec:m4a,ext:mp4:m4a");
                    args.Add("--merge-output-format");
                    args.Add("mp4");
                }
                else
                {
                    args.Add("-f");
                    args.Add("b[ext=mp4]/b");
                    args.Add("-S");
                    args.Add(resSort + "ext:mp4");
                }
            }

            args.Add(string.Format("\"{0}\"", job.Url));
            string cmdLine = string.Join(" ", args);

            var psi = new ProcessStartInfo
            {
                FileName = YtDlpPath,
                Arguments = cmdLine,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true,
                StandardOutputEncoding = Encoding.UTF8,
                StandardErrorEncoding = Encoding.UTF8
            };

            using (var proc = new Process { StartInfo = psi })
            {
                job.RunningProcess = proc;
                var regexProgress = new Regex(@"\[download\]\s+([\d.]+)%(?:.*?at\s+([^\s]+))?(?:.*?ETA\s+([^\s]+))?");

                proc.OutputDataReceived += (s, e) =>
                {
                    if (string.IsNullOrEmpty(e.Data) || job.Paused || job.Canceled) return;
                    string line = e.Data;
                    var m = regexProgress.Match(line);
                    if (m.Success)
                    {
                        float pct;
                        if (float.TryParse(m.Groups[1].Value, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out pct))
                        {
                            string spd = m.Groups[2].Success ? m.Groups[2].Value : "-";
                            string eta = m.Groups[3].Success ? m.Groups[3].Value : "-";
                            UpdateJobUi(job, I18n.T("status_downloading"), pct, spd, eta);
                        }
                    }
                    else if (line.StartsWith("[Merger]") || line.StartsWith("[ExtractAudio]"))
                    {
                        UpdateJobUi(job, I18n.T("status_processing"), 99f, "-", "00:00");
                    }
                };

                StringBuilder errBuf = new StringBuilder();
                proc.ErrorDataReceived += (s, e) =>
                {
                    if (!string.IsNullOrEmpty(e.Data)) errBuf.AppendLine(e.Data);
                };

                proc.Start();
                proc.BeginOutputReadLine();
                proc.BeginErrorReadLine();
                proc.WaitForExit();
                job.RunningProcess = null;

                if (job.Paused || job.Canceled) throw new OperationCanceledException();

                if (File.Exists(pathFile))
                {
                    var lines = File.ReadAllLines(pathFile, Encoding.UTF8)
                        .Select(l => l.Trim())
                        .Where(l => !string.IsNullOrEmpty(l) && File.Exists(l))
                        .ToList();
                    if (lines.Count > 0) job.OutputFilePath = lines[0];
                    try { File.Delete(pathFile); } catch { }
                }

                if (proc.ExitCode != 0 && string.IsNullOrEmpty(job.OutputFilePath))
                {
                    string errText = errBuf.ToString();
                    // 0. If audio thumbnail embedding/postprocessing failed, retry once without embedding thumbnail
                    if (job.IsAudio && !skipThumbnailEmbed &&
                        (errText.IndexOf("ThumbnailsConvertor", StringComparison.OrdinalIgnoreCase) >= 0 ||
                         errText.IndexOf("EmbedThumbnail", StringComparison.OrdinalIgnoreCase) >= 0 ||
                         errText.IndexOf("Postprocessing", StringComparison.OrdinalIgnoreCase) >= 0))
                    {
                        ExecuteYtDlpDownloadProcess(job, pathFile, useCookies, true);
                        return;
                    }

                    // 1. Auto-retry once with cookies.txt (if present — including YouTube) or Edge browser cookies on non-YouTube sites
                    string autoTxtRetry = ResolveCookiesTxtFilePath();
                    if (!useCookies && string.IsNullOrEmpty(job.BrowserCookies) && string.IsNullOrEmpty(job.CookieFilePath) &&
                        (!string.IsNullOrEmpty(autoTxtRetry) || job.Platform != SocialPlatform.YouTube))
                    {
                        job.BrowserCookies = !string.IsNullOrEmpty(autoTxtRetry) ? ("file:" + autoTxtRetry) : "edge";
                        try
                        {
                            ExecuteYtDlpDownloadProcess(job, pathFile, true, skipThumbnailEmbed);
                            return;
                        }
                        catch
                        {
                            job.BrowserCookies = null;
                        }
                    }

                    // 2. Universal Any-Site direct stream + Headless Chromium DOM fallback (NEVER on YouTube!)
                    string jobLow = (job.Url ?? "").ToLowerInvariant();
                    bool isYouTubeJob = job.Platform == SocialPlatform.YouTube ||
                        jobLow.IndexOf("youtube.com", StringComparison.Ordinal) >= 0 ||
                        jobLow.IndexOf("youtu.be", StringComparison.Ordinal) >= 0;
                    if (!isYouTubeJob && !job.Url.Contains(".mp4") && !job.Url.Contains(".m3u8"))
                    {
                        var fallbackMeta = TryExtractUniversalWebMetadata(job.Url, job.RawInputUrl ?? job.Url, job.Platform);
                        if (fallbackMeta != null && !string.IsNullOrWhiteSpace(fallbackMeta.Url) &&
                            !IsNonMediaAssetUrl(fallbackMeta.Url) &&
                            !string.Equals(fallbackMeta.Url, job.Url, StringComparison.OrdinalIgnoreCase))
                        {
                            string origUrl = job.Url;
                            string origRaw = job.RawInputUrl;
                            string origTitle = job.Title;
                            string origCustomTitle = job.CustomTitle;
                            job.RawInputUrl = origUrl;
                            job.Url = fallbackMeta.Url;
                            if (string.IsNullOrWhiteSpace(job.CustomTitle) && !string.IsNullOrWhiteSpace(fallbackMeta.Title))
                            {
                                job.Title = fallbackMeta.Title;
                                job.CustomTitle = fallbackMeta.Title;
                            }
                            try
                            {
                                ExecuteYtDlpDownloadProcess(job, pathFile, false, skipThumbnailEmbed);
                                return;
                            }
                            catch
                            {
                                job.Url = origUrl;
                                job.RawInputUrl = origRaw;
                                job.Title = origTitle;
                                job.CustomTitle = origCustomTitle;
                                throw;
                            }
                        }
                    }
                    throw new Exception(errText.Trim());
                }
            }
        }

        internal MediaMetadata TryExtractUniversalWebMetadata(string url, string rawUrl, SocialPlatform platform)
        {
            try
            {
                string cleanPath = (url ?? "").Split('?')[0].Split('#')[0].ToLowerInvariant();
                if (cleanPath.EndsWith(".mp4") || cleanPath.EndsWith(".m3u8") || cleanPath.EndsWith(".webm") || cleanPath.EndsWith(".mov") || cleanPath.EndsWith(".mkv"))
                {
                    string fileTitle = Path.GetFileNameWithoutExtension(url.Split('?')[0]);
                    if (string.IsNullOrWhiteSpace(fileTitle)) fileTitle = "Web Video";
                    return new MediaMetadata
                    {
                        Url = url,
                        RawInputUrl = rawUrl,
                        Platform = platform,
                        Title = fileTitle,
                        Uploader = HostDisplayName(url),
                        VideoHeights = new List<int> { 1080, 720, 480 }
                    };
                }
                if (cleanPath.EndsWith(".mp3") || cleanPath.EndsWith(".m4a") || cleanPath.EndsWith(".flac") ||
                    cleanPath.EndsWith(".wav") || cleanPath.EndsWith(".opus") || cleanPath.EndsWith(".ogg") || cleanPath.EndsWith(".aac"))
                {
                    string fileTitle = Path.GetFileNameWithoutExtension(url.Split('?')[0]);
                    if (string.IsNullOrWhiteSpace(fileTitle)) fileTitle = "Web Audio";
                    return new MediaMetadata
                    {
                        Url = url,
                        RawInputUrl = rawUrl,
                        Platform = platform,
                        Title = fileTitle,
                        Uploader = HostDisplayName(url),
                        IsAudioCentric = true,
                        VideoHeights = new List<int> { 1080 }
                    };
                }

                ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12 | SecurityProtocolType.Tls11 | SecurityProtocolType.Tls;
                var sharedJar = new CookieContainer();
                string activeCookiesTxt = ResolveCookiesTxtFilePath();
                if (!string.IsNullOrEmpty(activeCookiesTxt))
                {
                    LoadNetscapeCookiesTxtIntoJar(activeCookiesTxt, sharedJar);
                }
                Action<string> seedGenericCookies = target =>
                {
                    try
                    {
                        var uObj = new Uri(target);
                        string domain = uObj.Host.StartsWith("www.") ? uObj.Host.Substring(3) : uObj.Host;
                        string[] parts = domain.Split('.');
                        if (parts.Length >= 2) domain = parts[parts.Length - 2] + "." + parts[parts.Length - 1];
                        sharedJar.Add(new Cookie("age_verified", "1", "/", "." + domain));
                        sharedJar.Add(new Cookie("age_pass", "1", "/", "." + domain));
                        sharedJar.Add(new Cookie("accessAgeDisclaimerPH", "1", "/", "." + domain));
                        sharedJar.Add(new Cookie("accessAgeDisclaimerUK", "1", "/", "." + domain));
                        sharedJar.Add(new Cookie("platform", "pc", "/", "." + domain));
                    }
                    catch { }
                };

                string finalPageUrl = url;
                Func<string, string, bool, string> fetchWebText = (targetUrl, referer, isMainPage) =>
                {
                    seedGenericCookies(targetUrl);
                    var req = (HttpWebRequest)WebRequest.Create(targetUrl);
                    req.Method = "GET";
                    req.UserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
                    req.Headers.Add("Accept-Language", "en-US,en;q=0.9");
                    if (!string.IsNullOrEmpty(referer))
                    {
                        req.Referer = referer;
                        try
                        {
                            string pHost = new Uri(referer).Host.ToLowerInvariant();
                            string tHost = new Uri(targetUrl).Host.ToLowerInvariant();
                            if (pHost == tHost || targetUrl.Contains("/media/") || targetUrl.Contains("get_media") || targetUrl.Contains("/xhr/video/"))
                            {
                                req.Headers.Add("X-Requested-With", "XMLHttpRequest");
                            }
                        }
                        catch { }
                    }
                    req.CookieContainer = sharedJar;
                    req.Timeout = 15000;
                    req.ReadWriteTimeout = 15000;
                    req.AllowAutoRedirect = true;
                    using (var resp = (HttpWebResponse)req.GetResponse())
                    using (var sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
                    {
                        if (isMainPage && resp.ResponseUri != null)
                        {
                            finalPageUrl = resp.ResponseUri.ToString();
                            seedGenericCookies(finalPageUrl);
                        }
                        return sr.ReadToEnd();
                    }
                };

                // Fast native platform fallback APIs when yt-dlp fails (Vimeo, Dailymotion, X/Twitter, TikTok, Spotify, Facebook, Instagram)
                MediaMetadata nativeMeta = TryNativePlatformFallback(url, rawUrl ?? url, platform, fetchWebText);
                if (nativeMeta != null) return nativeMeta;

                string html = null;
                try
                {
                    html = fetchWebText(url, null, true);
                }
                catch
                {
                    html = null;
                }

                MediaMetadata parsed = null;
                if (!string.IsNullOrWhiteSpace(html))
                {
                    parsed = ParseUniversalWebHtml(finalPageUrl, finalPageUrl, platform, html, subUrl =>
                    {
                        try { return fetchWebText(subUrl, finalPageUrl, false); } catch { return null; }
                    });
                }

                // Chromium Headless DOM Fallback (Edge / Chrome --headless --dump-dom) when plain HTTP gets 403 or JS-rendered player
                if (parsed == null)
                {
                    string renderedDom = TryDumpRenderedDomViaHeadlessBrowser(url);
                    if (!string.IsNullOrWhiteSpace(renderedDom))
                    {
                        parsed = ParseUniversalWebHtml(url, rawUrl ?? url, platform, renderedDom, subUrl =>
                        {
                            try { return fetchWebText(subUrl, url, false); } catch { return null; }
                        });
                    }
                }
                return parsed;
            }
            catch
            {
                return null;
            }
        }

        private static string ResolveFinalRedirectUrl(string targetUrl)
        {
            try
            {
                var req = (HttpWebRequest)WebRequest.Create(targetUrl);
                req.Method = "GET";
                req.UserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
                req.AllowAutoRedirect = true;
                req.Timeout = 10000;
                using (var resp = (HttpWebResponse)req.GetResponse())
                {
                    if (resp.ResponseUri != null) return resp.ResponseUri.ToString();
                }
            }
            catch { }
            return targetUrl;
        }

        private MediaMetadata TryNativePlatformFallback(
            string url,
            string rawUrl,
            SocialPlatform platform,
            Func<string, string, bool, string> fetchWebText)
        {
            string low = (url ?? "").ToLowerInvariant();
            try
            {
                // 1. Vimeo player config API (bypasses logged-in web client error)
                if (low.Contains("vimeo.com/"))
                {
                    var vm = Regex.Match(url, @"vimeo\.com/(?:video/|channels/[^/]+/|groups/[^/]+/videos/)?(\d+)", RegexOptions.IgnoreCase);
                    if (vm.Success)
                    {
                        string cfgJson = fetchWebText("https://player.vimeo.com/video/" + vm.Groups[1].Value + "/config", url, false);
                        var parsedVimeo = ParseVimeoConfigJson(url, rawUrl, cfgJson);
                        if (parsedVimeo != null) return parsedVimeo;
                    }
                }

                // 2. Dailymotion player metadata API (+ dai.ly short links)
                if (low.Contains("dailymotion.com/") || low.Contains("dai.ly/"))
                {
                    string dmUrl = low.Contains("dai.ly/") ? ResolveFinalRedirectUrl(url) : url;
                    var dm = Regex.Match(dmUrl, @"(?:dailymotion\.com/(?:video|embed/video)/|dai\.ly/)([A-Za-z0-9]+)", RegexOptions.IgnoreCase);
                    if (dm.Success)
                    {
                        string metaJson = fetchWebText("https://www.dailymotion.com/player/metadata/video/" + dm.Groups[1].Value, dmUrl, false);
                        var parsedDm = ParseDailymotionMetadataJson(dmUrl, rawUrl, metaJson);
                        if (parsedDm != null) return parsedDm;
                    }
                }

                // 3. X / Twitter via FxTwitter / VxTwitter JSON API
                if (low.Contains("x.com/") || low.Contains("twitter.com/") || low.Contains("t.co/"))
                {
                    string xUrl = low.Contains("t.co/") ? ResolveFinalRedirectUrl(url) : url;
                    var xm = Regex.Match(xUrl, @"(?:status|statuses)/(\d+)", RegexOptions.IgnoreCase);
                    if (xm.Success)
                    {
                        string statusId = xm.Groups[1].Value;
                        try
                        {
                            string fxJson = fetchWebText("https://api.fxtwitter.com/Twitter/status/" + statusId, xUrl, false);
                            var parsedFx = ParseFxTwitterJson(xUrl, rawUrl, statusId, fxJson);
                            if (parsedFx != null) return parsedFx;
                        }
                        catch { }
                        try
                        {
                            string vxJson = fetchWebText("https://api.vxtwitter.com/Twitter/status/" + statusId, xUrl, false);
                            var parsedVx = ParseVxTwitterJson(xUrl, rawUrl, statusId, vxJson);
                            if (parsedVx != null) return parsedVx;
                        }
                        catch { }
                    }
                }

                // 4. TikTok via TikWM HD API (watermark-free)
                if (low.Contains("tiktok.com/"))
                {
                    string apiUrl = "https://www.tikwm.com/api/?url=" + Uri.EscapeDataString(url) + "&hd=1";
                    string twJson = fetchWebText(apiUrl, url, false);
                    var parsedTk = ParseTikwmJson(url, rawUrl, twJson);
                    if (parsedTk != null) return parsedTk;
                }

                // 5. Spotify Track, Playlist & Album via Embed __NEXT_DATA__ / oEmbed
                if (low.Contains("open.spotify.com/") || low.Contains("spotify.link/"))
                {
                    string spUrl = low.Contains("spotify.link/") ? ResolveFinalRedirectUrl(url) : url;
                    var tm = Regex.Match(spUrl, @"open\.spotify\.com/(?:intl-[a-z-]+/)?track/([A-Za-z0-9]+)", RegexOptions.IgnoreCase);
                    if (tm.Success)
                    {
                        try
                        {
                            string embedHtml = fetchWebText("https://open.spotify.com/embed/track/" + tm.Groups[1].Value, spUrl, false);
                            var parsedSp = ParseSpotifyEmbedTrackHtml(spUrl, rawUrl, embedHtml);
                            if (parsedSp != null) return parsedSp;
                        }
                        catch { }
                        try
                        {
                            string oeJson = fetchWebText("https://open.spotify.com/oembed?url=" + Uri.EscapeDataString(spUrl), spUrl, false);
                            var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                            var oe = ser.Deserialize<Dictionary<string, object>>(oeJson);
                            string oeTitle = GetStr(oe, "title");
                            if (!string.IsNullOrWhiteSpace(oeTitle))
                            {
                                return new MediaMetadata
                                {
                                    Url = "ytsearch1:" + oeTitle.Trim() + " audio",
                                    RawInputUrl = rawUrl,
                                    Platform = SocialPlatform.YouTube,
                                    Title = oeTitle.Trim(),
                                    Uploader = "Spotify",
                                    Thumbnail = GetStr(oe, "thumbnail_url"),
                                    IsAudioCentric = true,
                                    VideoHeights = new List<int> { 1080 }
                                };
                            }
                        }
                        catch { }
                    }
                    var cm = Regex.Match(spUrl, @"open\.spotify\.com/(?:intl-[a-z-]+/)?(playlist|album)/([A-Za-z0-9]+)", RegexOptions.IgnoreCase);
                    if (cm.Success)
                    {
                        string embedHtml = fetchWebText("https://open.spotify.com/embed/" + cm.Groups[1].Value.ToLowerInvariant() + "/" + cm.Groups[2].Value, spUrl, false);
                        var parsedList = ParseSpotifyEmbedCollectionHtml(spUrl, rawUrl, embedHtml);
                        if (parsedList != null) return parsedList;
                    }
                }

                // 6. Facebook Watch / Reels / Video HTML fallback (desktop, mobile, plugins/video.php)
                if (low.Contains("facebook.com/") || low.Contains("fb.watch/") || low.Contains("fb.com/") || low.Contains("fb.gg/"))
                {
                    string fbResolved = (low.Contains("/share/") || low.Contains("fb.watch/") || low.Contains("fb.com/")) ? ResolveFinalRedirectUrl(url) : url;
                    string fbDesktop = fbResolved.Replace("://m.facebook.com/", "://www.facebook.com/").Replace("://web.facebook.com/", "://www.facebook.com/");
                    string[] fbTargets = new string[]
                    {
                        fbDesktop,
                        fbDesktop.Replace("://www.facebook.com/", "://m.facebook.com/"),
                        "https://www.facebook.com/plugins/video.php?href=" + Uri.EscapeDataString(fbDesktop)
                    };
                    foreach (string tgt in fbTargets)
                    {
                        try
                        {
                            string fbHtml = fetchWebText(tgt, null, false);
                            var parsedFb = ParseFacebookHtmlFallback(fbResolved, rawUrl, fbHtml);
                            if (parsedFb != null) return parsedFb;
                        }
                        catch { }
                    }
                }

                // 7. Instagram Embed / Captioned fallback
                if (low.Contains("instagram.com/") || low.Contains("instagr.am/"))
                {
                    string igNorm = url.Replace("instagram.com/reels/", "instagram.com/reel/");
                    var igm = Regex.Match(igNorm, @"instagram\.com/(?:[^/]+/)?(?:reel|p|tv)/([A-Za-z0-9_-]+)", RegexOptions.IgnoreCase);
                    if (igm.Success)
                    {
                        string code = igm.Groups[1].Value;
                        string embHtml = fetchWebText("https://www.instagram.com/p/" + code + "/embed/captioned/", igNorm, false);
                        if (!string.IsNullOrWhiteSpace(embHtml))
                        {
                            string vUrl = null;
                            string[] igPats = new string[]
                            {
                                @"""video_url""\s*:\s*""([^""]+)""",
                                @"\\\""video_url\\\""\s*:\s*\\\""([^""\\]+)\\\""",
                                @"class=""EmbeddedMediaVideo""[^>]*src=""([^""]+)"""
                            };
                            foreach (string pat in igPats)
                            {
                                var m = Regex.Match(embHtml, pat, RegexOptions.IgnoreCase);
                                if (m.Success)
                                {
                                    string cand = UnescapeJsonUrl(m.Groups[1].Value);
                                    if (cand.StartsWith("http", StringComparison.OrdinalIgnoreCase)) { vUrl = cand; break; }
                                }
                            }
                            if (!string.IsNullOrEmpty(vUrl))
                            {
                                string thumb = null;
                                var tm = Regex.Match(embHtml, @"""display_url""\s*:\s*""([^""]+)""", RegexOptions.IgnoreCase);
                                if (tm.Success) thumb = UnescapeJsonUrl(tm.Groups[1].Value);
                                return new MediaMetadata
                                {
                                    Url = vUrl,
                                    RawInputUrl = rawUrl,
                                    Platform = SocialPlatform.Instagram,
                                    Title = "Instagram Video (" + code + ")",
                                    Uploader = "Instagram",
                                    Thumbnail = thumb,
                                    VideoHeights = new List<int> { 1080, 720 },
                                    StreamByHeight = new Dictionary<int, string> { { 1080, vUrl }, { 720, vUrl } }
                                };
                            }
                        }
                    }
                }
            }
            catch { }
            return null;
        }

        internal static MediaMetadata ParseVimeoConfigJson(string pageUrl, string rawUrl, string configJson)
        {
            if (string.IsNullOrWhiteSpace(configJson) || !configJson.TrimStart().StartsWith("{")) return null;
            try
            {
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                var root = ser.Deserialize<Dictionary<string, object>>(configJson);
                if (root == null) return null;
                var videoObj = root.ContainsKey("video") ? root["video"] as Dictionary<string, object> : null;
                string title = GetStr(videoObj, "title") ?? "Vimeo Video";
                long durSec = GetLong(videoObj, "duration");
                string thumb = null;
                if (videoObj != null && videoObj.ContainsKey("thumbs"))
                {
                    var thumbs = videoObj["thumbs"] as Dictionary<string, object>;
                    thumb = GetStr(thumbs, "1280") ?? GetStr(thumbs, "960") ?? GetStr(thumbs, "640") ?? GetStr(thumbs, "base");
                }
                string uploader = "Vimeo";
                if (videoObj != null && videoObj.ContainsKey("owner"))
                {
                    var owner = videoObj["owner"] as Dictionary<string, object>;
                    string oname = GetStr(owner, "name");
                    if (!string.IsNullOrWhiteSpace(oname)) uploader = oname;
                }

                var reqObj = root.ContainsKey("request") ? root["request"] as Dictionary<string, object> : null;
                var filesObj = reqObj != null && reqObj.ContainsKey("files") ? reqObj["files"] as Dictionary<string, object> : null;
                var qMap = new Dictionary<int, string>();
                if (filesObj != null && filesObj.ContainsKey("progressive"))
                {
                    var prog = filesObj["progressive"] as System.Collections.ArrayList;
                    if (prog != null)
                    {
                        foreach (var item in prog)
                        {
                            var p = item as Dictionary<string, object>;
                            string vUrl = GetStr(p, "url");
                            if (string.IsNullOrWhiteSpace(vUrl) || !vUrl.StartsWith("http", StringComparison.OrdinalIgnoreCase)) continue;
                            int h = (int)GetLong(p, "height");
                            if (h <= 0) h = 720;
                            if (!qMap.ContainsKey(h)) qMap[h] = vUrl;
                        }
                    }
                }
                if (qMap.Count == 0 && filesObj != null && filesObj.ContainsKey("hls"))
                {
                    var hlsObj = filesObj["hls"] as Dictionary<string, object>;
                    var cdns = hlsObj != null && hlsObj.ContainsKey("cdns") ? hlsObj["cdns"] as Dictionary<string, object> : null;
                    if (cdns != null)
                    {
                        foreach (var kv in cdns)
                        {
                            var cObj = kv.Value as Dictionary<string, object>;
                            string u = GetStr(cObj, "url");
                            if (!string.IsNullOrWhiteSpace(u) && u.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                            {
                                qMap[1080] = u;
                                break;
                            }
                        }
                    }
                }
                if (qMap.Count == 0) return null;
                var heights = qMap.Keys.OrderByDescending(k => k).ToList();
                return new MediaMetadata
                {
                    Url = qMap[heights[0]],
                    RawInputUrl = rawUrl ?? pageUrl,
                    Platform = SocialPlatform.TikTokOrOther,
                    Title = title,
                    Uploader = uploader,
                    Thumbnail = thumb,
                    DurationSec = durSec,
                    VideoHeights = heights,
                    StreamByHeight = qMap
                };
            }
            catch { return null; }
        }

        internal static MediaMetadata ParseDailymotionMetadataJson(string pageUrl, string rawUrl, string metaJson)
        {
            if (string.IsNullOrWhiteSpace(metaJson) || !metaJson.TrimStart().StartsWith("{")) return null;
            try
            {
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                var root = ser.Deserialize<Dictionary<string, object>>(metaJson);
                if (root == null) return null;
                string title = GetStr(root, "title") ?? "Dailymotion Video";
                long durSec = GetLong(root, "duration");
                string uploader = "Dailymotion";
                if (root.ContainsKey("owner"))
                {
                    var owner = root["owner"] as Dictionary<string, object>;
                    string sn = GetStr(owner, "screenname");
                    if (!string.IsNullOrWhiteSpace(sn)) uploader = sn;
                }
                string thumb = null;
                if (root.ContainsKey("posters"))
                {
                    var posters = root["posters"] as Dictionary<string, object>;
                    thumb = GetStr(posters, "1080") ?? GetStr(posters, "720") ?? GetStr(posters, "480") ?? GetStr(posters, "360");
                }
                var qualities = root.ContainsKey("qualities") ? root["qualities"] as Dictionary<string, object> : null;
                if (qualities == null) return null;
                var qMap = new Dictionary<int, string>();
                foreach (var kv in qualities)
                {
                    var arr = kv.Value as System.Collections.ArrayList;
                    if (arr == null) continue;
                    foreach (var obj in arr)
                    {
                        var d = obj as Dictionary<string, object>;
                        string u = GetStr(d, "url");
                        if (string.IsNullOrWhiteSpace(u) || !u.StartsWith("http", StringComparison.OrdinalIgnoreCase)) continue;
                        string type = (GetStr(d, "type") ?? "").ToLowerInvariant();
                        int h = 1080;
                        if (!string.Equals(kv.Key, "auto", StringComparison.OrdinalIgnoreCase))
                        {
                            string digits = Regex.Replace(kv.Key ?? "", @"\D", "");
                            if (!int.TryParse(digits, out h) || h < 144) h = 720;
                        }
                        if (!qMap.ContainsKey(h) || type.Contains("mp4")) qMap[h] = u;
                    }
                }
                if (qMap.Count == 0) return null;
                var heights = qMap.Keys.OrderByDescending(k => k).ToList();
                return new MediaMetadata
                {
                    Url = qMap[heights[0]],
                    RawInputUrl = rawUrl ?? pageUrl,
                    Platform = SocialPlatform.TikTokOrOther,
                    Title = title,
                    Uploader = uploader,
                    Thumbnail = thumb,
                    DurationSec = durSec,
                    VideoHeights = heights,
                    StreamByHeight = qMap
                };
            }
            catch { return null; }
        }

        internal static MediaMetadata ParseFxTwitterJson(string pageUrl, string rawUrl, string statusId, string apiJson)
        {
            if (string.IsNullOrWhiteSpace(apiJson) || !apiJson.TrimStart().StartsWith("{")) return null;
            try
            {
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                var root = ser.Deserialize<Dictionary<string, object>>(apiJson);
                var tweet = root != null && root.ContainsKey("tweet") ? root["tweet"] as Dictionary<string, object> : null;
                if (tweet == null) return null;
                string rawText = GetStr(tweet, "text") ?? ("X Video (" + statusId + ")");
                string title = rawText.Split(new char[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries).FirstOrDefault() ?? rawText;
                if (title.Length > 100) title = title.Substring(0, 100);
                var author = tweet.ContainsKey("author") ? tweet["author"] as Dictionary<string, object> : null;
                string uploader = GetStr(author, "name") ?? GetStr(author, "screen_name") ?? "X (Twitter)";
                var media = tweet.ContainsKey("media") ? tweet["media"] as Dictionary<string, object> : null;
                if (media == null) return null;
                Dictionary<string, object> videoObj = null;
                if (media.ContainsKey("videos"))
                {
                    var vids = media["videos"] as System.Collections.ArrayList;
                    if (vids != null && vids.Count > 0) videoObj = vids[0] as Dictionary<string, object>;
                }
                if (videoObj == null && media.ContainsKey("all"))
                {
                    var all = media["all"] as System.Collections.ArrayList;
                    if (all != null)
                    {
                        foreach (var item in all)
                        {
                            var d = item as Dictionary<string, object>;
                            string tp = (GetStr(d, "type") ?? "").ToLowerInvariant();
                            string iu = GetStr(d, "url") ?? "";
                            if (tp == "video" || tp == "gif" || iu.IndexOf(".mp4", StringComparison.OrdinalIgnoreCase) >= 0)
                            {
                                videoObj = d;
                                break;
                            }
                        }
                    }
                }
                if (videoObj == null) return null;

                var qMap = new Dictionary<int, string>();
                if (videoObj.ContainsKey("variants"))
                {
                    var vars = videoObj["variants"] as System.Collections.ArrayList;
                    if (vars != null)
                    {
                        foreach (var vItem in vars)
                        {
                            var v = vItem as Dictionary<string, object>;
                            string ct = (GetStr(v, "content_type") ?? "").ToLowerInvariant();
                            string vu = GetStr(v, "url") ?? "";
                            if (!vu.StartsWith("http", StringComparison.OrdinalIgnoreCase)) continue;
                            if (ct.Contains("mp4") || vu.IndexOf(".mp4", StringComparison.OrdinalIgnoreCase) >= 0)
                            {
                                int h = 720;
                                var rm = Regex.Match(vu, @"/(\d{3,4})x(\d{3,4})/");
                                if (rm.Success) h = Math.Min(int.Parse(rm.Groups[1].Value), int.Parse(rm.Groups[2].Value));
                                if (!qMap.ContainsKey(h)) qMap[h] = vu;
                            }
                        }
                    }
                }
                string direct = GetStr(videoObj, "url");
                if (qMap.Count == 0 && !string.IsNullOrWhiteSpace(direct) && direct.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                {
                    qMap[720] = direct;
                }
                if (qMap.Count == 0) return null;
                var heights = qMap.Keys.OrderByDescending(k => k).ToList();
                return new MediaMetadata
                {
                    Url = qMap[heights[0]],
                    RawInputUrl = rawUrl ?? pageUrl,
                    Platform = SocialPlatform.TwitterX,
                    Title = title.Trim(),
                    Uploader = uploader,
                    Thumbnail = GetStr(videoObj, "thumbnail_url"),
                    DurationSec = GetLong(videoObj, "duration"),
                    VideoHeights = heights,
                    StreamByHeight = qMap
                };
            }
            catch { return null; }
        }

        internal static MediaMetadata ParseVxTwitterJson(string pageUrl, string rawUrl, string statusId, string apiJson)
        {
            if (string.IsNullOrWhiteSpace(apiJson) || !apiJson.TrimStart().StartsWith("{")) return null;
            try
            {
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                var root = ser.Deserialize<Dictionary<string, object>>(apiJson);
                if (root == null || !root.ContainsKey("media_extended")) return null;
                var arr = root["media_extended"] as System.Collections.ArrayList;
                if (arr == null) return null;
                foreach (var obj in arr)
                {
                    var d = obj as Dictionary<string, object>;
                    string tp = (GetStr(d, "type") ?? "").ToLowerInvariant();
                    string vu = GetStr(d, "url") ?? "";
                    if ((tp == "video" || tp == "gif" || vu.IndexOf(".mp4", StringComparison.OrdinalIgnoreCase) >= 0) &&
                        vu.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                    {
                        string title = GetStr(root, "text") ?? ("X Video (" + statusId + ")");
                        title = title.Split(new char[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries).FirstOrDefault() ?? title;
                        if (title.Length > 100) title = title.Substring(0, 100);
                        return new MediaMetadata
                        {
                            Url = vu,
                            RawInputUrl = rawUrl ?? pageUrl,
                            Platform = SocialPlatform.TwitterX,
                            Title = title.Trim(),
                            Uploader = GetStr(root, "user_name") ?? GetStr(root, "user_screen_name") ?? "X (Twitter)",
                            Thumbnail = GetStr(d, "thumbnail_url"),
                            VideoHeights = new List<int> { 720 },
                            StreamByHeight = new Dictionary<int, string> { { 720, vu } }
                        };
                    }
                }
            }
            catch { }
            return null;
        }

        internal static MediaMetadata ParseTikwmJson(string pageUrl, string rawUrl, string apiJson)
        {
            if (string.IsNullOrWhiteSpace(apiJson) || !apiJson.TrimStart().StartsWith("{")) return null;
            try
            {
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                var root = ser.Deserialize<Dictionary<string, object>>(apiJson);
                var data = root != null && root.ContainsKey("data") ? root["data"] as Dictionary<string, object> : null;
                if (data == null) return null;
                string hd = GetStr(data, "hdplay");
                string sd = GetStr(data, "play") ?? GetStr(data, "wmplay");
                if (!string.IsNullOrWhiteSpace(hd) && !hd.StartsWith("http", StringComparison.OrdinalIgnoreCase)) hd = "https://www.tikwm.com" + hd;
                if (!string.IsNullOrWhiteSpace(sd) && !sd.StartsWith("http", StringComparison.OrdinalIgnoreCase)) sd = "https://www.tikwm.com" + sd;
                if (string.IsNullOrWhiteSpace(hd) && string.IsNullOrWhiteSpace(sd)) return null;
                var qMap = new Dictionary<int, string>();
                if (!string.IsNullOrWhiteSpace(hd)) qMap[1080] = hd;
                if (!string.IsNullOrWhiteSpace(sd)) qMap[720] = sd;
                var heights = qMap.Keys.OrderByDescending(k => k).ToList();
                string title = GetStr(data, "title");
                if (string.IsNullOrWhiteSpace(title)) title = "TikTok Video";
                string author = "TikTok";
                if (data.ContainsKey("author"))
                {
                    var aObj = data["author"] as Dictionary<string, object>;
                    string nick = GetStr(aObj, "nickname");
                    if (!string.IsNullOrWhiteSpace(nick)) author = nick;
                }
                string cover = GetStr(data, "origin_cover") ?? GetStr(data, "cover");
                if (!string.IsNullOrWhiteSpace(cover) && !cover.StartsWith("http", StringComparison.OrdinalIgnoreCase)) cover = "https://www.tikwm.com" + cover;
                return new MediaMetadata
                {
                    Url = qMap[heights[0]],
                    RawInputUrl = rawUrl ?? pageUrl,
                    Platform = SocialPlatform.TikTokOrOther,
                    Title = title.Trim(),
                    Uploader = author,
                    Thumbnail = cover,
                    DurationSec = GetLong(data, "duration"),
                    VideoHeights = heights,
                    StreamByHeight = qMap
                };
            }
            catch { return null; }
        }

        internal static MediaMetadata ParseSpotifyEmbedTrackHtml(string pageUrl, string rawUrl, string embedHtml)
        {
            if (string.IsNullOrWhiteSpace(embedHtml)) return null;
            try
            {
                var nm = Regex.Match(embedHtml, @"<script\s+id=['""]__NEXT_DATA__['""][^>]*>([\s\S]*?)</script>", RegexOptions.IgnoreCase);
                if (!nm.Success) return null;
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                var root = ser.Deserialize<Dictionary<string, object>>(nm.Groups[1].Value);
                var props = root != null && root.ContainsKey("props") ? root["props"] as Dictionary<string, object> : null;
                var pageProps = props != null && props.ContainsKey("pageProps") ? props["pageProps"] as Dictionary<string, object> : null;
                var state = pageProps != null && pageProps.ContainsKey("state") ? pageProps["state"] as Dictionary<string, object> : null;
                var data = state != null && state.ContainsKey("data") ? state["data"] as Dictionary<string, object> : null;
                var entity = data != null && data.ContainsKey("entity") ? data["entity"] as Dictionary<string, object> : null;
                if (entity == null) return null;

                string cleanTitle = (GetStr(entity, "name") ?? GetStr(entity, "title") ?? "").Trim();
                if (string.IsNullOrEmpty(cleanTitle)) return null;
                var artistNames = new List<string>();
                if (entity.ContainsKey("artists"))
                {
                    var artists = entity["artists"] as System.Collections.ArrayList;
                    if (artists != null)
                    {
                        foreach (var a in artists)
                        {
                            string an = GetStr(a as Dictionary<string, object>, "name");
                            if (!string.IsNullOrWhiteSpace(an)) artistNames.Add(an.Trim());
                        }
                    }
                }
                string artist = artistNames.Count > 0 ? string.Join(", ", artistNames) : (GetStr(entity, "subtitle") ?? "Spotify").Trim();
                if (string.IsNullOrEmpty(artist)) artist = "Spotify";
                long durRaw = GetLong(entity, "duration");
                long durSec = durRaw > 1000L ? durRaw / 1000L : durRaw;

                string cover = null;
                var vis = entity.ContainsKey("visualIdentity") ? entity["visualIdentity"] as Dictionary<string, object> : null;
                var imgs = vis != null && vis.ContainsKey("image") ? vis["image"] as System.Collections.ArrayList : null;
                if (imgs != null)
                {
                    long bestDim = -1;
                    foreach (var imgObj in imgs)
                    {
                        var id = imgObj as Dictionary<string, object>;
                        long dim = Math.Max(GetLong(id, "maxHeight"), GetLong(id, "maxWidth"));
                        string iu = GetStr(id, "url");
                        if (!string.IsNullOrWhiteSpace(iu) && dim >= bestDim)
                        {
                            bestDim = dim;
                            cover = iu;
                        }
                    }
                }
                string fullTitle = (artist != "Spotify" && cleanTitle.IndexOf(artist, StringComparison.OrdinalIgnoreCase) < 0)
                    ? (artist + " - " + cleanTitle)
                    : cleanTitle;
                return new MediaMetadata
                {
                    Url = "ytsearch1:" + fullTitle + " audio",
                    RawInputUrl = rawUrl ?? pageUrl,
                    Platform = SocialPlatform.YouTube,
                    Title = fullTitle,
                    Uploader = artist,
                    Thumbnail = cover,
                    DurationSec = durSec,
                    IsAudioCentric = true,
                    VideoHeights = new List<int> { 1080 }
                };
            }
            catch { return null; }
        }

        internal static MediaMetadata ParseSpotifyEmbedCollectionHtml(string pageUrl, string rawUrl, string embedHtml)
        {
            if (string.IsNullOrWhiteSpace(embedHtml)) return null;
            try
            {
                var nm = Regex.Match(embedHtml, @"<script\s+id=['""]__NEXT_DATA__['""][^>]*>([\s\S]*?)</script>", RegexOptions.IgnoreCase);
                if (!nm.Success) return null;
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                var root = ser.Deserialize<Dictionary<string, object>>(nm.Groups[1].Value);
                var props = root != null && root.ContainsKey("props") ? root["props"] as Dictionary<string, object> : null;
                var pageProps = props != null && props.ContainsKey("pageProps") ? props["pageProps"] as Dictionary<string, object> : null;
                var state = pageProps != null && pageProps.ContainsKey("state") ? pageProps["state"] as Dictionary<string, object> : null;
                var data = state != null && state.ContainsKey("data") ? state["data"] as Dictionary<string, object> : null;
                var entity = data != null && data.ContainsKey("entity") ? data["entity"] as Dictionary<string, object> : null;
                if (entity == null || !entity.ContainsKey("trackList")) return null;

                var trackList = entity["trackList"] as System.Collections.ArrayList;
                if (trackList == null || trackList.Count == 0) return null;

                string listTitle = (GetStr(entity, "name") ?? GetStr(entity, "title") ?? "Spotify Playlist").Trim();
                string cover = null;
                var vis = entity.ContainsKey("visualIdentity") ? entity["visualIdentity"] as Dictionary<string, object> : null;
                var imgs = vis != null && vis.ContainsKey("image") ? vis["image"] as System.Collections.ArrayList : null;
                if (imgs != null && imgs.Count > 0)
                {
                    long bestDim = -1;
                    foreach (var imgObj in imgs)
                    {
                        var id = imgObj as Dictionary<string, object>;
                        long dim = Math.Max(GetLong(id, "maxHeight"), GetLong(id, "maxWidth"));
                        string iu = GetStr(id, "url");
                        if (!string.IsNullOrWhiteSpace(iu) && dim >= bestDim) { bestDim = dim; cover = iu; }
                    }
                }

                var entries = new List<PlaylistEntryItem>();
                int idx = 0;
                foreach (var tObj in trackList)
                {
                    var t = tObj as Dictionary<string, object>;
                    if (t == null) continue;
                    string tTitle = (GetStr(t, "title") ?? "").Trim();
                    if (string.IsNullOrEmpty(tTitle)) continue;
                    idx++;
                    string tArtist = (GetStr(t, "subtitle") ?? "").Replace('\u00A0', ' ').Trim();
                    string uri = GetStr(t, "uri") ?? "";
                    string id = uri.StartsWith("spotify:track:", StringComparison.OrdinalIgnoreCase) ? uri.Substring("spotify:track:".Length) : idx.ToString();
                    long durRaw = GetLong(t, "duration");
                    long durSec = durRaw > 1000L ? durRaw / 1000L : durRaw;
                    string displayTitle = (!string.IsNullOrEmpty(tArtist) && tTitle.IndexOf(tArtist, StringComparison.OrdinalIgnoreCase) < 0)
                        ? (tArtist + " - " + tTitle)
                        : tTitle;
                    entries.Add(new PlaylistEntryItem
                    {
                        Id = id,
                        Title = displayTitle,
                        Url = "ytsearch1:" + displayTitle + " audio",
                        DurationSec = durSec,
                        Uploader = string.IsNullOrEmpty(tArtist) ? "Spotify" : tArtist,
                        Thumbnail = cover
                    });
                }
                if (entries.Count == 0) return null;
                return new MediaMetadata
                {
                    Url = pageUrl,
                    RawInputUrl = rawUrl ?? pageUrl,
                    Platform = SocialPlatform.YouTube,
                    Title = listTitle,
                    Uploader = GetStr(entity, "subtitle") ?? "Spotify",
                    Thumbnail = cover,
                    DurationSec = entries.Sum(e => e.DurationSec),
                    IsPlaylist = true,
                    IsAudioCentric = true,
                    Entries = entries
                };
            }
            catch { return null; }
        }

        internal static MediaMetadata ParseFacebookHtmlFallback(string pageUrl, string rawUrl, string html)
        {
            if (string.IsNullOrWhiteSpace(html)) return null;
            string hd = null;
            string sd = null;
            string[] hdPats = new string[]
            {
                @"""browser_native_hd_url""\s*:\s*""([^""]+)""",
                @"""playable_url_quality_hd""\s*:\s*""([^""]+)""",
                @"""hd_src_no_ratelimit""\s*:\s*""([^""]+)""",
                @"""hd_src""\s*:\s*""([^""]+)"""
            };
            string[] sdPats = new string[]
            {
                @"""browser_native_sd_url""\s*:\s*""([^""]+)""",
                @"""playable_url""\s*:\s*""([^""]+)""",
                @"""sd_src_no_ratelimit""\s*:\s*""([^""]+)""",
                @"""sd_src""\s*:\s*""([^""]+)"""
            };
            foreach (string pat in hdPats)
            {
                var m = Regex.Match(html, pat, RegexOptions.IgnoreCase);
                if (m.Success) { string u = UnescapeJsonUrl(m.Groups[1].Value); if (u.StartsWith("http", StringComparison.OrdinalIgnoreCase)) { hd = u; break; } }
            }
            foreach (string pat in sdPats)
            {
                var m = Regex.Match(html, pat, RegexOptions.IgnoreCase);
                if (m.Success) { string u = UnescapeJsonUrl(m.Groups[1].Value); if (u.StartsWith("http", StringComparison.OrdinalIgnoreCase)) { sd = u; break; } }
            }
            foreach (Match om in Regex.Matches(html, @"\{[^{}]*""progressive_url""\s*:\s*""([^""]+)""[^{}]*(?:\{[^{}]*\}[^{}]*)?\}", RegexOptions.IgnoreCase))
            {
                string pu = UnescapeJsonUrl(om.Groups[1].Value);
                if (!pu.StartsWith("http", StringComparison.OrdinalIgnoreCase)) continue;
                bool isHd = Regex.IsMatch(om.Value, @"""quality""\s*:\s*""HD""", RegexOptions.IgnoreCase);
                bool isSd = Regex.IsMatch(om.Value, @"""quality""\s*:\s*""SD""", RegexOptions.IgnoreCase);
                if (isHd && hd == null) hd = pu;
                else if (isSd && sd == null) sd = pu;
                else if (sd == null && hd == null) sd = pu;
            }
            if (hd == null && sd == null)
            {
                string ogV = ExtractHtmlMeta(html, "og:video:secure_url") ?? ExtractHtmlMeta(html, "og:video");
                if (!string.IsNullOrWhiteSpace(ogV))
                {
                    string unesc = UnescapeJsonUrl(ogV);
                    if (unesc.IndexOf(".mp4", StringComparison.OrdinalIgnoreCase) >= 0 || unesc.IndexOf("fbcdn.net", StringComparison.OrdinalIgnoreCase) >= 0)
                        sd = unesc;
                }
            }
            if (hd == null && sd == null) return null;
            var qMap = new Dictionary<int, string>();
            if (hd != null) qMap[1080] = hd;
            if (sd != null) qMap[720] = sd;
            var heights = qMap.Keys.OrderByDescending(k => k).ToList();
            string title = ExtractHtmlMeta(html, "og:title") ?? ExtractHtmlMeta(html, "twitter:title") ?? "Facebook Video";
            title = WebUtility.HtmlDecode(Regex.Replace(title, @"\s+", " ").Trim());
            string thumb = ExtractHtmlMeta(html, "og:image");
            return new MediaMetadata
            {
                Url = qMap[heights[0]],
                RawInputUrl = rawUrl ?? pageUrl,
                Platform = SocialPlatform.Facebook,
                Title = title,
                Uploader = "Facebook",
                Thumbnail = !string.IsNullOrWhiteSpace(thumb) ? UnescapeJsonUrl(thumb) : null,
                VideoHeights = heights,
                StreamByHeight = qMap
            };
        }

        internal static string EpornerHashToBase36(string hexHash)
        {
            if (string.IsNullOrWhiteSpace(hexHash) || hexHash.Trim().Length < 32) return null;
            string clean = hexHash.Trim().Substring(0, 32).ToLowerInvariant();
            const string alphabet = "0123456789abcdefghijklmnopqrstuvwxyz";
            var sb = new StringBuilder();
            for (int offset = 0; offset < 32; offset += 8)
            {
                long val;
                if (!long.TryParse(clean.Substring(offset, 8), System.Globalization.NumberStyles.HexNumber, System.Globalization.CultureInfo.InvariantCulture, out val))
                    return null;
                if (val == 0)
                {
                    sb.Append('0');
                    continue;
                }
                var chunk = new StringBuilder();
                while (val > 0)
                {
                    chunk.Insert(0, alphabet[(int)(val % 36)]);
                    val /= 36;
                }
                sb.Append(chunk.ToString());
            }
            return sb.ToString();
        }

        internal static string ExtractBalancedJsonArrayAfterKey(string text, string key)
        {
            if (string.IsNullOrEmpty(text) || string.IsNullOrEmpty(key)) return null;
            var m = Regex.Match(text, "\"" + Regex.Escape(key) + @"""\s*:\s*\[");
            if (!m.Success) return null;
            int openIdx = text.IndexOf('[', m.Index);
            if (openIdx < 0) return null;
            int depth = 0;
            bool inStr = false;
            bool esc = false;
            for (int i = openIdx; i < text.Length; i++)
            {
                char c = text[i];
                if (inStr)
                {
                    if (esc) esc = false;
                    else if (c == '\\') esc = true;
                    else if (c == '"') inStr = false;
                }
                else
                {
                    if (c == '"') inStr = true;
                    else if (c == '[') depth++;
                    else if (c == ']')
                    {
                        depth--;
                        if (depth == 0) return text.Substring(openIdx, i - openIdx + 1);
                    }
                }
            }
            return null;
        }

        internal static long ParseIso8601DurationSec(string iso)
        {
            if (string.IsNullOrWhiteSpace(iso)) return 0;
            var m = Regex.Match(iso.Trim(), @"^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$", RegexOptions.IgnoreCase);
            if (!m.Success) return 0;
            long h = 0, min = 0, sec = 0;
            if (m.Groups[1].Success) long.TryParse(m.Groups[1].Value, out h);
            if (m.Groups[2].Success) long.TryParse(m.Groups[2].Value, out min);
            if (m.Groups[3].Success)
            {
                double dSec;
                if (double.TryParse(m.Groups[3].Value, System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out dSec))
                    sec = (long)dSec;
            }
            return h * 3600L + min * 60L + sec;
        }

        internal static MediaMetadata ParseUniversalWebHtml(
            string pageUrl,
            string rawUrl,
            SocialPlatform platform,
            string html,
            Func<string, string> fetchSubPage = null,
            bool allowIframeRecurse = true)
        {
            if (string.IsNullOrWhiteSpace(html)) return null;

            string lowPageUrl = (pageUrl ?? "").ToLowerInvariant();
            if (platform == SocialPlatform.YouTube ||
                lowPageUrl.IndexOf("youtube.com/", StringComparison.Ordinal) >= 0 ||
                lowPageUrl.IndexOf("youtu.be/", StringComparison.Ordinal) >= 0 ||
                lowPageUrl.IndexOf("music.youtube.com/", StringComparison.Ordinal) >= 0)
            {
                return null;
            }

            // 0a. Spotify Track parsing (Official 1:1 Cover Art + Artist - Title audio resolution)
            if ((pageUrl ?? "").IndexOf("open.spotify.com/track/", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                string spTitle = WebUtility.HtmlDecode(ExtractHtmlMeta(html, "og:title") ?? ExtractHtmlMeta(html, "twitter:title") ?? "Spotify Track").Trim();
                string spDesc = WebUtility.HtmlDecode(ExtractHtmlMeta(html, "og:description") ?? "").Trim();
                string spArtist = WebUtility.HtmlDecode(ExtractHtmlMeta(html, "music:musician_description") ?? "").Trim();
                if (string.IsNullOrEmpty(spArtist) && spDesc.Contains("·"))
                {
                    spArtist = spDesc.Split('·')[0].Trim();
                }
                if (string.IsNullOrEmpty(spArtist)) spArtist = "Spotify";
                string spThumb = ExtractHtmlMeta(html, "og:image") ?? ExtractHtmlMeta(html, "twitter:image");
                long spDur = 0;
                string durMeta = ExtractHtmlMeta(html, "music:duration");
                if (!string.IsNullOrEmpty(durMeta)) long.TryParse(durMeta, out spDur);
                string fullSpTitle = (spArtist != "Spotify" && spTitle.IndexOf(spArtist, StringComparison.OrdinalIgnoreCase) < 0)
                    ? (spArtist + " - " + spTitle)
                    : spTitle;
                return new MediaMetadata
                {
                    Url = "ytsearch1:" + fullSpTitle + " audio",
                    RawInputUrl = rawUrl ?? pageUrl,
                    Platform = SocialPlatform.YouTube,
                    Title = fullSpTitle,
                    Uploader = spArtist,
                    Thumbnail = !string.IsNullOrWhiteSpace(spThumb) ? UnescapeJsonUrl(spThumb) : null,
                    DurationSec = spDur,
                    IsPlaylist = false,
                    IsAudioCentric = true,
                    VideoHeights = new List<int> { 1080 }
                };
            }

            // 0. Bandcamp multi-track Album / Playlist parsing
            if ((pageUrl ?? "").IndexOf("bandcamp.com", StringComparison.OrdinalIgnoreCase) >= 0 &&
                (pageUrl ?? "").IndexOf("/album/", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                string decodedBc = WebUtility.HtmlDecode(html);
                var bcEntries = new List<PlaylistEntryItem>();
                string bcThumb = ExtractHtmlMeta(html, "og:image");
                string bcAlbumTitle = WebUtility.HtmlDecode(ExtractHtmlMeta(html, "og:title") ?? "Bandcamp Album");
                var trackMatches = Regex.Matches(
                    decodedBc,
                    @"\{[^{}]*?""title""\s*:\s*""([^""]+)""[^{}]*?""file""\s*:\s*\{\s*""[^""]+""\s*:\s*""(https?:[^""]+)""\s*\}[^{}]*?\}|\{[^{}]*?""file""\s*:\s*\{\s*""[^""]+""\s*:\s*""(https?:[^""]+)""\s*\}[^{}]*?""title""\s*:\s*""([^""]+)""[^{}]*?\}",
                    RegexOptions.IgnoreCase);
                int idx = 0;
                foreach (Match tm in trackMatches)
                {
                    idx++;
                    string rawTrackTitle = !string.IsNullOrEmpty(tm.Groups[1].Value) ? tm.Groups[1].Value : tm.Groups[4].Value;
                    string rawMp3 = !string.IsNullOrEmpty(tm.Groups[2].Value) ? tm.Groups[2].Value : tm.Groups[3].Value;
                    string mp3Url = UnescapeJsonUrl(rawMp3);
                    if (!mp3Url.StartsWith("http", StringComparison.OrdinalIgnoreCase)) continue;
                    long dur = 0;
                    var dm = Regex.Match(tm.Value, @"""duration""\s*:\s*(\d+)");
                    if (dm.Success) long.TryParse(dm.Groups[1].Value, out dur);
                    var linkM = Regex.Match(tm.Value, @"""title_link""\s*:\s*""([^""]+)""");
                    string trackUrl = linkM.Success ? (ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(linkM.Groups[1].Value)) ?? mp3Url) : mp3Url;
                    bcEntries.Add(new PlaylistEntryItem
                    {
                        Id = idx.ToString(),
                        Title = WebUtility.HtmlDecode(UnescapeJsonUrl(rawTrackTitle)),
                        Url = trackUrl,
                        DurationSec = dur,
                        Uploader = "Bandcamp",
                        Thumbnail = !string.IsNullOrWhiteSpace(bcThumb) ? UnescapeJsonUrl(bcThumb) : null
                    });
                }
                if (bcEntries.Count >= 2)
                {
                    return new MediaMetadata
                    {
                        Url = pageUrl,
                        RawInputUrl = rawUrl ?? pageUrl,
                        Platform = platform,
                        Title = bcAlbumTitle,
                        Uploader = "Bandcamp",
                        Thumbnail = !string.IsNullOrWhiteSpace(bcThumb) ? UnescapeJsonUrl(bcThumb) : null,
                        IsPlaylist = true,
                        IsAudioCentric = true,
                        Entries = bcEntries
                    };
                }
            }

            var qualityMap = new Dictionary<int, string>();

            // 1. Generic HTML5 player setters & stream_data / KVS quality objects
            var pHigh = Regex.Match(html, @"setVideoUrlHigh\(\s*['""]([^'""]+)['""]\s*\)");
            var pLow = Regex.Match(html, @"setVideoUrlLow\(\s*['""]([^'""]+)['""]\s*\)");
            var pHls = Regex.Match(html, @"setVideoHLS\(\s*['""]([^'""]+)['""]\s*\)");
            if (pHigh.Success) qualityMap[720] = UnescapeJsonUrl(pHigh.Groups[1].Value);
            if (pLow.Success) qualityMap[360] = UnescapeJsonUrl(pLow.Groups[1].Value);
            if (pHls.Success && !qualityMap.ContainsKey(1080)) qualityMap[1080] = UnescapeJsonUrl(pHls.Groups[1].Value);

            int[] stdHeights = new int[] { 2160, 1440, 1080, 720, 480, 360, 240 };
            foreach (int h in stdHeights)
            {
                var arrM = Regex.Match(html, string.Format(@"['""](?:m3u8_)?{0}p?['""]\s*:\s*\[\s*['""](https?:[^'""]+)['""]", h), RegexOptions.IgnoreCase);
                if (arrM.Success && !qualityMap.ContainsKey(h)) qualityMap[h] = UnescapeJsonUrl(arrM.Groups[1].Value);
                var mp4M = Regex.Match(html, string.Format(@"""{0}p""\s*:\s*""(https?:[^""]+\.mp4[^""]*)""", h), RegexOptions.IgnoreCase);
                if (mp4M.Success && !qualityMap.ContainsKey(h)) qualityMap[h] = UnescapeJsonUrl(mp4M.Groups[1].Value);
                var beegM = Regex.Match(html, string.Format(@"""fl_cdn_{0}""\s*:\s*""([^""]+)""", h), RegexOptions.IgnoreCase);
                if (beegM.Success && !qualityMap.ContainsKey(h))
                {
                    string bp = UnescapeJsonUrl(beegM.Groups[1].Value).TrimStart('/');
                    qualityMap[h] = bp.StartsWith("http", StringComparison.OrdinalIgnoreCase) ? bp : ("https://video.beeg.com/" + bp);
                }
            }
            var sb4k = Regex.Match(html, @"['""]4k['""]\s*:\s*\[\s*['""](https?:[^'""]+)['""]", RegexOptions.IgnoreCase);
            if (sb4k.Success && !qualityMap.ContainsKey(2160)) qualityMap[2160] = UnescapeJsonUrl(sb4k.Groups[1].Value);

            // 1a. Eporner 4K-240p XHR + /dload/ links
            if ((pageUrl ?? "").IndexOf("eporner.", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                var epVid = Regex.Match(html, @"(?:EP\.video\.player\.)?\bvid\s*[:=]\s*['""]([A-Za-z0-9]{6,20})['""]");
                var epHash = Regex.Match(html, @"(?:EP\.video\.player\.)?\bhash\s*[:=]\s*['""]([0-9a-fA-F]{32})['""]");
                if (epVid.Success && epHash.Success && fetchSubPage != null)
                {
                    string b36 = EpornerHashToBase36(epHash.Groups[1].Value);
                    if (!string.IsNullOrEmpty(b36))
                    {
                        string host = "www.eporner.com";
                        try { host = new Uri(pageUrl).Host; } catch { }
                        string xhrUrl = string.Format("https://{0}/xhr/video/{1}?hash={2}&domain={0}&fallback=false&embed=false&supportedFormats=mp4,dash", host, epVid.Groups[1].Value, b36);
                        string xhrJson = fetchSubPage(xhrUrl);
                        if (!string.IsNullOrEmpty(xhrJson))
                        {
                            foreach (Match em in Regex.Matches(xhrJson, @"""(\d{3,4})p[^""]*""\s*:\s*\{[^{}]*""src""\s*:\s*""(https?:[^""]+)""", RegexOptions.IgnoreCase))
                            {
                                int eh;
                                if (int.TryParse(em.Groups[1].Value, out eh) && !qualityMap.ContainsKey(eh))
                                    qualityMap[eh] = UnescapeJsonUrl(em.Groups[2].Value);
                            }
                        }
                    }
                }
                foreach (Match dm in Regex.Matches(html, @"href\s*=\s*['""]([^'""]*/dload/[^'""]+)['""]", RegexOptions.IgnoreCase))
                {
                    string dlUrl = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(dm.Groups[1].Value));
                    if (!string.IsNullOrEmpty(dlUrl))
                    {
                        var hm = Regex.Match(dlUrl, @"(2160|1440|1080|720|480|360|240)p?", RegexOptions.IgnoreCase);
                        int dh = hm.Success ? int.Parse(hm.Groups[1].Value) : 720;
                        if (!qualityMap.ContainsKey(dh)) qualityMap[dh] = dlUrl;
                    }
                }
            }

            // 1b. Generic balanced mediaDefinitions JSON array (MP4 & HLS master playlists)
            string mdJson = ExtractBalancedJsonArrayAfterKey(html, "mediaDefinitions");
            if (!string.IsNullOrEmpty(mdJson))
            {
                try
                {
                    var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                    var mdArr = ser.Deserialize<System.Collections.ArrayList>(mdJson);
                    if (mdArr != null)
                    {
                        foreach (var itemObj in mdArr)
                        {
                            var md = itemObj as Dictionary<string, object>;
                            if (md == null) continue;
                            string fmt = md.ContainsKey("format") && md["format"] != null ? md["format"].ToString().ToLowerInvariant() : "";
                            string vUrl = md.ContainsKey("videoUrl") && md["videoUrl"] != null ? md["videoUrl"].ToString() : "";
                            if (string.IsNullOrEmpty(vUrl)) continue;
                            int qHeight = 0;
                            int qMaxArr = 0;
                            if (md.ContainsKey("quality") && md["quality"] != null)
                            {
                                var qArr = md["quality"] as System.Collections.ArrayList;
                                if (qArr != null)
                                {
                                    foreach (var qElem in qArr)
                                    {
                                        if (qElem == null) continue;
                                        int qv;
                                        if (int.TryParse(Regex.Replace(qElem.ToString(), @"\D", ""), out qv) && qv > qMaxArr)
                                            qMaxArr = qv;
                                    }
                                }
                                else
                                {
                                    var qDigits = Regex.Match(md["quality"].ToString(), @"\d{3,4}");
                                    if (qDigits.Success) int.TryParse(qDigits.Value, out qHeight);
                                }
                            }
                            if (fmt == "mp4" && (vUrl.Contains("/media/mp4") || vUrl.Contains("get_media")) && fetchSubPage != null)
                            {
                                string resolvedEp = ResolveRelativeWebUrl(pageUrl, vUrl);
                                string subJson = !string.IsNullOrEmpty(resolvedEp) ? fetchSubPage(resolvedEp) : null;
                                if (!string.IsNullOrEmpty(subJson) && subJson.TrimStart().StartsWith("["))
                                {
                                    var subArr = ser.Deserialize<System.Collections.ArrayList>(subJson);
                                    if (subArr != null)
                                    {
                                        foreach (var subItem in subArr)
                                        {
                                            var sd = subItem as Dictionary<string, object>;
                                            if (sd == null || !sd.ContainsKey("videoUrl") || sd["videoUrl"] == null) continue;
                                            string direct = sd["videoUrl"].ToString();
                                            int sh = 720;
                                            if (sd.ContainsKey("height") && sd["height"] != null) int.TryParse(sd["height"].ToString(), out sh);
                                            else if (sd.ContainsKey("quality") && sd["quality"] != null) int.TryParse(Regex.Replace(sd["quality"].ToString(), @"\D", ""), out sh);
                                            if (direct.StartsWith("http", StringComparison.OrdinalIgnoreCase) && sh >= 144)
                                                qualityMap[sh] = direct;
                                        }
                                    }
                                }
                            }
                            else if (fmt == "hls")
                            {
                                string fullHls = ResolveRelativeWebUrl(pageUrl, vUrl);
                                if (!string.IsNullOrEmpty(fullHls))
                                {
                                    if (qHeight >= 144)
                                    {
                                        if (!qualityMap.ContainsKey(qHeight)) qualityMap[qHeight] = fullHls;
                                    }
                                    else
                                    {
                                        bool parsedMaster = false;
                                        if (fetchSubPage != null)
                                        {
                                            string m3u8Txt = fetchSubPage(fullHls);
                                            if (!string.IsNullOrEmpty(m3u8Txt) && m3u8Txt.IndexOf("#EXT-X-STREAM-INF", StringComparison.OrdinalIgnoreCase) >= 0)
                                            {
                                                string[] mLines = m3u8Txt.Split(new char[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries);
                                                int pendingH = 0;
                                                foreach (string rawL in mLines)
                                                {
                                                    string ln = rawL.Trim();
                                                    if (ln.StartsWith("#EXT-X-STREAM-INF", StringComparison.OrdinalIgnoreCase))
                                                    {
                                                        var rm = Regex.Match(ln, @"RESOLUTION\s*=\s*(\d+)x(\d+)", RegexOptions.IgnoreCase);
                                                        if (rm.Success)
                                                        {
                                                            int rw = int.Parse(rm.Groups[1].Value);
                                                            int rh = int.Parse(rm.Groups[2].Value);
                                                            pendingH = Math.Min(rw, rh);
                                                        }
                                                    }
                                                    else if (!ln.StartsWith("#"))
                                                    {
                                                        string subVariant = ResolveRelativeWebUrl(fullHls, ln);
                                                        int vh = pendingH >= 144 ? pendingH : 720;
                                                        if (!string.IsNullOrEmpty(subVariant) && !qualityMap.ContainsKey(vh))
                                                        {
                                                            qualityMap[vh] = subVariant;
                                                            parsedMaster = true;
                                                        }
                                                        pendingH = 0;
                                                    }
                                                }
                                            }
                                        }
                                        if (!parsedMaster)
                                        {
                                            int fh = qMaxArr >= 144 ? qMaxArr : 1080;
                                            if (!qualityMap.ContainsKey(fh)) qualityMap[fh] = fullHls;
                                        }
                                    }
                                }
                            }
                            else if (qHeight >= 144 && vUrl.StartsWith("http", StringComparison.OrdinalIgnoreCase) && !qualityMap.ContainsKey(qHeight))
                            {
                                qualityMap[qHeight] = vUrl;
                            }
                        }
                    }
                }
                catch { }
            }

            // 1c. HLS master playlist (H.264 ahead of AV1) & KVS player variables (function/0/ stripping)
            string slashCleanHtml = html.Replace(@"\/", "/");
            var xhHls = Regex.Match(slashCleanHtml, @"""h264""\s*:\s*\{[^}]*""url""\s*:\s*""([^""]+\.m3u8[^""]*)""", RegexOptions.IgnoreCase);
            if (!xhHls.Success)
            {
                xhHls = Regex.Match(slashCleanHtml, @"https?://[^\s""'<>\\]+_TPL_\.[a-z0-9]+\.mp4\.m3u8[^\s""'<>\\]*", RegexOptions.IgnoreCase);
            }
            if (xhHls.Success && !qualityMap.ContainsKey(1080))
            {
                string rawXh = xhHls.Groups.Count > 1 && !string.IsNullOrEmpty(xhHls.Groups[1].Value) ? xhHls.Groups[1].Value : xhHls.Value;
                string resolvedXh = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(rawXh));
                if (!string.IsNullOrEmpty(resolvedXh)) qualityMap[1080] = resolvedXh;
            }

            Tuple<string, int>[] kvsKeys = new Tuple<string, int>[]
            {
                Tuple.Create("video_alt_url3", 2160),
                Tuple.Create("video_alt_url2", 1080),
                Tuple.Create("video_alt_url", 720),
                Tuple.Create("video_url", 480)
            };
            foreach (var kv in kvsKeys)
            {
                var km = Regex.Match(html, @"\b" + kv.Item1 + @"\s*:\s*['""]([^'""]+)['""]", RegexOptions.IgnoreCase);
                if (!km.Success) continue;
                string rawKvs = UnescapeJsonUrl(km.Groups[1].Value);
                if (rawKvs.StartsWith("function/0/", StringComparison.OrdinalIgnoreCase))
                    rawKvs = rawKvs.Substring("function/0/".Length);
                string resolvedKvs = ResolveRelativeWebUrl(pageUrl, rawKvs);
                if (!string.IsNullOrEmpty(resolvedKvs) && !qualityMap.ContainsKey(kv.Item2))
                    qualityMap[kv.Item2] = resolvedKvs;
            }

            // 2. JSON-LD VideoObject + JS player quality objects (including protocol-relative //cdn...)
            string ldTitle = null;
            string ldThumb = null;
            long ldDurationSec = 0;
            foreach (Match ldm in Regex.Matches(html, @"<script[^>]+type\s*=\s*['""]application/ld\+json['""][^>]*>([\s\S]*?)</script>", RegexOptions.IgnoreCase))
            {
                string block = ldm.Groups[1].Value;
                if (block.IndexOf("VideoObject", StringComparison.OrdinalIgnoreCase) < 0 && block.IndexOf("contentUrl", StringComparison.OrdinalIgnoreCase) < 0) continue;
                var cu = Regex.Match(block, @"""contentUrl""\s*:\s*""((?:https?:)?//[^""]+)""", RegexOptions.IgnoreCase);
                if (cu.Success)
                {
                    string cUrl = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(cu.Groups[1].Value));
                    if (!string.IsNullOrEmpty(cUrl) && !IsNonMediaAssetUrl(cUrl) && !qualityMap.ContainsKey(1080)) qualityMap[1080] = cUrl;
                }
                if (ldTitle == null)
                {
                    var nm = Regex.Match(block, @"""name""\s*:\s*""([^""]+)""");
                    if (nm.Success) ldTitle = UnescapeJsonUrl(nm.Groups[1].Value);
                }
                if (ldThumb == null)
                {
                    var tm = Regex.Match(block, @"""thumbnailUrl""\s*:\s*""(https?:[^""]+)""");
                    if (tm.Success) ldThumb = UnescapeJsonUrl(tm.Groups[1].Value);
                }
                if (ldDurationSec == 0)
                {
                    var durM = Regex.Match(block, @"""duration""\s*:\s*""(PT[^""]+)""", RegexOptions.IgnoreCase);
                    if (durM.Success) ldDurationSec = ParseIso8601DurationSec(durM.Groups[1].Value);
                }
            }

            foreach (Match jm in Regex.Matches(html, @"['""](?:file|src|url|videoUrl|mp4)['""]\s*:\s*['""]((?:https?:)?//[^'""]+)['""][^}]{0,140}?['""](?:label|quality|res|height|size)['""]\s*:\s*['""]?(\d{3,4})p?['""]?", RegexOptions.IgnoreCase))
            {
                string ju = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(jm.Groups[1].Value));
                int jh;
                if (!string.IsNullOrEmpty(ju) && !IsNonMediaAssetUrl(ju) && int.TryParse(jm.Groups[2].Value, out jh) && jh >= 144 && !qualityMap.ContainsKey(jh))
                    qualityMap[jh] = ju;
            }

            // 3. HTML5 <source src="..." res="1080"> and <video src="..."> and <audio src="...">
            string extractedAudioUrl = null;
            foreach (Match sm in Regex.Matches(html, @"<source\b[^>]*>", RegexOptions.IgnoreCase))
            {
                string tag = sm.Value;
                var srcM = Regex.Match(tag, @"\bsrc\s*=\s*['""]([^'""]+)['""]", RegexOptions.IgnoreCase);
                if (!srcM.Success) continue;
                string resolved = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(srcM.Groups[1].Value));
                if (string.IsNullOrEmpty(resolved) || IsNonMediaAssetUrl(resolved)) continue;
                if (IsAudioCentricUrl(resolved) || tag.IndexOf("audio/", StringComparison.OrdinalIgnoreCase) >= 0)
                {
                    if (extractedAudioUrl == null) extractedAudioUrl = resolved;
                    continue;
                }
                var resM = Regex.Match(tag, @"\b(?:res|data-res|label|title|size)\s*=\s*['""]?(\d{3,4})p?['""]?", RegexOptions.IgnoreCase);
                int h = 720;
                if (resM.Success) int.TryParse(resM.Groups[1].Value, out h);
                if (!qualityMap.ContainsKey(h)) qualityMap[h] = resolved;
            }

            var audioTagMatch = Regex.Match(html, @"<audio\b[^>]*\bsrc\s*=\s*['""]([^'""]+)['""]", RegexOptions.IgnoreCase);
            if (audioTagMatch.Success && extractedAudioUrl == null)
            {
                string candAudio = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(audioTagMatch.Groups[1].Value));
                if (!IsNonMediaAssetUrl(candAudio)) extractedAudioUrl = candAudio;
            }
            if (extractedAudioUrl == null)
            {
                string decodedHtml = WebUtility.HtmlDecode(html);
                string[] audioPatterns = new string[]
                {
                    @"property=['""]og:audio:secure_url['""]\s+content=['""](https?:[^'""]+)['""]",
                    @"property=['""]og:audio['""]\s+content=['""](https?:[^'""]+)['""]",
                    @"""mp3-128""\s*:\s*""(https?:[^""]+)""",
                    @"""audioUrl""\s*:\s*""(https?:[^""]+)""",
                    @"""audio_url""\s*:\s*""(https?:[^""]+)""",
                    @"""mp3Url""\s*:\s*""(https?:[^""]+)"""
                };
                foreach (string ap in audioPatterns)
                {
                    var am = Regex.Match(decodedHtml, ap, RegexOptions.IgnoreCase);
                    if (am.Success)
                    {
                        extractedAudioUrl = UnescapeJsonUrl(am.Groups[1].Value);
                        break;
                    }
                }
            }
            if (extractedAudioUrl == null)
            {
                var rawAudioM = Regex.Match(html, @"https?:(?:\\?/\\?/)[^\s""'<>\\]+\.(?:mp3|m4a|flac|wav|opus|ogg|aac)(?:\?[^\s""'<>\\]*)?", RegexOptions.IgnoreCase);
                if (rawAudioM.Success) extractedAudioUrl = UnescapeJsonUrl(rawAudioM.Value);
            }

            foreach (Match vm in Regex.Matches(html, @"<video\b[^>]*\bsrc\s*=\s*['""]([^'""]+)['""]", RegexOptions.IgnoreCase))
            {
                string resolved = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(vm.Groups[1].Value));
                if (!string.IsNullOrEmpty(resolved) && !IsNonMediaAssetUrl(resolved) && !qualityMap.ContainsKey(1080))
                {
                    qualityMap[1080] = resolved;
                }
            }

            // 4. Common JSON / OpenGraph / Schema.org VideoObject patterns
            string[] patterns = new string[]
            {
                @"""playAddr""\s*:\s*""([^""]+)""",
                @"""downloadAddr""\s*:\s*""([^""]+)""",
                @"__fileurl\s*=\s*['""](https?:[^'""]+)['""]",
                @"""videoUrl""\s*:\s*""(https?:[^""]+\.(?:mp4|m3u8)[^""]*)""",
                @"""video_url""\s*:\s*""(https?:[^""]+)""",
                @"""contentUrl""\s*:\s*""(https?:[^""]+)""",
                @"property=['""]og:video:secure_url['""]\s+content=['""](https?:[^'""]+)['""]",
                @"property=['""]og:video['""]\s+content=['""](https?:[^'""]+)['""]"
            };
            foreach (string pat in patterns)
            {
                var pm = Regex.Match(html, pat, RegexOptions.IgnoreCase);
                if (pm.Success)
                {
                    string u = UnescapeJsonUrl(pm.Groups[1].Value);
                    if (u.StartsWith("http", StringComparison.OrdinalIgnoreCase) && !IsNonMediaAssetUrl(u) && !qualityMap.ContainsKey(1080))
                    {
                        qualityMap[1080] = u;
                        break;
                    }
                }
            }

            // 5. Raw .mp4 / .m3u8 URLs in scripts (including protocol-relative //cdn...)
            if (qualityMap.Count == 0)
            {
                foreach (Match rm in Regex.Matches(html, @"(?:https?:)?(?:\\?/\\?/)[^\s""'<>\\]+\.(?:mp4|m3u8)(?:\?[^\s""'<>\\]*)?", RegexOptions.IgnoreCase))
                {
                    string u = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(rm.Value));
                    if (string.IsNullOrEmpty(u) || IsNonMediaAssetUrl(u)) continue;
                    string low = u.ToLowerInvariant();
                    if (low.Contains("preview") || low.Contains("thumb") || low.Contains("sprite") || low.Contains("banner") || low.Contains("trailer")) continue;
                    qualityMap[720] = u;
                    break;
                }
            }

            // 6. Embedded <iframe src="..." / data-src="..."> player fallback (1 level deep)
            if (qualityMap.Count == 0 && string.IsNullOrEmpty(extractedAudioUrl) && allowIframeRecurse && fetchSubPage != null)
            {
                int tried = 0;
                foreach (Match im in Regex.Matches(html, @"<iframe\b[^>]*\b(?:src|data-src)\s*=\s*['""]([^'""]+)['""]", RegexOptions.IgnoreCase))
                {
                    string iframeUrl = ResolveRelativeWebUrl(pageUrl, UnescapeJsonUrl(im.Groups[1].Value));
                    if (string.IsNullOrEmpty(iframeUrl)) continue;
                    string lowIf = iframeUrl.ToLowerInvariant();
                    if (lowIf.Contains("googletagmanager") || lowIf.Contains("doubleclick") || lowIf.Contains("exoclick") || lowIf.Contains("juicyads") || lowIf.Contains("/ads")) continue;
                    tried++;
                    if (tried > 4) break;
                    string iframeHtml = fetchSubPage(iframeUrl);
                    if (string.IsNullOrEmpty(iframeHtml)) continue;
                    var subMeta = ParseUniversalWebHtml(iframeUrl, rawUrl ?? pageUrl, platform, iframeHtml, fetchSubPage, false);
                    if (subMeta != null)
                    {
                        string parentTitle = ExtractHtmlMeta(html, "og:title") ?? ldTitle;
                        if (!string.IsNullOrWhiteSpace(parentTitle))
                            subMeta.Title = WebUtility.HtmlDecode(parentTitle.Trim());
                        subMeta.RawInputUrl = rawUrl ?? pageUrl;
                        if (ldDurationSec > 0 && subMeta.DurationSec == 0) subMeta.DurationSec = ldDurationSec;
                        return subMeta;
                    }
                }
            }

            if (qualityMap.Count == 0 && string.IsNullOrEmpty(extractedAudioUrl)) return null;

            var sortedHeights = qualityMap.Keys.OrderByDescending(k => k).ToList();
            string bestStreamUrl = sortedHeights.Count > 0 ? qualityMap[sortedHeights[0]] : extractedAudioUrl;
            if (string.IsNullOrWhiteSpace(bestStreamUrl) || IsNonMediaAssetUrl(bestStreamUrl)) return null;
            bool audioOnlyPage = sortedHeights.Count == 0 && !string.IsNullOrEmpty(extractedAudioUrl);

            string title = ExtractHtmlMeta(html, "og:title");
            if (string.IsNullOrWhiteSpace(title)) title = ExtractHtmlMeta(html, "twitter:title");
            if (string.IsNullOrWhiteSpace(title)) title = ldTitle;
            if (string.IsNullOrWhiteSpace(title))
            {
                var vt = Regex.Match(html, @"setVideoTitle\(\s*['""]([^'""]+)['""]\s*\)");
                if (vt.Success) title = vt.Groups[1].Value;
            }
            if (string.IsNullOrWhiteSpace(title))
            {
                var sf = Regex.Match(html, @"""sf_name""\s*:\s*""([^""]+)""");
                if (sf.Success) title = UnescapeJsonUrl(sf.Groups[1].Value);
            }
            if (string.IsNullOrWhiteSpace(title))
            {
                var tt = Regex.Match(html, @"<title[^>]*>([^<]+)</title>", RegexOptions.IgnoreCase);
                if (tt.Success) title = tt.Groups[1].Value;
            }
            if (string.IsNullOrWhiteSpace(title)) title = HostDisplayName(pageUrl) + " Video";
            title = WebUtility.HtmlDecode(Regex.Replace(title, @"\s+", " ").Trim());

            string thumb = ExtractHtmlMeta(html, "og:image") ?? ldThumb;
            if (string.IsNullOrWhiteSpace(thumb))
            {
                var thm = Regex.Match(html, @"setThumbUrl169\(\s*['""]([^'""]+)['""]\s*\)");
                if (thm.Success) thumb = thm.Groups[1].Value;
            }

            return new MediaMetadata
            {
                Url = bestStreamUrl,
                RawInputUrl = rawUrl ?? pageUrl,
                Platform = platform,
                Title = title,
                Uploader = HostDisplayName(pageUrl),
                Thumbnail = !string.IsNullOrWhiteSpace(thumb) ? UnescapeJsonUrl(thumb) : null,
                DurationSec = ldDurationSec,
                IsPlaylist = false,
                IsAudioCentric = audioOnlyPage || IsAudioCentricUrl(pageUrl),
                VideoHeights = sortedHeights,
                StreamByHeight = qualityMap
            };
        }

        private static string ExtractHtmlMeta(string html, string prop)
        {
            var m1 = Regex.Match(html, string.Format(@"<meta[^>]+(?:property|name)=['""]{0}['""][^>]+content=['""]([^'""]+)['""]", Regex.Escape(prop)), RegexOptions.IgnoreCase);
            if (m1.Success) return m1.Groups[1].Value;
            var m2 = Regex.Match(html, string.Format(@"<meta[^>]+content=['""]([^'""]+)['""][^>]+(?:property|name)=['""]{0}['""]", Regex.Escape(prop)), RegexOptions.IgnoreCase);
            return m2.Success ? m2.Groups[1].Value : null;
        }

        private static string UnescapeJsonUrl(string raw)
        {
            if (string.IsNullOrEmpty(raw)) return "";
            return raw.Replace(@"\/", "/")
                .Replace(@"\\/", "/")
                .Replace(@"\u0026", "&")
                .Replace(@"\u003d", "=")
                .Replace(@"\u003D", "=")
                .Replace("&amp;", "&")
                .Trim();
        }

        private static string ResolveRelativeWebUrl(string baseUrl, string candidate)
        {
            if (string.IsNullOrWhiteSpace(candidate)) return null;
            string c = candidate.Trim();
            if (c.StartsWith("blob:") || c.StartsWith("data:") || c.StartsWith("javascript:")) return null;
            if (c.StartsWith("http://", StringComparison.OrdinalIgnoreCase) || c.StartsWith("https://", StringComparison.OrdinalIgnoreCase)) return c;
            try
            {
                var baseUri = new Uri(baseUrl);
                return new Uri(baseUri, c).ToString();
            }
            catch
            {
                return null;
            }
        }

        private static string HostDisplayName(string url)
        {
            try
            {
                string host = new Uri(url).Host.ToLowerInvariant();
                if (host.StartsWith("www.")) host = host.Substring(4);
                if (host.StartsWith("m.")) host = host.Substring(2);
                string first = host.Split('.')[0];
                return first.Length > 0 ? char.ToUpperInvariant(first[0]) + first.Substring(1) : host;
            }
            catch
            {
                return "Web Video";
            }
        }

        private void UpdateJobUi(DownloadJob job, string status, float progress, string speed, string eta)
        {
            if (IsDisposed) return;
            BeginInvoke(new Action(() =>
            {
                job.Status = status;
                job.Progress = progress;
                job.Speed = speed;
                job.Eta = eta;

                foreach (ListViewItem item in lvQueue.Items)
                {
                    if (item.Tag == job)
                    {
                        item.SubItems[2].Text = status;
                        item.SubItems[3].Text = string.Format("{0:0.0}%", progress);
                        item.SubItems[4].Text = speed;
                        item.SubItems[5].Text = eta;
                        break;
                    }
                }

                pbActive.Value = Math.Max(0, Math.Min(100, (int)progress));
                lblActiveProgress.Text = string.Format("{0} — {1} ({2:0.0}%)", job.Title, status, progress);
            }));
        }

        private static void KillProcessTree(Process proc)
        {
            if (proc == null) return;
            try
            {
                if (!proc.HasExited)
                {
                    try
                    {
                        var psi = new ProcessStartInfo("taskkill", "/F /T /PID " + proc.Id)
                        {
                            CreateNoWindow = true,
                            UseShellExecute = false
                        };
                        using (var tk = Process.Start(psi))
                        {
                            if (tk != null) tk.WaitForExit(3000);
                        }
                    }
                    catch { }
                    if (!proc.HasExited) proc.Kill();
                }
            }
            catch { }
        }

        private void TogglePauseResumeSelectedQueueItem()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job == null || job.Finished) return;

            if (!job.Paused && !job.Canceled && !job.Failed && job.IsActive)
            {
                // Pause active/queued job while preserving .part file on disk
                job.Paused = true;
                KillProcessTree(job.RunningProcess);
                UpdateJobUi(job, I18n.T("status_paused"), job.Progress, "-", "-");
                SaveJobs();
            }
            else if (job.Paused || job.Canceled || job.Failed || !job.IsActive)
            {
                // Resume or retry from exact byte offset using yt-dlp --continue
                string activeSpec = GetActiveCookieSpec(false);
                if (!string.IsNullOrEmpty(activeSpec)) job.BrowserCookies = activeSpec;
                job.Paused = false;
                job.Canceled = false;
                job.Failed = false;
                UpdateJobUi(job, I18n.T("status_starting"), Math.Max(1f, job.Progress), "-", "-");
                SaveJobs();
                var t = RunDownloadJobAsync(job);
            }
        }

        private void CancelSelectedQueueItem()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job == null) return;
            job.Canceled = true;
            job.Paused = false;
            KillProcessTree(job.RunningProcess);
            UpdateJobUi(job, I18n.T("status_canceled"), 0f, "-", "-");
            SaveJobs();
        }

        private void ClearCompletedQueueItems()
        {
            jobs.RemoveAll(j => j.Finished || j.Canceled);
            if (lvQueue != null)
            {
                lvQueue.BeginUpdate();
                for (int i = lvQueue.Items.Count - 1; i >= 0; i--)
                {
                    var j = lvQueue.Items[i].Tag as DownloadJob;
                    if (j != null && (j.Finished || j.Canceled))
                    {
                        lvQueue.Items.RemoveAt(i);
                    }
                }
                lvQueue.EndUpdate();
            }
            SaveJobs();
        }

        private void RemoveSelectedQueueItem()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var lvi = lvQueue.SelectedItems[0];
            var job = lvi.Tag as DownloadJob;
            if (job != null)
            {
                job.Canceled = true;
                KillProcessTree(job.RunningProcess);
                jobs.Remove(job);
            }
            lvQueue.Items.Remove(lvi);
            SaveJobs();
        }

        private void MoveSelectedQueueItem(int delta)
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            int idx = lvQueue.SelectedItems[0].Index;
            int targetIdx = idx + delta;
            if (targetIdx < 0 || targetIdx >= lvQueue.Items.Count) return;

            var lvi = lvQueue.Items[idx];
            var job = lvi.Tag as DownloadJob;
            lvQueue.BeginUpdate();
            lvQueue.Items.RemoveAt(idx);
            lvQueue.Items.Insert(targetIdx, lvi);
            lvi.Selected = true;
            lvi.Focused = true;
            lvQueue.EndUpdate();

            if (job != null)
            {
                int jobIdx = jobs.IndexOf(job);
                int jobTarget = jobIdx + delta;
                if (jobIdx >= 0 && jobTarget >= 0 && jobTarget < jobs.Count)
                {
                    jobs.RemoveAt(jobIdx);
                    jobs.Insert(jobTarget, job);
                }
            }
            SaveJobs();
        }

        private void RetryAllFailedQueueItems()
        {
            string activeSpec = GetActiveCookieSpec(false);
            foreach (var job in jobs.Where(j => j.Failed || j.Canceled).ToList())
            {
                HealJobUrlIfCorrupted(job);
                if (!string.IsNullOrEmpty(activeSpec)) job.BrowserCookies = activeSpec;
                job.Finished = false;
                job.Paused = false;
                job.Canceled = false;
                job.Failed = false;
                UpdateJobUi(job, I18n.T("status_starting"), Math.Max(1f, job.Progress), "-", "-");
                var t = RunDownloadJobAsync(job);
            }
            SaveJobs();
        }

        internal DownloadJob SaveFailedLink(string url, string rawUrl, SocialPlatform platform, string title, string errorMsg)
        {
            string cleanUrl = NormalizeMediaUrl(!string.IsNullOrWhiteSpace(url) ? url : rawUrl);
            if (string.IsNullOrWhiteSpace(cleanUrl)) return null;

            string defaultTitle = !string.IsNullOrWhiteSpace(title)
                ? title
                : (platform.ToString() + " Video (" + (cleanUrl.Length > 48 ? cleanUrl.Substring(0, 48) + "..." : cleanUrl) + ")");

            string cookieBrowser = GetActiveCookieSpec(false);

            var existing = jobs.FirstOrDefault(j => string.Equals(j.Url, cleanUrl, StringComparison.OrdinalIgnoreCase) && !j.Finished);
            DownloadJob targetJob;
            if (existing != null)
            {
                existing.Failed = true;
                existing.Status = I18n.T("status_failed") + (errorMsg ?? "Link saved for retry");
                targetJob = existing;
                if (lvQueue != null)
                {
                    foreach (ListViewItem item in lvQueue.Items)
                    {
                        if (item.Tag == existing)
                        {
                            item.SubItems[2].Text = existing.Status;
                            break;
                        }
                    }
                }
            }
            else
            {
                targetJob = new DownloadJob
                {
                    Url = cleanUrl,
                    RawInputUrl = !string.IsNullOrWhiteSpace(rawUrl) ? rawUrl : cleanUrl,
                    Platform = platform,
                    Title = defaultTitle,
                    Uploader = "Saved Link",
                    IsAudio = rbAudio != null && rbAudio.Checked,
                    AudioFormat = (cmbAudioFormat != null && cmbAudioFormat.SelectedIndex == 1) ? "m4a" : "mp3",
                    VideoHeight = null,
                    OutputDir = DownloadFolder,
                    BrowserCookies = cookieBrowser,
                    Status = I18n.T("status_failed") + (errorMsg ?? "Link saved for retry"),
                    Failed = true
                };
                jobs.Insert(0, targetJob);
                if (lvQueue != null)
                {
                    var lvi = new ListViewItem(targetJob.Title) { Tag = targetJob };
                    lvi.SubItems.Add(targetJob.QualityLabel);
                    lvi.SubItems.Add(targetJob.Status);
                    lvi.SubItems.Add("0%");
                    lvi.SubItems.Add("-");
                    lvi.SubItems.Add("-");
                    lvQueue.Items.Insert(0, lvi);
                }
            }

            history.RemoveAll(h => h.Status == "FAILED" && string.Equals(h.Url, cleanUrl, StringComparison.OrdinalIgnoreCase));
            history.Insert(0, new HistoryRecord
            {
                Id = targetJob.Id,
                DateStr = DateTime.Now.ToString("yyyy-MM-dd HH:mm"),
                Title = targetJob.Title,
                Uploader = "Saved Link",
                Quality = "Failed • " + targetJob.QualityLabel,
                FilePath = "Failed: " + (errorMsg ?? "Link saved for retry"),
                Url = cleanUrl,
                SizeBytes = 0,
                Status = "FAILED"
            });

            SaveJobs();
            SaveHistory();
            RefreshHistoryListView();
            return targetJob;
        }

        internal DownloadJob EnqueueDirectFromUrl(string rawUrl, string customTitle = null)
        {
            string cleanUrl = NormalizeMediaUrl(rawUrl);
            if (string.IsNullOrWhiteSpace(cleanUrl)) return null;
            SocialPlatform platform = DetectPlatform(cleanUrl);
            string cookieBrowser = GetActiveCookieSpec(false);

            var existing = jobs.FirstOrDefault(j => string.Equals(j.Url, cleanUrl, StringComparison.OrdinalIgnoreCase) && !j.Finished);
            if (existing != null)
            {
                if (!string.IsNullOrWhiteSpace(cookieBrowser)) existing.BrowserCookies = cookieBrowser;
                if (!string.IsNullOrWhiteSpace(customTitle))
                {
                    existing.CustomTitle = customTitle.Trim();
                    existing.Title = customTitle.Trim();
                }
                existing.Paused = false;
                existing.Canceled = false;
                existing.Failed = false;
                UpdateJobUi(existing, I18n.T("status_starting"), Math.Max(1f, existing.Progress), "-", "-");
                SaveJobs();
                var tr = RunDownloadJobAsync(existing);
                if (tabBottom != null) tabBottom.SelectedIndex = 0;
                return existing;
            }

            string title = !string.IsNullOrWhiteSpace(customTitle)
                ? customTitle.Trim()
                : (platform.ToString() + " Video (" + (cleanUrl.Length > 45 ? cleanUrl.Substring(0, 45) + "..." : cleanUrl) + ")");

            var job = new DownloadJob
            {
                Url = cleanUrl,
                RawInputUrl = rawUrl,
                Platform = platform,
                Title = title,
                CustomTitle = !string.IsNullOrWhiteSpace(customTitle) ? customTitle.Trim() : null,
                Uploader = platform.ToString(),
                IsAudio = rbAudio != null && rbAudio.Checked,
                AudioFormat = (cmbAudioFormat != null && cmbAudioFormat.SelectedIndex == 1) ? "m4a" : "mp3",
                VideoHeight = null,
                OutputDir = DownloadFolder,
                BrowserCookies = cookieBrowser
            };

            jobs.Insert(0, job);
            if (lvQueue != null)
            {
                var lvi = new ListViewItem(job.Title) { Tag = job };
                lvi.SubItems.Add(job.QualityLabel);
                lvi.SubItems.Add(job.Status);
                lvi.SubItems.Add("0%");
                lvi.SubItems.Add("-");
                lvi.SubItems.Add("-");
                lvQueue.Items.Insert(0, lvi);
            }
            SaveJobs();
            if (tabBottom != null) tabBottom.SelectedIndex = 0;
            var t = RunDownloadJobAsync(job);
            return job;
        }

        private void RetryOrDownloadSelectedQueueItem()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job == null) return;

            HealJobUrlIfCorrupted(job);
            string activeSpec = GetActiveCookieSpec(false);
            if (!string.IsNullOrEmpty(activeSpec)) job.BrowserCookies = activeSpec;

            bool hasActiveCookiesTxt = !string.IsNullOrEmpty(activeSpec) && activeSpec.StartsWith("file:", StringComparison.OrdinalIgnoreCase);
            if (!hasActiveCookiesTxt && job.Failed && !string.IsNullOrEmpty(job.Status) &&
                (job.Status.IndexOf("Browser Required", StringComparison.OrdinalIgnoreCase) >= 0 ||
                 job.Status.IndexOf("PhantomJS", StringComparison.OrdinalIgnoreCase) >= 0))
            {
                OpenBuiltInBrowser(!string.IsNullOrWhiteSpace(job.RawInputUrl) ? job.RawInputUrl : job.Url);
                return;
            }

            job.Finished = false;
            job.Paused = false;
            job.Canceled = false;
            job.Failed = false;
            UpdateJobUi(job, I18n.T("status_starting"), Math.Max(1f, job.Progress), "-", "-");
            SaveJobs();
            var t = RunDownloadJobAsync(job);
        }

        private void LoadSelectedQueueLinkToHome()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job == null || string.IsNullOrWhiteSpace(job.Url)) return;
            txtUrl.Text = job.Url;
            var t = FetchMediaInfoAsync(false);
        }

        internal static string RenameFileOnDisk(string oldPath, string newTitle)
        {
            if (string.IsNullOrWhiteSpace(oldPath) || !File.Exists(oldPath)) return oldPath;
            string cleanBase = SanitizeFileName(newTitle);
            if (string.IsNullOrWhiteSpace(cleanBase)) return oldPath;

            string dir = Path.GetDirectoryName(oldPath) ?? "";
            string ext = Path.GetExtension(oldPath);
            string target = Path.Combine(dir, cleanBase + ext);
            if (string.Equals(oldPath, target, StringComparison.OrdinalIgnoreCase)) return oldPath;

            int n = 1;
            while (File.Exists(target))
            {
                target = Path.Combine(dir, string.Format("{0} ({1}){2}", cleanBase, n, ext));
                n++;
            }

            try
            {
                File.Move(oldPath, target);
                return target;
            }
            catch
            {
                return oldPath;
            }
        }

        private string PromptRenameDialog(string currentName)
        {
            using (Form dlg = new Form())
            {
                dlg.Text = I18n.T("dlg_rename_title");
                dlg.Size = new Size(480, 175);
                dlg.FormBorderStyle = FormBorderStyle.FixedDialog;
                dlg.StartPosition = FormStartPosition.CenterParent;
                dlg.MaximizeBox = false;
                dlg.MinimizeBox = false;
                dlg.BackColor = CardDark;
                dlg.ForeColor = TextPrimary;

                Label lbl = new Label
                {
                    Text = I18n.T("dlg_rename_prompt"),
                    Location = new Point(16, 16),
                    AutoSize = true,
                    ForeColor = TextPrimary,
                    Font = new Font("Segoe UI Semibold", 9.5f)
                };
                dlg.Controls.Add(lbl);

                TextBox txt = new TextBox
                {
                    Text = currentName ?? "",
                    Location = new Point(16, 44),
                    Width = 430,
                    BackColor = CardInput,
                    ForeColor = TextPrimary,
                    BorderStyle = BorderStyle.FixedSingle,
                    Font = new Font("Segoe UI", 10f)
                };
                dlg.Controls.Add(txt);

                Button btnOk = CreateStyledButton("OK", SuccessGreen, 95, 32);
                btnOk.Location = new Point(245, 88);
                btnOk.DialogResult = DialogResult.OK;
                dlg.Controls.Add(btnOk);

                Button btnCancel = CreateStyledButton("Cancel", Color.FromArgb(65, 68, 82), 95, 32);
                btnCancel.Location = new Point(350, 88);
                btnCancel.DialogResult = DialogResult.Cancel;
                dlg.Controls.Add(btnCancel);

                dlg.AcceptButton = btnOk;
                dlg.CancelButton = btnCancel;

                if (dlg.ShowDialog(this) == DialogResult.OK && !string.IsNullOrWhiteSpace(txt.Text))
                {
                    return txt.Text.Trim();
                }
                return null;
            }
        }

        private void RenameSelectedQueueItem()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var lvi = lvQueue.SelectedItems[0];
            var job = lvi.Tag as DownloadJob;
            if (job == null) return;

            string newName = PromptRenameDialog(job.Title);
            if (string.IsNullOrWhiteSpace(newName)) return;

            job.Title = newName;
            job.CustomTitle = newName;
            if (!string.IsNullOrEmpty(job.OutputFilePath) && File.Exists(job.OutputFilePath))
            {
                job.OutputFilePath = RenameFileOnDisk(job.OutputFilePath, newName);
            }
            lvi.Text = newName;

            foreach (var h in history)
            {
                if (h.Id == job.Id)
                {
                    h.Title = newName;
                    if (!string.IsNullOrEmpty(job.OutputFilePath)) h.FilePath = job.OutputFilePath;
                }
            }
            SaveJobs();
            SaveHistory();
            RefreshHistoryListView();
        }

        internal static string FindHeadlessChromiumBinary()
        {
            string pf86 = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86);
            string pf = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
            string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            string[] candidates = new string[]
            {
                Path.Combine(pf86, @"Microsoft\Edge\Application\msedge.exe"),
                Path.Combine(pf, @"Microsoft\Edge\Application\msedge.exe"),
                Path.Combine(pf, @"Google\Chrome\Application\chrome.exe"),
                Path.Combine(pf86, @"Google\Chrome\Application\chrome.exe"),
                Path.Combine(local, @"Google\Chrome\Application\chrome.exe"),
                Path.Combine(pf, @"BraveSoftware\Brave-Browser\Application\brave.exe")
            };
            foreach (string c in candidates)
            {
                if (!string.IsNullOrEmpty(c) && File.Exists(c)) return c;
            }
            return null;
        }

        internal static string TryDumpRenderedDomViaHeadlessBrowser(string pageUrl)
        {
            try
            {
                if (string.IsNullOrWhiteSpace(pageUrl) || !pageUrl.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                    return null;
                string browserExe = FindHeadlessChromiumBinary();
                if (string.IsNullOrEmpty(browserExe)) return null;

                string tempProfile = Path.Combine(Path.GetTempPath(), "weload_dom_" + Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(tempProfile);
                try
                {
                    var psi = new ProcessStartInfo
                    {
                        FileName = browserExe,
                        Arguments = string.Format(
                            "--headless=new --disable-gpu --no-first-run --no-default-browser-check --mute-audio --virtual-time-budget=4500 --user-data-dir=\"{0}\" --dump-dom \"{1}\"",
                            tempProfile, pageUrl),
                        UseShellExecute = false,
                        RedirectStandardOutput = true,
                        RedirectStandardError = true,
                        CreateNoWindow = true,
                        StandardOutputEncoding = Encoding.UTF8
                    };
                    using (var p = Process.Start(psi))
                    {
                        var sb = new StringBuilder();
                        p.OutputDataReceived += (s, e) => { if (e.Data != null) sb.AppendLine(e.Data); };
                        p.BeginOutputReadLine();
                        if (!p.WaitForExit(14000))
                        {
                            KillProcessTree(p);
                        }
                        string dom = sb.ToString();
                        return dom.Length > 128 ? dom : null;
                    }
                }
                finally
                {
                    Task.Run(() =>
                    {
                        Thread.Sleep(500);
                        try { Directory.Delete(tempProfile, true); } catch { }
                    });
                }
            }
            catch
            {
                return null;
            }
        }

        internal static string BuildDuckDuckGoSearchUrl(string query)
        {
            string q = (query ?? "").Trim();
            if (string.IsNullOrEmpty(q)) return "https://duckduckgo.com/";
            if (q.StartsWith("http://", StringComparison.OrdinalIgnoreCase) || q.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                return q;
            return "https://duckduckgo.com/?q=" + Uri.EscapeDataString(q);
        }

        private static void OpenUrlInBrowserSafe(string url)
        {
            try
            {
                if (!string.IsNullOrWhiteSpace(url) && url.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                {
                    Process.Start(new ProcessStartInfo(url) { UseShellExecute = true });
                }
            }
            catch { }
        }

        private static void OpenDuckDuckGoSearch(string rawInput)
        {
            OpenUrlInBrowserSafe(BuildDuckDuckGoSearchUrl(rawInput));
        }

        private void OpenSelectedQueueInBrowser()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job == null) return;
            string pageLink = !string.IsNullOrWhiteSpace(job.RawInputUrl) && job.RawInputUrl.StartsWith("http", StringComparison.OrdinalIgnoreCase)
                ? job.RawInputUrl
                : job.Url;
            OpenUrlInBrowserSafe(pageLink);
        }

        private void OpenSelectedHistoryInBrowser()
        {
            if (lvHistory.SelectedItems.Count == 0) return;
            var rec = lvHistory.SelectedItems[0].Tag as HistoryRecord;
            if (rec != null) OpenUrlInBrowserSafe(rec.Url);
        }

        private void CopySelectedQueueName()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job != null) CopyTextSafe(job.Title, I18n.T("msg_copied_name"));
        }

        private void CopySelectedQueueLink()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job != null) CopyTextSafe(job.Url, I18n.T("msg_copied_link"));
        }

        private void RedownloadSelectedHistoryItem()
        {
            if (lvHistory.SelectedItems.Count == 0) return;
            var rec = lvHistory.SelectedItems[0].Tag as HistoryRecord;
            if (rec == null || string.IsNullOrWhiteSpace(rec.Url)) return;

            EnqueueDirectFromUrl(rec.Url, rec.Title);
        }

        private void RenameSelectedHistoryItem()
        {
            if (lvHistory.SelectedItems.Count == 0) return;
            var rec = lvHistory.SelectedItems[0].Tag as HistoryRecord;
            if (rec == null) return;

            string newName = PromptRenameDialog(rec.Title);
            if (string.IsNullOrWhiteSpace(newName)) return;

            rec.Title = newName;
            if (!string.IsNullOrEmpty(rec.FilePath) && File.Exists(rec.FilePath))
            {
                rec.FilePath = RenameFileOnDisk(rec.FilePath, newName);
            }

            foreach (var job in jobs)
            {
                if (job.Id == rec.Id)
                {
                    job.Title = newName;
                    job.CustomTitle = newName;
                    if (!string.IsNullOrEmpty(rec.FilePath) && File.Exists(rec.FilePath))
                        job.OutputFilePath = rec.FilePath;
                }
            }
            foreach (ListViewItem item in lvQueue.Items)
            {
                var j = item.Tag as DownloadJob;
                if (j != null && j.Id == rec.Id) item.Text = newName;
            }

            SaveHistory();
            SaveJobs();
            RefreshHistoryListView();
        }

        private void CopySelectedHistoryName()
        {
            if (lvHistory.SelectedItems.Count == 0) return;
            var rec = lvHistory.SelectedItems[0].Tag as HistoryRecord;
            if (rec != null) CopyTextSafe(rec.Title, I18n.T("msg_copied_name"));
        }

        private void CopySelectedHistoryLink()
        {
            if (lvHistory.SelectedItems.Count == 0) return;
            var rec = lvHistory.SelectedItems[0].Tag as HistoryRecord;
            if (rec != null) CopyTextSafe(rec.Url, I18n.T("msg_copied_link"));
        }

        private void CopyTextSafe(string text, string statusToast)
        {
            if (string.IsNullOrEmpty(text)) return;
            try
            {
                Clipboard.SetText(text);
                if (lblActiveProgress != null && !string.IsNullOrEmpty(statusToast))
                {
                    lblActiveProgress.Text = statusToast + ": " + (text.Length > 55 ? text.Substring(0, 55) + "..." : text);
                }
            }
            catch { }
        }

        private void LoadSavedJobs()
        {
            try
            {
                if (File.Exists(SavedJobsFilePath))
                {
                    string json = File.ReadAllText(SavedJobsFilePath, Encoding.UTF8);
                    var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                    var loaded = ser.Deserialize<List<DownloadJob>>(json);
                    if (loaded != null)
                    {
                        jobs.Clear();
                        lvQueue.Items.Clear();
                        bool anyHealed = false;
                        foreach (var job in loaded)
                        {
                            if (HealJobUrlIfCorrupted(job)) anyHealed = true;
                            job.IsActive = false;
                            if (!job.Finished && !job.Failed && !job.Canceled)
                            {
                                job.Paused = true;
                                job.Status = I18n.T("status_paused");
                            }
                            jobs.Add(job);
                            var lvi = new ListViewItem(job.Title ?? "Saved Media") { Tag = job };
                            lvi.SubItems.Add(job.QualityLabel);
                            lvi.SubItems.Add(job.Status ?? I18n.T("status_paused"));
                            lvi.SubItems.Add(string.Format("{0:0.0}%", job.Progress));
                            lvi.SubItems.Add("-");
                            lvi.SubItems.Add("-");
                            lvQueue.Items.Add(lvi);
                        }
                        if (anyHealed) SaveJobs();
                    }
                }
            }
            catch { }
        }

        private void SaveJobs()
        {
            try
            {
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                string json = ser.Serialize(jobs.Take(100).ToList());
                File.WriteAllText(SavedJobsFilePath, json, Encoding.UTF8);
            }
            catch { }
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            try
            {
                if (fetchCts != null) fetchCts.Cancel();
                foreach (var job in jobs)
                {
                    if (!job.Finished && !job.Failed && !job.Canceled)
                    {
                        job.Paused = true;
                    }
                    KillProcessTree(job.RunningProcess);
                }
                SaveJobs();
                try
                {
                    if (activeBrowserForm != null && !activeBrowserForm.IsDisposed)
                    {
                        activeBrowserForm.Close();
                    }
                }
                catch { }
                foreach (string cf in ephemeralCookieFiles)
                {
                    try { if (File.Exists(cf)) File.Delete(cf); } catch { }
                }
            }
            catch { }
            base.OnFormClosing(e);
        }

        internal void RegisterEphemeralCookieFile(string path)
        {
            if (!string.IsNullOrWhiteSpace(path))
            {
                lock (ephemeralCookieFiles)
                {
                    ephemeralCookieFiles.Add(path);
                }
            }
        }

        internal void OpenBuiltInBrowser(string initialUrl)
        {
            SafeUiInvoke(() =>
            {
                try
                {
                    Program.EnsureWebView2NativeLoader();
                    string startUrl = string.IsNullOrWhiteSpace(initialUrl) ? "https://duckduckgo.com/" : initialUrl.Trim();
                    if (!startUrl.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
                        !startUrl.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                    {
                        startUrl = BuildDuckDuckGoSearchUrl(startUrl);
                    }
                    if (activeBrowserForm == null || activeBrowserForm.IsDisposed)
                    {
                        activeBrowserForm = new BuiltInBrowserForm(this, startUrl);
                        activeBrowserForm.Show(this);
                    }
                    else
                    {
                        if (activeBrowserForm.WindowState == FormWindowState.Minimized)
                            activeBrowserForm.WindowState = FormWindowState.Normal;
                        activeBrowserForm.BringToFront();
                        activeBrowserForm.Activate();
                        activeBrowserForm.NavigateToUrl(startUrl);
                    }
                }
                catch (Exception ex)
                {
                    MessageBox.Show("Could not launch Built-in Browser (WebView2): " + ex.Message, "Browser Error", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                }
            });
        }

        internal void ReceiveMediaFromBuiltInBrowser(MediaMetadata meta, bool autoStartDownload)
        {
            if (meta == null) return;
            SafeUiInvoke(() =>
            {
                // Remove any failed placeholder job for this exact page URL so queue stays clean
                if (!string.IsNullOrWhiteSpace(meta.RawInputUrl))
                {
                    var staleFailed = jobs.Where(j =>
                        j.Failed &&
                        (string.Equals(j.Url, meta.RawInputUrl, StringComparison.OrdinalIgnoreCase) ||
                         string.Equals(j.RawInputUrl, meta.RawInputUrl, StringComparison.OrdinalIgnoreCase))).ToList();
                    foreach (var sf in staleFailed)
                    {
                        jobs.Remove(sf);
                        foreach (ListViewItem lvi in lvQueue.Items)
                        {
                            if (lvi.Tag == sf) { lvQueue.Items.Remove(lvi); break; }
                        }
                    }
                }

                currentMedia = meta;
                DisplayMediaMetadata(meta);
                if (autoStartDownload)
                {
                    EnqueueCurrentMedia();
                }
                else
                {
                    if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
                    BringToFront();
                    Activate();
                }
            });
        }

        internal MediaMetadata RunYtDlpJsonWithCookieFile(string pageUrl, SocialPlatform platform, string cookieFilePath, string userAgent)
        {
            try
            {
                if (!File.Exists(YtDlpPath) || string.IsNullOrWhiteSpace(pageUrl)) return null;
                var parts = new List<string>
                {
                    "--dump-single-json",
                    "--flat-playlist",
                    "--no-playlist",
                    "--no-warnings",
                    "--no-check-certificates",
                    "--socket-timeout", "18"
                };
                string jsSpec = ResolveJsRuntimeSpec();
                if (!string.IsNullOrEmpty(jsSpec))
                {
                    parts.Add("--js-runtimes");
                    parts.Add(string.Format("\"{0}\"", jsSpec));
                }
                if (!string.IsNullOrWhiteSpace(cookieFilePath) && File.Exists(cookieFilePath))
                {
                    parts.Add("--cookies");
                    parts.Add(string.Format("\"{0}\"", cookieFilePath));
                }
                if (!string.IsNullOrWhiteSpace(userAgent))
                {
                    parts.Add("--user-agent");
                    parts.Add(string.Format("\"{0}\"", userAgent.Replace("\"", "")));
                }
                parts.Add("--referer");
                parts.Add(string.Format("\"{0}\"", pageUrl));
                parts.Add(string.Format("\"{0}\"", pageUrl));

                using (var cts = new CancellationTokenSource(22000))
                {
                    string jsonOut = RunCommandCaptureStdout(YtDlpPath, string.Join(" ", parts), cts.Token);
                    if (!string.IsNullOrWhiteSpace(jsonOut) && jsonOut.Contains("{"))
                    {
                        int idx = jsonOut.IndexOf('{');
                        var serializer = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                        var root = serializer.Deserialize<Dictionary<string, object>>(jsonOut.Substring(idx));
                        var meta = ParseMetadata(pageUrl, pageUrl, platform, root);
                        if (meta != null)
                        {
                            meta.CookieFilePath = cookieFilePath;
                            meta.CustomUserAgent = userAgent;
                            return meta;
                        }
                    }
                }
            }
            catch { }
            return null;
        }

        private void PlaySelectedQueueItem()
        {
            if (lvQueue.SelectedItems.Count == 0) return;
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job != null && !string.IsNullOrEmpty(job.OutputFilePath) && File.Exists(job.OutputFilePath))
            {
                Process.Start(new ProcessStartInfo(job.OutputFilePath) { UseShellExecute = true });
            }
        }

        private void OpenSelectedQueueFolder()
        {
            if (lvQueue.SelectedItems.Count == 0)
            {
                OpenFolder(DownloadFolder);
                return;
            }
            var job = lvQueue.SelectedItems[0].Tag as DownloadJob;
            if (job != null && !string.IsNullOrEmpty(job.OutputFilePath) && File.Exists(job.OutputFilePath))
            {
                Process.Start("explorer.exe", "/select,\"" + job.OutputFilePath + "\"");
            }
            else if (job != null && Directory.Exists(job.OutputDir))
            {
                OpenFolder(job.OutputDir);
            }
            else
            {
                OpenFolder(DownloadFolder);
            }
        }

        private void PlaySelectedHistoryItem()
        {
            if (lvHistory.SelectedItems.Count == 0) return;
            var rec = lvHistory.SelectedItems[0].Tag as HistoryRecord;
            if (rec != null && !string.IsNullOrEmpty(rec.FilePath) && File.Exists(rec.FilePath))
            {
                Process.Start(new ProcessStartInfo(rec.FilePath) { UseShellExecute = true });
            }
        }

        private void OpenSelectedHistoryFolder()
        {
            if (lvHistory.SelectedItems.Count == 0)
            {
                OpenFolder(DownloadFolder);
                return;
            }
            var rec = lvHistory.SelectedItems[0].Tag as HistoryRecord;
            if (rec != null && !string.IsNullOrEmpty(rec.FilePath) && File.Exists(rec.FilePath))
            {
                Process.Start("explorer.exe", "/select,\"" + rec.FilePath + "\"");
            }
            else
            {
                OpenFolder(DownloadFolder);
            }
        }

        private void OpenSponsorLink()
        {
            try
            {
                if (!string.IsNullOrWhiteSpace(adConfig.TargetUrl) && adConfig.TargetUrl.StartsWith("http"))
                {
                    Process.Start(new ProcessStartInfo(adConfig.TargetUrl) { UseShellExecute = true });
                }
            }
            catch { }
        }

        private void LoadAdConfig()
        {
            try
            {
                if (File.Exists(AdConfigFilePath))
                {
                    string json = File.ReadAllText(AdConfigFilePath, Encoding.UTF8);
                    var ser = new JavaScriptSerializer();
                    var loaded = ser.Deserialize<AdConfig>(json);
                    if (loaded != null) adConfig = loaded;
                }
            }
            catch { }
        }

        private void SaveAdConfig()
        {
            try
            {
                var ser = new JavaScriptSerializer();
                string json = ser.Serialize(adConfig);
                File.WriteAllText(AdConfigFilePath, json, Encoding.UTF8);
            }
            catch { }
        }

        private void LoadHistory()
        {
            try
            {
                if (File.Exists(HistoryFilePath))
                {
                    string json = File.ReadAllText(HistoryFilePath, Encoding.UTF8);
                    var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                    var loaded = ser.Deserialize<List<HistoryRecord>>(json);
                    if (loaded != null)
                    {
                        history.Clear();
                        history.AddRange(loaded);
                    }
                }
            }
            catch { }
            RefreshHistoryListView();
        }

        private void SaveHistory()
        {
            try
            {
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                string json = ser.Serialize(history);
                File.WriteAllText(HistoryFilePath, json, Encoding.UTF8);
            }
            catch { }
        }

        private void RefreshHistoryListView()
        {
            if (lvHistory == null) return;
            string q = ((txtHistorySearch != null ? txtHistorySearch.Text : "") ?? "").Trim().ToLowerInvariant();
            lvHistory.BeginUpdate();
            lvHistory.Items.Clear();
            foreach (var rec in history)
            {
                if (!string.IsNullOrEmpty(q))
                {
                    bool match = (rec.Title ?? "").ToLowerInvariant().Contains(q) ||
                                 (rec.Uploader ?? "").ToLowerInvariant().Contains(q);
                    if (!match) continue;
                }
                var lvi = new ListViewItem(rec.DateStr ?? "") { Tag = rec };
                lvi.SubItems.Add(rec.Title ?? "");
                lvi.SubItems.Add(rec.Uploader ?? "");
                lvi.SubItems.Add(rec.Quality ?? "");
                lvi.SubItems.Add(FormatBytes(rec.SizeBytes));
                lvi.SubItems.Add(rec.FilePath ?? "");
                lvHistory.Items.Add(lvi);
            }
            lvHistory.EndUpdate();
        }

        // Helpers
        private static void OpenFolder(string path)
        {
            try
            {
                Directory.CreateDirectory(path);
                Process.Start("explorer.exe", "\"" + path + "\"");
            }
            catch { }
        }

        private static string RunShortCommand(string exe, string args)
        {
            try
            {
                var psi = new ProcessStartInfo
                {
                    FileName = exe,
                    Arguments = args,
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    CreateNoWindow = true,
                    StandardOutputEncoding = Encoding.UTF8
                };
                using (var p = Process.Start(psi))
                {
                    string output = p.StandardOutput.ReadToEnd();
                    p.WaitForExit(15000);
                    return output;
                }
            }
            catch { return ""; }
        }

        private static string RunCommandCaptureStdout(string exe, string args, CancellationToken token)
        {
            var psi = new ProcessStartInfo
            {
                FileName = exe,
                Arguments = args,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true,
                StandardOutputEncoding = Encoding.UTF8,
                StandardErrorEncoding = Encoding.UTF8
            };
            using (var p = new Process { StartInfo = psi })
            {
                StringBuilder sbOut = new StringBuilder();
                StringBuilder sbErr = new StringBuilder();
                p.OutputDataReceived += (s, e) => { if (e.Data != null) sbOut.AppendLine(e.Data); };
                p.ErrorDataReceived += (s, e) => { if (e.Data != null) sbErr.AppendLine(e.Data); };
                p.Start();
                p.BeginOutputReadLine();
                p.BeginErrorReadLine();

                while (!p.WaitForExit(200))
                {
                    if (token.IsCancellationRequested)
                    {
                        KillProcessTree(p);
                        token.ThrowIfCancellationRequested();
                    }
                }
                string outStr = sbOut.ToString();
                if (p.ExitCode != 0 && !MainForm.IsValidYtDlpJsonOutput(outStr))
                {
                    string errText = sbErr.ToString().Trim();
                    if (string.IsNullOrEmpty(errText)) errText = outStr.Trim();
                    if (string.IsNullOrEmpty(errText)) errText = "Process exited with code " + p.ExitCode;
                    throw new Exception(errText);
                }
                return outStr;
            }
        }

        private static string GetStr(Dictionary<string, object> d, string key)
        {
            if (d != null && d.ContainsKey(key) && d[key] != null) return d[key].ToString();
            return null;
        }

        private static long GetLong(Dictionary<string, object> d, string key)
        {
            if (d == null || !d.ContainsKey(key) || d[key] == null) return 0;
            double v;
            if (double.TryParse(d[key].ToString(), System.Globalization.NumberStyles.Any, System.Globalization.CultureInfo.InvariantCulture, out v))
                return (long)v;
            return 0;
        }

        private static string ExtractLastThumbnail(Dictionary<string, object> d)
        {
            if (d == null || !d.ContainsKey("thumbnails")) return null;
            var arr = d["thumbnails"] as System.Collections.ArrayList;
            if (arr == null || arr.Count == 0) return null;
            var last = arr[arr.Count - 1] as Dictionary<string, object>;
            return GetStr(last, "url");
        }

        private static string FormatDuration(long sec)
        {
            if (sec <= 0) return "--:--";
            var ts = TimeSpan.FromSeconds(sec);
            return ts.TotalHours >= 1
                ? string.Format("{0}:{1:D2}:{2:D2}", (int)ts.TotalHours, ts.Minutes, ts.Seconds)
                : string.Format("{0:D2}:{1:D2}", ts.Minutes, ts.Seconds);
        }

        private static string FormatBytes(long bytes)
        {
            if (bytes <= 0) return "-";
            double mb = bytes / (1024.0 * 1024.0);
            if (mb >= 1024.0) return string.Format("{0:0.00} GB", mb / 1024.0);
            return string.Format("{0:0.1} MB", mb);
        }

        private static string SanitizeFileName(string name)
        {
            foreach (char c in Path.GetInvalidFileNameChars())
                name = name.Replace(c, '_');
            return name.Trim();
        }

        private static string FirstLine(string s)
        {
            if (string.IsNullOrWhiteSpace(s)) return "Unknown error";
            var lines = s.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries);
            string errLine = lines.LastOrDefault(l => l.Contains("ERROR:")) ?? lines.LastOrDefault() ?? s;
            return errLine.Replace("ERROR:", "").Trim();
        }
    }

    public class BuiltInBrowserForm : Form
    {
        private readonly MainForm ownerForm;
        private string pendingInitialUrl;
        private readonly string tempUserDataDir;

        private readonly Color BgDark = Color.FromArgb(15, 19, 30);
        private readonly Color BarDark = Color.FromArgb(24, 30, 46);
        private readonly Color InputDark = Color.FromArgb(34, 42, 62);
        private readonly Color AccentBlue = Color.FromArgb(37, 99, 235);
        private readonly Color AccentGreen = Color.FromArgb(22, 163, 106);
        private readonly Color TextPrimary = Color.FromArgb(245, 245, 250);
        private readonly Color TextMuted = Color.FromArgb(175, 180, 195);

        private Button btnBack;
        private Button btnForward;
        private Button btnReload;
        private Button btnHome;
        private TextBox txtAddress;
        private Button btnGo;
        private Button btnLoadQualities;
        private Button btnDownloadNow;
        private CheckBox chkKeepLogin;
        private Label lblStatus;
        private Panel pnlWebHost;
        private WebView2 webView;
        private System.Windows.Forms.Timer probeTimer;
        private readonly string keepLoginCfgPath;
        private bool keepLoginSession = false;

        private bool isWebViewReady = false;
        private bool isGrabbing = false;
        private readonly object sniffLock = new object();
        private readonly List<string> sniffedMediaUrls = new List<string>();

        private static readonly string[] AdBlockedHosts = new string[]
        {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "exoclick.com", "exosrv.com", "juicyads.com", "trafficjunky.net", "trafficjunky.com",
            "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "hilltopads.net",
            "clickadu.com", "tsyndicate.com", "realsrv.com", "tsyndicate.com"
        };

        public BuiltInBrowserForm(MainForm owner, string initialUrl)
        {
            ownerForm = owner;
            pendingInitialUrl = string.IsNullOrWhiteSpace(initialUrl) ? "https://duckduckgo.com/" : initialUrl.Trim();
            string dataDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "WeLoadWindows");
            Directory.CreateDirectory(dataDir);
            keepLoginCfgPath = Path.Combine(dataDir, "browser_keep_login.cfg");
            try
            {
                if (File.Exists(keepLoginCfgPath))
                    keepLoginSession = File.ReadAllText(keepLoginCfgPath, Encoding.UTF8).Trim() == "1";
            }
            catch { keepLoginSession = false; }

            tempUserDataDir = keepLoginSession
                ? Path.Combine(dataDir, "wv2_persistent")
                : Path.Combine(Path.GetTempPath(), "weload_wv2_fresh_" + Guid.NewGuid().ToString("N"));

            Text = keepLoginSession
                ? "WeLoad — Built-in Browser (Saved Login Session)"
                : "WeLoad — Built-in Browser (Fresh No-Cache Session)";
            Size = new Size(1180, 760);
            MinimumSize = new Size(820, 520);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = BgDark;
            ForeColor = TextPrimary;
            try { if (owner != null && owner.Icon != null) Icon = owner.Icon; } catch { }

            BuildBrowserUi();
            Load += async (s, e) => await InitializeWebViewAsync();
        }

        private Button MakeBarButton(string text, Color bg, int width, int height)
        {
            var b = new Button
            {
                Text = text,
                Size = new Size(width, height),
                BackColor = bg,
                ForeColor = Color.White,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe UI Semibold", 9f, FontStyle.Bold),
                Cursor = Cursors.Hand
            };
            b.FlatAppearance.BorderSize = 0;
            return b;
        }

        private void BuildBrowserUi()
        {
            Panel pnlTop = new Panel
            {
                Dock = DockStyle.Top,
                Height = 76,
                BackColor = BarDark,
                Padding = new Padding(10, 8, 10, 6)
            };

            btnBack = MakeBarButton("◀", Color.FromArgb(46, 52, 70), 36, 32);
            btnBack.Location = new Point(10, 8);
            btnBack.Click += (s, e) => { if (isWebViewReady && webView.CanGoBack) webView.GoBack(); };
            pnlTop.Controls.Add(btnBack);

            btnForward = MakeBarButton("▶", Color.FromArgb(46, 52, 70), 36, 32);
            btnForward.Location = new Point(50, 8);
            btnForward.Click += (s, e) => { if (isWebViewReady && webView.CanGoForward) webView.GoForward(); };
            pnlTop.Controls.Add(btnForward);

            btnReload = MakeBarButton("⟳", Color.FromArgb(46, 52, 70), 36, 32);
            btnReload.Location = new Point(90, 8);
            btnReload.Click += (s, e) => { if (isWebViewReady) webView.Reload(); };
            pnlTop.Controls.Add(btnReload);

            btnHome = MakeBarButton("🏠", Color.FromArgb(46, 52, 70), 36, 32);
            btnHome.Location = new Point(130, 8);
            btnHome.Click += (s, e) => NavigateToUrl("https://duckduckgo.com/");
            pnlTop.Controls.Add(btnHome);

            txtAddress = new TextBox
            {
                Location = new Point(174, 10),
                Size = new Size(580, 28),
                Font = new Font("Segoe UI", 10.5f),
                BackColor = InputDark,
                ForeColor = TextPrimary,
                BorderStyle = BorderStyle.FixedSingle,
                Text = pendingInitialUrl
            };
            txtAddress.KeyDown += (s, e) =>
            {
                if (e.KeyCode == Keys.Enter)
                {
                    e.SuppressKeyPress = true;
                    NavigateToUrl(txtAddress.Text);
                }
            };
            pnlTop.Controls.Add(txtAddress);

            btnGo = MakeBarButton("Go", Color.FromArgb(56, 64, 86), 48, 32);
            btnGo.Click += (s, e) => NavigateToUrl(txtAddress.Text);
            pnlTop.Controls.Add(btnGo);

            btnLoadQualities = MakeBarButton("🔍 Qualities", AccentBlue, 122, 32);
            btnLoadQualities.Click += async (s, e) => await GrabCurrentPageMediaAsync(false);
            pnlTop.Controls.Add(btnLoadQualities);

            btnDownloadNow = MakeBarButton("⬇ Download Video", AccentGreen, 162, 32);
            btnDownloadNow.Click += async (s, e) => await GrabCurrentPageMediaAsync(true);
            pnlTop.Controls.Add(btnDownloadNow);

            lblStatus = new Label
            {
                Location = new Point(12, 47),
                Size = new Size(980, 22),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
                Font = new Font("Segoe UI", 8.8f),
                ForeColor = TextMuted,
                AutoEllipsis = true,
                Text = keepLoginSession
                    ? "🔓 Saved Login Session — Open any video page and click '⬇ Download Video' or '🔍 Qualities'."
                    : "🔒 Fresh no-cache browser session — Open any video page and click '⬇ Download Video' or '🔍 Qualities'."
            };
            pnlTop.Controls.Add(lblStatus);

            chkKeepLogin = new CheckBox
            {
                Text = "🔒 Keep Login",
                Font = new Font("Segoe UI", 8.6f),
                ForeColor = TextMuted,
                AutoSize = true,
                Checked = keepLoginSession,
                Anchor = AnchorStyles.Top | AnchorStyles.Right,
                Location = new Point(1040, 46)
            };
            chkKeepLogin.CheckedChanged += (s, e) =>
            {
                keepLoginSession = chkKeepLogin.Checked;
                try { File.WriteAllText(keepLoginCfgPath, keepLoginSession ? "1" : "0", Encoding.UTF8); } catch { }
                Text = keepLoginSession
                    ? "WeLoad — Built-in Browser (Saved Login Session)"
                    : "WeLoad — Built-in Browser (Fresh No-Cache Session)";
                lblStatus.Text = keepLoginSession
                    ? "🔓 Saved Login enabled (applies on next Browser open) — Login stays saved for FB / IG / YT Music."
                    : "🔒 Fresh session enabled (applies on next Browser open) — Cache & cookies clear when closed.";
            };
            pnlTop.Controls.Add(chkKeepLogin);

            pnlTop.Resize += (s, e) =>
            {
                int right = pnlTop.ClientSize.Width - 10;
                btnDownloadNow.Location = new Point(right - btnDownloadNow.Width, 8);
                right = btnDownloadNow.Left - 6;
                btnLoadQualities.Location = new Point(right - btnLoadQualities.Width, 8);
                right = btnLoadQualities.Left - 6;
                btnGo.Location = new Point(right - btnGo.Width, 8);
                right = btnGo.Left - 6;
                txtAddress.Width = Math.Max(160, right - txtAddress.Left);
                if (chkKeepLogin != null)
                {
                    chkKeepLogin.Location = new Point(pnlTop.ClientSize.Width - chkKeepLogin.Width - 12, 46);
                    lblStatus.Width = Math.Max(160, chkKeepLogin.Left - lblStatus.Left - 8);
                }
            };

            pnlWebHost = new Panel
            {
                Dock = DockStyle.Fill,
                BackColor = BgDark
            };

            Controls.Add(pnlWebHost);
            Controls.Add(pnlTop);

            // Trigger initial layout positions
            int initRight = pnlTop.ClientSize.Width - 10;
            btnDownloadNow.Location = new Point(initRight - btnDownloadNow.Width, 8);
            initRight = btnDownloadNow.Left - 6;
            btnLoadQualities.Location = new Point(initRight - btnLoadQualities.Width, 8);
            initRight = btnLoadQualities.Left - 6;
            btnGo.Location = new Point(initRight - btnGo.Width, 8);
            initRight = btnGo.Left - 6;
            txtAddress.Width = Math.Max(160, initRight - txtAddress.Left);

            probeTimer = new System.Windows.Forms.Timer { Interval = 1800 };
            probeTimer.Tick += async (s, e) => await PassiveCheckVideoPresenceAsync();
        }

        private static bool IsBlockedAdUrl(string url)
        {
            if (string.IsNullOrWhiteSpace(url)) return false;
            string low = url.ToLowerInvariant();
            for (int i = 0; i < AdBlockedHosts.Length; i++)
            {
                if (low.Contains(AdBlockedHosts[i])) return true;
            }
            return false;
        }

        private async Task InitializeWebViewAsync()
        {
            try
            {
                Directory.CreateDirectory(tempUserDataDir);
                webView = new WebView2
                {
                    Dock = DockStyle.Fill,
                    DefaultBackgroundColor = BgDark
                };
                pnlWebHost.Controls.Add(webView);

                var env = await CoreWebView2Environment.CreateAsync(null, tempUserDataDir, null);
                await webView.EnsureCoreWebView2Async(env);

                webView.CoreWebView2.Settings.IsStatusBarEnabled = false;
                webView.CoreWebView2.Settings.AreDefaultScriptDialogsEnabled = true;

                webView.CoreWebView2.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All);
                webView.CoreWebView2.WebResourceRequested += (s, e) =>
                {
                    try
                    {
                        string reqUri = e.Request != null ? e.Request.Uri : null;
                        if (string.IsNullOrEmpty(reqUri)) return;
                        if (IsBlockedAdUrl(reqUri)) return;

                        string clean = reqUri.Split('?')[0].Split('#')[0].ToLowerInvariant();
                        if (clean.EndsWith(".m3u8") || clean.EndsWith(".mp4"))
                        {
                            string lowFull = reqUri.ToLowerInvariant();
                            if (lowFull.Contains("preview") || lowFull.Contains("thumb") || lowFull.Contains("sprite") ||
                                lowFull.Contains("banner") || lowFull.Contains("trailer") || lowFull.Contains("hover"))
                                return;
                            lock (sniffLock)
                            {
                                if (!sniffedMediaUrls.Contains(reqUri))
                                {
                                    sniffedMediaUrls.Add(reqUri);
                                }
                            }
                        }
                    }
                    catch { }
                };

                webView.CoreWebView2.NewWindowRequested += (s, e) =>
                {
                    try
                    {
                        string target = e.Uri ?? "";
                        e.Handled = true;
                        if (!string.IsNullOrEmpty(target) && !IsBlockedAdUrl(target) && e.IsUserInitiated)
                        {
                            webView.CoreWebView2.Navigate(target);
                        }
                    }
                    catch { }
                };

                webView.CoreWebView2.NavigationStarting += (s, e) =>
                {
                    if (e.IsRedirected) return;
                    lock (sniffLock)
                    {
                        sniffedMediaUrls.Clear();
                    }
                    if (!txtAddress.Focused && !string.IsNullOrEmpty(e.Uri))
                    {
                        txtAddress.Text = e.Uri;
                    }
                    if (!isGrabbing)
                    {
                        lblStatus.ForeColor = TextMuted;
                        lblStatus.Text = "⏳ Loading page...";
                    }
                };

                webView.CoreWebView2.SourceChanged += (s, e) =>
                {
                    try
                    {
                        if (!txtAddress.Focused && webView.Source != null)
                        {
                            txtAddress.Text = webView.Source.ToString();
                        }
                    }
                    catch { }
                };

                webView.CoreWebView2.NavigationCompleted += async (s, e) =>
                {
                    try
                    {
                        if (!txtAddress.Focused && webView.Source != null)
                        {
                            txtAddress.Text = webView.Source.ToString();
                        }
                        await PassiveCheckVideoPresenceAsync();
                    }
                    catch { }
                };

                isWebViewReady = true;
                probeTimer.Start();
                NavigateToUrl(pendingInitialUrl);
            }
            catch (Exception ex)
            {
                lblStatus.ForeColor = Color.FromArgb(255, 130, 130);
                lblStatus.Text = "⚠ Edge WebView2 Runtime error: " + ex.Message;
            }
        }

        public void NavigateToUrl(string rawInput)
        {
            string target = MainForm.BuildDuckDuckGoSearchUrl(rawInput);
            pendingInitialUrl = target;
            if (txtAddress != null) txtAddress.Text = target;
            if (isWebViewReady && webView != null && webView.CoreWebView2 != null)
            {
                try
                {
                    lock (sniffLock) { sniffedMediaUrls.Clear(); }
                    webView.CoreWebView2.Navigate(target);
                }
                catch { }
            }
        }

        private async Task PassiveCheckVideoPresenceAsync()
        {
            if (!isWebViewReady || isGrabbing || webView == null || webView.CoreWebView2 == null) return;
            try
            {
                int sniffCount = 0;
                lock (sniffLock) { sniffCount = sniffedMediaUrls.Count; }

                string rawCheck = await webView.CoreWebView2.ExecuteScriptAsync(
                    "(function(){ try { " +
                    "var v = document.querySelectorAll('video').length; " +
                    "var h = document.documentElement ? document.documentElement.innerHTML : ''; " +
                    "var hasPlayer = v > 0 || h.indexOf('mediaDefinitions') >= 0 || h.indexOf('setVideoUrlHigh') >= 0 || h.indexOf('video_alt_url') >= 0; " +
                    "return hasPlayer ? '1' : '0'; " +
                    "} catch(e) { return '0'; } })()");

                bool detected = sniffCount > 0 || (rawCheck != null && rawCheck.Contains("1"));
                string title = webView.CoreWebView2.DocumentTitle ?? "";
                if (detected)
                {
                    lblStatus.ForeColor = Color.FromArgb(110, 240, 165);
                    lblStatus.Text = "🎬 Video ready on page — Click '⬇ Download Video' or '🔍 Qualities'  •  " + title;
                }
                else if (!string.IsNullOrWhiteSpace(title))
                {
                    lblStatus.ForeColor = TextMuted;
                    lblStatus.Text = "🌐 " + title;
                }
            }
            catch { }
        }

        private async Task<string> ExportLiveCookiesToTempNetscapeFileAsync(CookieContainer alsoPopulateJar)
        {
            try
            {
                var cookies = await webView.CoreWebView2.CookieManager.GetCookiesAsync(null);
                if (cookies == null || cookies.Count == 0) return null;

                string cookieFile = Path.Combine(Path.GetTempPath(), "weload_wv2_cookies_" + Guid.NewGuid().ToString("N") + ".txt");
                var sb = new StringBuilder();
                sb.AppendLine("# Netscape HTTP Cookie File");
                sb.AppendLine("# Ephemeral session cookies exported from WeLoad Built-in Browser");

                DateTime epoch = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc);
                long fallbackSessionExp = (long)(DateTime.UtcNow.AddHours(12) - epoch).TotalSeconds;

                foreach (var c in cookies)
                {
                    if (c == null || string.IsNullOrEmpty(c.Name)) continue;
                    string dom = string.IsNullOrEmpty(c.Domain) ? "" : c.Domain.Trim();
                    if (string.IsNullOrEmpty(dom)) continue;
                    string includeSub = dom.StartsWith(".") ? "TRUE" : "FALSE";
                    string path = string.IsNullOrEmpty(c.Path) ? "/" : c.Path;
                    string sec = c.IsSecure ? "TRUE" : "FALSE";
                    long exp = fallbackSessionExp;
                    try
                    {
                        if (!c.IsSession && c.Expires.ToUniversalTime() > DateTime.UtcNow)
                        {
                            exp = (long)(c.Expires.ToUniversalTime() - epoch).TotalSeconds;
                        }
                    }
                    catch { exp = fallbackSessionExp; }

                    string safeVal = (c.Value ?? "").Replace("\r", "").Replace("\n", "").Replace("\t", " ");
                    sb.Append(dom).Append('\t')
                      .Append(includeSub).Append('\t')
                      .Append(path).Append('\t')
                      .Append(sec).Append('\t')
                      .Append(exp).Append('\t')
                      .Append(c.Name).Append('\t')
                      .Append(safeVal).AppendLine();

                    if (alsoPopulateJar != null)
                    {
                        try
                        {
                            alsoPopulateJar.Add(new Cookie(c.Name, c.Value ?? "", path, dom));
                        }
                        catch { }
                    }
                }

                File.WriteAllText(cookieFile, sb.ToString(), new UTF8Encoding(false));
                ownerForm.RegisterEphemeralCookieFile(cookieFile);
                return cookieFile;
            }
            catch
            {
                return null;
            }
        }

        private async Task<Dictionary<string, string>> PrefetchInPageSubResourcesAsync()
        {
            var dict = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            try
            {
                // Use DevTools Runtime.evaluate with awaitPromise=true so in-page XHRs (/media/mp4, get_media, master.m3u8) run with full browser session
                string jsExpr =
                    "(async function(){ try { " +
                    "var out = {}; var urls = []; var memFlashvars = []; " +
                    "for (var k in window) { " +
                    "  if ((k.indexOf('flashvars') === 0 || (window[k] && typeof window[k] === 'object' && Array.isArray(window[k].mediaDefinitions))) && window[k] && Array.isArray(window[k].mediaDefinitions)) { " +
                    "    var mds = window[k].mediaDefinitions; " +
                    "    memFlashvars.push({ mediaDefinitions: mds, video_title: window[k].video_title || document.title || '' }); " +
                    "    for (var i = 0; i < mds.length; i++) { " +
                    "      var u = mds[i] && mds[i].videoUrl; " +
                    "      if (u && typeof u === 'string') urls.push(u); " +
                    "    } " +
                    "  } " +
                    "} " +
                    "if (memFlashvars.length > 0) { out['__inline_flashvars_json__'] = JSON.stringify(memFlashvars[0]); } " +
                    "for (var j = 0; j < Math.min(urls.length, 6); j++) { " +
                    "  try { " +
                    "    var full = new URL(urls[j], location.href).href; " +
                    "    if (full.indexOf('/media/mp4') >= 0 || full.indexOf('get_media') >= 0 || full.indexOf('.m3u8') >= 0) { " +
                    "      var r = await fetch(full, { credentials: 'include', headers: { 'X-Requested-With': 'XMLHttpRequest' } }); " +
                    "      if (r.ok) out[full] = await r.text(); " +
                    "    } " +
                    "  } catch(e2) {} " +
                    "} " +
                    "return JSON.stringify(out); " +
                    "} catch(e) { return '{}'; } })()";

                var payloadObj = new Dictionary<string, object>
                {
                    { "expression", jsExpr },
                    { "awaitPromise", true },
                    { "returnByValue", true }
                };
                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                string cdpRes = await webView.CoreWebView2.CallDevToolsProtocolMethodAsync("Runtime.evaluate", ser.Serialize(payloadObj));
                if (!string.IsNullOrEmpty(cdpRes))
                {
                    var root = ser.Deserialize<Dictionary<string, object>>(cdpRes);
                    if (root != null && root.ContainsKey("result"))
                    {
                        var resObj = root["result"] as Dictionary<string, object>;
                        if (resObj != null && resObj.ContainsKey("value") && resObj["value"] != null)
                        {
                            string innerJson = resObj["value"].ToString();
                            var parsedMap = ser.Deserialize<Dictionary<string, object>>(innerJson);
                            if (parsedMap != null)
                            {
                                foreach (var kv in parsedMap)
                                {
                                    if (kv.Value != null) dict[kv.Key] = kv.Value.ToString();
                                }
                            }
                        }
                    }
                }
            }
            catch { }
            return dict;
        }

        private async Task GrabCurrentPageMediaAsync(bool autoStartDownload)
        {
            if (!isWebViewReady || isGrabbing || webView == null || webView.CoreWebView2 == null) return;
            isGrabbing = true;
            btnDownloadNow.Enabled = false;
            btnLoadQualities.Enabled = false;
            lblStatus.ForeColor = Color.FromArgb(255, 215, 110);
            lblStatus.Text = "⏳ Extracting video streams & qualities from current page...";

            try
            {
                string pageUrl = webView.Source != null ? webView.Source.ToString() : (txtAddress.Text ?? "").Trim();
                if (string.IsNullOrWhiteSpace(pageUrl) || !pageUrl.StartsWith("http", StringComparison.OrdinalIgnoreCase))
                {
                    MessageBox.Show("Please open a valid video page first.", "Built-in Browser", MessageBoxButtons.OK, MessageBoxIcon.Information);
                    return;
                }

                string userAgent = webView.CoreWebView2.Settings.UserAgent;
                var liveCookieJar = new CookieContainer();
                string cookieFile = await ExportLiveCookiesToTempNetscapeFileAsync(liveCookieJar);

                var ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                string rawOuter = await webView.CoreWebView2.ExecuteScriptAsync("document.documentElement ? document.documentElement.outerHTML : ''");
                string html = "";
                try { html = ser.Deserialize<string>(rawOuter) ?? ""; } catch { html = rawOuter ?? ""; }

                string rawLiveSrcs = await webView.CoreWebView2.ExecuteScriptAsync(
                    "(function(){ try { var a=[]; var vs=document.querySelectorAll('video, video source'); " +
                    "for(var i=0;i<vs.length;i++){ var s=vs[i].currentSrc||vs[i].src||''; if(s.indexOf('http')===0) a.push(s); } " +
                    "return JSON.stringify(a); } catch(e){ return '[]'; } })()");
                var liveVideoSrcs = new List<string>();
                try
                {
                    string arrJson = ser.Deserialize<string>(rawLiveSrcs) ?? "[]";
                    var arr = ser.Deserialize<System.Collections.ArrayList>(arrJson);
                    if (arr != null)
                    {
                        foreach (var item in arr)
                        {
                            if (item != null) liveVideoSrcs.Add(item.ToString());
                        }
                    }
                }
                catch { }

                Dictionary<string, string> inPageSubPayloads = await PrefetchInPageSubResourcesAsync();

                List<string> sniffedSnapshot;
                lock (sniffLock)
                {
                    sniffedSnapshot = sniffedMediaUrls.ToList();
                }

                string docTitle = webView.CoreWebView2.DocumentTitle ?? "";
                SocialPlatform platform = ownerForm.DetectPlatform(pageUrl);

                MediaMetadata meta = await Task.Run(() =>
                {
                    Func<string, string> fetchSubWithLiveSession = subUrl =>
                    {
                        if (string.IsNullOrWhiteSpace(subUrl)) return null;
                        string pre;
                        if (inPageSubPayloads.TryGetValue(subUrl, out pre) && !string.IsNullOrEmpty(pre))
                        {
                            return pre;
                        }
                        try
                        {
                            var req = (HttpWebRequest)WebRequest.Create(subUrl);
                            req.Method = "GET";
                            req.UserAgent = !string.IsNullOrWhiteSpace(userAgent)
                                ? userAgent
                                : "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
                            req.Referer = pageUrl;
                            req.CookieContainer = liveCookieJar;
                            if (subUrl.Contains("/media/") || subUrl.Contains("get_media") || subUrl.Contains("/xhr/video/"))
                            {
                                req.Headers.Add("X-Requested-With", "XMLHttpRequest");
                            }
                            req.Timeout = 15000;
                            using (var resp = (HttpWebResponse)req.GetResponse())
                            using (var sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
                            {
                                return sr.ReadToEnd();
                            }
                        }
                        catch
                        {
                            return null;
                        }
                    };

                    MediaMetadata m = null;
                    bool preferYtDlpFirst =
                        platform == SocialPlatform.YouTube ||
                        platform == SocialPlatform.Facebook ||
                        platform == SocialPlatform.Instagram ||
                        platform == SocialPlatform.TwitterX ||
                        platform == SocialPlatform.Threads ||
                        platform == SocialPlatform.LinkedIn;

                    if (preferYtDlpFirst)
                    {
                        m = ownerForm.RunYtDlpJsonWithCookieFile(pageUrl, platform, cookieFile, userAgent);
                    }

                    if (m == null && !string.IsNullOrWhiteSpace(html))
                    {
                        m = MainForm.ParseUniversalWebHtml(pageUrl, pageUrl, platform, html, fetchSubWithLiveSession);
                    }

                    if (m == null)
                    {
                        string inlineFlashvars;
                        if (inPageSubPayloads.TryGetValue("__inline_flashvars_json__", out inlineFlashvars) && !string.IsNullOrWhiteSpace(inlineFlashvars))
                        {
                            m = MainForm.ParseUniversalWebHtml(pageUrl, pageUrl, platform, inlineFlashvars, fetchSubWithLiveSession);
                        }
                    }

                    // Merge any live <video src> or passively sniffed .m3u8 / .mp4 streams if DOM parser didn't find streams
                    if (m == null)
                    {
                        var merged = new Dictionary<int, string>();
                        var candidates = new List<string>();
                        candidates.AddRange(liveVideoSrcs);
                        candidates.AddRange(sniffedSnapshot);
                        foreach (string cu in candidates)
                        {
                            if (string.IsNullOrWhiteSpace(cu) || !cu.StartsWith("http", StringComparison.OrdinalIgnoreCase)) continue;
                            string lowCu = cu.ToLowerInvariant();
                            if (lowCu.Contains(".ts?") || lowCu.EndsWith(".ts") || lowCu.Contains(".m4s") || lowCu.Contains("/seg-")) continue;
                            var hm = Regex.Match(cu, @"(2160|1440|1080|720|480|360|240)[pP_]", RegexOptions.IgnoreCase);
                            int h = hm.Success ? int.Parse(hm.Groups[1].Value) : (cu.IndexOf(".m3u8", StringComparison.OrdinalIgnoreCase) >= 0 ? 1080 : 720);
                            bool isMp4 = lowCu.Contains(".mp4");
                            if (!merged.ContainsKey(h) || (isMp4 && merged[h].IndexOf(".m3u8", StringComparison.OrdinalIgnoreCase) >= 0))
                                merged[h] = cu;
                        }
                        if (merged.Count > 0)
                        {
                            var heights = merged.Keys.OrderByDescending(k => k).ToList();
                            m = new MediaMetadata
                            {
                                Url = merged[heights[0]],
                                RawInputUrl = pageUrl,
                                Platform = platform,
                                Title = !string.IsNullOrWhiteSpace(docTitle) ? docTitle.Trim() : "Browser Video",
                                Uploader = "Web Video",
                                VideoHeights = heights,
                                StreamByHeight = merged
                            };
                        }
                    }

                    if (m == null && !preferYtDlpFirst)
                    {
                        m = ownerForm.RunYtDlpJsonWithCookieFile(pageUrl, platform, cookieFile, userAgent);
                    }

                    if (m != null)
                    {
                        m.RawInputUrl = pageUrl;
                        m.CookieFilePath = cookieFile;
                        m.CustomUserAgent = userAgent;
                        if (string.IsNullOrWhiteSpace(m.Title) && !string.IsNullOrWhiteSpace(docTitle))
                        {
                            m.Title = docTitle.Trim();
                        }
                    }
                    return m;
                });

                if (meta != null)
                {
                    ownerForm.ReceiveMediaFromBuiltInBrowser(meta, autoStartDownload);
                    lblStatus.ForeColor = Color.FromArgb(110, 240, 165);
                    lblStatus.Text = autoStartDownload
                        ? ("✅ Download started in queue: " + meta.Title)
                        : ("✅ Qualities loaded in WeLoad main window: " + meta.Title);
                }
                else
                {
                    lblStatus.ForeColor = Color.FromArgb(255, 145, 145);
                    lblStatus.Text = "⚠ No video stream found yet — Play or wait for the video player to appear, then click '⬇ Download Video'.";
                    MessageBox.Show(
                        "No video stream was detected on this page yet.\n\nMake sure the video page has finished loading (or tap Play on the video player once), then click '⬇ Download Video' again.",
                        "Video Not Ready Yet",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Information);
                }
            }
            finally
            {
                isGrabbing = false;
                if (!IsDisposed)
                {
                    btnDownloadNow.Enabled = true;
                    btnLoadQualities.Enabled = true;
                }
            }
        }

        protected override void OnFormClosed(FormClosedEventArgs e)
        {
            try { if (probeTimer != null) probeTimer.Stop(); } catch { }
            try
            {
                if (webView != null)
                {
                    webView.Dispose();
                    webView = null;
                }
            }
            catch { }

            if (!keepLoginSession)
            {
                string dirToClean = tempUserDataDir;
                Task.Run(() =>
                {
                    for (int i = 0; i < 6; i++)
                    {
                        Thread.Sleep(600);
                        try
                        {
                            if (Directory.Exists(dirToClean))
                            {
                                Directory.Delete(dirToClean, true);
                            }
                            break;
                        }
                        catch { }
                    }
                });
            }

            base.OnFormClosed(e);
        }
    }
}

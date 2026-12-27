using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using WeLoadSetup;

namespace WeLoadWindows
{
    public static class QaTests
    {
        public static int RunAllTests()
        {
            var results = new List<string>();
            try
            {
                TestUrlExtractionAndNormalization();
                results.Add("PASS: TestUrlExtractionAndNormalization");

                TestPlatformDetectionAcrossSocialSites();
                results.Add("PASS: TestPlatformDetectionAcrossSocialSites");

                TestAtomicDoubleClickMediaConsumption();
                results.Add("PASS: TestAtomicDoubleClickMediaConsumption");

                TestPauseResumeAndStaleGenerationIsolation();
                results.Add("PASS: TestPauseResumeAndStaleGenerationIsolation");

                TestFailedLinkSavingAndRenameFileOnDisk();
                results.Add("PASS: TestFailedLinkSavingAndRenameFileOnDisk");

                TestUniversalHtml5JsonLdAndWebVideoExtraction();
                results.Add("PASS: TestUniversalHtml5JsonLdAndWebVideoExtraction");

                TestYouTubeMusicAndBestAudioExtraction();
                results.Add("PASS: TestYouTubeMusicAndBestAudioExtraction");

                TestPlaylistAndMusicCoverSupport();
                results.Add("PASS: TestPlaylistAndMusicCoverSupport");

                TestBatchLinksTrackNumberingAndSpotifyCover();
                results.Add("PASS: TestBatchLinksTrackNumberingAndSpotifyCover");

                TestWeLoadMultiLinkQueueAndUninstallerIntegrity();
                results.Add("PASS: TestWeLoadMultiLinkQueueAndUninstallerIntegrity");

                TestV170FallbacksAndAppUpdater();
                results.Add("PASS: TestV170FallbacksAndAppUpdater");

                TestThumbnailRejectionAndCorruptedJobHealing();
                results.Add("PASS: TestThumbnailRejectionAndCorruptedJobHealing");

                File.WriteAllLines(
                    Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "qa_test_results.txt"),
                    results);
                return 0;
            }
            catch (Exception ex)
            {
                results.Add("FAIL: " + ex.ToString());
                File.WriteAllLines(
                    Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "qa_test_results.txt"),
                    results);
                return 1;
            }
        }

        private static void AssertTrue(bool condition, string message)
        {
            if (!condition) throw new Exception("Assertion failed: " + message);
        }

        private static void AssertEqual<T>(T expected, T actual, string message)
        {
            if (!EqualityComparer<T>.Default.Equals(expected, actual))
            {
                throw new Exception(string.Format("{0} (Expected: {1}, Actual: {2})", message, expected, actual));
            }
        }

        private static void TestUrlExtractionAndNormalization()
        {
            string tempQaData = Path.Combine(Path.GetTempPath(), "weload_qa_url_" + Guid.NewGuid().ToString("N"));
            try
            {
                using (var form = new MainForm(tempQaData))
                {
                    string extractedVimeo = form.ExtractSupportedUrlFromText(
                        "Watch this video: https://vimeo.com/987654321).");
                    AssertEqual(
                        "https://vimeo.com/987654321",
                        extractedVimeo,
                        "Vimeo URL should be extracted cleanly without trailing punctuation");

                    AssertEqual(
                        (string)null,
                        form.ExtractSupportedUrlFromText("Chat: https://wa.me/8801600160191`", true),
                        "Strict clipboard auto-grab must ignore WhatsApp chat links and strip backticks");
                    AssertEqual(
                        (string)null,
                        form.ExtractSupportedUrlFromText("https://github.com/bistardigital/WeDown/releases", true),
                        "Strict clipboard auto-grab must ignore GitHub release page links");
                    AssertEqual(
                        "https://media.example.org/view_video.php?viewkey=abc123",
                        form.ExtractSupportedUrlFromText("https://media.example.org/view_video.php?viewkey=abc123`", true),
                        "Strict clipboard auto-grab must accept video viewkey links cleanly without trailing backtick");
                    AssertTrue(!MainForm.IsValidYtDlpJsonOutput("null\r\n"), "yt-dlp 'null' stdout must not be treated as valid JSON");
                    AssertTrue(MainForm.IsValidYtDlpJsonOutput("{\"id\":\"abc\"}"), "Valid yt-dlp JSON object must be detected");

                string normalizedYt = form.NormalizeMediaUrl(
                    "https://www.youtube.com/watch?v=0swQYKi98sU&list=RD0swQYKi98sU&start_radio=1");
                AssertEqual(
                    "https://www.youtube.com/watch?v=0swQYKi98sU",
                    normalizedYt,
                    "YouTube Radio Mix URL should strip list=RD by default");

                string normalizedIg = form.NormalizeMediaUrl(
                    "https://www.instagram.com/reels/C8abc123/");
                AssertEqual(
                    "https://www.instagram.com/reel/C8abc123/",
                    normalizedIg,
                    "Instagram /reels/ should normalize to /reel/");

                AssertEqual(
                    "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    form.ExtractSupportedUrlFromText("HTTPS://www.youtube.com/watch?v=dQw4w9WgXcQ"),
                    "Case-insensitive HTTPS:// extraction");
                AssertEqual(
                    "https://www.dailymotion.com/video/x8abcde",
                    form.ExtractSupportedUrlFromText("www.dailymotion.com/video/x8abcde"),
                    "Bare domain Dailymotion URL extraction");
                    AssertEqual(
                        "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                        form.NormalizeMediaUrl("www.youtube.com/watch?v=dQw4w9WgXcQ"),
                        "NormalizeMediaUrl should prepend https:// to bare domain");
                }
            }
            finally
            {
                try { Directory.Delete(tempQaData, true); } catch { }
            }
        }

        private static void TestPlatformDetectionAcrossSocialSites()
        {
            string tempQaData = Path.Combine(Path.GetTempPath(), "weload_qa_plat_" + Guid.NewGuid().ToString("N"));
            try
            {
                using (var form = new MainForm(tempQaData))
                {
                    AssertEqual(SocialPlatform.Threads, form.DetectPlatform("https://www.threads.net/@user/post/C9xyz"), "Threads.net detection");
                    AssertEqual(SocialPlatform.Threads, form.DetectPlatform("https://www.threads.com/@user/post/C9xyz"), "Threads.com detection");
                    AssertEqual(SocialPlatform.LinkedIn, form.DetectPlatform("https://www.linkedin.com/posts/activity-123"), "LinkedIn detection");
                    AssertEqual(SocialPlatform.TwitterX, form.DetectPlatform("https://x.com/user/status/123456"), "X.com detection");
                    AssertEqual(SocialPlatform.Facebook, form.DetectPlatform("https://fb.watch/abc123/"), "Facebook detection");
                    AssertEqual(SocialPlatform.Instagram, form.DetectPlatform("https://www.instagram.com/reel/C8abc123/"), "Instagram detection");
                    AssertEqual(SocialPlatform.YouTube, form.DetectPlatform("https://youtu.be/0swQYKi98sU"), "YouTube detection");
                    AssertEqual(SocialPlatform.TikTokOrOther, form.DetectPlatform("https://vimeo.com/987654321"), "Vimeo / Web video detection");
                }
            }
            finally
            {
                try { Directory.Delete(tempQaData, true); } catch { }
            }
        }

        private static void TestAtomicDoubleClickMediaConsumption()
        {
            MediaMetadata sharedMedia = new MediaMetadata
            {
                Url = "https://www.youtube.com/watch?v=0swQYKi98sU",
                Title = "Concurrency QA Test",
                Platform = SocialPlatform.YouTube
            };

            int consumedCount = 0;
            Parallel.For(0, 16, i =>
            {
                var claimed = Interlocked.Exchange(ref sharedMedia, null);
                if (claimed != null)
                {
                    Interlocked.Increment(ref consumedCount);
                }
            });

            AssertEqual(1, consumedCount, "Atomic Interlocked.Exchange must allow exactly 1 thread to consume currentMedia on rapid multi-click");
        }

        private static void TestPauseResumeAndStaleGenerationIsolation()
        {
            var job = new DownloadJob
            {
                Url = "https://vimeo.com/123456789",
                Title = "Pause Resume QA Job",
                Platform = SocialPlatform.TikTokOrOther,
                Progress = 42.5f
            };

            long gen1 = Interlocked.Increment(ref job.RunGeneration);
            job.IsActive = true;
            AssertEqual(1L, gen1, "First run generation should be 1");

            job.Paused = true;
            AssertTrue(job.Paused && !job.Canceled, "Job should be marked Paused without Canceled");

            job.Paused = false;
            long gen2 = Interlocked.Increment(ref job.RunGeneration);
            AssertEqual(2L, gen2, "Resumed run generation should be 2");

            bool gen1IsCurrent = (Interlocked.Read(ref job.RunGeneration) == gen1);
            bool gen2IsCurrent = (Interlocked.Read(ref job.RunGeneration) == gen2);
            AssertTrue(!gen1IsCurrent, "Stale Gen 1 coroutine/task must detect it is superseded");
            AssertTrue(gen2IsCurrent, "Resumed Gen 2 task must be recognized as current");
            AssertEqual(42.5f, job.Progress, "Paused progress percentage must be preserved across resume");
        }

        private static void TestFailedLinkSavingAndRenameFileOnDisk()
        {
            string tempQaData = Path.Combine(Path.GetTempPath(), "weload_qa_state_" + Guid.NewGuid().ToString("N"));
            using (var form = new MainForm(tempQaData))
            {
                try
                {
                    var savedJob = form.SaveFailedLink(
                        "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                        "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                        SocialPlatform.YouTube,
                        "Saved Test Video",
                        "Network timeout during metadata fetch");

                    AssertTrue(savedJob != null, "SaveFailedLink must return a saved DownloadJob");
                    AssertTrue(savedJob.Failed, "Saved failed link job must have Failed=true");
                    AssertEqual("https://www.youtube.com/watch?v=dQw4w9WgXcQ", savedJob.Url, "Saved failed link must preserve URL");
                }
                finally
                {
                    try { Directory.Delete(tempQaData, true); } catch { }
                }

                string tempDir = Path.Combine(Path.GetTempPath(), "weload_rename_test_" + Guid.NewGuid().ToString("N"));
                Directory.CreateDirectory(tempDir);
                try
                {
                    string origFile = Path.Combine(tempDir, "Original_Video.mp4");
                    File.WriteAllText(origFile, "dummy video payload");

                    string renamedPath = MainForm.RenameFileOnDisk(origFile, "My Custom WeLoad Video: 2026?");
                    AssertTrue(File.Exists(renamedPath), "Renamed file must exist on disk");
                    AssertTrue(!File.Exists(origFile), "Original file path should have been moved");
                    AssertTrue(renamedPath.EndsWith(".mp4", StringComparison.OrdinalIgnoreCase), "File extension must be preserved on rename");
                    AssertTrue(Path.GetFileNameWithoutExtension(renamedPath).StartsWith("My Custom WeLoad Video_ 2026_"), "Invalid filename chars must be sanitized on rename");
                }
                finally
                {
                    try { Directory.Delete(tempDir, true); } catch { }
                }
            }
        }

        private static void TestUniversalHtml5JsonLdAndWebVideoExtraction()
        {
            string ldHtml = "<script type=\"application/ld+json\">{\"@type\":\"VideoObject\",\"name\":\"Documentary 1080p Sample\",\"duration\":\"PT5M10S\",\"contentUrl\":\"https://cdn.media.example.org/1080p.mp4\"}</script>";
            var ldMeta = MainForm.ParseUniversalWebHtml("https://media.example.org/video/1", "https://media.example.org/video/1", SocialPlatform.TikTokOrOther, ldHtml);
            AssertTrue(ldMeta != null, "JSON-LD VideoObject page must parse");
            AssertEqual("Documentary 1080p Sample", ldMeta.Title, "JSON-LD title");
            AssertEqual(310L, ldMeta.DurationSec, "JSON-LD ISO-8601 duration");
            AssertEqual("https://cdn.media.example.org/1080p.mp4", ldMeta.Url, "JSON-LD contentUrl");

            string webHtml = "<html><head><title>Custom Web Video Page</title></head><body><video><source src=\"/videos/sample_1080p.mp4\" res=\"1080\" /><source src=\"/videos/sample_480p.mp4\" res=\"480\" /></video></body></html>";
            var webMeta = MainForm.ParseUniversalWebHtml("https://media.example.org/watch/clip1", "https://media.example.org/watch/clip1", SocialPlatform.TikTokOrOther, webHtml);
            AssertTrue(webMeta != null, "Generic HTML5 video page must parse to MediaMetadata");
            AssertEqual("Custom Web Video Page", webMeta.Title, "Generic web page title");
            AssertEqual("https://media.example.org/videos/sample_1080p.mp4", webMeta.Url, "Generic web relative stream URL resolution");
            AssertEqual("https://media.example.org/videos/sample_480p.mp4", webMeta.StreamByHeight[480], "Generic web 480p stream resolution");
        }

        private static void TestYouTubeMusicAndBestAudioExtraction()
        {
            string tempQaData = Path.Combine(Path.GetTempPath(), "weload_qa_ytm_" + Guid.NewGuid().ToString("N"));
            try
            {
                using (var form = new MainForm(tempQaData))
                {
                string ytmRaw = "Listen on YT Music: https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ";
                string ytmUrl = form.ExtractSupportedUrlFromText(ytmRaw);
                AssertEqual("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ", ytmUrl, "YouTube Music URL extraction");
                AssertTrue(MainForm.IsAudioCentricUrl(ytmUrl), "music.youtube.com must be detected as audio-centric");
                AssertEqual(SocialPlatform.YouTube, form.DetectPlatform(ytmUrl), "music.youtube.com uses YouTube platform");
                AssertEqual("https://www.youtube.com/watch?v=dQw4w9WgXcQ", form.NormalizeMediaUrl(ytmUrl), "YT Music radio mix normalizes to single watch URL");

                AssertTrue(MainForm.IsAudioCentricUrl("https://soundcloud.com/artist/track-name"), "SoundCloud is audio-centric");
                AssertTrue(MainForm.IsAudioCentricUrl("https://artist.bandcamp.com/track/song"), "Bandcamp is audio-centric");
                AssertTrue(MainForm.IsAudioCentricUrl("https://cdn.example.com/audio/master.flac"), "Direct FLAC is audio-centric");

                string audioHtml = "<html><head><title>Indie Podcast Ep 10</title></head><body><audio src=\"/audio/ep10_320k.mp3\"></audio></body></html>";
                var audioMeta = MainForm.ParseUniversalWebHtml("https://podcast.example.org/ep10", "https://podcast.example.org/ep10", SocialPlatform.TikTokOrOther, audioHtml);
                AssertTrue(audioMeta != null, "HTML5 <audio> page must parse to MediaMetadata");
                AssertTrue(audioMeta.IsAudioCentric, "HTML5 <audio> page must set IsAudioCentric=true");
                AssertEqual("Indie Podcast Ep 10", audioMeta.Title, "HTML5 <audio> page title");
                AssertEqual("https://podcast.example.org/audio/ep10_320k.mp3", audioMeta.Url, "HTML5 <audio> relative URL resolution");
                }
            }
            finally
            {
                try { Directory.Delete(tempQaData, true); } catch { }
            }
        }

        private static void TestPlaylistAndMusicCoverSupport()
        {
            string tempQaData = Path.Combine(Path.GetTempPath(), "weload_qa_pl_" + Guid.NewGuid().ToString("N"));
            try
            {
                using (var form = new MainForm(tempQaData))
                {
                AssertTrue(!form.IsSingleVideoUrl("https://www.youtube.com/playlist?list=PL1234567890", SocialPlatform.YouTube), "YouTube /playlist?list=PL... must be playlist");
                AssertTrue(!form.IsSingleVideoUrl("https://music.youtube.com/playlist?list=OLAK5uy_12345", SocialPlatform.YouTube), "YT Music OLAK5uy_ album must be playlist");
                AssertTrue(!form.IsSingleVideoUrl("https://music.youtube.com/browse/MPREb_12345", SocialPlatform.YouTube), "YT Music MPREb_ album must be playlist");
                AssertTrue(!form.IsSingleVideoUrl("https://music.youtube.com/@HIGHWAYBD", SocialPlatform.YouTube), "YT Music @handle artist must be playlist");
                AssertTrue(!form.IsSingleVideoUrl("https://www.youtube.com/channel/UC1234567890", SocialPlatform.YouTube), "YouTube /channel/ must be playlist");
                AssertTrue(!form.IsSingleVideoUrl("https://soundcloud.com/artist/sets/my-album", SocialPlatform.TikTokOrOther), "SoundCloud /sets/ must be playlist");
                AssertTrue(!form.IsSingleVideoUrl("https://artist.bandcamp.com/album/my-lp", SocialPlatform.TikTokOrOther), "Bandcamp /album/ must be playlist");

                string bcAlbumHtml = "<meta property=\"og:title\" content=\"Synthwave LP, by RetroArtist\" />" +
                    "<meta property=\"og:image\" content=\"https://f4.bcbits.com/img/cover_art_10.jpg\" />" +
                    "<script>var TralbumData = {\"trackinfo\":[" +
                    "{\"title\":\"01. Sunrise\",\"duration\":190,\"title_link\":\"/track/sunrise\",\"file\":{\"mp3-128\":\"https://t4.bcbits.com/stream/t1.mp3\"}}," +
                    "{\"title\":\"02. Sunset\",\"duration\":215,\"title_link\":\"/track/sunset\",\"file\":{\"mp3-128\":\"https://t4.bcbits.com/stream/t2.mp3\"}}" +
                    "]};</script>";
                var bcMeta = MainForm.ParseUniversalWebHtml("https://retro.bandcamp.com/album/synthwave-lp", "https://retro.bandcamp.com/album/synthwave-lp", SocialPlatform.TikTokOrOther, bcAlbumHtml);
                AssertTrue(bcMeta != null, "Bandcamp album HTML must parse");
                AssertTrue(bcMeta.IsPlaylist, "Bandcamp album must have IsPlaylist=true");
                AssertTrue(bcMeta.IsAudioCentric, "Bandcamp album must have IsAudioCentric=true");
                AssertEqual(2, bcMeta.Entries.Count, "Bandcamp album track count");
                }
            }
            finally
            {
                try { Directory.Delete(tempQaData, true); } catch { }
            }
        }

        private static void TestBatchLinksTrackNumberingAndSpotifyCover()
        {
            string tempQaData = Path.Combine(Path.GetTempPath(), "weload_qa_sp_" + Guid.NewGuid().ToString("N"));
            try
            {
                using (var form = new MainForm(tempQaData))
                {
                string multiText = "Batch links:\n" +
                    "https://music.youtube.com/watch?v=dQw4w9WgXcQ\n" +
                    "https://open.spotify.com/track/0VjIjW4GlUZAMYd2vXMi3b\n" +
                    "https://soundcloud.com/artist/track-1\n" +
                    "https://music.youtube.com/watch?v=dQw4w9WgXcQ";
                var batch = form.ExtractAllSupportedUrlsFromText(multiText);
                AssertEqual(3, batch.Count, "Batch paste should extract 3 unique supported URLs");

                AssertEqual("01 - Nightcall", MainForm.FormatNumberedTrackTitle(1, "Nightcall", true), "Track 1 numbering");
                AssertEqual("12 - Sunset", MainForm.FormatNumberedTrackTitle(12, "Sunset", true), "Track 12 numbering");
                AssertEqual("01. Already Numbered", MainForm.FormatNumberedTrackTitle(1, "01. Already Numbered", true), "Do not double-number already numbered track");

                string spHtml = "<meta property=\"og:title\" content=\"Blinding Lights\" />" +
                    "<meta property=\"og:description\" content=\"The Weeknd · Song · 2020\" />" +
                    "<meta property=\"og:image\" content=\"https://i.scdn.co/image/ab67616d0000b2738863bc11d2aa12b54f5aeb36\" />" +
                    "<meta name=\"music:duration\" content=\"200\" />";
                var spMeta = MainForm.ParseUniversalWebHtml(
                    "https://open.spotify.com/track/0VjIjW4GlUZAMYd2vXMi3b",
                    "https://open.spotify.com/track/0VjIjW4GlUZAMYd2vXMi3b",
                    SocialPlatform.TikTokOrOther,
                    spHtml);
                AssertTrue(spMeta != null, "Spotify track HTML must parse");
                AssertTrue(spMeta.IsAudioCentric, "Spotify track must be audio-centric");
                AssertEqual("The Weeknd - Blinding Lights", spMeta.Title, "Spotify full track title");
                AssertEqual("ytsearch1:The Weeknd - Blinding Lights audio", spMeta.Url, "Spotify ytsearch1 audio resolution");

                byte[] wideJpeg;
                using (var wideBmp = new System.Drawing.Bitmap(320, 180))
                using (var g = System.Drawing.Graphics.FromImage(wideBmp))
                using (var ms = new MemoryStream())
                {
                    g.Clear(System.Drawing.Color.RoyalBlue);
                    wideBmp.Save(ms, System.Drawing.Imaging.ImageFormat.Jpeg);
                    wideJpeg = ms.ToArray();
                }
                byte[] squareJpeg = MainForm.CropCenterSquareJpeg(wideJpeg);
                using (var msCheck = new MemoryStream(squareJpeg))
                using (var sqBmp = new System.Drawing.Bitmap(msCheck))
                {
                    AssertEqual(180, sqBmp.Width, "Cropped cover width must be 180 (1:1 square)");
                    AssertEqual(180, sqBmp.Height, "Cropped cover height must be 180 (1:1 square)");
                }
                }
            }
            finally
            {
                try { Directory.Delete(tempQaData, true); } catch { }
            }
        }

        private static void TestWeLoadMultiLinkQueueAndUninstallerIntegrity()
        {
            string tempQaData = Path.Combine(Path.GetTempPath(), "weload_qa_batch_" + Guid.NewGuid().ToString("N"));
            try
            {
                using (var form = new MainForm(tempQaData))
                {
                    AssertEqual("WeLoad", form.Text, "Main window title must be WeLoad");

                    // 1. Verify end-to-end Multi-Link Batch Enqueue adds unique items to queue without duplicates
                    string batchInput =
                        "https://www.youtube.com/watch?v=jNQXAC9IVRw\r\n" +
                        "https://open.spotify.com/track/0VjIjW4GlUZAMYd2vXMi3b\r\n" +
                        "https://www.youtube.com/watch?v=jNQXAC9IVRw";
                    int added = form.EnqueueBatchFromText(batchInput, false);
                    AssertEqual(2, added, "EnqueueBatchFromText must queue 2 unique links");

                    // 2. Verify DuckDuckGo Search URL builder (SafeSearch default)
                    AssertEqual(
                        "https://duckduckgo.com/",
                        MainForm.BuildDuckDuckGoSearchUrl(""),
                        "Empty DuckDuckGo query opens clean DDG home");
                    AssertEqual(
                        "https://duckduckgo.com/?q=4k%20nature%20video",
                        MainForm.BuildDuckDuckGoSearchUrl("4k nature video"),
                        "Keyword query encodes to clean DuckDuckGo search URL");

                    // 3. Verify WeLoad Uninstaller script cleans WeLoad.exe, WeLoad.lnk, Start Menu WeLoad, and Registry Uninstall\\WeLoad
                    string uninstallBat = InstallerEngine.GenerateUninstallBatContent(@"C:\Users\Test\AppData\Local\Programs\WeLoad");
                    AssertTrue(uninstallBat.Contains("taskkill /F /IM WeLoad.exe"), "Uninstall.bat must kill WeLoad.exe");
                    AssertTrue(uninstallBat.Contains("Desktop\\WeLoad.lnk"), "Uninstall.bat must remove Desktop WeLoad.lnk");
                    AssertTrue(uninstallBat.Contains("Start Menu\\Programs\\WeLoad"), "Uninstall.bat must remove Start Menu WeLoad folder");
                    AssertTrue(uninstallBat.Contains(@"Uninstall\WeLoad"), "Uninstall.bat must delete HKCU Uninstall\\WeLoad registry key");
                    AssertTrue(!uninstallBat.Contains("YT Downloader"), "Uninstall.bat must not contain legacy YT Downloader paths");

                    // 4. Verify Netscape cookies.txt parser (session + HttpOnly cookies) & yt-dlp --cookies arg builder
                    string testCookieFile = Path.Combine(tempQaData, "cookies.txt");
                    File.WriteAllText(testCookieFile,
                        "# Netscape HTTP Cookie File\r\n" +
                        ".example.com\tTRUE\t/\tTRUE\t0\tSESSION_KEY\tabc123xyz\r\n" +
                        "#HttpOnly_.example.com\tTRUE\t/\tFALSE\t1999999999\tAUTH_TOKEN\ttok_987\r\n");
                    var jar = new System.Net.CookieContainer();
                    int loadedCookies = MainForm.LoadNetscapeCookiesTxtIntoJar(testCookieFile, jar);
                    AssertEqual(2, loadedCookies, "Netscape cookies.txt parser must load both session and HttpOnly cookies");
                    AssertEqual("--cookies \"" + testCookieFile + "\"", MainForm.BuildYtDlpCookieArgString("file:" + testCookieFile), "file: cookieSpec builds --cookies argument");
                }
            }
            finally
            {
                try { Directory.Delete(tempQaData, true); } catch { }
            }
        }

        private static void TestV170FallbacksAndAppUpdater()
        {
            AssertTrue(MainForm.IsNewerVersion("v1.7.0", "1.6.6"), "v1.7.0 must be newer than 1.6.6");
            AssertTrue(MainForm.IsNewerVersion("2.0.0", "1.7.0"), "2.0.0 must be newer than 1.7.0");
            AssertTrue(!MainForm.IsNewerVersion("v1.7.0", "1.7.0"), "v1.7.0 must not be newer than 1.7.0");
            AssertTrue(!MainForm.IsNewerVersion("v1.6.5", "1.7.0"), "v1.6.5 must not be newer than 1.7.0");

            string vimeoJson = "{\"video\":{\"title\":\"Vimeo HD Sample\",\"duration\":95,\"owner\":{\"name\":\"Creator\"},\"thumbs\":{\"1280\":\"https://i.vimeocdn.com/t.jpg\"}},\"request\":{\"files\":{\"progressive\":[{\"height\":720,\"url\":\"https://vod.vimeo.com/720.mp4\"},{\"height\":1080,\"url\":\"https://vod.vimeo.com/1080.mp4\"}]}}}";
            var vmMeta = MainForm.ParseVimeoConfigJson("https://vimeo.com/123", "https://vimeo.com/123", vimeoJson);
            AssertTrue(vmMeta != null, "Vimeo config JSON must parse");
            AssertEqual("Vimeo HD Sample", vmMeta.Title, "Vimeo title");
            AssertEqual("Creator", vmMeta.Uploader, "Vimeo uploader");
            AssertEqual("https://vod.vimeo.com/1080.mp4", vmMeta.Url, "Vimeo best progressive MP4");

            string fxJson = "{\"tweet\":{\"text\":\"Hello X\\nLine 2\",\"author\":{\"name\":\"WeLoad\"},\"media\":{\"videos\":[{\"url\":\"https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/hd.mp4\",\"thumbnail_url\":\"https://pbs.twimg.com/t.jpg\",\"duration\":12,\"variants\":[{\"content_type\":\"video/mp4\",\"url\":\"https://video.twimg.com/ext_tw_video/1/pu/vid/480x852/sd.mp4\"},{\"content_type\":\"video/mp4\",\"url\":\"https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/hd.mp4\"}]}]}}}";
            var fxMeta = MainForm.ParseFxTwitterJson("https://x.com/weload/status/1", "https://x.com/weload/status/1", "1", fxJson);
            AssertTrue(fxMeta != null, "FxTwitter JSON must parse");
            AssertEqual("Hello X", fxMeta.Title, "FxTwitter title");
            AssertEqual("https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/hd.mp4", fxMeta.Url, "FxTwitter HD MP4");

            string tkJson = "{\"data\":{\"title\":\"TikTok Clip\",\"duration\":15,\"hdplay\":\"https://cdn.tikwm.com/hd.mp4\",\"play\":\"https://cdn.tikwm.com/sd.mp4\",\"origin_cover\":\"https://cdn.tikwm.com/c.jpg\",\"author\":{\"nickname\":\"TTUser\"}}}";
            var tkMeta = MainForm.ParseTikwmJson("https://www.tiktok.com/@u/video/1", "https://www.tiktok.com/@u/video/1", tkJson);
            AssertTrue(tkMeta != null, "TikWM JSON must parse");
            AssertEqual("TTUser", tkMeta.Uploader, "TikWM author");
            AssertEqual("https://cdn.tikwm.com/hd.mp4", tkMeta.Url, "TikWM HD URL");

            string spTrackHtml = "<script id=\"__NEXT_DATA__\" type=\"application/json\">{\"props\":{\"pageProps\":{\"state\":{\"data\":{\"entity\":{\"name\":\"Starboy\",\"artists\":[{\"name\":\"The Weeknd\"}],\"duration\":230000,\"visualIdentity\":{\"image\":[{\"url\":\"https://i.scdn.co/c640\",\"maxWidth\":640,\"maxHeight\":640}]}}}}}}}</script>";
            var spTrack = MainForm.ParseSpotifyEmbedTrackHtml("https://open.spotify.com/track/abc", "https://open.spotify.com/track/abc", spTrackHtml);
            AssertTrue(spTrack != null, "Spotify embed track must parse");
            AssertEqual("The Weeknd - Starboy", spTrack.Title, "Spotify embed track title");
            AssertEqual("ytsearch1:The Weeknd - Starboy audio", spTrack.Url, "Spotify embed track ytsearch1 URL");

            string spListHtml = "<script id=\"__NEXT_DATA__\" type=\"application/json\">{\"props\":{\"pageProps\":{\"state\":{\"data\":{\"entity\":{\"name\":\"Top Hits\",\"subtitle\":\"Spotify\",\"trackList\":[{\"uri\":\"spotify:track:1\",\"title\":\"Song A\",\"subtitle\":\"Artist A\",\"duration\":180000},{\"uri\":\"spotify:track:2\",\"title\":\"Song B\",\"subtitle\":\"Artist B\",\"duration\":200000}]}}}}}}</script>";
            var spList = MainForm.ParseSpotifyEmbedCollectionHtml("https://open.spotify.com/playlist/xyz", "https://open.spotify.com/playlist/xyz", spListHtml);
            AssertTrue(spList != null && spList.IsPlaylist, "Spotify embed playlist must parse as playlist");
            AssertEqual(2, spList.Entries.Count, "Spotify embed playlist track count");

            string fbHtml = "<meta property=\"og:title\" content=\"FB Reel\" /><script>{\"progressive_url\":\"https:\\/\\/video.fbcdn.net\\/sd.mp4\",\"metadata\":{\"quality\":\"SD\"}} {\"progressive_url\":\"https:\\/\\/video.fbcdn.net\\/hd.mp4\",\"metadata\":{\"quality\":\"HD\"}}</script>";
            var fbMeta = MainForm.ParseFacebookHtmlFallback("https://www.facebook.com/reel/1", "https://www.facebook.com/reel/1", fbHtml);
            AssertTrue(fbMeta != null, "Facebook HTML fallback must parse");
            AssertEqual("https://video.fbcdn.net/hd.mp4", fbMeta.Url, "Facebook HD progressive URL");

            string tempQaData = Path.Combine(Path.GetTempPath(), "weload_qa_v170_" + Guid.NewGuid().ToString("N"));
            try
            {
                using (var form = new MainForm(tempQaData))
                {
                    AssertEqual("https://spotify.link/abc123", form.ExtractSupportedUrlFromText("https://spotify.link/abc123", true), "spotify.link extraction");
                    AssertTrue(MainForm.IsAudioCentricUrl("https://spotify.link/abc123"), "spotify.link is audio-centric");
                    AssertEqual("https://dai.ly/x8abcde", form.ExtractSupportedUrlFromText("https://dai.ly/x8abcde", true), "dai.ly extraction");
                    AssertTrue(!form.IsSingleVideoUrl("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M", SocialPlatform.TikTokOrOther), "Spotify playlist must not be treated as single video");
                }
            }
            finally
            {
                try { Directory.Delete(tempQaData, true); } catch { }
            }
        }

        private static void TestThumbnailRejectionAndCorruptedJobHealing()
        {
            AssertTrue(MainForm.IsNonMediaAssetUrl("https://i.ytimg.com/vi_webp/2T82b3eKhxc/maxresdefault.webp"), "ytimg webp thumbnail must be rejected");
            AssertTrue(MainForm.IsNonMediaAssetUrl("https://i.ytimg.com/vi/pe3f0V3hRYA/maxresdefault.jpg"), "ytimg jpg thumbnail must be rejected");
            AssertTrue(MainForm.IsNonMediaAssetUrl("https://cdn.example.com/assets/poster.png?w=1080"), "png asset with query must be rejected");
            AssertTrue(MainForm.IsNonMediaAssetUrl("https://cdn.example.com/static/style.css"), "css asset must be rejected");
            AssertTrue(!MainForm.IsNonMediaAssetUrl("https://www.youtube.com/watch?v=2T82b3eKhxc"), "YouTube watch URL must not be rejected");
            AssertTrue(!MainForm.IsNonMediaAssetUrl("https://cdn.example.com/video/1080p.mp4?token=abc"), "mp4 stream must not be rejected");
            AssertTrue(!MainForm.IsNonMediaAssetUrl("https://cdn.example.com/hls/master.m3u8"), "m3u8 stream must not be rejected");

            string thumbJsonHtml = "<html><script>var yt = {\"thumbnails\":[{\"url\":\"https://i.ytimg.com/vi_webp/2T82b3eKhxc/maxresdefault.webp\",\"width\":1920,\"height\":1080}]};</script></html>";
            AssertTrue(MainForm.ParseUniversalWebHtml("https://www.youtube.com/watch?v=2T82b3eKhxc", "https://www.youtube.com/watch?v=2T82b3eKhxc", SocialPlatform.YouTube, thumbJsonHtml) == null, "ParseUniversalWebHtml must return null for YouTube");
            AssertTrue(MainForm.ParseUniversalWebHtml("https://example.com/watch/123", "https://example.com/watch/123", SocialPlatform.TikTokOrOther, thumbJsonHtml) == null, "ParseUniversalWebHtml must reject thumbnail JSON even on non-YouTube pages");

            var badJob = new DownloadJob
            {
                Url = "https://i.ytimg.com/vi_webp/2T82b3eKhxc/maxresdefault.webp",
                RawInputUrl = "https://www.youtube.com/watch?v=2T82b3eKhxc",
                Failed = true,
                Progress = 100f
            };
            bool healed = MainForm.HealJobUrlIfCorrupted(badJob);
            AssertTrue(healed, "HealJobUrlIfCorrupted must heal corrupted thumbnail URL");
            AssertEqual("https://www.youtube.com/watch?v=2T82b3eKhxc", badJob.Url, "Healed job URL must match RawInputUrl");
            AssertEqual(0f, badJob.Progress, "Healed failed job progress must reset to 0");
        }
    }
}

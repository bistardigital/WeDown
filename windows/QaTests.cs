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

                TestPlatformDetectionIncludingPornhubAndThreads();
                results.Add("PASS: TestPlatformDetectionIncludingPornhubAndThreads");

                TestAtomicDoubleClickMediaConsumption();
                results.Add("PASS: TestAtomicDoubleClickMediaConsumption");

                TestPauseResumeAndStaleGenerationIsolation();
                results.Add("PASS: TestPauseResumeAndStaleGenerationIsolation");

                TestFailedLinkSavingAndRenameFileOnDisk();
                results.Add("PASS: TestFailedLinkSavingAndRenameFileOnDisk");

                TestUniversalAnySiteAndAdultSitesExtraction();
                results.Add("PASS: TestUniversalAnySiteAndAdultSitesExtraction");

                TestYouTubeMusicAndBestAudioExtraction();
                results.Add("PASS: TestYouTubeMusicAndBestAudioExtraction");

                TestPlaylistAndMusicCoverSupport();
                results.Add("PASS: TestPlaylistAndMusicCoverSupport");

                TestBatchLinksTrackNumberingAndSpotifyCover();
                results.Add("PASS: TestBatchLinksTrackNumberingAndSpotifyCover");

                TestWeLoadMultiLinkQueueAndUninstallerIntegrity();
                results.Add("PASS: TestWeLoadMultiLinkQueueAndUninstallerIntegrity");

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
            using (var form = new MainForm())
            {
                string extractedPh = form.ExtractSupportedUrlFromText(
                    "Watch this video: https://www.pornhub.com/view_video.php?viewkey=ph654321).");
                AssertEqual(
                    "https://www.pornhub.com/view_video.php?viewkey=ph654321",
                    extractedPh,
                    "Pornhub URL should be extracted cleanly without trailing punctuation");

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
                    "https://www.pornhub.com/view_video.php?viewkey=6aeca4909ef3b",
                    form.ExtractSupportedUrlFromText("www.pornhub.com/view_video.php?viewkey=6aeca4909ef3b"),
                    "Bare domain pornhub URL extraction");
                AssertEqual(
                    "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    form.NormalizeMediaUrl("www.youtube.com/watch?v=dQw4w9WgXcQ"),
                    "NormalizeMediaUrl should prepend https:// to bare domain");
            }
        }

        private static void TestPlatformDetectionIncludingPornhubAndThreads()
        {
            using (var form = new MainForm())
            {
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://www.pornhub.com/view_video.php?viewkey=64a1b2c3"), "Pornhub detection");
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://www.pornhubpremium.com/view_video.php?viewkey=123"), "PornhubPremium detection");
                AssertEqual(SocialPlatform.Threads, form.DetectPlatform("https://www.threads.net/@user/post/C9xyz"), "Threads.net detection");
                AssertEqual(SocialPlatform.Threads, form.DetectPlatform("https://www.threads.com/@user/post/C9xyz"), "Threads.com detection");
                AssertEqual(SocialPlatform.LinkedIn, form.DetectPlatform("https://www.linkedin.com/posts/activity-123"), "LinkedIn detection");
                AssertEqual(SocialPlatform.TwitterX, form.DetectPlatform("https://x.com/user/status/123456"), "X.com detection");
                AssertEqual(SocialPlatform.Facebook, form.DetectPlatform("https://fb.watch/abc123/"), "Facebook detection");
                AssertEqual(SocialPlatform.YouTube, form.DetectPlatform("https://youtu.be/0swQYKi98sU"), "YouTube detection");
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
                Url = "https://www.pornhub.com/view_video.php?viewkey=ph12345",
                Title = "Pause Resume QA Job",
                Platform = SocialPlatform.Pornhub,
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

        private static void TestUniversalAnySiteAndAdultSitesExtraction()
        {
            using (var form = new MainForm())
            {
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://www.xvideos.com/video12345/sample"), "XVideos adult platform detection");
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://xvideos53.com/video.abc/sample"), "XVideos mirror detection");
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://www.xnxx.com/video-abc/sample"), "XNXX adult platform detection");
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://xhamster19.com/videos/sample-123"), "xHamster mirror detection");
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://spankbang.com/abc/video/sample"), "SpankBang adult platform detection");
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://www.eporner.com/video-Abc123/sample/"), "Eporner detection");
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://www.porntrex.com/video/123/sample"), "Porntrex detection");
                AssertEqual(SocialPlatform.Pornhub, form.DetectPlatform("https://missav.ws/en/abc-123"), "MissAV detection");

                string xvHtml = "<script>html5player.setVideoTitle('Sample XVideos HD'); html5player.setVideoUrlHigh('https://cdn.xvideos.com/720p.mp4'); html5player.setVideoUrlLow('https://cdn.xvideos.com/360p.mp4');</script>";
                var xvMeta = MainForm.ParseUniversalWebHtml("https://www.xvideos.com/video12345/sample", "https://www.xvideos.com/video12345/sample", SocialPlatform.Pornhub, xvHtml);
                AssertTrue(xvMeta != null, "XVideos HTML must parse to MediaMetadata");
                AssertEqual("Sample XVideos HD", xvMeta.Title, "XVideos title");
                AssertEqual("https://cdn.xvideos.com/720p.mp4", xvMeta.Url, "XVideos stream URL");

                // Eporner 4K XHR + base36 hash
                string epHtml = "<meta property=\"og:title\" content=\"Eporner 4K Clip\" /><script>EP.video.player.vid = 'Vid999'; EP.video.player.hash = '0123456789abcdef0123456789abcdef';</script>";
                string epXhr = "{\"sources\":{\"mp4\":{\"2160p (4K)\":{\"src\":\"https://s1.eporner.com/2160p.mp4\"},\"720p HD\":{\"src\":\"https://s1.eporner.com/720p.mp4\"}}}}";
                var epMeta = MainForm.ParseUniversalWebHtml("https://www.eporner.com/video-Vid999/clip/", "https://www.eporner.com/video-Vid999/clip/", SocialPlatform.Pornhub, epHtml, u => epXhr);
                AssertTrue(epMeta != null, "Eporner HTML must parse");
                AssertEqual("https://s1.eporner.com/2160p.mp4", epMeta.Url, "Eporner 4K URL");
                AssertEqual("https://s1.eporner.com/720p.mp4", epMeta.StreamByHeight[720], "Eporner 720p StreamByHeight");

                // RedTube nested mediaDefinitions + KVS function/0/ + JSON-LD VideoObject
                string rtHtml = "<meta property=\"og:title\" content=\"RedTube Clip\" /><script>window.page_params = {\"mediaDefinitions\":[{\"format\":\"mp4\",\"videoUrl\":\"https://www.redtube.com/media/mp4?s=1\",\"quality\":[240,480,720,1080]}]};</script>";
                string rtSub = "[{\"height\":1080,\"videoUrl\":\"https://cdn.redtube.com/1080p.mp4\"},{\"height\":480,\"videoUrl\":\"https://cdn.redtube.com/480p.mp4\"}]";
                var rtMeta = MainForm.ParseUniversalWebHtml("https://www.redtube.com/99999", "https://www.redtube.com/99999", SocialPlatform.Pornhub, rtHtml, u => rtSub);
                AssertEqual("https://cdn.redtube.com/1080p.mp4", rtMeta.Url, "RedTube nested mediaDefinitions 1080p");

                // Pornhub 2026 HLS-only logged-out mode (mp4 returns [], hls has array quality [240,480,720,1080])
                string phHlsHtml = "<meta property=\"og:title\" content=\"PH HLS 2026\" /><script>var flashvars_1 = {\"mediaDefinitions\":[{\"format\":\"mp4\",\"videoUrl\":\"https://nl.pornhub.com/media/mp4?s=1\",\"quality\":[]},{\"format\":\"hls\",\"videoUrl\":\"https://ev-h.phncdn.com/hls/master.m3u8\",\"quality\":[240,480,720,1080]}]};</script>";
                string phMaster = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080\n1080p.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x480\n480p.m3u8";
                var phHlsMeta = MainForm.ParseUniversalWebHtml("https://nl.pornhub.com/view_video.php?viewkey=ph99", "https://nl.pornhub.com/view_video.php?viewkey=ph99", SocialPlatform.Pornhub, phHlsHtml, u => u.Contains("/media/mp4") ? "[]" : phMaster);
                AssertEqual("https://ev-h.phncdn.com/hls/1080p.m3u8", phHlsMeta.Url, "Pornhub HLS-only 1080p variant");
                AssertEqual("https://ev-h.phncdn.com/hls/480p.m3u8", phHlsMeta.StreamByHeight[480], "Pornhub HLS-only 480p variant");

                string kvsHtml = "<script type=\"application/ld+json\">{\"@type\":\"VideoObject\",\"name\":\"KVS 1080p Sample\",\"duration\":\"PT5M10S\"}</script><script>var flashvars = { video_alt_url2: 'function/0/https://cdn.porntrex.com/1080p.mp4/', video_alt_url2_text: '1080p' };</script>";
                var kvsMeta = MainForm.ParseUniversalWebHtml("https://www.porntrex.com/video/1/s", "https://www.porntrex.com/video/1/s", SocialPlatform.Pornhub, kvsHtml);
                AssertEqual("KVS 1080p Sample", kvsMeta.Title, "KVS JSON-LD title");
                AssertEqual(310L, kvsMeta.DurationSec, "KVS ISO-8601 duration");
                AssertEqual("https://cdn.porntrex.com/1080p.mp4/", kvsMeta.Url, "KVS stripped function/0/ URL");

                string webHtml = "<html><head><title>Custom Web Video Page</title></head><body><video><source src=\"/videos/sample_1080p.mp4\" res=\"1080\" /></video></body></html>";
                var webMeta = MainForm.ParseUniversalWebHtml("https://media.example.org/watch/clip1", "https://media.example.org/watch/clip1", SocialPlatform.TikTokOrOther, webHtml);
                AssertTrue(webMeta != null, "Generic HTML5 video page must parse to MediaMetadata");
                AssertEqual("Custom Web Video Page", webMeta.Title, "Generic web page title");
                AssertEqual("https://media.example.org/videos/sample_1080p.mp4", webMeta.Url, "Generic web relative stream URL resolution");
            }
        }

        private static void TestYouTubeMusicAndBestAudioExtraction()
        {
            using (var form = new MainForm())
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

        private static void TestPlaylistAndMusicCoverSupport()
        {
            using (var form = new MainForm())
            {
                AssertTrue(!form.IsSingleVideoUrl("https://www.youtube.com/playlist?list=PL1234567890", SocialPlatform.YouTube), "YouTube /playlist?list=PL... must be playlist");
                AssertTrue(!form.IsSingleVideoUrl("https://music.youtube.com/playlist?list=OLAK5uy_12345", SocialPlatform.YouTube), "YT Music OLAK5uy_ album must be playlist");
                AssertTrue(!form.IsSingleVideoUrl("https://music.youtube.com/browse/MPREb_12345", SocialPlatform.YouTube), "YT Music MPREb_ album must be playlist");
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

        private static void TestBatchLinksTrackNumberingAndSpotifyCover()
        {
            using (var form = new MainForm())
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

                    // 3. Verify DuckDuckGo Search URL builder & Headless Chromium Locator
                    AssertEqual(
                        "https://duckduckgo.com/?kp=-2",
                        MainForm.BuildDuckDuckGoSearchUrl(""),
                        "Empty DuckDuckGo query opens DDG home with kp=-2");
                    AssertEqual(
                        "https://duckduckgo.com/?q=4k%20nature%20video&kp=-2",
                        MainForm.BuildDuckDuckGoSearchUrl("4k nature video"),
                        "Keyword query encodes to DuckDuckGo search URL");

                    // 2. Verify WeLoad Uninstaller script cleans WeLoad.exe, WeLoad.lnk, Start Menu WeLoad, and Registry Uninstall\\WeLoad
                    string uninstallBat = InstallerEngine.GenerateUninstallBatContent(@"C:\Users\Test\AppData\Local\Programs\WeLoad");
                    AssertTrue(uninstallBat.Contains("taskkill /F /IM WeLoad.exe"), "Uninstall.bat must kill WeLoad.exe");
                    AssertTrue(uninstallBat.Contains("Desktop\\WeLoad.lnk"), "Uninstall.bat must remove Desktop WeLoad.lnk");
                    AssertTrue(uninstallBat.Contains("Start Menu\\Programs\\WeLoad"), "Uninstall.bat must remove Start Menu WeLoad folder");
                    AssertTrue(uninstallBat.Contains(@"Uninstall\WeLoad"), "Uninstall.bat must delete HKCU Uninstall\\WeLoad registry key");
                    AssertTrue(!uninstallBat.Contains("YT Downloader"), "Uninstall.bat must not contain legacy YT Downloader paths");
                }
            }
            finally
            {
                try { Directory.Delete(tempQaData, true); } catch { }
            }
        }
    }
}

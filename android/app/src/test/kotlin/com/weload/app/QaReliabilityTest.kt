package com.weload.app

import com.weload.app.browser.BrowserTabManager
import com.weload.app.download.DownloadManager
import com.weload.app.download.TaskStatus
import com.weload.app.engine.AudioFormat
import com.weload.app.engine.DownloadOptions
import com.weload.app.engine.MediaType
import com.weload.app.engine.NewPipeEngine
import com.weload.app.engine.SocialMediaEngine
import com.weload.app.engine.VideoStreamVariant
import com.weload.app.engine.WebViewExtractorEngine
import com.weload.app.ui.S
import com.weload.app.ui.extractAllUrls
import com.weload.app.ui.extractUrl
import com.weload.app.ui.isAudioCentricUrl
import com.weload.app.ui.isSupportedSocialUrl
import java.io.File
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.buffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QaReliabilityTest {

  @Test
  fun testSlow3gDropAndHttp206ByteRangeResume() {
    val payload = ByteArray(1024) { (it % 251).toByte() }
    val callCount = AtomicInteger(0)

    val flaky3gInterceptor = Interceptor { chain ->
      val req = chain.request()
      val attempt = callCount.incrementAndGet()
      val rangeHeader = req.header("Range")

      if (attempt == 1) {
        val failingSource = object : Source {
          var sent = 0
          override fun read(sink: Buffer, byteCount: Long): Long {
            if (sent >= 512) {
              throw SocketTimeoutException("Simulated 3G connection drop at 512 bytes")
            }
            val toWrite = minOf(byteCount.toInt(), 512 - sent)
            sink.write(payload, sent, toWrite)
            sent += toWrite
            return toWrite.toLong()
          }
          override fun timeout() = okio.Timeout.NONE
          override fun close() {}
        }
        val body = object : okhttp3.ResponseBody() {
          override fun contentType() = "video/mp4".toMediaType()
          override fun contentLength() = payload.size.toLong()
          override fun source(): BufferedSource = failingSource.buffer()
        }
        Response.Builder()
          .request(req)
          .protocol(Protocol.HTTP_1_1)
          .code(200)
          .message("OK")
          .body(body)
          .build()
      } else {
        assertEquals("bytes=512-", rangeHeader)
        val remaining = payload.copyOfRange(512, payload.size)
        Response.Builder()
          .request(req)
          .protocol(Protocol.HTTP_1_1)
          .code(206)
          .message("Partial Content")
          .header("Content-Range", "bytes 512-${payload.size - 1}/${payload.size}")
          .body(remaining.toResponseBody("video/mp4".toMediaType()))
          .build()
      }
    }

    val client = OkHttpClient.Builder().addInterceptor(flaky3gInterceptor).build()
    val tmpFile = File.createTempFile("weload_qa_resume_206_", ".mp4")
    tmpFile.delete()
    try {
      SocialMediaEngine.downloadFileWithProgress(
        processId = "test-3g-206",
        streamUrl = "https://cdn.example.com/video.mp4",
        refererUrl = "https://www.pornhub.com/view_video.php?viewkey=66293eedd8944",
        dest = tmpFile,
        onProgress = { _, _, _ -> },
        clientOverride = client,
      )
      assertEquals(2, callCount.get())
      assertArrayEquals(payload, tmpFile.readBytes())
    } finally {
      tmpFile.delete()
    }
  }

  @Test
  fun testHttp200FallbackWhenServerIgnoresRangeDoesNotCorruptFile() {
    val payload = "VALID_MP4_HEADER_AND_BODY_CONTENT_1234567890".toByteArray()
    val tmpFile = File.createTempFile("weload_qa_resume_200_", ".mp4")
    tmpFile.writeBytes("PARTIAL_OLD_BYTES".toByteArray())

    val nonRangeServer = Interceptor { chain ->
      val req = chain.request()
      Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(payload.toResponseBody("video/mp4".toMediaType()))
        .build()
    }

    val client = OkHttpClient.Builder().addInterceptor(nonRangeServer).build()
    try {
      SocialMediaEngine.downloadFileWithProgress(
        processId = "test-200-fallback",
        streamUrl = "https://cdn.example.com/non_range.mp4",
        refererUrl = "https://www.facebook.com/",
        dest = tmpFile,
        onProgress = { _, _, _ -> },
        clientOverride = client,
      )
      assertArrayEquals(payload, tmpFile.readBytes())
    } finally {
      tmpFile.delete()
    }
  }

  @Test
  fun testPornhubFlashvarsAndGetMediaQualityExtraction() {
    val sampleHtml = """
      <html><head><meta property="og:title" content="Sample Title - Pornhub.com" /></head>
      <body>
      <script>
      var flashvars_451531011 = {"video_title":"Sample PH Video &amp; Clip","image_url":"https:\/\/ei.phncdn.com\/thumb.jpg","video_duration":"224","mediaDefinitions":[{"defaultQuality":false,"format":"hls","videoUrl":"https:\/\/hv-h.phncdn.com\/hls\/1080P.m3u8","quality":1080},{"defaultQuality":true,"format":"mp4","videoUrl":"https:\/\/www.pornhub.com\/media\/mp4?s=abc","quality":[240,480,720,1080]}]};
      </script>
      </body></html>
    """.trimIndent()

    val sampleMediaJson = """
      [
        {"height":240,"format":"mp4","videoUrl":"https:\/\/ev.phncdn.com\/240p.mp4","quality":"240"},
        {"height":480,"format":"mp4","videoUrl":"https:\/\/ev.phncdn.com\/480p.mp4","quality":"480"},
        {"height":720,"format":"mp4","videoUrl":"https:\/\/ev.phncdn.com\/720p.mp4","quality":"720"},
        {"height":1080,"format":"mp4","videoUrl":"https:\/\/ev.phncdn.com\/1080p.mp4","quality":"1080"}
      ]
    """.trimIndent()

    val extracted = SocialMediaEngine.parsePornhubHtml(
      pageUrl = "https://www.pornhub.com/view_video.php?viewkey=66293eedd8944",
      html = sampleHtml,
      fetchMediaJson = { sampleMediaJson },
    )

    assertEquals("Sample PH Video & Clip", extracted.title)
    assertEquals(224L, extracted.durationSec)
    assertEquals("https://ev.phncdn.com/1080p.mp4", SocialMediaEngine.selectVideoUrlForHeight(extracted, 1080))
    assertEquals("https://ev.phncdn.com/720p.mp4", SocialMediaEngine.selectVideoUrlForHeight(extracted, 720))
    assertEquals("https://ev.phncdn.com/480p.mp4", SocialMediaEngine.selectVideoUrlForHeight(extracted, 480))
    assertEquals("https://ev.phncdn.com/240p.mp4", SocialMediaEngine.selectVideoUrlForHeight(extracted, 240))
  }

  @Test
  fun testYouTubeUrlNormalizationAndWeLoadTranslations() {
    assertEquals(
      "https://www.youtube.com/watch?v=0swQYKi98sU",
      NewPipeEngine.normalizeUrl("https://www.youtube.com/watch?v=0swQYKi98sU&list=RD0swQYKi98sU&start_radio=1"),
    )
    assertEquals(
      "https://www.youtube.com/playlist?list=PL1234567890",
      NewPipeEngine.normalizeUrl("https://www.youtube.com/watch?v=0swQYKi98sU&list=PL1234567890"),
    )

    assertTrue(isSupportedSocialUrl("https://www.pornhub.com/view_video.php?viewkey=66293eedd8944"))
    assertTrue(isSupportedSocialUrl("https://www.threads.net/@user/post/C12345"))
    assertTrue(isSupportedSocialUrl("https://www.linkedin.com/posts/activity-12345"))
    assertTrue(isSupportedSocialUrl("https://x.com/user/status/123456789"))
    assertFalse(isSupportedSocialUrl("https://example.com/not-a-video-host"))

    // Verify WeLoad branding & complete EN + BN translations
    assertEquals("WeLoad", S.t("app_title", "en"))
    assertEquals("WeLoad", S.t("app_title", "bn"))
    assertTrue(S.t("batch_download_btn", "bn").contains("ডাউনলোড"))
    assertTrue(S.t("file_not_found_toast", "en").contains("File not found"))
    assertTrue(S.t("file_not_found_toast", "bn").contains("ফাইলটি"))
  }

  @Test
  fun testSaveFailedLinkAndRenameTask() {
    val failedTask = DownloadManager.saveFailedLink(
      url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
      title = "Initial Failed Video",
      errorMsg = "Simulated network timeout",
    )
    assertEquals(TaskStatus.FAILED, failedTask.status)
    assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", failedTask.url)

    val renamed = DownloadManager.renameTask(failedTask.id, "My Custom WeLoad Video")
    assertTrue(renamed)
    val updated = DownloadManager.tasks.value.first { it.id == failedTask.id }
    assertEquals("My Custom WeLoad Video", updated.title)
    assertEquals("My Custom WeLoad Video", updated.options.customTitle)
    DownloadManager.remove(failedTask.id)
  }

  @Test
  fun testUniversalAnySiteFacebookReelsAndAdultSitesExtraction() {
    val xvHtml = """
      <script>
        html5player.setVideoTitle('Sample XVideos HD Clip');
        html5player.setVideoUrlLow('https://cdn.xvideos.com/low_360p.mp4');
        html5player.setVideoUrlHigh('https://cdn.xvideos.com/high_720p.mp4');
        html5player.setVideoHLS('https://cdn.xvideos.com/hls/master.m3u8');
        html5player.setThumbUrl169('https://cdn.xvideos.com/thumb169.jpg');
      </script>
    """.trimIndent()
    val xvMasterM3u8 = """
      #EXTM3U
      #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080
      hls-1080p.m3u8
      #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x480
      hls-480p.m3u8
    """.trimIndent()
    val xvExtracted = SocialMediaEngine.parseXvideosOrXnxxHtml(
      pageUrl = "https://www.xvideos.com/video12345/sample_clip",
      html = xvHtml,
      fetchHlsMaster = { xvMasterM3u8 },
    )
    assertEquals("Sample XVideos HD Clip", xvExtracted.title)
    assertEquals("https://cdn.xvideos.com/hls/hls-1080p.m3u8", SocialMediaEngine.selectVideoUrlForHeight(xvExtracted, 1080))
    assertEquals("https://cdn.xvideos.com/high_720p.mp4", SocialMediaEngine.selectVideoUrlForHeight(xvExtracted, 720))

    val xhHtml = """
      <meta property="og:title" content="Sample xHamster Video" />
      <script>
        window.initials = {"sources":{"mp4":{"1080p":"https:\/\/cdn.xhamster.com\/1080p.mp4","480p":"https:\/\/cdn.xhamster.com\/480p.mp4"}}};
      </script>
    """.trimIndent()
    val xhExtracted = SocialMediaEngine.parseXHamsterHtml("https://xhamster.com/videos/sample-123", xhHtml)
    assertEquals("https://cdn.xhamster.com/1080p.mp4", SocialMediaEngine.selectVideoUrlForHeight(xhExtracted, 1080))

    // Numeric & hex Unicode HTML entity decoding
    assertEquals("বাংলা গান 🎵", SocialMediaEngine.decodeHtmlEntities("&#2476;&#2494;&#2434;&#2482;&#2494; &#2455;&#2494;&#2472; &#x1F3B5;"))

    val genericSiteHtml = """
      <html>
        <head><title>Custom News &amp; Media Portal</title></head>
        <body>
          <video controls poster="/img/poster.jpg">
            <source src="/media/clip_1080p.mp4" res="1080" type="video/mp4" />
            <source src="/media/clip_480p.mp4" res="480" type="video/mp4" />
          </video>
        </body>
      </html>
    """.trimIndent()
    val genericExtracted = SocialMediaEngine.parseUniversalWebHtml(
      pageUrl = "https://portal.example.org/articles/featured-story",
      html = genericSiteHtml,
      defaultPlatform = "Example",
    )
    assertEquals("Custom News & Media Portal", genericExtracted.title)
    assertEquals("https://portal.example.org/media/clip_1080p.mp4", SocialMediaEngine.selectVideoUrlForHeight(genericExtracted, 1080))
  }

  @Test
  fun testYouTubeMusicAndBestAudioSelection() {
    val ytmUrl = "https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ"
    assertTrue(NewPipeEngine.isYtMusicUrl(ytmUrl))
    assertTrue(isAudioCentricUrl(ytmUrl))
    assertTrue(isSupportedSocialUrl(ytmUrl))
    assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", NewPipeEngine.normalizeUrl(ytmUrl))

    val sampleStreams = listOf(
      NewPipeEngine.YtStream(
        itag = 139, url = "https://yt.example/139.m4a", mimeType = "audio/mp4; codecs=\"mp4a.40.5\"",
        height = 0, bitrate = 48_000, contentLength = 1000L, isVideo = false, isAudio = true, isMp4 = false, isM4a = true, userAgent = "UA",
      ),
      NewPipeEngine.YtStream(
        itag = 140, url = "https://yt.example/140.m4a", mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
        height = 0, bitrate = 128_000, contentLength = 2000L, isVideo = false, isAudio = true, isMp4 = false, isM4a = true, userAgent = "UA",
      ),
      NewPipeEngine.YtStream(
        itag = 251, url = "https://yt.example/251.webm", mimeType = "audio/webm; codecs=\"opus\"",
        height = 0, bitrate = 160_000, contentLength = 2500L, isVideo = false, isAudio = true, isMp4 = false, isM4a = false, userAgent = "UA",
      ),
    )
    assertEquals(251, NewPipeEngine.pickBestAudio(sampleStreams, AudioFormat.MP3)?.itag)
    assertEquals(251, NewPipeEngine.pickBestAudio(sampleStreams, AudioFormat.OPUS)?.itag)
    assertEquals(140, NewPipeEngine.pickBestAudio(sampleStreams, AudioFormat.M4A)?.itag)
  }

  @Test
  fun testPlaylistCapabilitiesAndMusicCoverEmbedding() {
    val mixWatchUrl = "https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ"
    assertEquals("RDAMVMdQw4w9WgXcQ", NewPipeEngine.extractPlaylistId(mixWatchUrl))
    assertEquals("https://www.youtube.com/playlist?list=RDAMVMdQw4w9WgXcQ", NewPipeEngine.normalizeUrl(mixWatchUrl, preferPlaylist = true))

    val bcAlbumHtml = """
      <meta property="og:title" content="Midnight Odyssey, by Neon Horizon" />
      <meta property="og:image" content="https://f4.bcbits.com/img/a12345_10.jpg" />
      <script>
        var TralbumData = {
          "trackinfo": [
            {"title":"01. Starlight","duration":185.0,"title_link":"/track/starlight","file":{"mp3-128":"https://t4.bcbits.com/stream/t1.mp3"}},
            {"title":"02. Hyperdrive","duration":210.4,"title_link":"/track/hyperdrive","file":{"mp3-128":"https://t4.bcbits.com/stream/t2.mp3"}}
          ]
        };
      </script>
    """.trimIndent()
    val bcPlaylist = SocialMediaEngine.parseBandcampPlaylistHtml("https://neonhorizon.bandcamp.com/album/midnight-odyssey", bcAlbumHtml)
    assertNotNull(bcPlaylist)
    assertTrue(bcPlaylist!!.isPlaylist)
    assertEquals(2, bcPlaylist.entries.size)

    val dummyAdtsPayload = byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte(), 0x02, 0x1F, 0xFC.toByte(), 0xAA.toByte(), 0xBB.toByte())
    val fakeJpegCover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4, 0xFF.toByte(), 0xD9.toByte())
    val tmpMp3 = File.createTempFile("weload_id3_cover_", ".mp3")
    try {
      tmpMp3.writeBytes(dummyAdtsPayload)
      val ok1 = NewPipeEngine.embedId3v2CoverAndMetadata(
        audioFile = tmpMp3,
        title = "Nightcall",
        artist = "Kavinsky",
        album = "OutRun",
        coverBytes = fakeJpegCover,
        coverMime = "image/jpeg",
      )
      assertTrue(ok1)
      val taggedBytes1 = tmpMp3.readBytes()
      assertEquals('I'.code.toByte(), taggedBytes1[0])
      assertEquals('D'.code.toByte(), taggedBytes1[1])
      assertEquals('3'.code.toByte(), taggedBytes1[2])
      val sizeAfterFirstTag = taggedBytes1.size
      val ok2 = NewPipeEngine.embedId3v2CoverAndMetadata(
        audioFile = tmpMp3,
        title = "Nightcall",
        artist = "Kavinsky",
        album = "OutRun",
        coverBytes = fakeJpegCover,
        coverMime = "image/jpeg",
      )
      assertTrue(ok2)
      assertEquals(sizeAfterFirstTag, tmpMp3.readBytes().size)
    } finally {
      tmpMp3.delete()
    }
  }

  @Test
  fun testSpotifyTrackBatchUrlsAndContainerSafeId3() {
    val multiPaste = """
      Check out these tracks:
      1) https://music.youtube.com/watch?v=dQw4w9WgXcQ
      2) https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT
      3) https://soundcloud.com/artist/synthwave-midnight-drive,
      Duplicate ignored: https://music.youtube.com/watch?v=dQw4w9WgXcQ
    """.trimIndent()
    val batch = extractAllUrls(multiPaste)
    assertEquals(3, batch.size)

    val spotifyHtml = """
      <html>
        <head>
          <meta property="og:title" content="Blinding Lights" />
          <meta property="og:description" content="The Weeknd · Song · 2020" />
          <meta property="og:image" content="https://i.scdn.co/image/ab67616d0000b2738863bc11d2aa12b54f5aeb36" />
          <meta name="music:duration" content="200" />
        </head>
      </html>
    """.trimIndent()
    val spExtracted = SocialMediaEngine.parseSpotifyTrackHtml(
      pageUrl = "https://open.spotify.com/track/0VjIjW4GlUZAMYd2vXMi3b",
      html = spotifyHtml,
      resolveYouTubeId = { query ->
        assertEquals("The Weeknd - Blinding Lights audio", query)
        "4NRXx6U8ABQ"
      },
    )
    assertEquals("The Weeknd - Blinding Lights", spExtracted.title)
    assertEquals("https://www.youtube.com/watch?v=4NRXx6U8ABQ", spExtracted.audioUrl)
  }

  @Test
  fun testLiveYouTubeVideoAndAudioDownloadNo403() {
    val tmpDir = File(System.getProperty("java.io.tmpdir"), "weload_live_dl_${System.currentTimeMillis()}")
    tmpDir.mkdirs()
    try {
      val testUrl = "https://www.youtube.com/watch?v=jNQXAC9IVRw"
      val info = NewPipeEngine.fetchInfo(testUrl)
      assertTrue("Title should not be blank", info.title.isNotBlank())
      assertTrue("Video heights should not be empty: ${info.videoHeights}", info.videoHeights.isNotEmpty())

      val audioFiles = NewPipeEngine.download(
        processId = "live_audio_test",
        rawUrl = testUrl,
        options = DownloadOptions(type = MediaType.AUDIO, audioFormat = AudioFormat.MP3),
        outDir = tmpDir,
      ) { _, _, _ -> }
      assertTrue("Audio download must return at least 1 file", audioFiles.isNotEmpty())
      val audioFile = audioFiles.first()
      assertTrue("Audio file must exist on disk", audioFile.exists())
      assertTrue("Audio file must be > 50 KB", audioFile.length() > 50_000L)

      val videoFiles = NewPipeEngine.download(
        processId = "live_video_test",
        rawUrl = testUrl,
        options = DownloadOptions(type = MediaType.VIDEO, videoHeight = 360),
        outDir = tmpDir,
      ) { _, _, _ -> }
      assertTrue("Video download must return at least 1 file", videoFiles.isNotEmpty())
      val videoFile = videoFiles.first()
      assertTrue("Video file must exist on disk", videoFile.exists())
      assertTrue("Video file must be > 150 KB", videoFile.length() > 150_000L)
    } finally {
      tmpDir.deleteRecursively()
    }
  }

  @Test
  fun testAllAdultSitesKvsJsonLdAndEncryptedFmp4Hls() {
    // 1. RedTube / YouPorn nested mediaDefinitions with inner quality array [240,480,720,1080]
    val rtHtml = """
      <html><head><meta property="og:title" content="RedTube Sample Video - RedTube.com" /></head>
      <body><script>
        window.page_params = {"playervars":{"mediaDefinitions":[{"defaultQuality":true,"format":"mp4","videoUrl":"https:\/\/www.redtube.com\/media\/mp4?s=xyz","quality":[240,480,720,1080]},{"format":"hls","videoUrl":"https:\/\/hls.redtube.com\/master.m3u8","quality":1080}]}};
      </script></body></html>
    """.trimIndent()
    val rtMediaJson = """
      [
        {"height":480,"format":"mp4","videoUrl":"https:\/\/cdn.redtube.com\/480p.mp4","quality":"480"},
        {"height":1080,"format":"mp4","videoUrl":"https:\/\/cdn.redtube.com\/1080p.mp4","quality":"1080"}
      ]
    """.trimIndent()
    val rtExtracted = SocialMediaEngine.parsePornhubHtml(
      pageUrl = "https://www.redtube.com/1234567",
      html = rtHtml,
      fetchMediaJson = { rtMediaJson },
    )
    assertEquals("RedTube Sample Video", rtExtracted.title)
    assertEquals("https://cdn.redtube.com/1080p.mp4", SocialMediaEngine.selectVideoUrlForHeight(rtExtracted, 1080))
    assertEquals("https://cdn.redtube.com/480p.mp4", SocialMediaEngine.selectVideoUrlForHeight(rtExtracted, 480))

    // 1b. Pornhub / YouPorn 2026 logged-out HLS-only mode (mp4 endpoint returns [], flashvars has inner "};", quality is array)
    val phHlsOnlyHtml = """
      <script>
      var flashvars_999 = {"embedCode":"<iframe src=\"https://www.pornhub.com/embed/123\" onload=\"if(a){b=1;};\"></iframe>","video_title":"PH 2026 HLS Only","mediaDefinitions":[{"format":"mp4","videoUrl":"https://nl.pornhub.com/media/mp4?s=empty","quality":[]},{"format":"hls","videoUrl":"https://ev-h.phncdn.com/hls/master.m3u8?validfrom=1","quality":[240,480,720,1080]}]};
      </script>
    """.trimIndent()
    val phMasterM3u8 = """
      #EXTM3U
      #EXT-X-STREAM-INF:BANDWIDTH=4200000,RESOLUTION=1920x1080
      1080P_4000K.m3u8
      #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=854x480
      480P_1500K.m3u8
    """.trimIndent()
    val phHlsExtracted = SocialMediaEngine.parsePornhubHtml(
      pageUrl = "https://nl.pornhub.com/view_video.php?viewkey=ph999",
      html = phHlsOnlyHtml,
      fetchMediaJson = { u -> if ("/media/mp4" in u) "[]" else phMasterM3u8 },
    )
    assertEquals("PH 2026 HLS Only", phHlsExtracted.title)
    assertEquals("https://ev-h.phncdn.com/hls/1080P_4000K.m3u8", SocialMediaEngine.selectVideoUrlForHeight(phHlsExtracted, 1080))
    assertEquals("https://ev-h.phncdn.com/hls/480P_1500K.m3u8", SocialMediaEngine.selectVideoUrlForHeight(phHlsExtracted, 480))

    // 2. Eporner base-36 hash + 4K/1080p/480p XHR JSON
    val epHash = "0123456789abcdef0123456789abcdef"
    val epB36 = SocialMediaEngine.epornerHashToBase36(epHash)
    assertNotNull(epB36)
    val epHtml = """
      <meta property="og:title" content="Eporner 4K UHD Sample - EPORNER" />
      <script>EP.video.player.vid = 'AbCdEf123'; EP.video.player.hash = '$epHash';</script>
    """.trimIndent()
    val epXhrJson = """
      {"sources":{"mp4":{"2160p (4K)":{"src":"https://s1.eporner.com/2160p.mp4"},"1080p HD":{"src":"https://s1.eporner.com/1080p.mp4"},"480p":{"src":"https://s1.eporner.com/480p.mp4"}}}}
    """.trimIndent()
    val epExtracted = SocialMediaEngine.parseEpornerHtml(
      pageUrl = "https://www.eporner.com/video-AbCdEf123/sample/",
      html = epHtml,
      fetchXhrJson = { vid, b36 ->
        assertEquals("AbCdEf123", vid)
        assertEquals(epB36, b36)
        epXhrJson
      },
    )
    assertEquals("Eporner 4K UHD Sample", epExtracted.title)
    assertEquals("https://s1.eporner.com/2160p.mp4", SocialMediaEngine.selectVideoUrlForHeight(epExtracted, 2160))
    assertEquals("https://s1.eporner.com/1080p.mp4", SocialMediaEngine.selectVideoUrlForHeight(epExtracted, 1080))

    // 3. xHamster modern HLS master playlist extraction
    val xhHlsHtml = """
      <meta property="og:title" content="xHamster HLS Clip" />
      <script>window.initials = {"xplayerSettings":{"sources":{"hls":{"h264":{"url":"https:\/\/cdn.xhamster.desi\/hls\/master.m3u8"}}}}};</script>
    """.trimIndent()
    val xhMasterM3u8 = """
      #EXTM3U
      #EXT-X-STREAM-INF:BANDWIDTH=5200000,RESOLUTION=1920x1080
      1080p.h264.mp4.m3u8
      #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=854x480
      480p.h264.mp4.m3u8
    """.trimIndent()
    val xhHls = SocialMediaEngine.parseXHamsterHtml("https://xhamster42.com/videos/hls-clip-99", xhHlsHtml) { xhMasterM3u8 }
    assertEquals("https://cdn.xhamster.desi/hls/1080p.h264.mp4.m3u8", SocialMediaEngine.selectVideoUrlForHeight(xhHls, 1080))
    assertEquals("https://cdn.xhamster.desi/hls/480p.h264.mp4.m3u8", SocialMediaEngine.selectVideoUrlForHeight(xhHls, 480))

    // 4. Beeg & Motherless
    val beegExtracted = SocialMediaEngine.parseBeegHtml(
      pageUrl = "https://beeg.com/-12345678",
      html = """<script>var fc = {"sf_name":"Beeg HD Sample","fl_cdn_1080":"media/1080.mp4","fl_cdn_480":"media/480.mp4"};</script>""",
    )
    assertEquals("Beeg HD Sample", beegExtracted.title)
    assertEquals("https://video.beeg.com/media/1080.mp4", SocialMediaEngine.selectVideoUrlForHeight(beegExtracted, 1080))

    val mlExtracted = SocialMediaEngine.parseMotherlessHtml(
      pageUrl = "https://motherless.com/ABC1234",
      html = """<title>Motherless Clip</title><script>__fileurl = 'https://cdn5-videos.motherlessmedia.com/videos/ABC1234.mp4';</script>""",
    )
    assertEquals("https://cdn5-videos.motherlessmedia.com/videos/ABC1234.mp4", mlExtracted.hdVideoUrl)

    // 5. KVS function/0/ + JSON-LD VideoObject + protocol-relative iframe (HQPorner/mydaddy style)
    val kvsHtml = """
      <script type="application/ld+json">
        {"@type":"VideoObject","name":"KVS Tube 1080p","thumbnailUrl":"https://cdn.porntrex.com/thumb.jpg","duration":"PT12M34S"}
      </script>
      <script>
        var flashvars = {
          video_url: 'function/0/https://cdn.porntrex.com/get_file/480p.mp4/',
          video_url_text: '480p',
          video_alt_url2: 'function/0/https://cdn.porntrex.com/get_file/1080p.mp4/',
          video_alt_url2_text: '1080p HD'
        };
      </script>
    """.trimIndent()
    val kvsExtracted = SocialMediaEngine.parseUniversalWebHtml("https://www.porntrex.com/video/123/sample", kvsHtml, "Porntrex")
    assertEquals("KVS Tube 1080p", kvsExtracted.title)
    assertEquals(754L, kvsExtracted.durationSec)
    assertEquals("https://cdn.porntrex.com/get_file/1080p.mp4/", SocialMediaEngine.selectVideoUrlForHeight(kvsExtracted, 1080))
    assertEquals("https://cdn.porntrex.com/get_file/480p.mp4/", SocialMediaEngine.selectVideoUrlForHeight(kvsExtracted, 480))

    // 6. Supported URL mirror checks
    assertTrue(isSupportedSocialUrl("https://xvideos53.com/video.abc/clip"))
    assertTrue(isSupportedSocialUrl("https://xhamster19.com/videos/clip-1"))
    assertTrue(isSupportedSocialUrl("https://www.eporner.com/video-xyz/clip/"))
    assertTrue(isSupportedSocialUrl("https://www.hqporner.com/hdporn/123-clip.html"))
    assertTrue(isSupportedSocialUrl("https://missav.ws/en/abc-123"))

    // 7. Fragmented MP4 (#EXT-X-MAP) + RFC 8216 AES-128 HLS download verification
    val initHeader = "FTYP_MOOV_INIT_HEADER_".toByteArray()
    val plainSeg0 = "DECRYPTED_FMP4_SEGMENT_ZERO_PAYLOAD".toByteArray()
    val aesKey = ByteArray(16) { (it + 1).toByte() }
    val aesIv = ByteArray(16) { 0 }.also { it[15] = 7 } // MEDIA-SEQUENCE = 7
    val encryptedSeg0 = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
      init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), IvParameterSpec(aesIv))
      doFinal(plainSeg0)
    }
    val mediaM3u8 = """
      #EXTM3U
      #EXT-X-VERSION:7
      #EXT-X-MEDIA-SEQUENCE:7
      #EXT-X-MAP:URI="init.mp4"
      #EXT-X-KEY:METHOD=AES-128,URI="enc.key"
      #EXTINF:4.0,
      seg0.m4s
      #EXT-X-ENDLIST
    """.trimIndent()

    val hlsMockClient = OkHttpClient.Builder().addInterceptor { chain ->
      val path = chain.request().url.encodedPath
      val (bodyBytes, mime) = when {
        path.endsWith("stream.m3u8") -> mediaM3u8.toByteArray() to "application/vnd.apple.mpegurl"
        path.endsWith("init.mp4") -> initHeader to "video/mp4"
        path.endsWith("enc.key") -> aesKey to "application/octet-stream"
        path.endsWith("seg0.m4s") -> encryptedSeg0 to "video/iso.segment"
        else -> ByteArray(0) to "application/octet-stream"
      }
      Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(bodyBytes.toResponseBody(mime.toMediaType()))
        .build()
    }.build()

    val outHlsFile = File.createTempFile("weload_fmp4_aes_", ".mp4")
    val segIdxFile = File.createTempFile("weload_fmp4_aes_", ".seg")
    outHlsFile.delete()
    segIdxFile.delete()
    try {
      SocialMediaEngine.downloadHlsM3u8ToFile(
        processId = "test-hls-fmp4-aes",
        m3u8Url = "https://cdn.example.org/hls/stream.m3u8",
        refererUrl = "https://example.org/",
        dest = outHlsFile,
        segIndexFile = segIdxFile,
        onProgress = { _, _, _ -> },
        clientOverride = hlsMockClient,
      )
      assertArrayEquals(initHeader + plainSeg0, outHlsFile.readBytes())
    } finally {
      outHlsFile.delete()
      segIdxFile.delete()
    }
  }

  @Test
  fun testMergedWebViewExtractorBrowserAdBlockerAndVariantQueue() {
    // 1. Master HLS .m3u8 variant expansion & height inference
    val masterM3u8 = """
      #EXTM3U
      #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080
      1080P_4000K.m3u8
      #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720
      720P_2000K.m3u8
      #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x480
      480P_1000K.m3u8
      #EXT-X-STREAM-INF:BANDWIDTH=500000,RESOLUTION=426x240
      240P_400K.m3u8
    """.trimIndent()
    val variants = WebViewExtractorEngine.parseMasterM3u8Variants(
      masterM3u8,
      "https://ev-h.phncdn.com/hls/videos/202612/master.m3u8?validfrom=123",
    )
    assertEquals(4, variants.size)
    assertEquals(1080, variants[0].height)
    assertEquals("HLS Stream", variants[0].badgeText)
    assertEquals("Full HD", variants[0].qualityDescription)
    assertTrue(variants[0].videoUrl.startsWith("https://ev-h.phncdn.com/hls/videos/202612/1080P_4000K.m3u8"))

    // 2. Site name & viewKey parsing across tube sites
    assertEquals("Pornhub", WebViewExtractorEngine.inferSiteName("https://rt.pornhub.com/view_video.php?viewkey=66293eedd8944"))
    assertEquals("66293eedd8944", WebViewExtractorEngine.parseViewKey("https://rt.pornhub.com/view_video.php?viewkey=66293eedd8944"))
    assertEquals("xHamster", WebViewExtractorEngine.inferSiteName("https://xhwebsite.com/videos/sample-clip-98765"))

    // 3. 3-Layer AdBlocker Shield: blocks ad networks & cam popups, never blocks real CDN streams or normal web domains
    assertTrue(BrowserTabManager.isBlockedAdRequest("https://syndication.exoclick.com/ads.js"))
    assertTrue(BrowserTabManager.isBlockedAdRequest("https://ptj.tjunky.com/banner_ad"))
    assertTrue(BrowserTabManager.isPrerollVastRequest("https://ads.trafficjunky.net/vast.xml?zone=1"))
    assertFalse(BrowserTabManager.isBlockedAdRequest("https://ev-h.phncdn.com/hls/videos/1080p.m3u8"))
    assertFalse(BrowserTabManager.isBlockedAdOrRedirect("https://www.porntrex.com/video/123/sample/", "https://www.xvideos.com/"))
    assertTrue(BrowserTabManager.isBlockedAdOrRedirect("https://go.adtracker.example/click.php?aff_id=99", "https://www.xvideos.com/"))

    // 4. Live Browser detected JSON parsing (Direct MP4 sorted ahead of HLS Stream)
    val liveJson = """
      {
        "pageUrl": "https://www.xvideos.com/video999/test_clip",
        "title": "Live Browser Sniffed Clip - XVIDEOS.COM",
        "thumb": "https:\/\/cdn.xvideos.com\/thumb.jpg",
        "duration": 185,
        "uploader": "XVideos",
        "defs": [
          {"quality": "1080", "videoUrl": "https:\/\/cdn.xvideos.com\/hls\/1080p.m3u8", "format": "hls"},
          {"quality": "720", "videoUrl": "https:\/\/cdn.xvideos.com\/mp4\/720p.mp4", "format": "mp4"}
        ]
      }
    """.trimIndent()
    val detected = BrowserTabManager.parseDetectedVideoJson(liveJson, emptySet(), WebViewExtractorEngine.DEFAULT_MOBILE_UA)
    assertNotNull(detected)
    assertEquals("Live Browser Sniffed Clip", detected!!.title)
    assertEquals("MP4", detected.variants.first().formatType)
    assertEquals(720, detected.variants.first().height)

    // 5. Enqueue variant preserves stream URL when distinct from pageUrl, and omits directStreamUrl when equal to pageUrl (e.g. YouTube)
    val ytPage = "https://m.youtube.com/watch?v=dQw4w9WgXcQ"
    DownloadManager.enqueueVariant(
      pageUrl = ytPage,
      title = "YT Browser Fetch Test",
      thumbnail = null,
      uploader = "YouTube",
      cookies = "",
      userAgent = WebViewExtractorEngine.DEFAULT_MOBILE_UA,
      variant = VideoStreamVariant("720p", 720, "MP4", ytPage),
    )
    val queuedYt = DownloadManager.tasks.value.first { it.url == ytPage }
    assertEquals(null, queuedYt.options.directStreamUrl)
    assertEquals(720, queuedYt.options.videoHeight)
    DownloadManager.remove(queuedYt.id)
  }
}

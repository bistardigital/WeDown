package com.weload.app

import com.weload.app.browser.BrowserTabManager
import com.weload.app.data.AppUpdater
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
import org.junit.Assert.assertNull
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
        refererUrl = "https://vimeo.com/123456789",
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
  fun testYouTubeUrlNormalizationAndWeLoadTranslations() {
    assertEquals(
      "https://www.youtube.com/watch?v=0swQYKi98sU",
      NewPipeEngine.normalizeUrl("https://www.youtube.com/watch?v=0swQYKi98sU&list=RD0swQYKi98sU&start_radio=1"),
    )
    assertEquals(
      "https://www.youtube.com/playlist?list=PL1234567890",
      NewPipeEngine.normalizeUrl("https://www.youtube.com/watch?v=0swQYKi98sU&list=PL1234567890"),
    )

    assertTrue(isSupportedSocialUrl("https://www.facebook.com/reel/1234567890"))
    assertTrue(isSupportedSocialUrl("https://www.instagram.com/reel/C12345678/"))
    assertTrue(isSupportedSocialUrl("https://www.threads.net/@user/post/C12345"))
    assertTrue(isSupportedSocialUrl("https://www.linkedin.com/posts/activity-12345"))
    assertTrue(isSupportedSocialUrl("https://x.com/user/status/123456789"))
    assertTrue(isSupportedSocialUrl("https://vimeo.com/987654321"))
    assertTrue(isSupportedSocialUrl("https://www.dailymotion.com/video/x8abcde"))
    assertTrue(isSupportedSocialUrl("https://media.example.org/view_video.php?viewkey=abc123"))
    assertFalse(isSupportedSocialUrl("https://example.com/not-a-video-host"))
    assertFalse(isSupportedSocialUrl("https://wa.me/8801600160191"))
    assertEquals("https://wa.me/8801600160191", com.weload.app.ui.extractUrl("Link: https://wa.me/8801600160191`"))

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
  fun testUniversalHtml5JsonLdAndHlsMasterExtraction() {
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
    assertEquals("https://portal.example.org/media/clip_480p.mp4", SocialMediaEngine.selectVideoUrlForHeight(genericExtracted, 480))

    val jsonLdHtml = """
      <html>
        <head>
          <script type="application/ld+json">
            {"@type":"VideoObject","name":"Documentary 1080p","thumbnailUrl":"https://cdn.media.example.org/thumb.jpg","duration":"PT12M34S","contentUrl":"https://cdn.media.example.org/streams/doc_1080p.mp4"}
          </script>
        </head>
      </html>
    """.trimIndent()
    val ldExtracted = SocialMediaEngine.parseUniversalWebHtml(
      pageUrl = "https://media.example.org/watch/doc-123",
      html = jsonLdHtml,
      defaultPlatform = "MediaPortal",
    )
    assertEquals("Documentary 1080p", ldExtracted.title)
    assertEquals(754L, ldExtracted.durationSec)
    assertEquals("https://cdn.media.example.org/streams/doc_1080p.mp4", SocialMediaEngine.selectVideoUrlForHeight(ldExtracted, 1080))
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
  fun testEncryptedFmp4HlsDownload() {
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
  fun testWebViewExtractorBrowserAdBlockerAndVariantQueue() {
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
      "https://cdn.vimeocdn.com/hls/videos/202612/master.m3u8?token=123",
    )
    assertEquals(4, variants.size)
    assertEquals(1080, variants[0].height)
    assertEquals("HLS Stream", variants[0].badgeText)
    assertEquals("Full HD", variants[0].qualityDescription)
    assertTrue(variants[0].videoUrl.startsWith("https://cdn.vimeocdn.com/hls/videos/202612/1080P_4000K.m3u8"))

    // 2. Site name & viewKey parsing across mainstream sites
    assertEquals("Vimeo", WebViewExtractorEngine.inferSiteName("https://vimeo.com/987654321"))
    assertEquals("987654321", WebViewExtractorEngine.parseViewKey("https://vimeo.com/987654321"))
    assertEquals("Dailymotion", WebViewExtractorEngine.inferSiteName("https://www.dailymotion.com/video/x8abcde"))
    assertEquals("https://duckduckgo.com/", BrowserTabManager.DEFAULT_HOME_URL)

    // 3. 3-Layer AdBlocker Shield: blocks ad networks & popups, never blocks real CDN streams or normal web domains
    assertTrue(BrowserTabManager.isBlockedAdRequest("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
    assertTrue(BrowserTabManager.isBlockedAdRequest("https://cdn.popads.net/pop.js"))
    assertTrue(BrowserTabManager.isPrerollVastRequest("https://ads.example.net/vast.xml?zone=1"))
    assertFalse(BrowserTabManager.isBlockedAdRequest("https://cdn.vimeocdn.com/hls/videos/1080p.m3u8"))
    assertFalse(BrowserTabManager.isBlockedAdOrRedirect("https://vimeo.com/123456", "https://www.dailymotion.com/"))
    assertTrue(BrowserTabManager.isBlockedAdOrRedirect("https://go.adtracker.example/click.php?aff_id=99", "https://www.dailymotion.com/"))

    // 4. Live Browser detected JSON parsing (Direct MP4 sorted ahead of HLS Stream)
    val liveJson = """
      {
        "pageUrl": "https://www.dailymotion.com/video/x8abcde",
        "title": "Live Browser Sniffed Clip",
        "thumb": "https:\/\/cdn.dmcdn.net\/thumb.jpg",
        "duration": 185,
        "uploader": "Dailymotion",
        "defs": [
          {"quality": "1080", "videoUrl": "https:\/\/cdn.dmcdn.net\/hls\/1080p.m3u8", "format": "hls"},
          {"quality": "720", "videoUrl": "https:\/\/cdn.dmcdn.net\/mp4\/720p.mp4", "format": "mp4"}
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

    // 6. GitHub In-App Updater semantic version comparison & release JSON parsing
    assertTrue(AppUpdater.isNewerVersion("v1.6.4", "1.6.3"))
    assertTrue(AppUpdater.isNewerVersion("2.0.0", "1.6.4"))
    assertFalse(AppUpdater.isNewerVersion("v1.6.4", "1.6.4"))
    assertFalse(AppUpdater.isNewerVersion("v1.5.0", "1.6.4"))
    val parsedRel = AppUpdater.parseReleaseJson(
      """{"tag_name":"v1.6.4","name":"WeLoad v1.6.4","body":"Notes","html_url":"https://github.com/bistardigital/WeDown/releases/tag/v1.6.4","assets":[{"name":"WeLoad-v1.6.4.apk","size":15000000,"browser_download_url":"https://github.com/bistardigital/WeDown/releases/download/v1.6.4/WeLoad-v1.6.4.apk","digest":"sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}]}"""
    )
    assertEquals("1.6.4", parsedRel.version)
    assertEquals("https://github.com/bistardigital/WeDown/releases/download/v1.6.4/WeLoad-v1.6.4.apk", parsedRel.apkDownloadUrl)
    assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", parsedRel.apkSha256)

    // Short-link host recognition
    assertTrue(isSupportedSocialUrl("https://spotify.link/abc123XYZ"))
    assertTrue(isAudioCentricUrl("https://spotify.link/abc123XYZ"))
    assertTrue(isSupportedSocialUrl("https://dai.ly/x84sh87"))
  }

  @Test
  fun testYtMusicWebRemixParserArtistAlbumAndContinuation() {
    val artistAndPlaylistJson = """
      {
        "header": {
          "musicImmersiveHeaderRenderer": {
            "title": {"runs": [{"text": "The Weeknd"}]},
            "thumbnail": {"musicThumbnailRenderer": {"thumbnail": {"thumbnails": [{"url": "https://lh3.googleusercontent.com/art=w544-h544-l90-rj", "width": 544, "height": 544}]}}}
          }
        },
        "contents": {
          "musicResponsiveHeaderRenderer": {
            "title": {"runs": [{"text": "After Hours"}]},
            "straplineTextOne": {"runs": [{"text": "The Weeknd"}]}
          },
          "items": [
            {
              "musicResponsiveListItemRenderer": {
                "playlistItemData": {"videoId": "4NRXx6U8ABQ"},
                "flexColumns": [
                  {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Blinding Lights"}]}}},
                  {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "The Weeknd • 3:20"}]}}}
                ]
              }
            }
          ],
          "continuations": [
            {"nextContinuationData": {"continuation": "TOK_NEXT_123"}}
          ]
        }
      }
    """.trimIndent()
    val parsed = NewPipeEngine.parseWebRemixMusicJson(artistAndPlaylistJson, ytMusic = true)
    assertEquals("The Weeknd", parsed.artistTitle)
    assertEquals("After Hours", parsed.playlistTitle)
    assertEquals("The Weeknd", parsed.playlistAuthor)
    assertEquals("TOK_NEXT_123", parsed.continuationToken)
    assertEquals(1, parsed.entries.size)
    assertEquals("https://music.youtube.com/watch?v=4NRXx6U8ABQ", parsed.entries[0].url)
    assertEquals(200L, parsed.entries[0].durationSec)

    val modernContJson = """
      {
        "continuationItemRenderer": {
          "continuationEndpoint": {
            "continuationCommand": {"token": "MODERN_CONT_456"}
          }
        }
      }
    """.trimIndent()
    val parsedCont = NewPipeEngine.parseWebRemixMusicJson(modernContJson, ytMusic = true)
    assertEquals("MODERN_CONT_456", parsedCont.continuationToken)
  }

  @Test
  fun testFacebookProgressiveAndDashMpdParsing() {
    val progHtml = """
      <html>
        <head><meta property="og:title" content="FB Clip" /></head>
        <script>
          {"progressive_url":"https:\/\/video.fbcdn.net\/sd_clip.mp4","metadata":{"quality":"SD"}}
          {"progressive_url":"https:\/\/video.fbcdn.net\/hd_clip.mp4","metadata":{"quality":"HD"}}
        </script>
      </html>
    """.trimIndent()
    val fbProg = SocialMediaEngine.parseFacebookHtml("https://www.facebook.com/watch/?v=123", progHtml)
    assertNotNull(fbProg)
    assertEquals("https://video.fbcdn.net/hd_clip.mp4", fbProg!!.hdVideoUrl)
    assertEquals("https://video.fbcdn.net/sd_clip.mp4", fbProg.sdVideoUrl)

    val dashMpd = """
      \u003c?xml version=\"1.0\"?\u003e\u003cMPD\u003e
      \u003cAdaptationSet contentType=\"video\" mimeType=\"video\/mp4\"\u003e
        \u003cRepresentation width=\"1920\" height=\"1080\" bandwidth=\"4000000\" codecs=\"av01.0.08M.08\"\u003e
          \u003cBaseURL\u003ehttps:\/\/video.fbcdn.net\/av1_1080.mp4\u003c\/BaseURL\u003e
        \u003c\/Representation\u003e
        \u003cRepresentation width=\"720\" height=\"1280\" bandwidth=\"1800000\" codecs=\"avc1.4d401f\"\u003e
          \u003cBaseURL\u003ehttps:\/\/video.fbcdn.net\/h264_720.mp4?a=1\u0026amp;b=2\u003c\/BaseURL\u003e
        \u003c\/Representation\u003e
      \u003c\/AdaptationSet\u003e
      \u003cAdaptationSet contentType=\"audio\" mimeType=\"audio\/mp4\"\u003e
        \u003cRepresentation bandwidth=\"128000\" codecs=\"mp4a.40.2\"\u003e
          \u003cBaseURL\u003ehttps:\/\/video.fbcdn.net\/audio_128.m4a\u003c\/BaseURL\u003e
        \u003c\/Representation\u003e
      \u003c\/AdaptationSet\u003e
      \u003c\/MPD\u003e
    """.trimIndent()
    val dash = SocialMediaEngine.parseDashManifestMpd(dashMpd)
    assertNull(dash.videoByHeight[1080]) // av01 excluded for MediaMuxer compatibility
    assertEquals("https://video.fbcdn.net/h264_720.mp4?a=1&b=2", dash.videoByHeight[720])
    assertEquals("https://video.fbcdn.net/audio_128.m4a", dash.bestAudioUrl)

    val dashHtml = """<html><head><title>FB Reel</title></head><script>{"dash_manifest":"$dashMpd"}</script></html>"""
    val fbDash = SocialMediaEngine.parseFacebookHtml("https://www.facebook.com/reel/999", dashHtml)
    assertNotNull(fbDash)
    assertEquals("https://video.fbcdn.net/audio_128.m4a", fbDash!!.pairedAudioByVideoUrl["https://video.fbcdn.net/h264_720.mp4?a=1&b=2"])
  }

  @Test
  fun testFxTwitterSpotifyEmbedRedditAndCookieDomainKey() {
    val fxJson = """
      {
        "tweet": {
          "text": "Sample X Video\nSecond line",
          "author": {"name": "WeLoad Tester", "screen_name": "weload"},
          "media": {
            "videos": [{
              "url": "https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/clip.mp4",
              "thumbnail_url": "https://pbs.twimg.com/thumb.jpg",
              "duration": 18.5,
              "variants": [
                {"content_type": "video/mp4", "url": "https://video.twimg.com/ext_tw_video/1/pu/vid/480x852/sd.mp4"},
                {"content_type": "video/mp4", "url": "https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/hd.mp4"}
              ]
            }]
          }
        }
      }
    """.trimIndent()
    val xRes = SocialMediaEngine.parseFxTwitterJson("https://x.com/weload/status/123456", "123456", fxJson)
    assertNotNull(xRes)
    assertEquals("Sample X Video", xRes!!.title)
    assertEquals("https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/hd.mp4", xRes.hdVideoUrl)

    val spTrackEmbed = """
      <html><script id="__NEXT_DATA__" type="application/json">
      {"props":{"pageProps":{"state":{"data":{"entity":{
        "name":"Starboy",
        "artists":[{"name":"The Weeknd"}],
        "duration":230000,
        "visualIdentity":{"image":[{"url":"https://i.scdn.co/image/cover640","maxWidth":640,"maxHeight":640}]}
      }}}}}}
      </script></html>
    """.trimIndent()
    val spTrack = SocialMediaEngine.parseSpotifyEmbedTrackHtml(
      pageUrl = "https://open.spotify.com/track/7MXVkk9YMctZqd1Srtv4MB",
      embedHtml = spTrackEmbed,
      resolveYouTubeId = { q ->
        assertEquals("The Weeknd - Starboy audio", q)
        "34Na4j8AVgA"
      },
    )
    assertNotNull(spTrack)
    assertEquals("The Weeknd - Starboy", spTrack!!.title)
    assertEquals("https://www.youtube.com/watch?v=34Na4j8AVgA", spTrack.audioUrl)
    assertEquals(230L, spTrack.durationSec)

    val spListEmbed = """
      <html><script id="__NEXT_DATA__" type="application/json">
      {"props":{"pageProps":{"state":{"data":{"entity":{
        "name":"My Favorites",
        "subtitle":"Spotify",
        "trackList":[
          {"uri":"spotify:track:AAA111","title":"Song One","subtitle":"Artist A","duration":180000},
          {"uri":"spotify:track:BBB222","title":"Song Two","subtitle":"Artist B","duration":210000}
        ]
      }}}}}}
      </script></html>
    """.trimIndent()
    val spList = SocialMediaEngine.parseSpotifyEmbedCollectionHtml("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M", spListEmbed)
    assertNotNull(spList)
    assertEquals(2, spList!!.entries.size)
    assertEquals("https://open.spotify.com/track/AAA111", spList.entries[0].url)

    val redditHtml = """
      <html>
        <head><meta property="og:title" content="Funny Cat" /></head>
        <body><shreddit-player src="https://v.redd.it/xyz123/DASH_720.mp4"></shreddit-player></body>
      </html>
    """.trimIndent()
    val rdRes = SocialMediaEngine.parseRedditHtml("https://www.reddit.com/r/cats/comments/abc/funny/", redditHtml)
    assertNotNull(rdRes)
    assertEquals("https://v.redd.it/xyz123/DASH_720.mp4", rdRes!!.hdVideoUrl)

    assertEquals("bbc.co.uk", SocialMediaEngine.cookieDomainKey("www.bbc.co.uk"))
    assertEquals("prothomalo.com.bd", SocialMediaEngine.cookieDomainKey("en.prothomalo.com.bd"))
    assertEquals("facebook.com", SocialMediaEngine.cookieDomainKey("m.facebook.com"))
  }
}

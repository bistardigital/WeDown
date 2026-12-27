package com.weload.app.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Pure Kotlin/JVM extractor and downloader for:
 * - Facebook (Video, Watch, Reels, Share)
 * - Instagram (Reels, Post, IGTV, Share)
 * - Threads (threads.net / threads.com)
 * - LinkedIn (linkedin.com / lnkd.in posts & native videos)
 * - X / Twitter (x.com / twitter.com / t.co status videos & GIFs)
 * - TikTok (tiktok.com / vm.tiktok.com / vt.tiktok.com HD watermark-free)
 * - Spotify, SoundCloud, Bandcamp (1:1 Cover Art & ID3v2 Audio)
 * - Reddit, Pinterest, Vimeo, Dailymotion & generic OpenGraph/Schema.org/HTML5/HLS video pages
 *
 * Includes:
 * - Byte-level HTTP Range Pause/Resume & HLS segment-level Pause/Resume
 * - 5x Exponential Backoff retry for slow 3G / packet drops
 * - Automatic signed-URL cache eviction & refresh on HTTP 401/403/410
 */
object SocialMediaEngine {

  @Volatile private var appContext: Context? = null
  private val canceledIds = ConcurrentHashMap.newKeySet<String>()
  private val streamCache = ConcurrentHashMap<String, ExtractedSocialMedia>()
  private val json = Json { ignoreUnknownKeys = true }

  private const val CACHE_TTL_MS = 10 * 60 * 1000L
  private const val MAX_RETRIES = 5

  internal data class ExtractedSocialMedia(
    val url: String,
    val title: String,
    val uploader: String,
    val thumbnail: String?,
    val durationSec: Long? = null,
    val hdVideoUrl: String?,
    val sdVideoUrl: String?,
    val audioUrl: String?,
    val qualityMap: Map<Int, String> = emptyMap(),
    val streamVariants: List<VideoStreamVariant> = emptyList(),
    val pairedAudioByVideoUrl: Map<String, String> = emptyMap(),
    val cookies: String = "",
    val userAgent: String = DESKTOP_UA,
    val timestampMs: Long = System.currentTimeMillis(),
  )

  private class ExpiredStreamException(message: String) : IOException(message)

  private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

  private val MULTI_LABEL_PUBLIC_SUFFIXES = setOf(
    "co.uk", "org.uk", "ac.uk", "gov.uk",
    "com.au", "net.au", "org.au", "edu.au",
    "com.bd", "org.bd", "gov.bd", "edu.bd", "net.bd",
    "com.br", "co.in", "net.in", "org.in",
    "co.jp", "co.nz", "co.za", "com.pk", "com.sg",
    "com.tr", "com.mx", "com.ph", "com.vn", "com.my",
    "com.tw", "com.hk", "co.id", "co.kr", "co.il",
  )

  internal fun cookieDomainKey(host: String): String {
    val h = host.lowercase().removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
    val parts = h.split('.').filter { it.isNotEmpty() }
    if (parts.size >= 3) {
      val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
      if (lastTwo in MULTI_LABEL_PUBLIC_SUFFIXES) {
        return parts.takeLast(3).joinToString(".")
      }
    }
    return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else h
  }

  private val ipv4FirstDns = object : Dns {
    override fun lookup(hostname: String) =
      Dns.SYSTEM.lookup(hostname).sortedByDescending { it is java.net.Inet4Address }
  }

  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .dns(ipv4FirstDns)
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(45, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .followRedirects(true)
    .followSslRedirects(true)
    .cookieJar(object : CookieJar {
      override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val domain = cookieDomainKey(url.host)
        val list = cookieStore.getOrPut(domain) { mutableListOf() }
        synchronized(list) {
          list.removeAll { existing -> cookies.any { it.name == existing.name } }
          list.addAll(cookies.filter { it.value.isNotEmpty() && it.value != "deleted" })
        }
      }

      override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val domain = cookieDomainKey(url.host)
        val list = cookieStore[domain] ?: return emptyList()
        synchronized(list) {
          return list.toList()
        }
      }
    })
    .build()

  private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
  private const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

  fun init(context: Context) {
    appContext = context.applicationContext
  }

  fun isSocialUrl(url: String): Boolean {
    val u = url.lowercase()
    return !("youtube.com" in u || "youtu.be" in u)
  }

  fun cancel(processId: String): Boolean = canceledIds.add(processId)

  fun clearCaches() {
    streamCache.clear()
    cookieStore.clear()
  }

  /** Removes any partial files for a canceled or deleted task. */
  fun cleanupTaskFiles(processId: String) {
    val dir = appContext?.cacheDir?.let { File(it, "social_work") } ?: return
    if (!dir.exists()) return
    dir.listFiles()?.forEach { f ->
      if (processId in f.name) {
        runCatching { f.delete() }
      }
    }
  }

  internal fun isAudioPlatformOrFileUrl(rawUrl: String): Boolean {
    val u = rawUrl.trim().lowercase()
    val clean = u.substringBefore("?").substringBefore("#")
    return "music.youtube.com" in u ||
      "soundcloud.com" in u || "on.soundcloud.com" in u ||
      "bandcamp.com" in u ||
      "audiomack.com" in u || "mixcloud.com" in u || "open.spotify.com" in u || "spotify.link" in u ||
      clean.endsWith(".mp3") || clean.endsWith(".m4a") || clean.endsWith(".flac") ||
      clean.endsWith(".wav") || clean.endsWith(".opus") || clean.endsWith(".ogg") || clean.endsWith(".aac")
  }

  fun fetchInfo(rawUrl: String): MediaInfo {
    val cleanUrl = rawUrl.trim()
    val u = cleanUrl.lowercase()

    // Check multi-track playlists/albums on Bandcamp (/album/), SoundCloud (/sets/), or Spotify (/playlist/ & /album/)
    if ("bandcamp.com" in u && "/album/" in u) {
      val albumInfo = runCatching {
        val html = fetchHtmlWithHeaders(cleanUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
        parseBandcampPlaylistHtml(cleanUrl, html)
      }.getOrNull()
      if (albumInfo != null && albumInfo.entries.isNotEmpty()) {
        return albumInfo
      }
    }
    if (("soundcloud.com" in u || "on.soundcloud.com" in u) && "/sets/" in u) {
      val setInfo = runCatching { extractSoundCloudSetPlaylist(cleanUrl) }.getOrNull()
      if (setInfo != null && setInfo.entries.isNotEmpty()) {
        return setInfo
      }
    }
    if ("open.spotify.com" in u || "spotify.link" in u) {
      val spResolved = if ("spotify.link" in u) resolveFinalUrl(cleanUrl) else cleanUrl
      val spLower = spResolved.lowercase()
      if ("/playlist/" in spLower || "/album/" in spLower) {
        val spListInfo = runCatching { extractSpotifyCollectionPlaylist(spResolved) }.getOrNull()
        if (spListInfo != null && spListInfo.entries.isNotEmpty()) {
          return spListInfo
        }
      }
    }

    val extracted = extractWithCache(rawUrl, forceRefresh = false)
    val heights = mutableListOf<Int>()
    if (extracted.qualityMap.isNotEmpty()) {
      heights.addAll(extracted.qualityMap.keys.sortedDescending())
    } else {
      if (!extracted.hdVideoUrl.isNullOrBlank()) heights.add(1080)
      if (!extracted.sdVideoUrl.isNullOrBlank() && extracted.sdVideoUrl != extracted.hdVideoUrl) {
        heights.add(720)
      }
      if (heights.isEmpty()) heights.addAll(listOf(1080, 720, 480))
    }

    val audioCentric = isAudioPlatformOrFileUrl(rawUrl) ||
      (!extracted.audioUrl.isNullOrBlank() && extracted.qualityMap.isEmpty())

    val resolvedVariants = if (extracted.streamVariants.isNotEmpty()) {
      extracted.streamVariants
    } else if (!audioCentric) {
      buildVariantsFromExtracted(extracted)
    } else {
      emptyList()
    }

    return MediaInfo(
      url = extracted.url,
      title = extracted.title,
      uploader = extracted.uploader,
      thumbnail = extracted.thumbnail,
      durationSec = extracted.durationSec,
      isPlaylist = false,
      videoHeights = heights,
      streamVariants = resolvedVariants,
      cookies = extracted.cookies,
      userAgent = extracted.userAgent,
      isAudioCentric = audioCentric,
    )
  }

  private fun buildVariantsFromExtracted(extracted: ExtractedSocialMedia): List<VideoStreamVariant> {
    val list = mutableListOf<VideoStreamVariant>()
    if (extracted.qualityMap.isNotEmpty()) {
      for ((h, u) in extracted.qualityMap.entries.sortedByDescending { it.key }) {
        if (u.isBlank()) continue
        val fmt = if (".m3u8" in u.lowercase()) "HLS" else "MP4"
        list.add(VideoStreamVariant(quality = "${h}p", height = h, formatType = fmt, videoUrl = u))
      }
    } else {
      extracted.hdVideoUrl?.takeIf { it.isNotBlank() }?.let { u ->
        list.add(VideoStreamVariant("1080p", 1080, if (".m3u8" in u.lowercase()) "HLS" else "MP4", u))
      }
      extracted.sdVideoUrl?.takeIf { it.isNotBlank() && it != extracted.hdVideoUrl }?.let { u ->
        list.add(VideoStreamVariant("480p", 480, if (".m3u8" in u.lowercase()) "HLS" else "MP4", u))
      }
    }
    return list.sortedWith(
      compareByDescending<VideoStreamVariant> { it.formatType == "MP4" }
        .thenByDescending { it.height }
    )
  }

  private fun fromWebViewVideo(webVideo: ExtractedWebVideo): ExtractedSocialMedia {
    val variants = webVideo.variants
    val qMap = LinkedHashMap<Int, String>()
    // Prefer Direct MP4 for a given height when populating qualityMap, else HLS
    for (v in variants) {
      if (v.height > 0 && (v.height !in qMap || v.formatType == "MP4")) {
        qMap[v.height] = v.videoUrl
      }
    }
    val hd = variants.firstOrNull()?.videoUrl
    val sd = variants.firstOrNull { it.height in 1..720 }?.videoUrl ?: variants.lastOrNull()?.videoUrl
    return ExtractedSocialMedia(
      url = webVideo.pageUrl,
      title = webVideo.title,
      uploader = webVideo.uploader,
      thumbnail = webVideo.thumbnailUrl.ifBlank { null },
      durationSec = webVideo.durationSec.takeIf { it > 0L },
      hdVideoUrl = hd,
      sdVideoUrl = sd,
      audioUrl = null,
      qualityMap = qMap,
      streamVariants = variants,
      cookies = webVideo.cookies,
      userAgent = webVideo.userAgent.ifBlank { MOBILE_UA },
    )
  }

  fun download(
    processId: String,
    rawUrl: String,
    options: DownloadOptions,
    outDir: File,
    onProgress: (Float, Long, String) -> Unit,
  ): List<File> {
    canceledIds.remove(processId)
    outDir.mkdirs()

    onProgress(-1f, 0, "Preparing stream…")
    val preResolvedStream = options.directStreamUrl?.trim()?.takeIf { it.startsWith("http") }
    var extracted: ExtractedSocialMedia? = if (preResolvedStream != null && options.type == MediaType.VIDEO) {
      streamCache[rawUrl]
    } else {
      extractWithCache(rawUrl, forceRefresh = false)
    }

    var ext = if (options.type == MediaType.AUDIO) options.audioFormat.ext else "mp4"
    val desiredTitle = options.customTitle?.trim()?.takeIf { it.isNotEmpty() }
      ?: extracted?.title
      ?: WebViewExtractorEngine.inferSiteName(rawUrl) + "_" + WebViewExtractorEngine.parseViewKey(rawUrl)
    val safeTitle = sanitizeFileName(desiredTitle).take(90)
    var mimeType = if (options.type == MediaType.AUDIO) {
      when (options.audioFormat) {
        AudioFormat.MP3 -> "audio/mpeg"
        AudioFormat.M4A -> "audio/mp4"
        AudioFormat.OPUS -> "audio/ogg"
      }
    } else {
      "video/mp4"
    }

    val workDir = appContext?.cacheDir?.let { File(it, "social_work").apply { mkdirs() } } ?: outDir
    val tempFile = File(workDir, "dl_$processId.$ext")
    val segIndexFile = File(workDir, "dl_$processId.seg")

    fun resolveStreamUrl(data: ExtractedSocialMedia, allowDirectOption: Boolean): String {
      if (allowDirectOption && options.type == MediaType.VIDEO && !preResolvedStream.isNullOrBlank()) {
        return preResolvedStream
      }
      if (options.type == MediaType.VIDEO && data.streamVariants.isNotEmpty()) {
        val wantedFmt = options.streamFormatType?.uppercase()
        val targetH = options.videoHeight
        val matched = data.streamVariants.firstOrNull {
          (wantedFmt == null || it.formatType.equals(wantedFmt, ignoreCase = true)) &&
            (targetH == null || it.height == targetH)
        } ?: data.streamVariants.firstOrNull {
          targetH == null || it.height <= targetH
        } ?: data.streamVariants.first()
        return matched.videoUrl
      }
      return when (options.type) {
        MediaType.AUDIO -> data.audioUrl ?: selectVideoUrlForHeight(data, 480)
        MediaType.VIDEO -> selectVideoUrlForHeight(data, options.videoHeight)
      } ?: throw IllegalStateException("No downloadable media stream found for this link.")
    }

    var streamUrl = if (preResolvedStream != null && options.type == MediaType.VIDEO) {
      preResolvedStream
    } else {
      val data = extracted ?: extractWithCache(rawUrl, forceRefresh = false).also { extracted = it }
      resolveStreamUrl(data, allowDirectOption = true)
    }
    var refererPageUrl = extracted?.url ?: rawUrl
    var effectiveCookies = options.requestCookies?.takeIf { it.isNotBlank() }
      ?: extracted?.cookies?.takeIf { it.isNotBlank() }
      ?: WebViewExtractorEngine.safeGetWebViewCookies(refererPageUrl)
    var effectiveUa = options.requestUserAgent?.takeIf { it.isNotBlank() }
      ?: extracted?.userAgent?.takeIf { it.isNotBlank() }
      ?: DESKTOP_UA

    if (streamUrl.startsWith("https://www.youtube.com/watch?v=")) {
      return NewPipeEngine.download(
        processId = processId,
        rawUrl = streamUrl,
        options = options.copy(
          customTitle = desiredTitle,
          thumbnailUrl = options.thumbnailUrl ?: extracted?.thumbnail,
          artistName = options.artistName ?: extracted?.uploader,
        ),
        outDir = outDir,
        onProgress = onProgress,
      )
    }
    val needsAudioDemux = options.type == MediaType.AUDIO && extracted?.audioUrl.isNullOrBlank()
    val rawDownloadTarget = if (needsAudioDemux) File(workDir, "dl_muxed_$processId.mp4") else tempFile
    val pairedDashAudioUrl = if (options.type == MediaType.VIDEO) extracted?.pairedAudioByVideoUrl?.get(streamUrl) else null

    val isInitialHls = options.streamFormatType.equals("HLS", ignoreCase = true) || ".m3u8" in streamUrl.lowercase()
    try {
      if (isInitialHls) {
        downloadHlsM3u8ToFile(
          processId = processId,
          m3u8Url = streamUrl,
          refererUrl = refererPageUrl,
          dest = rawDownloadTarget,
          segIndexFile = segIndexFile,
          onProgress = onProgress,
          requestCookies = effectiveCookies,
          requestUserAgent = effectiveUa,
        )
      } else if (!pairedDashAudioUrl.isNullOrBlank()) {
        downloadAndMuxDash(
          processId = processId,
          videoUrl = streamUrl,
          audioUrl = pairedDashAudioUrl,
          refererUrl = refererPageUrl,
          dest = rawDownloadTarget,
          workDir = workDir,
          onProgress = onProgress,
          requestCookies = effectiveCookies,
          requestUserAgent = effectiveUa,
        )
      } else {
        downloadFileWithProgress(
          processId = processId,
          streamUrl = streamUrl,
          refererUrl = refererPageUrl,
          dest = rawDownloadTarget,
          onProgress = onProgress,
          requestCookies = effectiveCookies,
          requestUserAgent = effectiveUa,
        )
      }
    } catch (e: ExpiredStreamException) {
      // Signed URL expired after a long pause; re-extract fresh URL from pageUrl and resume!
      checkCanceled(processId)
      val refreshed = extractWithCache(rawUrl, forceRefresh = true)
      extracted = refreshed
      streamUrl = resolveStreamUrl(refreshed, allowDirectOption = false)
      refererPageUrl = refreshed.url
      effectiveCookies = refreshed.cookies.ifBlank { WebViewExtractorEngine.safeGetWebViewCookies(refererPageUrl) }
      effectiveUa = refreshed.userAgent.ifBlank { DESKTOP_UA }
      val refreshedDashAudio = if (options.type == MediaType.VIDEO) refreshed.pairedAudioByVideoUrl[streamUrl] else null
      if (".m3u8" in streamUrl.lowercase()) {
        downloadHlsM3u8ToFile(
          processId = processId,
          m3u8Url = streamUrl,
          refererUrl = refererPageUrl,
          dest = rawDownloadTarget,
          segIndexFile = segIndexFile,
          onProgress = onProgress,
          requestCookies = effectiveCookies,
          requestUserAgent = effectiveUa,
        )
      } else if (!refreshedDashAudio.isNullOrBlank()) {
        downloadAndMuxDash(
          processId = processId,
          videoUrl = streamUrl,
          audioUrl = refreshedDashAudio,
          refererUrl = refererPageUrl,
          dest = rawDownloadTarget,
          workDir = workDir,
          onProgress = onProgress,
          requestCookies = effectiveCookies,
          requestUserAgent = effectiveUa,
        )
      } else {
        downloadFileWithProgress(
          processId = processId,
          streamUrl = streamUrl,
          refererUrl = refererPageUrl,
          dest = rawDownloadTarget,
          onProgress = onProgress,
          requestCookies = effectiveCookies,
          requestUserAgent = effectiveUa,
        )
      }
    }

    // If an HLS (.m3u8) stream delivered MPEG-TS (.ts) packets instead of fMP4, remux to a genuine ISO MP4 container
    if (!NewPipeEngine.isMp4Container(rawDownloadTarget) && (options.type == MediaType.VIDEO || needsAudioDemux)) {
      val remuxed = File(workDir, "dl_remux_$processId.mp4")
      onProgress(98f, 0, "Finalizing MP4 container…")
      if (remuxTransportStreamToMp4(rawDownloadTarget, remuxed)) {
        remuxed.copyTo(rawDownloadTarget, overwrite = true)
      }
      remuxed.delete()
    }

    if (needsAudioDemux) {
      onProgress(95f, 0, "Extracting pure audio track…")
      val extractedOk = if (options.audioFormat == AudioFormat.MP3) {
        NewPipeEngine.extractAdtsAudioFromMp4(rawDownloadTarget, tempFile) ||
          NewPipeEngine.extractAudioTrackFromMp4(rawDownloadTarget, tempFile)
      } else {
        NewPipeEngine.extractAudioTrackFromMp4(rawDownloadTarget, tempFile)
      }
      if (!extractedOk) {
        rawDownloadTarget.copyTo(tempFile, overwrite = true)
      }
      rawDownloadTarget.delete()
    } else if (options.type == MediaType.AUDIO && options.audioFormat == AudioFormat.MP3 && NewPipeEngine.isMp4Container(tempFile)) {
      val tempAdts = File(workDir, "sc_adts_$processId.aac")
      if (NewPipeEngine.extractAdtsAudioFromMp4(tempFile, tempAdts)) {
        tempAdts.copyTo(tempFile, overwrite = true)
      }
      tempAdts.delete()
    } else if (options.type == MediaType.AUDIO && options.audioFormat == AudioFormat.MP3 && NewPipeEngine.isWebmOrOggContainer(tempFile)) {
      ext = "opus"
      mimeType = "audio/ogg"
    }

    val savedFiles = mutableListOf<File>()
    if (options.type == MediaType.AUDIO && options.embedCoverArt) {
      onProgress(97f, 0, "Adding Music Cover & metadata…")
      val thumbUrl = options.thumbnailUrl ?: extracted?.thumbnail
      val coverPair = thumbUrl?.let { NewPipeEngine.fetchCoverArtBytes(it, null) }
      val artist = options.artistName ?: extracted?.uploader
      val album = options.albumName
      if (options.audioFormat == AudioFormat.MP3 && ext == "mp3") {
        NewPipeEngine.embedId3v2CoverAndMetadata(
          audioFile = tempFile,
          title = desiredTitle,
          artist = artist,
          album = album,
          coverBytes = coverPair?.first,
          coverMime = coverPair?.second ?: "image/jpeg",
        )
      }
      if (coverPair != null) {
        runCatching {
          val tempCover = File(workDir, "sc_cover_$processId.jpg")
          tempCover.writeBytes(coverPair.first)
          val coverFileName = if (!album.isNullOrBlank()) "cover.jpg" else "$safeTitle [Cover].jpg"
          val coverFile = NewPipeEngine.publishToPublicDir(tempCover, outDir, coverFileName, coverPair.second)
          tempCover.delete()
          savedFiles.add(coverFile)
        }
      }
    }

    val finalFile = NewPipeEngine.publishToPublicDir(tempFile, outDir, "$safeTitle.$ext", mimeType)
    tempFile.delete()
    segIndexFile.delete()
    onProgress(100f, 0, "Completed")
    return listOf(finalFile) + savedFiles
  }

  private fun extractWithCache(rawUrl: String, forceRefresh: Boolean): ExtractedSocialMedia {
    if (!forceRefresh) {
      streamCache[rawUrl]?.takeIf { System.currentTimeMillis() - it.timestampMs < CACHE_TTL_MS }?.let {
        return it
      }
    }
    val extracted = extract(rawUrl)
    streamCache[rawUrl] = extracted
    streamCache[extracted.url] = extracted
    return extracted
  }

  internal fun selectVideoUrlForHeight(extracted: ExtractedSocialMedia, targetHeight: Int?): String? {
    if (extracted.qualityMap.isNotEmpty()) {
      val sorted = extracted.qualityMap.entries.sortedByDescending { it.key }
      if (targetHeight == null) return sorted.first().value
      return sorted.firstOrNull { it.key <= targetHeight }?.value ?: sorted.last().value
    }
    val wantHd = targetHeight == null || targetHeight >= 720
    return if (wantHd) (extracted.hdVideoUrl ?: extracted.sdVideoUrl) else (extracted.sdVideoUrl ?: extracted.hdVideoUrl)
  }

  private fun getCookieValue(pageUrl: String, cookieName: String): String? {
    val httpUrl = pageUrl.toHttpUrlOrNull() ?: return null
    return httpClient.cookieJar.loadForRequest(httpUrl).firstOrNull { it.name == cookieName }?.value
  }

  private fun extract(rawUrl: String): ExtractedSocialMedia {
    val cleanUrl = rawUrl.trim()
    val u = cleanUrl.lowercase()
    val ctx = appContext

    try {
      val httpExtracted = when {
        "facebook.com" in u || "fb.watch" in u || "fb.gg" in u || "fb.com" in u ->
          extractFacebook(cleanUrl)
        "instagram.com" in u || "instagr.am" in u ->
          extractInstagram(cleanUrl)
        "threads.net" in u || "threads.com" in u ->
          extractThreads(cleanUrl)
        "linkedin.com" in u || "lnkd.in" in u ->
          extractLinkedIn(cleanUrl)
        "x.com" in u || "twitter.com" in u || "t.co/" in u ->
          extractTwitterX(cleanUrl)
        "tiktok.com" in u -> extractTikTok(cleanUrl)
        "reddit.com" in u || "redd.it" in u -> extractReddit(cleanUrl)
        "pinterest.com" in u || "pin.it" in u ->
          extractPinterest(cleanUrl)
        "vimeo.com" in u ->
          runCatching { extractVimeo(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "Vimeo") }
        "dailymotion.com" in u || "dai.ly/" in u ->
          runCatching { extractDailymotion(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "Dailymotion") }
        "soundcloud.com" in u || "on.soundcloud.com" in u ->
          runCatching { extractSoundCloud(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "SoundCloud") }
        "bandcamp.com" in u ->
          runCatching { extractBandcamp(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "Bandcamp") }
        "open.spotify.com" in u || "spotify.link" in u ->
          extractSpotify(cleanUrl)
        else -> {
          val cleanPath = u.substringBefore("?").substringBefore("#")
          val isDirectFile = cleanPath.endsWith(".mp4") || cleanPath.endsWith(".m3u8") ||
            cleanPath.endsWith(".webm") || cleanPath.endsWith(".mov") || cleanPath.endsWith(".mkv")
          val webFirst = if (ctx != null && !isAudioPlatformOrFileUrl(cleanUrl) && !isDirectFile) {
            WebViewExtractorEngine.extractVideoInfoBlocking(ctx, cleanUrl)
          } else {
            null
          }
          if (webFirst != null && webFirst.variants.isNotEmpty()) {
            fromWebViewVideo(webFirst)
          } else {
            extractGenericHtml(cleanUrl, hostDisplayName(cleanUrl))
          }
        }
      }
      return httpExtracted
    } catch (httpErr: Throwable) {
      // Universal WebView Fallback for ANY video webpage when plain HTTP fails (e.g. JS player / SPA)
      if (ctx != null && !isAudioPlatformOrFileUrl(cleanUrl)) {
        val webFallback = WebViewExtractorEngine.extractVideoInfoBlocking(ctx, cleanUrl)
        if (webFallback != null && webFallback.variants.isNotEmpty()) {
          return fromWebViewVideo(webFallback)
        }
      }
      when (httpErr) {
        is SocketTimeoutException -> throw IOException(
          "Connection timed out (${hostDisplayName(cleanUrl)}) — নেটওয়ার্ক টাইমআউট হয়েছে অথবা বিল্ট-ইন Browser ট্যাবে ওপেন করে Fetch & Download চাপুন।",
          httpErr,
        )
        is ConnectException -> throw IOException(
          "Connection failed (${hostDisplayName(cleanUrl)}) — ইন্টারনেট কানেকশন চেক করুন অথবা বিল্ট-ইন Browser ট্যাবে চেষ্টা করুন।",
          httpErr,
        )
        is UnknownHostException -> throw IOException(
          "DNS lookup failed or offline (${hostDisplayName(cleanUrl)}) — ইন্টারনেট কানেকশন চালু করে আবার চেষ্টা করুন।",
          httpErr,
        )
        else -> throw httpErr
      }
    }
  }

  private fun hostDisplayName(url: String): String = runCatching {
    val host = URI(url).host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return "Web Video"
    val base = host.substringBefore('.')
    if (base.isNotBlank()) base.replaceFirstChar { it.uppercase() } else host
  }.getOrDefault("Web Video")

  // ================================================================ DASH MPD Parser & Mux Helper (Facebook & Reddit)
  internal data class DashParseResult(
    val videoByHeight: Map<Int, String>,
    val bestAudioUrl: String?,
  )

  internal fun parseDashManifestMpd(rawMpd: String): DashParseResult {
    val unescapedUnicode = Regex("""\\\\?u([0-9a-fA-F]{4})""").replace(rawMpd) { mr ->
      mr.groupValues[1].toInt(16).toChar().toString()
    }
    val xml = decodeHtmlEntities(unescapedUnicode)
      .replace("\\\\\"", "\"")
      .replace("\\\"", "\"")
      .replace("\\\\/", "/")
      .replace("\\/", "/")
      .replace("\\n", "\n")
      .replace("&amp;", "&")

    val videos = mutableListOf<Triple<Int, Int, String>>() // (height, bandwidth, url)
    val audios = mutableListOf<Pair<Int, String>>() // (bandwidth, url)

    val adaptationMatches = Regex("""<AdaptationSet\b([^>]*)>([\s\S]*?)</AdaptationSet>""", RegexOption.IGNORE_CASE).findAll(xml)
    for (am in adaptationMatches) {
      val setAttrs = am.groupValues[1].lowercase()
      val setBody = am.groupValues[2]
      val repMatches = Regex("""<Representation\b([^>]*)>([\s\S]*?)</Representation>""", RegexOption.IGNORE_CASE).findAll(setBody)
      for (rm in repMatches) {
        val attrs = rm.groupValues[1]
        val repBody = rm.groupValues[2]
        val baseUrl = Regex("""<BaseURL[^>]*>([^<]+)</BaseURL>""", RegexOption.IGNORE_CASE)
          .find(repBody)?.groupValues?.get(1)?.trim()?.replace("&amp;", "&") ?: continue
        if (!baseUrl.startsWith("http")) continue
        val mime = (Regex("""mimeType=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)
          ?: Regex("""mimeType=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(setAttrs)?.groupValues?.get(1))
          ?.lowercase().orEmpty()
        val codecs = Regex("""codecs=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.lowercase().orEmpty()
        val bw = Regex("""bandwidth=["'](\d+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val w = Regex("""width=["'](\d+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val h = Regex("""height=["'](\d+)["']""", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val isAudio = mime.startsWith("audio/") ||
          "contenttype=\"audio\"" in setAttrs ||
          "contenttype='audio'" in setAttrs ||
          codecs.startsWith("mp4a") ||
          codecs.startsWith("opus")
        val isVideo = mime.startsWith("video/") ||
          "contenttype=\"video\"" in setAttrs ||
          "contenttype='video'" in setAttrs ||
          h > 0
        if (isAudio && !isVideo) {
          audios.add(bw to baseUrl)
        } else if (isVideo) {
          if ("av01" in codecs) continue // avoid AV1 for maximum MediaMuxer compatibility
          val resolvedH = when {
            w > 0 && h > 0 -> minOf(w, h)
            h > 0 -> h
            else -> guessHeightFromUrl(baseUrl) ?: 720
          }
          videos.add(Triple(resolvedH, bw, baseUrl))
        }
      }
    }

    val videoMap = LinkedHashMap<Int, String>()
    videos.sortedWith(compareByDescending<Triple<Int, Int, String>> { it.first }.thenByDescending { it.second })
      .forEach { (h, _, url) ->
        if (h !in videoMap) videoMap[h] = url
      }
    val bestAudio = audios.maxByOrNull { it.first }?.second
    return DashParseResult(videoMap, bestAudio)
  }

  private fun downloadAndMuxDash(
    processId: String,
    videoUrl: String,
    audioUrl: String,
    refererUrl: String,
    dest: File,
    workDir: File,
    onProgress: (Float, Long, String) -> Unit,
    requestCookies: String = "",
    requestUserAgent: String = DESKTOP_UA,
  ) {
    val tmpV = File(workDir, "dash_v_$processId.mp4")
    val tmpA = File(workDir, "dash_a_$processId.m4a")
    try {
      downloadFileWithProgress(
        processId = processId,
        streamUrl = videoUrl,
        refererUrl = refererUrl,
        dest = tmpV,
        onProgress = { p, eta, detail -> onProgress((p * 0.72f).coerceIn(1f, 72f), eta, detail) },
        requestCookies = requestCookies,
        requestUserAgent = requestUserAgent,
      )
      checkCanceled(processId)
      downloadFileWithProgress(
        processId = processId,
        streamUrl = audioUrl,
        refererUrl = refererUrl,
        dest = tmpA,
        onProgress = { p, eta, detail -> onProgress((72f + p * 0.22f).coerceIn(72f, 94f), eta, detail) },
        requestCookies = requestCookies,
        requestUserAgent = requestUserAgent,
      )
      checkCanceled(processId)
      onProgress(96f, 0, "Merging video & audio…")
      val muxedOk = runCatching {
        NewPipeEngine.muxVideoAndAudio(tmpV, tmpA, dest)
        dest.exists() && dest.length() > 0L
      }.getOrDefault(false)
      if (!muxedOk) {
        tmpV.copyTo(dest, overwrite = true)
      }
    } finally {
      tmpV.delete()
      tmpA.delete()
    }
  }

  // ================================================================ Facebook
  private fun extractFacebookProgressiveUrls(html: String): Pair<String?, String?> {
    var hd: String? = null
    var sd: String? = null
    val objMatches = Regex("""\{[^{}]*"progressive_url"\s*:\s*"([^"]+)"[^{}]*(?:\{[^{}]*\}[^{}]*)?\}""").findAll(html)
    for (m in objMatches) {
      val block = m.value
      val url = unescapeJsonUrl(m.groupValues[1])
      if (!url.startsWith("http")) continue
      val isHd = Regex(""""quality"\s*:\s*"HD"""", RegexOption.IGNORE_CASE).containsMatchIn(block)
      val isSd = Regex(""""quality"\s*:\s*"SD"""", RegexOption.IGNORE_CASE).containsMatchIn(block)
      if (isHd && hd == null) hd = url
      else if (isSd && sd == null) sd = url
      else if (sd == null && hd == null) sd = url
    }
    if (hd == null && sd == null) {
      findFirstJsonUrl(html, listOf(""""progressive_url"\s*:\s*"([^"]+)""""))?.let { sd = it }
    }
    return hd to sd
  }

  internal fun parseFacebookHtml(resolvedUrl: String, html: String): ExtractedSocialMedia? {
    val hdPatterns = listOf(
      """"browser_native_hd_url"\s*:\s*"([^"]+)"""",
      """"playable_url_quality_hd"\s*:\s*"([^"]+)"""",
      """"hd_src_no_ratelimit"\s*:\s*"([^"]+)"""",
      """"hd_src"\s*:\s*"([^"]+)"""",
    )
    val sdPatterns = listOf(
      """"browser_native_sd_url"\s*:\s*"([^"]+)"""",
      """"playable_url"\s*:\s*"([^"]+)"""",
      """"sd_src_no_ratelimit"\s*:\s*"([^"]+)"""",
      """"sd_src"\s*:\s*"([^"]+)"""",
    )

    var hd = findFirstJsonUrl(html, hdPatterns)
    var sd = findFirstJsonUrl(html, sdPatterns)

    val (progHd, progSd) = extractFacebookProgressiveUrls(html)
    if (hd == null) hd = progHd
    if (sd == null) sd = progSd

    val qMap = LinkedHashMap<Int, String>()
    val pairedAudio = HashMap<String, String>()

    // Parse embedded DASH manifest XML (modern Watch & Reels split video + audio!)
    val dashRaw = Regex(""""dash_manifest(?:_xml_string)?"\s*:\s*"((?:\\.|[^"\\])+)"\s*[,}]""").find(html)?.groupValues?.get(1)
    if (!dashRaw.isNullOrBlank()) {
      val dash = parseDashManifestMpd(dashRaw)
      if (dash.videoByHeight.isNotEmpty()) {
        for ((h, vUrl) in dash.videoByHeight) {
          qMap[h] = vUrl
          if (!dash.bestAudioUrl.isNullOrBlank()) {
            pairedAudio[vUrl] = dash.bestAudioUrl
          }
        }
        val sortedKeys = dash.videoByHeight.keys.sortedDescending()
        if (hd == null) hd = dash.videoByHeight[sortedKeys.first()]
        if (sd == null) sd = dash.videoByHeight[sortedKeys.last()]
      }
    }

    // Add progressive MP4 URLs ahead of DASH when available (single-file fast download!)
    if (hd != null && qMap.values.none { it == hd }) {
      val h = guessHeightFromUrl(hd) ?: 720
      if (h !in qMap) qMap[h] = hd else qMap[maxOf(h, 720)] = hd
    }
    if (sd != null && sd != hd && qMap.values.none { it == sd }) {
      val h = guessHeightFromUrl(sd) ?: 360
      if (h !in qMap) qMap[h] = sd
    }

    if (hd == null && sd == null) {
      val ogVid = findFirstJsonUrl(
        html,
        listOf(
          """property=["']og:video:secure_url["']\s+content=["'](https?:[^"']+)["']""",
          """property=["']og:video["']\s+content=["'](https?:[^"']+)["']""",
        ),
      )?.takeIf { ".mp4" in it.lowercase() || "fbcdn.net" in it.lowercase() }
      if (ogVid != null) {
        sd = ogVid
        qMap[guessHeightFromUrl(ogVid) ?: 720] = ogVid
      }
    }

    if (hd == null && sd == null && qMap.isEmpty()) return null

    val title = findMeta(html, "og:title")
      ?: findMeta(html, "twitter:title")
      ?: findPageTitleTag(html)
      ?: "Facebook Video"
    val thumb = findMeta(html, "og:image")

    val bestHd = hd ?: qMap.entries.maxByOrNull { it.key }?.value ?: sd
    val bestSd = sd ?: qMap.entries.minByOrNull { it.key }?.value ?: bestHd

    val variants = qMap.entries.sortedByDescending { it.key }.map { (h, vUrl) ->
      VideoStreamVariant(quality = "${h}p", height = h, formatType = if (".m3u8" in vUrl.lowercase()) "HLS" else "MP4", videoUrl = vUrl)
    }

    return ExtractedSocialMedia(
      url = resolvedUrl,
      title = decodeHtmlEntities(title),
      uploader = "Facebook",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = bestHd,
      sdVideoUrl = bestSd,
      audioUrl = pairedAudio.values.firstOrNull(),
      qualityMap = qMap,
      streamVariants = variants,
      pairedAudioByVideoUrl = pairedAudio,
    )
  }

  private fun extractFacebook(url: String): ExtractedSocialMedia {
    val resolvedUrl = if ("/share/" in url || "fb.watch" in url || "fb.com" in url) resolveFinalUrl(url) else url
    val desktopTargetUrl = resolvedUrl
      .replace("://m.facebook.com/", "://www.facebook.com/")
      .replace("://web.facebook.com/", "://www.facebook.com/")
    val webCookies = WebViewExtractorEngine.safeGetWebViewCookies(desktopTargetUrl)

    val desktopHtml = runCatching { fetchHtml(desktopTargetUrl, userAgent = DESKTOP_UA) }.getOrNull()
    desktopHtml?.let { parseFacebookHtml(resolvedUrl, it) }?.let {
      return it.copy(cookies = webCookies, userAgent = DESKTOP_UA)
    }

    val mobileTargetUrl = resolvedUrl
      .replace("://www.facebook.com/", "://m.facebook.com/")
      .replace("://web.facebook.com/", "://m.facebook.com/")
    val mobileHtml = runCatching { fetchHtml(mobileTargetUrl, userAgent = MOBILE_UA) }.getOrNull()
    mobileHtml?.let { parseFacebookHtml(resolvedUrl, it) }?.let {
      return it.copy(cookies = webCookies, userAgent = MOBILE_UA)
    }

    val pluginUrl = "https://www.facebook.com/plugins/video.php?href=" + URLEncoder.encode(desktopTargetUrl, "UTF-8")
    val pluginHtml = runCatching { fetchHtml(pluginUrl, userAgent = DESKTOP_UA) }.getOrNull()
    pluginHtml?.let { parseFacebookHtml(resolvedUrl, it) }?.let {
      return it.copy(cookies = webCookies, userAgent = DESKTOP_UA)
    }

    throw IllegalStateException("Could not extract Facebook video stream (Ensure the video is public or log in via Browser tab).")
  }

  private fun instagramShortcodeToMediaId(shortcode: String): String? {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    var id = BigInteger.ZERO
    val base = BigInteger.valueOf(64L)
    for (c in shortcode) {
      val idx = alphabet.indexOf(c)
      if (idx < 0) return null
      id = id.multiply(base).add(BigInteger.valueOf(idx.toLong()))
    }
    return id.toString()
  }

  // ================================================================ Instagram
  private fun extractInstagram(rawUrl: String): ExtractedSocialMedia {
    val resolved = if ("/share/" in rawUrl) resolveFinalUrl(rawUrl) else rawUrl
    val normUrl = resolved.replace("instagram.com/reels/", "instagram.com/reel/")
    val shortcodeMatch = Regex("""instagram\.com/(?:[^/]+/)?(?:reel|p|tv)/([A-Za-z0-9_-]+)""").find(normUrl)
    val shortcode = shortcodeMatch?.groupValues?.get(1)

    var hd: String? = null
    var sd: String? = null
    var title: String? = null
    var thumb: String? = null
    val qMap = mutableMapOf<Int, String>()

    var gqlDebug = ""
    // 1. Primary: Instagram PolarisLoggedOutDesktopWWWPostRootContentQuery GraphQL API (works without login!)
    if (shortcode != null) {
      runCatching {
        val mediaId = instagramShortcodeToMediaId(shortcode)
        val igCookies = mutableMapOf<String, String>()
        fun captureSetCookies(headers: okhttp3.Headers) {
          for (sc in headers.values("Set-Cookie")) {
            val pair = sc.substringBefore(';').trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
              val k = pair.substring(0, eq).trim()
              val v = pair.substring(eq + 1).trim()
              if (v.isNotEmpty() && v != "deleted") igCookies[k] = v
            }
          }
        }

        // Hit root https://www.instagram.com/ first so Instagram sets mid and csrftoken cookies
        val homeReq = Request.Builder()
          .url("https://www.instagram.com/")
          .header("User-Agent", DESKTOP_UA)
          .build()
        val homeHtml = httpClient.newCall(homeReq).execute().use { resp ->
          captureSetCookies(resp.headers)
          resp.body?.string().orEmpty()
        }

        if (mediaId != null) {
          val lsd = Regex(""""LSD",\s*\[\],\s*\{"token"\s*:\s*"([^"]+)"""").find(homeHtml)?.groupValues?.get(1)
            ?: "AVqbxe3J_YA"

          // Pre-flight ruling check sets ig_nrcb=1, ig_did, and updates csrftoken cookie
          runCatching {
            val rulingReq = Request.Builder()
              .url("https://www.instagram.com/api/v1/web/get_ruling_for_content/?content_type=MEDIA&target_id=$mediaId")
              .header("User-Agent", DESKTOP_UA)
              .header("Accept", "*/*")
              .header("Accept-Language", "en-US,en;q=0.9")
              .header("X-IG-App-ID", "936619743392459")
              .header("X-ASBD-ID", "359341")
              .header("X-IG-WWW-Claim", "0")
              .header("Origin", "https://www.instagram.com")
              .apply {
                if (igCookies.isNotEmpty()) {
                  header("Cookie", igCookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                }
              }
              .build()
            httpClient.newCall(rulingReq).execute().use { resp ->
              captureSetCookies(resp.headers)
              resp.body?.string()
            }
          }
          igCookies.putIfAbsent("ig_nrcb", "1")

          val csrf = igCookies["csrftoken"] ?: getCookieValue("https://www.instagram.com/", "csrftoken") ?: "missing"
          val cookieHeader = igCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

          val gqlCandidates = listOf(
            Triple("27130156389949648", "PolarisLoggedOutDesktopWWWPostRootContentQuery", """{"media_id":"$mediaId"}"""),
            Triple("8845758582119845", "PolarisPostActionLoadPostQueryQuery", """{"shortcode":"$shortcode"}"""),
            Triple("10015901848480474", "PolarisPostActionLoadPostQueryQuery", """{"shortcode":"$shortcode"}"""),
          )

          for ((docId, friendlyName, varsJson) in gqlCandidates) {
            if (hd != null) break
            val formBody = buildString {
              append("lsd=").append(URLEncoder.encode(lsd, "UTF-8"))
              append("&fb_api_caller_class=RelayModern")
              append("&fb_api_req_friendly_name=").append(friendlyName)
              append("&server_timestamps=true")
              append("&variables=").append(URLEncoder.encode(varsJson, "UTF-8"))
              append("&doc_id=").append(docId)
            }

            val req = Request.Builder()
              .url("https://www.instagram.com/api/graphql")
              .header("User-Agent", DESKTOP_UA)
              .header("Accept", "*/*")
              .header("Accept-Language", "en-US,en;q=0.9")
              .header("sec-ch-ua", """"Chromium";v="131", "Google Chrome";v="131", "Not_A Brand";v="24"""")
              .header("sec-ch-ua-mobile", "?0")
              .header("sec-ch-ua-platform", """"Windows"""")
              .header("sec-fetch-site", "same-origin")
              .header("sec-fetch-mode", "cors")
              .header("sec-fetch-dest", "empty")
              .header("X-IG-App-ID", "936619743392459")
              .header("X-FB-LSD", lsd)
              .header("X-CSRFToken", csrf)
              .header("X-ASBD-ID", "359341")
              .header("X-IG-WWW-Claim", "0")
              .header("X-FB-Friendly-Name", friendlyName)
              .header("X-Requested-With", "XMLHttpRequest")
              .header("Origin", "https://www.instagram.com")
              .header("Referer", "https://www.instagram.com/reel/$shortcode")
              .apply {
                if (cookieHeader.isNotEmpty()) header("Cookie", cookieHeader)
              }
              .post(formBody.toByteArray(Charsets.UTF_8).toRequestBody("application/x-www-form-urlencoded".toMediaType()))
              .build()

            val gqlResp = runCatching {
              httpClient.newCall(req).execute().use { resp ->
                val ct = resp.header("Content-Type")?.lowercase().orEmpty()
                gqlDebug = "doc=$docId code=${resp.code} ct=$ct cookies=${igCookies.keys}"
                if (!resp.isSuccessful || ("json" !in ct && "javascript" !in ct)) "" else resp.body?.string().orEmpty()
              }
            }.getOrDefault("")
            gqlDebug += " len=${gqlResp.length} hasVV=${"video_versions" in gqlResp}"
            if (gqlResp.trimStart().startsWith("{")) {
              hd = findFirstJsonUrl(
                gqlResp,
                listOf(
                  """"video_versions"\s*:\s*\[\s*\{[^}]*"url"\s*:\s*"([^"]+)"""",
                  """"video_url"\s*:\s*"([^"]+)"""",
                ),
              )
              if (thumb == null) {
                thumb = findFirstJsonUrl(
                  gqlResp,
                  listOf(
                    """"image_versions2"\s*:\s*\{\s*"candidates"\s*:\s*\[\s*\{[^}]*"url"\s*:\s*"([^"]+)"""",
                    """"display_url"\s*:\s*"([^"]+)"""",
                  ),
                )
              }
              if (title == null) {
                val capMatch = Regex(""""caption"\s*:\s*\{[^}]*"text"\s*:\s*"([^"]+)"""").find(gqlResp)
                val userMatch = Regex(""""user"\s*:\s*\{[^}]*"username"\s*:\s*"([^"]+)"""").find(gqlResp)
                title = capMatch?.groupValues?.get(1)?.let(::unescapeJsonUrl)?.lineSequence()?.firstOrNull()?.take(90)
                  ?: userMatch?.groupValues?.get(1)?.let { "Video by @$it ($shortcode)" }
              }
            }
          }
        }
      }.onFailure { e ->
        gqlDebug += " err=${e.javaClass.simpleName}:${e.message}"
      }
    }

    // 2. Fallback: Captioned embed page
    if (hd == null && shortcode != null) {
      val embedUrl = "https://www.instagram.com/p/$shortcode/embed/captioned/"
      runCatching {
        val embedHtml = fetchHtml(embedUrl, userAgent = DESKTOP_UA)
        hd = findFirstJsonUrl(
          embedHtml,
          listOf(
            """"video_url"\s*:\s*"([^"]+)"""",
            """\\\"video_url\\\"\s*:\s*\\\"([^"\\]+)\\\""""",
            """class="EmbeddedMediaVideo"[^>]*src="([^"]+)"""",
          ),
        )
        if (thumb == null) {
          thumb = findFirstJsonUrl(
            embedHtml,
            listOf(
              """"display_url"\s*:\s*"([^"]+)"""",
              """class="EmbeddedMediaImage"[^>]*src="([^"]+)"""",
            ),
          )
        }
        if (title == null) title = "Instagram Video ($shortcode)"
      }
    }

    // 3. Fallback: Mobile page scrape
    if (hd == null) {
      val pageHtml = fetchHtml(normUrl, userAgent = MOBILE_UA)
      hd = findFirstJsonUrl(
        pageHtml,
        listOf(
          """"video_versions"\s*:\s*\[\s*\{[^}]*"url"\s*:\s*"([^"]+)"""",
          """"video_url"\s*:\s*"([^"]+)"""",
          """"contentUrl"\s*:\s*"([^"]+)"""",
          """property="og:video"\s+content="([^"]+)"""",
          """property="og:video:secure_url"\s+content="([^"]+)"""",
        ),
      )
      if (title == null) title = findMeta(pageHtml, "og:title") ?: "Instagram Video"
      if (thumb == null) thumb = findMeta(pageHtml, "og:image")
    }

    val validHd = hd ?: throw IllegalStateException("Could not extract Instagram video stream ($gqlDebug).")
    if (1080 !in qMap) qMap[1080] = validHd
    if (720 !in qMap) qMap[720] = sd ?: validHd

    return ExtractedSocialMedia(
      url = normUrl,
      title = decodeHtmlEntities(title ?: "Instagram Video"),
      uploader = "Instagram",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = validHd,
      sdVideoUrl = sd ?: validHd,
      audioUrl = null,
      qualityMap = qMap,
    )
  }

  // ================================================================ Threads
  private fun extractThreads(rawUrl: String): ExtractedSocialMedia {
    val cleanUrl = rawUrl.substringBefore("?")
    var hd: String? = null
    var title: String? = null
    var thumb: String? = null

    runCatching {
      val html = fetchHtml(rawUrl, userAgent = DESKTOP_UA)
      hd = findFirstJsonUrl(
        html,
        listOf(
          """"video_versions"\s*:\s*\[\s*\{[^}]*"url"\s*:\s*"([^"]+)"""",
          """"video_url"\s*:\s*"([^"]+)"""",
          """"contentUrl"\s*:\s*"([^"]+)"""",
          """property="og:video"\s+content="([^"]+)"""",
          """property="og:video:secure_url"\s+content="([^"]+)"""",
          """<video[^>]+src="([^"]+)"""",
        ),
      )
      title = findMeta(html, "og:title") ?: findMeta(html, "og:description")
      thumb = findMeta(html, "og:image")
    }

    if (hd == null) {
      runCatching {
        val embedUrl = cleanUrl.trimEnd('/') + "/embed"
        val embedHtml = fetchHtml(embedUrl, userAgent = DESKTOP_UA)
        hd = findFirstJsonUrl(
          embedHtml,
          listOf(
            """<video[^>]+src="([^"]+)"""",
            """"video_versions"\s*:\s*\[\s*\{[^}]*"url"\s*:\s*"([^"]+)"""",
            """"video_url"\s*:\s*"([^"]+)"""",
          ),
        )
        if (thumb == null) {
          thumb = findFirstJsonUrl(embedHtml, listOf("""<img[^>]+src="([^"]+)""""))
        }
      }
    }

    val validHd = hd ?: throw IllegalStateException("Could not extract Threads video stream (Ensure the Threads post contains a public video).")

    return ExtractedSocialMedia(
      url = rawUrl,
      title = decodeHtmlEntities(title ?: "Threads Video"),
      uploader = "Threads",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = validHd,
      sdVideoUrl = validHd,
      audioUrl = null,
      qualityMap = mapOf(1080 to validHd, 720 to validHd),
    )
  }

  // ================================================================ LinkedIn
  private fun extractLinkedIn(rawUrl: String): ExtractedSocialMedia {
    val html = fetchHtml(rawUrl, userAgent = DESKTOP_UA)
    val unescapedHtml = decodeHtmlEntities(html)

    val hd = findFirstJsonUrl(
      unescapedHtml,
      listOf(
        """"src"\s*:\s*"(https://dms\.licdn\.com/[^"]+)"""",
        """"url"\s*:\s*"(https://dms\.licdn\.com/[^"]+)"""",
        """"contentUrl"\s*:\s*"(https://[^"]+\.mp4[^"]*)"""",
        """"contentUrl"\s*:\s*"(https://dms\.licdn\.com/[^"]+)"""",
        """property="og:video"\s+content="([^"]+)"""",
        """property="og:video:secure_url"\s+content="([^"]+)"""",
        """<video[^>]+src="([^"]+)"""",
      ),
    ) ?: throw IllegalStateException("Could not extract LinkedIn video stream (Ensure the LinkedIn post is public).")

    val title = findMeta(html, "og:title")
      ?: findMeta(html, "twitter:title")
      ?: "LinkedIn Video"
    val thumb = findMeta(html, "og:image")

    return ExtractedSocialMedia(
      url = rawUrl,
      title = decodeHtmlEntities(title),
      uploader = "LinkedIn",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = hd,
      sdVideoUrl = hd,
      audioUrl = null,
      qualityMap = mapOf(1080 to hd, 720 to hd),
    )
  }

  // ================================================================ X / Twitter
  internal fun parseFxTwitterJson(resolvedUrl: String, statusId: String, apiJson: String): ExtractedSocialMedia? {
    val root = runCatching { json.parseToJsonElement(apiJson).jsonObject }.getOrNull() ?: return null
    val tweet = root["tweet"] as? JsonObject ?: return null
    val text = tweet.str("text")?.lineSequence()?.firstOrNull()?.take(100)?.ifBlank { null } ?: "X Video ($statusId)"
    val authorObj = tweet["author"] as? JsonObject
    val uploader = authorObj?.str("name") ?: authorObj?.str("screen_name") ?: "X (Twitter)"
    val media = tweet["media"] as? JsonObject ?: return null
    val videoList = (media["videos"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    val allMedia = (media["all"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    val videoObj = videoList.firstOrNull()
      ?: allMedia.firstOrNull { it.str("type") == "video" || it.str("type") == "gif" || it.str("url")?.contains(".mp4") == true }
      ?: return null

    val qMap = LinkedHashMap<Int, String>()
    val variantsArr = (videoObj["variants"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    for (v in variantsArr) {
      val ct = v.str("content_type")?.lowercase().orEmpty()
      val vUrl = v.str("url")?.takeIf { it.startsWith("http") } ?: continue
      if ("mp4" in ct || ".mp4" in vUrl.lowercase()) {
        val resMatch = Regex("""/(\d{3,4})x(\d{3,4})/""").find(vUrl)
        val h = if (resMatch != null) {
          minOf(resMatch.groupValues[1].toIntOrNull() ?: 720, resMatch.groupValues[2].toIntOrNull() ?: 720)
        } else {
          guessHeightFromUrl(vUrl) ?: 720
        }
        if (h !in qMap) qMap[h] = vUrl
      }
    }

    val directUrl = videoObj.str("url")?.takeIf { it.startsWith("http") }
    if (directUrl != null && qMap.isEmpty()) {
      val h = guessHeightFromUrl(directUrl) ?: 720
      qMap[h] = directUrl
    }
    if (qMap.isEmpty()) return null
    val sorted = qMap.keys.sortedDescending()
    val thumb = videoObj.str("thumbnail_url")
    val durSec = videoObj.str("duration")?.toDoubleOrNull()?.toLong()

    return ExtractedSocialMedia(
      url = resolvedUrl,
      title = text,
      uploader = uploader,
      thumbnail = thumb,
      durationSec = durSec,
      hdVideoUrl = qMap[sorted.first()],
      sdVideoUrl = qMap[sorted.last()],
      audioUrl = null,
      qualityMap = qMap,
    )
  }

  private fun extractTwitterX(rawUrl: String): ExtractedSocialMedia {
    val resolvedUrl = if ("t.co/" in rawUrl.lowercase()) resolveFinalUrl(rawUrl) else rawUrl
    val statusId = Regex("""(?:status|statuses)/(\d+)""").find(resolvedUrl)?.groupValues?.get(1)
      ?: throw IllegalStateException("Could not find X / Twitter status ID in URL.")

    // 1. Primary: api.fxtwitter.com (working HTTP 200 JSON)
    runCatching {
      val fxJson = fetchHtml("https://api.fxtwitter.com/Twitter/status/$statusId", userAgent = DESKTOP_UA)
      parseFxTwitterJson(resolvedUrl, statusId, fxJson)?.let { return it }
    }

    // 2. Fallback: api.vxtwitter.com
    runCatching {
      val apiJson = fetchHtml("https://api.vxtwitter.com/Twitter/status/$statusId", userAgent = DESKTOP_UA)
      if (apiJson.trimStart().startsWith("{")) {
        val root = json.parseToJsonElement(apiJson).jsonObject
        val text = root.str("text")?.lineSequence()?.firstOrNull()?.take(100) ?: "X Video ($statusId)"
        val uploader = root.str("user_name") ?: root.str("user_screen_name") ?: "X (Twitter)"
        val mediaList = root["media_extended"] as? JsonArray
        val videoObj = mediaList
          ?.mapNotNull { it as? JsonObject }
          ?.firstOrNull { it.str("type") == "video" || it.str("type") == "gif" || it.str("url")?.contains(".mp4") == true }
        val videoUrl = videoObj?.str("url")
        val thumb = videoObj?.str("thumbnail_url")
        if (!videoUrl.isNullOrBlank()) {
          return ExtractedSocialMedia(
            url = resolvedUrl,
            title = text,
            uploader = uploader,
            thumbnail = thumb,
            hdVideoUrl = videoUrl,
            sdVideoUrl = videoUrl,
            audioUrl = null,
            qualityMap = mapOf(720 to videoUrl),
          )
        }
      }
    }

    // 3. Fallback: Twitter syndication endpoint
    runCatching {
      val synJson = fetchHtml("https://cdn.syndication.twimg.com/tweet-result?id=$statusId&token=a", userAgent = DESKTOP_UA)
      val mp4Urls = Regex(""""url"\s*:\s*"(https:[^"]+\.mp4[^"]*)"""").findAll(synJson)
        .map { unescapeJsonUrl(it.groupValues[1]) }
        .filter { "video.twimg.com" in it }
        .toList()
      if (mp4Urls.isNotEmpty()) {
        val hd = mp4Urls.last()
        val sd = mp4Urls.first()
        val thumb = findFirstJsonUrl(synJson, listOf(""""poster"\s*:\s*"([^"]+)"""", """"media_url_https"\s*:\s*"([^"]+)""""))
        return ExtractedSocialMedia(
          url = resolvedUrl,
          title = "X / Twitter Video ($statusId)",
          uploader = "X (Twitter)",
          thumbnail = thumb,
          hdVideoUrl = hd,
          sdVideoUrl = sd,
          audioUrl = null,
          qualityMap = mapOf(1080 to hd, 720 to sd),
        )
      }
    }

    throw IllegalStateException("Could not extract X / Twitter video stream (Ensure the post contains a public video).")
  }

  // ================================================================ TikTok
  private fun extractTikTok(rawUrl: String): ExtractedSocialMedia {
    runCatching {
      val encoded = URLEncoder.encode(rawUrl, "UTF-8")
      val respText = fetchHtml("https://www.tikwm.com/api/?url=$encoded&hd=1", userAgent = DESKTOP_UA)
      val root = json.parseToJsonElement(respText).jsonObject
      val data = root["data"] as? JsonObject
      if (data != null) {
        val hd = data.str("hdplay")?.let { resolveTikwmUrl(it) }
        val sd = (data.str("play") ?: data.str("wmplay"))?.let { resolveTikwmUrl(it) }
        val music = data.str("music")?.let { resolveTikwmUrl(it) }
        val title = data.str("title")?.ifBlank { null } ?: "TikTok Video"
        val cover = (data.str("origin_cover") ?: data.str("cover"))?.let { resolveTikwmUrl(it) }
        val author = (data["author"] as? JsonObject)?.str("nickname") ?: "TikTok"
        val duration = data.str("duration")?.toLongOrNull()
        if (!hd.isNullOrBlank() || !sd.isNullOrBlank()) {
          val qMap = mutableMapOf<Int, String>()
          if (!hd.isNullOrBlank()) qMap[1080] = hd
          if (!sd.isNullOrBlank()) qMap[720] = sd
          return ExtractedSocialMedia(
            url = rawUrl,
            title = title,
            uploader = author,
            thumbnail = cover,
            durationSec = duration,
            hdVideoUrl = hd ?: sd,
            sdVideoUrl = sd ?: hd,
            audioUrl = music,
            qualityMap = qMap,
          )
        }
      }
    }

    // 2. Fallback: parse TikTok rehydration JSON directly from page HTML
    runCatching {
      val html = fetchHtml(rawUrl, userAgent = MOBILE_UA)
      val playUrl = findFirstJsonUrl(html, listOf(""""playAddr"\s*:\s*"([^"]+)"""", """"downloadAddr"\s*:\s*"([^"]+)""""))
      if (!playUrl.isNullOrBlank()) {
        val title = findMeta(html, "og:title") ?: findPageTitleTag(html) ?: "TikTok Video"
        val thumb = findMeta(html, "og:image")
        return ExtractedSocialMedia(
          url = rawUrl,
          title = decodeHtmlEntities(title),
          uploader = "TikTok",
          thumbnail = thumb?.let(::decodeHtmlEntities),
          hdVideoUrl = playUrl,
          sdVideoUrl = playUrl,
          audioUrl = null,
          qualityMap = mapOf(720 to playUrl),
        )
      }
    }

    return extractGenericHtml(rawUrl, "TikTok")
  }

  private fun resolveTikwmUrl(u: String): String =
    if (u.startsWith("http")) u else "https://www.tikwm.com$u"

  // ================================================================ Reddit
  internal fun parseRedditHtml(resolvedUrl: String, html: String): ExtractedSocialMedia? {
    val dashUrl = findFirstJsonUrl(
      html,
      listOf(
        """(https://v\.redd\.it/[A-Za-z0-9]+/DASHPlaylist\.mpd[^"'\\<\s]*)""",
        """<shreddit-player[^>]+src=["']([^"']+DASHPlaylist\.mpd[^"']*)["']""",
        """<shreddit-player[^>]+src=["'](https://[^"']+\.mp4[^"']*)["']""",
      ),
    )?.let(::decodeHtmlEntities)

    val fallbackMp4 = findFirstJsonUrl(
      html,
      listOf(
        """"fallback_url"\s*:\s*"([^"]+)"""",
        """(https://v\.redd\.it/[A-Za-z0-9]+/DASH_\d+\.mp4[^"'\\<\s]*)""",
      ),
    )

    val title = findMeta(html, "og:title")
      ?: findPageTitleTag(html)
      ?: "Reddit Video"
    val thumb = findMeta(html, "og:image")

    if (dashUrl != null && ".mpd" in dashUrl.lowercase()) {
      val mpdText = runCatching { fetchHtml(dashUrl, userAgent = DESKTOP_UA) }.getOrNull()
      if (!mpdText.isNullOrBlank()) {
        val dash = parseDashManifestMpd(mpdText)
        if (dash.videoByHeight.isNotEmpty()) {
          val paired = HashMap<String, String>()
          if (!dash.bestAudioUrl.isNullOrBlank()) {
            dash.videoByHeight.values.forEach { paired[it] = dash.bestAudioUrl }
          }
          val sorted = dash.videoByHeight.keys.sortedDescending()
          return ExtractedSocialMedia(
            url = resolvedUrl,
            title = decodeHtmlEntities(title),
            uploader = "Reddit",
            thumbnail = thumb?.let(::decodeHtmlEntities),
            hdVideoUrl = dash.videoByHeight[sorted.first()],
            sdVideoUrl = dash.videoByHeight[sorted.last()],
            audioUrl = dash.bestAudioUrl,
            qualityMap = dash.videoByHeight,
            pairedAudioByVideoUrl = paired,
          )
        }
      }
    }

    val chosen = fallbackMp4 ?: dashUrl?.takeIf { ".mp4" in it.lowercase() || ".m3u8" in it.lowercase() } ?: return null
    val h = guessHeightFromUrl(chosen) ?: 720
    return ExtractedSocialMedia(
      url = resolvedUrl,
      title = decodeHtmlEntities(title),
      uploader = "Reddit",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = chosen,
      sdVideoUrl = chosen,
      audioUrl = null,
      qualityMap = mapOf(h to chosen),
    )
  }

  private fun extractReddit(rawUrl: String): ExtractedSocialMedia {
    val resolvedUrl = resolveFinalUrl(rawUrl)
    val base = resolvedUrl.substringBefore("?").trimEnd('/')
    // 1. Try .json endpoint only when server returns actual JSON (unauth .json is often 403/HTML)
    runCatching {
      val jsonText = fetchHtml("$base.json", userAgent = DESKTOP_UA)
      if (jsonText.trimStart().startsWith("[") || jsonText.trimStart().startsWith("{")) {
        val fallbackUrl = findFirstJsonUrl(
          jsonText,
          listOf(
            """"fallback_url"\s*:\s*"([^"]+)"""",
            """"scrubber_media_url"\s*:\s*"([^"]+)"""",
          ),
        )
        if (fallbackUrl != null) {
          val title = Regex(""""title"\s*:\s*"([^"]+)"""").find(jsonText)?.groupValues?.get(1) ?: "Reddit Video"
          val thumb = findFirstJsonUrl(jsonText, listOf(""""thumbnail"\s*:\s*"(https://[^"]+)""""))
          val dashUrl = findFirstJsonUrl(jsonText, listOf(""""dash_url"\s*:\s*"([^"]+)""""))
          val paired = HashMap<String, String>()
          val qMap = LinkedHashMap<Int, String>()
          if (!dashUrl.isNullOrBlank()) {
            val mpd = runCatching { fetchHtml(dashUrl, userAgent = DESKTOP_UA) }.getOrNull()
            if (!mpd.isNullOrBlank()) {
              val dash = parseDashManifestMpd(mpd)
              qMap.putAll(dash.videoByHeight)
              if (!dash.bestAudioUrl.isNullOrBlank()) {
                dash.videoByHeight.values.forEach { paired[it] = dash.bestAudioUrl }
              }
            }
          }
          if (qMap.isEmpty()) qMap[guessHeightFromUrl(fallbackUrl) ?: 720] = fallbackUrl
          val sorted = qMap.keys.sortedDescending()
          return ExtractedSocialMedia(
            url = resolvedUrl,
            title = unescapeJsonUrl(title),
            uploader = "Reddit",
            thumbnail = thumb,
            hdVideoUrl = qMap[sorted.first()],
            sdVideoUrl = qMap[sorted.last()],
            audioUrl = paired.values.firstOrNull(),
            qualityMap = qMap,
            pairedAudioByVideoUrl = paired,
          )
        }
      }
    }

    // 2. Fallback: parse <shreddit-player> / DASHPlaylist.mpd directly from Reddit HTML
    runCatching {
      val html = fetchHtml(resolvedUrl, userAgent = DESKTOP_UA)
      parseRedditHtml(resolvedUrl, html)?.let { return it }
    }

    return extractGenericHtml(resolvedUrl, "Reddit")
  }

  // ================================================================ Vimeo & Dailymotion (Fast Native APIs)
  private fun extractVimeo(rawUrl: String): ExtractedSocialMedia {
    val videoId = Regex("""vimeo\.com/(?:video/|channels/[^/]+/|groups/[^/]+/videos/)?(\d+)""").find(rawUrl)?.groupValues?.get(1)
      ?: throw IllegalStateException("Could not find Vimeo video ID.")
    val cfgJson = fetchHtmlWithHeaders(
      "https://player.vimeo.com/video/$videoId/config",
      userAgent = DESKTOP_UA,
      extraHeaders = mapOf("Referer" to rawUrl),
    )
    val root = json.parseToJsonElement(cfgJson).jsonObject
    val videoObj = root["video"] as? JsonObject
    val title = videoObj?.str("title") ?: "Vimeo Video ($videoId)"
    val durSec = videoObj?.str("duration")?.toDoubleOrNull()?.toLong()
    val thumbs = videoObj?.get("thumbs") as? JsonObject
    val thumb = thumbs?.str("1280") ?: thumbs?.str("960") ?: thumbs?.str("640") ?: thumbs?.str("base")
    val uploader = (videoObj?.get("owner") as? JsonObject)?.str("name") ?: "Vimeo"

    val files = (root["request"] as? JsonObject)?.get("files") as? JsonObject
    val qMap = LinkedHashMap<Int, String>()
    val variants = mutableListOf<VideoStreamVariant>()

    val progressive = (files?.get("progressive") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    for (p in progressive) {
      val vUrl = p.str("url")?.takeIf { it.startsWith("http") } ?: continue
      val h = p.str("height")?.toIntOrNull() ?: guessHeightFromUrl(vUrl) ?: 720
      if (h !in qMap) qMap[h] = vUrl
      variants.add(VideoStreamVariant("${h}p", h, "MP4", vUrl))
    }

    val hlsCdns = ((files?.get("hls") as? JsonObject)?.get("cdns") as? JsonObject)
    if (hlsCdns != null) {
      for ((_, cdnVal) in hlsCdns) {
        val m3u8Url = (cdnVal as? JsonObject)?.str("url")?.takeIf { it.startsWith("http") } ?: continue
        val masterText = runCatching { fetchHtml(m3u8Url, userAgent = DESKTOP_UA) }.getOrNull()
        val parsed = if (!masterText.isNullOrBlank()) parseHlsMasterQualities(m3u8Url, masterText) else emptyMap()
        if (parsed.isNotEmpty()) {
          for ((h, u) in parsed) {
            if (h !in qMap) qMap[h] = u
            variants.add(VideoStreamVariant("${h}p", h, "HLS", u))
          }
        } else if (qMap.isEmpty()) {
          qMap[1080] = m3u8Url
          variants.add(VideoStreamVariant("1080p", 1080, "HLS", m3u8Url))
        }
        break
      }
    }

    if (qMap.isEmpty()) throw IllegalStateException("No downloadable Vimeo streams found.")
    val sorted = qMap.keys.sortedDescending()
    return ExtractedSocialMedia(
      url = rawUrl,
      title = title,
      uploader = uploader,
      thumbnail = thumb,
      durationSec = durSec,
      hdVideoUrl = qMap[sorted.first()],
      sdVideoUrl = qMap[sorted.last()],
      audioUrl = null,
      qualityMap = qMap,
      streamVariants = variants.distinctBy { "${it.formatType}_${it.height}" }
        .sortedWith(compareByDescending<VideoStreamVariant> { it.formatType == "MP4" }.thenByDescending { it.height }),
    )
  }

  private fun extractDailymotion(rawUrl: String): ExtractedSocialMedia {
    val resolvedUrl = if ("dai.ly/" in rawUrl.lowercase()) resolveFinalUrl(rawUrl) else rawUrl
    val videoId = Regex("""(?:dailymotion\.com/(?:video|embed/video)/|dai\.ly/)([A-Za-z0-9]+)""").find(resolvedUrl)?.groupValues?.get(1)
      ?: throw IllegalStateException("Could not find Dailymotion video ID.")
    val metaJson = fetchHtml(
      "https://www.dailymotion.com/player/metadata/video/$videoId",
      userAgent = DESKTOP_UA,
    )
    val root = json.parseToJsonElement(metaJson).jsonObject
    val title = root.str("title") ?: "Dailymotion Video ($videoId)"
    val durSec = root.str("duration")?.toDoubleOrNull()?.toLong()
    val uploader = (root["owner"] as? JsonObject)?.str("screenname") ?: "Dailymotion"
    val posters = root["posters"] as? JsonObject
    val thumb = posters?.str("1080") ?: posters?.str("720") ?: posters?.str("480") ?: posters?.str("360")

    val qualities = root["qualities"] as? JsonObject
      ?: throw IllegalStateException("No qualities found in Dailymotion metadata.")
    val qMap = LinkedHashMap<Int, String>()
    val variants = mutableListOf<VideoStreamVariant>()
    for ((qKey, qVal) in qualities) {
      val arr = qVal as? JsonArray ?: continue
      for (item in arr) {
        val obj = item as? JsonObject ?: continue
        val u = obj.str("url")?.takeIf { it.startsWith("http") } ?: continue
        val type = obj.str("type")?.lowercase().orEmpty()
        if (qKey == "auto" && "mpegurl" in type) {
          val masterText = runCatching { fetchHtml(u, userAgent = DESKTOP_UA) }.getOrNull()
          val hlsParsed = if (!masterText.isNullOrBlank()) parseHlsMasterQualities(u, masterText) else emptyMap()
          if (hlsParsed.isNotEmpty()) {
            for ((h, hu) in hlsParsed) {
              if (h !in qMap) qMap[h] = hu
              variants.add(VideoStreamVariant("${h}p", h, "HLS", hu))
            }
          } else if (1080 !in qMap) {
            qMap[1080] = u
            variants.add(VideoStreamVariant("1080p", 1080, "HLS", u))
          }
        } else {
          val h = qKey.filter(Char::isDigit).toIntOrNull() ?: guessHeightFromUrl(u) ?: 720
          val fmt = if ("mpegurl" in type || ".m3u8" in u.lowercase()) "HLS" else "MP4"
          if (h !in qMap || fmt == "MP4") qMap[h] = u
          variants.add(VideoStreamVariant("${h}p", h, fmt, u))
        }
      }
    }
    if (qMap.isEmpty()) throw IllegalStateException("No downloadable Dailymotion streams found.")
    val sorted = qMap.keys.sortedDescending()
    return ExtractedSocialMedia(
      url = resolvedUrl,
      title = title,
      uploader = uploader,
      thumbnail = thumb,
      durationSec = durSec,
      hdVideoUrl = qMap[sorted.first()],
      sdVideoUrl = qMap[sorted.last()],
      audioUrl = null,
      qualityMap = qMap,
      streamVariants = variants.distinctBy { "${it.formatType}_${it.height}" }
        .sortedWith(compareByDescending<VideoStreamVariant> { it.formatType == "MP4" }.thenByDescending { it.height }),
    )
  }

  // ================================================================ Pinterest
  private fun extractPinterest(rawUrl: String): ExtractedSocialMedia {
    val resolvedUrl = resolveFinalUrl(rawUrl)
    val html = fetchHtml(resolvedUrl, userAgent = DESKTOP_UA)
    val videoUrl = findFirstJsonUrl(
      html,
      listOf(
        """"url"\s*:\s*"(https://v\d*\.pinimg\.com/videos/[^"]+\.mp4[^"]*)"""",
        """"contentUrl"\s*:\s*"(https://[^"]+\.mp4[^"]*)"""",
        """property="og:video"\s+content="([^"]+)"""",
        """property="og:video:secure_url"\s+content="([^"]+)"""",
      ),
    ) ?: throw IllegalStateException("Could not extract Pinterest video stream.")

    val title = findMeta(html, "og:title") ?: "Pinterest Video"
    val thumb = findMeta(html, "og:image")
    return ExtractedSocialMedia(
      url = resolvedUrl,
      title = decodeHtmlEntities(title),
      uploader = "Pinterest",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = videoUrl,
      sdVideoUrl = videoUrl,
      audioUrl = null,
      qualityMap = mapOf(1080 to videoUrl, 720 to videoUrl),
    )
  }

  // ================================================================ SoundCloud & Bandcamp (Pure Audio Platforms)
  private fun extractSoundCloud(rawUrl: String): ExtractedSocialMedia {
    val resolvedUrl = if ("on.soundcloud.com" in rawUrl.lowercase()) resolveFinalUrl(rawUrl) else rawUrl
    val html = fetchHtmlWithHeaders(resolvedUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())

    // Discover SoundCloud client_id from inline script or script bundle if needed
    var clientId = Regex("""client_id\s*[:=]\s*["']([a-zA-Z0-9]{32})["']""").find(html)?.groupValues?.get(1)
    if (clientId == null) {
      val scriptUrls = Regex("""<script[^>]+src=["'](https://a-v2\.sndcdn\.com/assets/[^"']+\.js)["']""")
        .findAll(html)
        .map { it.groupValues[1] }
        .toList()
        .takeLast(3)
      for (sUrl in scriptUrls.asReversed()) {
        val js = runCatching { fetchHtmlWithHeaders(sUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap()) }.getOrNull() ?: continue
        val m = Regex("""client_id\s*:\s*["']([a-zA-Z0-9]{32})["']""").find(js)
        if (m != null) {
          clientId = m.groupValues[1]
          break
        }
      }
    }

    return parseSoundCloudHtml(resolvedUrl, html) { transcodingApiUrl ->
      val cid = clientId ?: return@parseSoundCloudHtml null
      val sep = if ("?" in transcodingApiUrl) "&" else "?"
      val reqUrl = "${transcodingApiUrl}${sep}client_id=$cid"
      val respJson = runCatching {
        fetchHtmlWithHeaders(reqUrl, userAgent = DESKTOP_UA, extraHeaders = mapOf("Referer" to resolvedUrl))
      }.getOrNull() ?: return@parseSoundCloudHtml null
      findFirstJsonUrl(respJson, listOf(""""url"\s*:\s*"(https?:[^"]+)""""))
    }
  }

  internal fun parseSoundCloudHtml(
    pageUrl: String,
    html: String,
    resolveTranscoding: (String) -> String? = { null },
  ): ExtractedSocialMedia {
    val progressiveApi = findFirstJsonUrl(
      html,
      listOf(
        """"url"\s*:\s*"(https://api-v2\.soundcloud\.com/media/soundcloud:tracks:[^"]+/stream/progressive[^"]*)"""",
        """"url"\s*:\s*"(https://api\.soundcloud\.com/tracks/[^"]+/stream[^"]*)"""",
      ),
    )
    val hlsApi = findFirstJsonUrl(
      html,
      listOf(
        """"url"\s*:\s*"(https://api-v2\.soundcloud\.com/media/soundcloud:tracks:[^"]+/stream/hls[^"]*)"""",
      ),
    )

    val directAudio = (progressiveApi?.let(resolveTranscoding))
      ?: (hlsApi?.let(resolveTranscoding))
      ?: findFirstJsonUrl(
        html,
        listOf(
          """"streamUrl"\s*:\s*"(https?:[^"]+)"""",
          """"audioUrl"\s*:\s*"(https?:[^"]+)"""",
          """(https://cf-media\.sndcdn\.com/[^\s"'<>\\]+)""",
        ),
      )
      ?: throw IllegalStateException("Could not extract SoundCloud audio stream.")

    val title = findMeta(html, "og:title")
      ?: findMeta(html, "twitter:title")
      ?: findPageTitleTag(html)
      ?: "SoundCloud Track"
    val thumb = findMeta(html, "og:image") ?: findMeta(html, "twitter:image")
    val durMs = Regex(""""full_duration"\s*:\s*(\d+)""").find(html)?.groupValues?.get(1)?.toLongOrNull()
      ?: Regex(""""duration"\s*:\s*(\d+)""").find(html)?.groupValues?.get(1)?.toLongOrNull()

    return ExtractedSocialMedia(
      url = pageUrl,
      title = decodeHtmlEntities(title),
      uploader = "SoundCloud",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      durationSec = durMs?.let { if (it > 1000L) it / 1000L else it },
      hdVideoUrl = directAudio,
      sdVideoUrl = directAudio,
      audioUrl = directAudio,
      qualityMap = emptyMap(),
    )
  }

  private fun extractSoundCloudSetPlaylist(rawUrl: String): MediaInfo? {
    val pageUrl = if ("on.soundcloud.com" in rawUrl.lowercase()) resolveFinalUrl(rawUrl) else rawUrl
    val html = fetchHtmlWithHeaders(pageUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
    val title = (findMeta(html, "og:title") ?: findPageTitleTag(html) ?: "SoundCloud Playlist").let(::decodeHtmlEntities)
    val thumb = (findMeta(html, "og:image") ?: findMeta(html, "twitter:image"))?.let(::decodeHtmlEntities)

    val entries = mutableListOf<PlaylistEntry>()
    val trackObjMatches = Regex(
      """\{\s*"artwork_url"\s*:[^}]*?"permalink_url"\s*:\s*"(https://soundcloud\.com/[^"/]+/[^"/]+)"[^}]*?"title"\s*:\s*"([^"]+)"|\{\s*"title"\s*:\s*"([^"]+)"[^}]*?"permalink_url"\s*:\s*"(https://soundcloud\.com/[^"/]+/[^"/]+)"""",
      RegexOption.IGNORE_CASE,
    ).findAll(html)

    for ((idx, m) in trackObjMatches.withIndex()) {
      val tUrl = (m.groupValues[1].ifEmpty { m.groupValues[4] }).let(::unescapeJsonUrl)
      val tTitle = (m.groupValues[2].ifEmpty { m.groupValues[3] }).let(::unescapeJsonUrl)
      if ("/sets/" in tUrl.lowercase() || tUrl.isBlank()) continue
      entries.add(
        PlaylistEntry(
          id = "${idx + 1}",
          title = decodeHtmlEntities(tTitle),
          url = tUrl,
          durationSec = null,
          thumbnail = thumb,
          uploader = "SoundCloud",
        )
      )
    }

    val unique = entries.distinctBy { it.url }
    if (unique.size < 2) return null
    return MediaInfo(
      url = pageUrl,
      title = title,
      uploader = "SoundCloud",
      thumbnail = thumb,
      durationSec = null,
      isPlaylist = true,
      entries = unique,
      isAudioCentric = true,
    )
  }

  private fun extractBandcamp(rawUrl: String): ExtractedSocialMedia {
    val html = fetchHtmlWithHeaders(rawUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
    return parseBandcampHtml(rawUrl, html)
  }

  internal fun parseBandcampPlaylistHtml(pageUrl: String, html: String): MediaInfo? {
    val unescaped = decodeHtmlEntities(html)
    val albumTitle = (findMeta(html, "og:title")
      ?: findMeta(html, "twitter:title")
      ?: findPageTitleTag(html)
      ?: "Bandcamp Album").let(::decodeHtmlEntities)
    val artist = albumTitle.substringAfterLast(", by ", "Bandcamp").trim().ifBlank { "Bandcamp" }
    val thumb = (findMeta(html, "og:image") ?: findMeta(html, "twitter:image"))?.let(::decodeHtmlEntities)

    val entries = mutableListOf<PlaylistEntry>()
    val trackBlocks = Regex(
      """\{[^{}]*?"title"\s*:\s*"([^"]+)"[^{}]*?"file"\s*:\s*\{\s*"[^"]+"\s*:\s*"(https?:[^"]+)"\s*\}[^{}]*?\}|\{[^{}]*?"file"\s*:\s*\{\s*"[^"]+"\s*:\s*"(https?:[^"]+)"\s*\}[^{}]*?"title"\s*:\s*"([^"]+)"[^{}]*?\}""",
      RegexOption.IGNORE_CASE,
    ).findAll(unescaped)

    for ((idx, m) in trackBlocks.withIndex()) {
      val block = m.value
      val rawTitle = m.groupValues[1].ifEmpty { m.groupValues[4] }
      val rawMp3 = m.groupValues[2].ifEmpty { m.groupValues[3] }
      val mp3Url = unescapeJsonUrl(rawMp3)
      if (!mp3Url.startsWith("http")) continue
      val trackTitle = decodeHtmlEntities(unescapeJsonUrl(rawTitle)).ifBlank { "Track ${idx + 1}" }
      val durSec = Regex(""""duration"\s*:\s*(\d+(?:\.\d+)?)""").find(block)?.groupValues?.get(1)?.toDoubleOrNull()?.toLong()
      val relLink = Regex(""""title_link"\s*:\s*"([^"]+)"""").find(block)?.groupValues?.get(1)?.let(::unescapeJsonUrl)
      val trackUrl = relLink?.let { resolveRelativeUrl(pageUrl, it) } ?: mp3Url

      val cachedItem = ExtractedSocialMedia(
        url = trackUrl,
        title = trackTitle,
        uploader = artist,
        thumbnail = thumb,
        durationSec = durSec,
        hdVideoUrl = mp3Url,
        sdVideoUrl = mp3Url,
        audioUrl = mp3Url,
        qualityMap = emptyMap(),
      )
      streamCache[trackUrl] = cachedItem

      entries.add(
        PlaylistEntry(
          id = "${idx + 1}",
          title = trackTitle,
          url = trackUrl,
          durationSec = durSec,
          thumbnail = thumb,
          uploader = artist,
        )
      )
    }

    val unique = entries.distinctBy { it.url }
    if (unique.size < 2) return null
    return MediaInfo(
      url = pageUrl,
      title = albumTitle,
      uploader = artist,
      thumbnail = thumb,
      durationSec = unique.mapNotNull { it.durationSec }.takeIf { it.isNotEmpty() }?.sum(),
      isPlaylist = true,
      entries = unique,
      isAudioCentric = true,
    )
  }

  internal fun parseBandcampHtml(pageUrl: String, html: String): ExtractedSocialMedia {
    val unescaped = decodeHtmlEntities(html)
    val mp3Url = findFirstJsonUrl(
      unescaped,
      listOf(
        """"mp3-128"\s*:\s*"(https?:[^"]+)"""",
        """"mp3-v0"\s*:\s*"(https?:[^"]+)"""",
        """"file"\s*:\s*\{\s*"[^"]+"\s*:\s*"(https?:[^"]+)"""",
        """(https://t4\.bcbits\.com/stream/[^\s"'<>\\]+)""",
      ),
    ) ?: throw IllegalStateException("Could not extract Bandcamp audio stream.")

    val title = findMeta(html, "og:title")
      ?: findMeta(html, "twitter:title")
      ?: findPageTitleTag(html)
      ?: "Bandcamp Track"
    val thumb = findMeta(html, "og:image") ?: findMeta(html, "twitter:image")
    val durationSec = Regex(""""duration"\s*:\s*(\d+(?:\.\d+)?)""").find(unescaped)
      ?.groupValues?.get(1)?.toDoubleOrNull()?.toLong()

    return ExtractedSocialMedia(
      url = pageUrl,
      title = decodeHtmlEntities(title),
      uploader = "Bandcamp",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      durationSec = durationSec,
      hdVideoUrl = mp3Url,
      sdVideoUrl = mp3Url,
      audioUrl = mp3Url,
      qualityMap = emptyMap(),
    )
  }

  // ================================================================ Spotify Track, Playlist & Album Extractor
  private fun extractSpotify(rawUrl: String): ExtractedSocialMedia {
    val resolvedUrl = if ("spotify.link" in rawUrl.lowercase()) resolveFinalUrl(rawUrl) else rawUrl
    val trackId = Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?track/([A-Za-z0-9]+)""").find(resolvedUrl)?.groupValues?.get(1)

    // 1. Primary: Spotify Embed __NEXT_DATA__ (works cleanly when main page returns empty SPA shell!)
    if (!trackId.isNullOrBlank()) {
      runCatching {
        val embedHtml = fetchHtmlWithHeaders(
          "https://open.spotify.com/embed/track/$trackId",
          userAgent = DESKTOP_UA,
          extraHeaders = emptyMap(),
        )
        parseSpotifyEmbedTrackHtml(resolvedUrl, embedHtml)?.let { return it }
      }

      // 2. Fallback: Spotify oEmbed JSON API
      runCatching {
        val oembedUrl = "https://open.spotify.com/oembed?url=" + URLEncoder.encode(resolvedUrl, "UTF-8")
        val oembedJson = fetchHtmlWithHeaders(oembedUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
        val obj = json.parseToJsonElement(oembedJson).jsonObject
        val title = obj.str("title")?.trim().orEmpty()
        val thumb = obj.str("thumbnail_url")
        if (title.isNotBlank()) {
          val ytVideoId = NewPipeEngine.searchYouTubeVideoId("$title audio")
            ?: throw IllegalStateException("Could not resolve audio stream for Spotify track: $title")
          val ytUrl = "https://www.youtube.com/watch?v=$ytVideoId"
          return ExtractedSocialMedia(
            url = resolvedUrl,
            title = title,
            uploader = "Spotify",
            thumbnail = thumb,
            hdVideoUrl = ytUrl,
            sdVideoUrl = ytUrl,
            audioUrl = ytUrl,
            qualityMap = emptyMap(),
          )
        }
      }
    }

    // 3. Fallback: OpenGraph HTML metadata
    val html = fetchHtmlWithHeaders(resolvedUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
    return parseSpotifyTrackHtml(resolvedUrl, html)
  }

  internal fun parseSpotifyEmbedTrackHtml(
    pageUrl: String,
    embedHtml: String,
    resolveYouTubeId: (String) -> String? = NewPipeEngine::searchYouTubeVideoId,
  ): ExtractedSocialMedia? {
    val nextDataRaw = Regex("""<script\s+id=["']__NEXT_DATA__["'][^>]*>([\s\S]*?)</script>""", RegexOption.IGNORE_CASE)
      .find(embedHtml)?.groupValues?.get(1) ?: return null
    val root = runCatching { json.parseToJsonElement(nextDataRaw).jsonObject }.getOrNull() ?: return null
    val entity = ((((root["props"] as? JsonObject)
      ?.get("pageProps") as? JsonObject)
      ?.get("state") as? JsonObject)
      ?.get("data") as? JsonObject)
      ?.get("entity") as? JsonObject ?: return null

    val cleanTitle = (entity.str("name") ?: entity.str("title"))?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val artistsArr = (entity["artists"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("name")?.trim() }
      ?.filter { it.isNotEmpty() }.orEmpty()
    val artist = artistsArr.joinToString(", ").ifBlank { entity.str("subtitle")?.trim().orEmpty() }.ifBlank { "Spotify" }
    val durSec = entity.str("duration")?.toLongOrNull()?.let { if (it > 1000L) it / 1000L else it }
    val cover = ((entity["visualIdentity"] as? JsonObject)?.get("image") as? JsonArray)
      ?.mapNotNull { it as? JsonObject }
      ?.maxByOrNull { maxOf(it.int("maxHeight") ?: 0, it.int("maxWidth") ?: 0) }
      ?.str("url")
    val previewMp3 = (entity["audioPreview"] as? JsonObject)?.str("url")

    val fullTitle = if (artist != "Spotify" && !cleanTitle.contains(artist, ignoreCase = true)) {
      "$artist - $cleanTitle"
    } else {
      cleanTitle
    }
    val ytVideoId = resolveYouTubeId("$fullTitle audio")
    val resolvedStreamUrl = when {
      !ytVideoId.isNullOrBlank() -> "https://www.youtube.com/watch?v=$ytVideoId"
      !previewMp3.isNullOrBlank() -> previewMp3
      else -> throw IllegalStateException("Could not resolve audio stream for Spotify track: $cleanTitle")
    }

    return ExtractedSocialMedia(
      url = pageUrl,
      title = fullTitle,
      uploader = artist,
      thumbnail = cover,
      durationSec = durSec,
      hdVideoUrl = resolvedStreamUrl,
      sdVideoUrl = resolvedStreamUrl,
      audioUrl = resolvedStreamUrl,
      qualityMap = emptyMap(),
    )
  }

  internal fun parseSpotifyEmbedCollectionHtml(pageUrl: String, embedHtml: String): MediaInfo? {
    val nextDataRaw = Regex("""<script\s+id=["']__NEXT_DATA__["'][^>]*>([\s\S]*?)</script>""", RegexOption.IGNORE_CASE)
      .find(embedHtml)?.groupValues?.get(1) ?: return null
    val root = runCatching { json.parseToJsonElement(nextDataRaw).jsonObject }.getOrNull() ?: return null
    val entity = ((((root["props"] as? JsonObject)
      ?.get("pageProps") as? JsonObject)
      ?.get("state") as? JsonObject)
      ?.get("data") as? JsonObject)
      ?.get("entity") as? JsonObject ?: return null

    val listTitle = (entity.str("name") ?: entity.str("title"))?.trim()?.ifBlank { null } ?: "Spotify Playlist"
    val cover = ((entity["visualIdentity"] as? JsonObject)?.get("image") as? JsonArray)
      ?.mapNotNull { it as? JsonObject }
      ?.maxByOrNull { maxOf(it.int("maxHeight") ?: 0, it.int("maxWidth") ?: 0) }
      ?.str("url")
      ?: (entity["coverArt"] as? JsonObject)?.get("sources")?.let { it as? JsonArray }
        ?.mapNotNull { it as? JsonObject }?.maxByOrNull { it.int("height") ?: 0 }?.str("url")
    val trackList = (entity["trackList"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    if (trackList.isEmpty()) return null

    val entries = trackList.mapIndexedNotNull { idx, t ->
      val tTitle = t.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
      val tArtist = t.str("subtitle")?.trim()?.replace("\u00A0", " ").orEmpty()
      val uri = t.str("uri").orEmpty()
      val id = uri.substringAfterLast(':').takeIf { it.isNotBlank() && uri.startsWith("spotify:track:") }
      val durSec = t.str("duration")?.toLongOrNull()?.let { if (it > 1000L) it / 1000L else it }
      val displayTitle = if (tArtist.isNotBlank() && !tTitle.contains(tArtist, ignoreCase = true)) {
        "$tArtist - $tTitle"
      } else tTitle
      val trackUrl = if (!id.isNullOrBlank()) {
        "https://open.spotify.com/track/$id"
      } else {
        "https://open.spotify.com/search/${URLEncoder.encode(displayTitle, "UTF-8")}"
      }
      PlaylistEntry(
        id = id ?: "${idx + 1}",
        title = displayTitle,
        url = trackUrl,
        durationSec = durSec,
        thumbnail = cover,
        uploader = tArtist.ifBlank { "Spotify" },
      )
    }

    if (entries.isEmpty()) return null
    return MediaInfo(
      url = pageUrl,
      title = listTitle,
      uploader = entity.str("subtitle")?.ifBlank { null } ?: "Spotify",
      thumbnail = cover,
      durationSec = entries.mapNotNull { it.durationSec }.takeIf { it.isNotEmpty() }?.sum(),
      isPlaylist = true,
      entries = entries,
      isAudioCentric = true,
    )
  }

  private fun extractSpotifyCollectionPlaylist(url: String): MediaInfo? {
    val m = Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?(playlist|album)/([A-Za-z0-9]+)""").find(url) ?: return null
    val kind = m.groupValues[1]
    val id = m.groupValues[2]
    val embedHtml = fetchHtmlWithHeaders(
      "https://open.spotify.com/embed/$kind/$id",
      userAgent = DESKTOP_UA,
      extraHeaders = emptyMap(),
    )
    return parseSpotifyEmbedCollectionHtml(url, embedHtml)
  }

  internal fun parseSpotifyTrackHtml(
    pageUrl: String,
    html: String,
    resolveYouTubeId: (String) -> String? = NewPipeEngine::searchYouTubeVideoId,
  ): ExtractedSocialMedia {
    val rawTitle = findMeta(html, "og:title")
      ?: findMeta(html, "twitter:title")
      ?: findPageTitleTag(html)?.substringBefore(" - song")?.substringBefore(" | Spotify")
      ?: "Spotify Track"
    val cleanTitle = decodeHtmlEntities(rawTitle).trim()

    val ogDesc = findMeta(html, "og:description")?.let(::decodeHtmlEntities).orEmpty()
    val musicianMeta = findMeta(html, "music:musician_description")?.let(::decodeHtmlEntities)
    val pageTitle = findPageTitleTag(html)?.let(::decodeHtmlEntities).orEmpty()

    val artist = when {
      !musicianMeta.isNullOrBlank() -> musicianMeta.trim()
      "·" in ogDesc -> ogDesc.substringBefore("·").trim()
      "by " in pageTitle && "| Spotify" in pageTitle ->
        pageTitle.substringAfter("by ").substringBefore("| Spotify").trim()
      else -> "Spotify"
    }.ifBlank { "Spotify" }

    val thumb = (findMeta(html, "og:image") ?: findMeta(html, "twitter:image"))?.let(::decodeHtmlEntities)
    val durationSec = findMeta(html, "music:duration")?.toLongOrNull()
      ?: Regex(""""duration_ms"\s*:\s*(\d+)""").find(html)?.groupValues?.get(1)?.toLongOrNull()?.let { it / 1000L }

    val searchQuery = if (artist != "Spotify" && !cleanTitle.contains(artist, ignoreCase = true)) {
      "$artist - $cleanTitle audio"
    } else {
      "$cleanTitle audio"
    }
    val ytVideoId = resolveYouTubeId(searchQuery)
    val previewMp3 = Regex(""""audioPreview"\s*:\s*\{\s*"url"\s*:\s*"(https?:[^"]+)"""").find(html)
      ?.groupValues?.get(1)?.let(::unescapeJsonUrl)
      ?: findMeta(html, "og:audio")?.let(::unescapeJsonUrl)

    val resolvedStreamUrl = when {
      !ytVideoId.isNullOrBlank() -> "https://www.youtube.com/watch?v=$ytVideoId"
      !previewMp3.isNullOrBlank() -> previewMp3
      else -> throw IllegalStateException("Could not resolve audio stream for Spotify track: $cleanTitle")
    }

    val fullTitle = if (artist != "Spotify" && !cleanTitle.contains(artist, ignoreCase = true)) {
      "$artist - $cleanTitle"
    } else {
      cleanTitle
    }

    return ExtractedSocialMedia(
      url = pageUrl,
      title = fullTitle,
      uploader = artist,
      thumbnail = thumb,
      durationSec = durationSec,
      hdVideoUrl = resolvedStreamUrl,
      sdVideoUrl = resolvedStreamUrl,
      audioUrl = resolvedStreamUrl,
      qualityMap = emptyMap(),
    )
  }

  // ================================================================ Universal Any-Site / HTML5 / HLS Video & Audio Extractor
  private fun extractGenericHtml(url: String, defaultPlatform: String): ExtractedSocialMedia {
    val cleanBase = url.substringBefore("?").substringBefore("#").lowercase()
    if (cleanBase.endsWith(".mp4") || cleanBase.endsWith(".webm") || cleanBase.endsWith(".mov") || cleanBase.endsWith(".mkv")) {
      return ExtractedSocialMedia(
        url = url,
        title = url.substringAfterLast('/').substringBefore('?').ifBlank { defaultPlatform },
        uploader = defaultPlatform,
        thumbnail = null,
        hdVideoUrl = url,
        sdVideoUrl = url,
        audioUrl = null,
        qualityMap = mapOf(1080 to url, 720 to url),
      )
    }
    if (
      cleanBase.endsWith(".mp3") || cleanBase.endsWith(".m4a") || cleanBase.endsWith(".flac") ||
      cleanBase.endsWith(".wav") || cleanBase.endsWith(".opus") || cleanBase.endsWith(".ogg") || cleanBase.endsWith(".aac")
    ) {
      return ExtractedSocialMedia(
        url = url,
        title = url.substringAfterLast('/').substringBefore('?').ifBlank { defaultPlatform },
        uploader = defaultPlatform,
        thumbnail = null,
        hdVideoUrl = url,
        sdVideoUrl = url,
        audioUrl = url,
        qualityMap = emptyMap(),
      )
    }
    if (cleanBase.endsWith(".m3u8")) {
      val masterText = runCatching { fetchHtmlWithHeaders(url, userAgent = DESKTOP_UA, extraHeaders = emptyMap()) }.getOrNull()
      val hlsMap = if (!masterText.isNullOrBlank()) parseHlsMasterQualities(url, masterText) else emptyMap()
      val qMap = hlsMap.ifEmpty { mapOf(1080 to url, 720 to url) }
      val sorted = qMap.keys.sortedDescending()
      return ExtractedSocialMedia(
        url = url,
        title = url.substringAfterLast('/').substringBefore('?').ifBlank { defaultPlatform },
        uploader = defaultPlatform,
        thumbnail = null,
        hdVideoUrl = qMap[sorted.first()],
        sdVideoUrl = qMap[sorted.last()],
        audioUrl = null,
        qualityMap = qMap,
      )
    }

    val html = fetchHtmlWithHeaders(
      url,
      userAgent = DESKTOP_UA,
      extraHeaders = emptyMap(),
    )

    return parseUniversalWebHtml(
      pageUrl = url,
      html = html,
      defaultPlatform = defaultPlatform,
      fetchSubPage = { subUrl ->
        runCatching {
          fetchHtmlWithHeaders(
            subUrl,
            userAgent = DESKTOP_UA,
            extraHeaders = mapOf("Referer" to url),
          )
        }.getOrNull()
      },
    )
  }

  internal fun parseUniversalWebHtml(
    pageUrl: String,
    html: String,
    defaultPlatform: String = "Web Video",
    fetchSubPage: (String) -> String? = { null },
    allowIframeRecurse: Boolean = true,
  ): ExtractedSocialMedia {
    val qMap = mutableMapOf<Int, String>()
    var extractedAudioUrl: String? = null

    // 1. Check HTML5 <source src="..." label/res/data-res="720p"> tags (both video and audio)
    val sourceTagMatches = Regex("""<source\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html)
    for (tagMatch in sourceTagMatches) {
      val tag = tagMatch.value
      val srcRaw = Regex("""\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: continue
      val resolvedSrc = resolveRelativeUrl(pageUrl, unescapeJsonUrl(srcRaw)) ?: continue
      if (isLikelyAudioUrl(resolvedSrc) || tag.contains("audio/", ignoreCase = true)) {
        if (extractedAudioUrl == null) extractedAudioUrl = resolvedSrc
        continue
      }
      if (!isLikelyVideoOrStreamUrl(resolvedSrc) && !tag.contains("video/", ignoreCase = true) && !tag.contains("mpegurl", ignoreCase = true)) continue
      val resInt = Regex("""\b(?:res|data-res|label|title|size)\s*=\s*["']?(\d{3,4})p?["']?""", RegexOption.IGNORE_CASE)
        .find(tag)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 144..4320 }
        ?: guessHeightFromUrl(resolvedSrc)
        ?: 720
      if (resInt !in qMap) qMap[resInt] = resolvedSrc
    }

    // 1b. Check HTML5 <audio src="..."> tags & OpenGraph/JSON audio properties
    val audioTagMatch = Regex("""<audio\b[^>]*\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
    if (audioTagMatch != null && extractedAudioUrl == null) {
      extractedAudioUrl = resolveRelativeUrl(pageUrl, unescapeJsonUrl(audioTagMatch.groupValues[1]))
    }
    if (extractedAudioUrl == null) {
      extractedAudioUrl = findFirstJsonUrl(
        decodeHtmlEntities(html),
        listOf(
          """property=["']og:audio:secure_url["']\s+content=["'](https?:[^"']+)["']""",
          """property=["']og:audio:url["']\s+content=["'](https?:[^"']+)["']""",
          """property=["']og:audio["']\s+content=["'](https?:[^"']+)["']""",
          """"audioUrl"\s*:\s*"(https?:[^"]+)"""",
          """"audio_url"\s*:\s*"(https?:[^"]+)"""",
          """"mp3-128"\s*:\s*"(https?:[^"]+)"""",
          """"mp3Url"\s*:\s*"(https?:[^"]+)"""",
          """"stream_url"\s*:\s*"(https?:[^"]+\.(?:mp3|m4a|opus|ogg|aac|flac|wav)[^"]*)"""",
          """"contentUrl"\s*:\s*"(https?:[^"]+\.(?:mp3|m4a|opus|ogg|aac|flac|wav)[^"]*)"""",
        ),
      )
    }
    if (extractedAudioUrl == null) {
      extractedAudioUrl = Regex("""https?:(?:\\?/\\?/)[^\s"'<>\\]+\.(?:mp3|m4a|flac|wav|opus|ogg|aac)(?:\?[^\s"'<>\\]*)?""", RegexOption.IGNORE_CASE)
        .find(html)?.value?.let(::unescapeJsonUrl)
    }

    // 2. Check HTML5 <video src="..."> tag
    val videoTagMatches = Regex("""<video\b[^>]*\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(html)
    for (vm in videoTagMatches) {
      val resolvedSrc = resolveRelativeUrl(pageUrl, unescapeJsonUrl(vm.groupValues[1])) ?: continue
      val h = guessHeightFromUrl(resolvedSrc) ?: 1080
      if (h !in qMap) qMap[h] = resolvedSrc
    }

    // 3. Check JS player quality objects: {"file":"https://...","label":"1080p"} or {"src":"//cdn...","res":720}
    val jsQualityPatterns = listOf(
      Regex("""["'](?:file|src|url|videoUrl|video_url|mp4)["']\s*:\s*["']((?:https?:)?//[^"']+)["'][^}]{0,140}?["'](?:label|quality|res|height|size)["']\s*:\s*["']?(\d{3,4})p?["']?""", RegexOption.IGNORE_CASE),
      Regex("""["'](?:label|quality|res|height|size)["']\s*:\s*["']?(\d{3,4})p?["']?[^}]{0,140}?["'](?:file|src|url|videoUrl|video_url|mp4)["']\s*:\s*["']((?:https?:)?//[^"']+)["']""", RegexOption.IGNORE_CASE),
    )
    for (m in jsQualityPatterns[0].findAll(html)) {
      val u = resolveRelativeUrl(pageUrl, unescapeJsonUrl(m.groupValues[1])) ?: continue
      val h = m.groupValues[2].toIntOrNull()?.takeIf { it in 144..4320 } ?: 720
      if (isLikelyVideoOrStreamUrl(u) && h !in qMap) qMap[h] = u
    }
    for (m in jsQualityPatterns[1].findAll(html)) {
      val h = m.groupValues[1].toIntOrNull()?.takeIf { it in 144..4320 } ?: 720
      val u = resolveRelativeUrl(pageUrl, unescapeJsonUrl(m.groupValues[2])) ?: continue
      if (isLikelyVideoOrStreamUrl(u) && h !in qMap) qMap[h] = u
    }

    // 3b. JSON-LD <script type="application/ld+json"> VideoObject extraction (contentUrl, thumbnailUrl, name, duration)
    var ldJsonTitle: String? = null
    var ldJsonThumb: String? = null
    var ldJsonDurationSec: Long? = null
    for (ldMatch in Regex("""<script[^>]+type\s*=\s*["']application/ld\+json["'][^>]*>([\s\S]*?)</script>""", RegexOption.IGNORE_CASE).findAll(html)) {
      val block = ldMatch.groupValues[1]
      if (!block.contains("VideoObject", ignoreCase = true) && !block.contains("contentUrl", ignoreCase = true)) continue
      val cUrl = findFirstJsonUrl(block, listOf(""""contentUrl"\s*:\s*"((?:https?:)?//[^"]+)""""))
        ?.let { resolveRelativeUrl(pageUrl, it) }
      if (!cUrl.isNullOrBlank() && isLikelyVideoOrStreamUrl(cUrl)) {
        val h = guessHeightFromUrl(cUrl) ?: 1080
        if (h !in qMap) qMap[h] = cUrl
      }
      if (ldJsonTitle == null) {
        ldJsonTitle = Regex(""""name"\s*:\s*"([^"]+)"""").find(block)?.groupValues?.get(1)?.let(::unescapeJsonUrl)
      }
      if (ldJsonThumb == null) {
        ldJsonThumb = findFirstJsonUrl(block, listOf(""""thumbnailUrl"\s*:\s*"(https?:[^"]+)""""))
      }
      if (ldJsonDurationSec == null) {
        val isoDur = Regex(""""duration"\s*:\s*"(PT[^"]+)"""", RegexOption.IGNORE_CASE).find(block)?.groupValues?.get(1)
        ldJsonDurationSec = isoDur?.let(::parseIso8601DurationSec)
      }
    }

    // 3d. Check atob("...") base64-encoded stream URLs in inline player scripts
    @OptIn(ExperimentalEncodingApi::class)
    for (b64Match in Regex("""atob\(\s*['"]([A-Za-z0-9+/=]{24,512})['"]\s*\)""").findAll(html)) {
      val decoded = runCatching { Base64.decode(b64Match.groupValues[1]).toString(Charsets.UTF_8).trim() }.getOrNull() ?: continue
      val resolved = resolveRelativeUrl(pageUrl, decoded) ?: continue
      if (isLikelyVideoOrStreamUrl(resolved)) {
        val h = guessHeightFromUrl(resolved) ?: 720
        if (h !in qMap) qMap[h] = resolved
      }
    }

    // 4. Check common JSON / JS player keys & OpenGraph / Schema.org VideoObject
    val primaryUrl = findFirstJsonUrl(
      html,
      listOf(
        """"playAddr"\s*:\s*"([^"]+)"""",
        """"downloadAddr"\s*:\s*"([^"]+)"""",
        """"videoUrl"\s*:\s*"(https?:[^"]+\.(?:mp4|m3u8)[^"]*)"""",
        """"video_url"\s*:\s*"(https?:[^"]+)"""",
        """"contentUrl"\s*:\s*"(https?:[^"]+\.(?:mp4|m3u8|webm)[^"]*)"""",
        """"contentUrl"\s*:\s*"(https?:[^"]+)"""",
        """"hlsUrl"\s*:\s*"(https?:[^"]+\.m3u8[^"]*)"""",
        """"mp4Url"\s*:\s*"(https?:[^"]+\.mp4[^"]*)"""",
        """["']?file["']?\s*:\s*["']((?:https?:)?//[^"']+\.(?:mp4|m3u8)[^"']*)["']""",
        """property=["']og:video:secure_url["']\s+content=["'](https?:[^"']+)["']""",
        """property=["']og:video:url["']\s+content=["'](https?:[^"']+)["']""",
        """property=["']og:video["']\s+content=["'](https?:[^"']+)["']""",
        """name=["']twitter:player:stream["']\s+content=["'](https?:[^"']+)["']""",
      ),
    )?.let { resolveRelativeUrl(pageUrl, it) }
    if (!primaryUrl.isNullOrBlank() && isLikelyVideoOrStreamUrl(primaryUrl)) {
      val lowPrimary = primaryUrl.lowercase()
      if (!lowPrimary.contains("preview") && !lowPrimary.contains("thumb") && !lowPrimary.contains("sprite") && !lowPrimary.contains("banner")) {
        val h = guessHeightFromUrl(primaryUrl) ?: 1080
        if (h !in qMap) qMap[h] = primaryUrl
      }
    }

    // 5. Scan raw script/HTML for direct https://...mp4 or https://...m3u8 links (filtering out preview thumbnails/ads)
    if (qMap.isEmpty()) {
      val rawStreamMatches = Regex("""(?:https?:)?(?:\\?/\\?/)[^\s"'<>\\]+\.(?:mp4|m3u8)(?:\?[^\s"'<>\\]*)?""", RegexOption.IGNORE_CASE)
        .findAll(html)
        .mapNotNull { resolveRelativeUrl(pageUrl, unescapeJsonUrl(it.value)) }
        .filter { candidate ->
          val low = candidate.lowercase()
          !low.contains("preview") && !low.contains("thumb") && !low.contains("sprite") && !low.contains("banner") && !low.contains("trailer")
        }
        .toList()

      for (candidate in rawStreamMatches) {
        val h = guessHeightFromUrl(candidate) ?: if (".m3u8" in candidate.lowercase()) 1080 else 720
        if (h !in qMap) qMap[h] = candidate
      }
    }

    // 6. If any .m3u8 master playlist is in qMap, expand its resolution variants
    val m3u8Entry = qMap.entries.firstOrNull { ".m3u8" in it.value.lowercase() }
    if (m3u8Entry != null) {
      val masterText = fetchSubPage(m3u8Entry.value)
      if (!masterText.isNullOrBlank()) {
        val variants = parseHlsMasterQualities(m3u8Entry.value, masterText)
        for ((vh, vu) in variants) {
          if (vh !in qMap) qMap[vh] = vu
        }
      }
    }

    // 7. Embedded <iframe src="..." / data-src="..."> player fallback (1 level deep)
    if (qMap.isEmpty() && extractedAudioUrl == null && allowIframeRecurse) {
      val iframeUrls = Regex("""<iframe\b[^>]*\b(?:src|data-src)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        .findAll(html)
        .mapNotNull { resolveRelativeUrl(pageUrl, unescapeJsonUrl(it.groupValues[1])) }
        .filter { u ->
          val low = u.lowercase()
          !low.contains("googletagmanager") && !low.contains("doubleclick") &&
            !low.contains("facebook.com/plugins") && !low.contains("/ads")
        }
        .distinct()
        .take(4)
        .toList()

      for (iframeUrl in iframeUrls) {
        val iframeHtml = fetchSubPage(iframeUrl) ?: continue
        val subResult = runCatching {
          parseUniversalWebHtml(
            pageUrl = iframeUrl,
            html = iframeHtml,
            defaultPlatform = defaultPlatform,
            fetchSubPage = fetchSubPage,
            allowIframeRecurse = false,
          )
        }.getOrNull()
        if (subResult != null) {
          val pageTitle = findMeta(html, "og:title") ?: ldJsonTitle ?: findPageTitleTag(html) ?: subResult.title
          val pageThumb = findMeta(html, "og:image") ?: ldJsonThumb ?: subResult.thumbnail
          return subResult.copy(
            url = pageUrl,
            title = decodeHtmlEntities(pageTitle),
            thumbnail = pageThumb?.let(::decodeHtmlEntities),
            durationSec = ldJsonDurationSec ?: subResult.durationSec,
          )
        }
      }
    }

    if (qMap.isEmpty() && extractedAudioUrl == null) {
      throw IllegalStateException("Could not extract downloadable video or audio stream from this page.")
    }

    val sortedHeights = qMap.keys.sortedDescending()
    val hdUrl = if (sortedHeights.isNotEmpty()) qMap[sortedHeights.first()] else extractedAudioUrl
    val sdUrl = if (sortedHeights.isNotEmpty()) qMap[sortedHeights.firstOrNull { it <= 720 } ?: sortedHeights.last()] else extractedAudioUrl

    val title = findMeta(html, "og:title")
      ?: findMeta(html, "twitter:title")
      ?: ldJsonTitle
      ?: findPageTitleTag(html)
      ?: defaultPlatform
    val thumb = findMeta(html, "og:image") ?: findMeta(html, "twitter:image") ?: ldJsonThumb
    val durationSec = ldJsonDurationSec ?: findMeta(html, "og:duration")?.toLongOrNull()

    return ExtractedSocialMedia(
      url = pageUrl,
      title = decodeHtmlEntities(title),
      uploader = defaultPlatform,
      thumbnail = thumb?.let(::decodeHtmlEntities),
      durationSec = durationSec,
      hdVideoUrl = hdUrl,
      sdVideoUrl = sdUrl,
      audioUrl = extractedAudioUrl,
      qualityMap = qMap,
    )
  }

  internal fun parseIso8601DurationSec(iso: String): Long? {
    val m = Regex("""^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$""", RegexOption.IGNORE_CASE).find(iso.trim()) ?: return null
    val h = m.groupValues[1].toLongOrNull() ?: 0L
    val min = m.groupValues[2].toLongOrNull() ?: 0L
    val sec = m.groupValues[3].toDoubleOrNull()?.toLong() ?: 0L
    val total = h * 3600L + min * 60L + sec
    return total.takeIf { it > 0L }
  }

  internal fun parseHlsMasterQualities(masterUrl: String, playlistText: String): Map<Int, String> {
    val result = mutableMapOf<Int, String>()
    val lines = playlistText.lines().map { it.trim() }.filter { it.isNotEmpty() }
    var pendingHeight: Int? = null
    val baseUri = runCatching { URI(masterUrl) }.getOrNull()

    for (line in lines) {
      if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
        val resMatch = Regex("""RESOLUTION\s*=\s*(\d+)x(\d+)""", RegexOption.IGNORE_CASE).find(line)
        val nameMatch = Regex("""NAME\s*=\s*"(\d{3,4})p?"""", RegexOption.IGNORE_CASE).find(line)
        pendingHeight = if (resMatch != null) {
          val w = resMatch.groupValues[1].toIntOrNull() ?: 0
          val h = resMatch.groupValues[2].toIntOrNull() ?: 0
          if (w > 0 && h > 0) minOf(w, h) else h
        } else {
          nameMatch?.groupValues?.get(1)?.toIntOrNull()
        }
      } else if (!line.startsWith("#")) {
        val resolved = if (line.startsWith("http")) {
          line
        } else {
          baseUri?.resolve(line)?.toString() ?: line
        }
        val h = pendingHeight ?: guessHeightFromUrl(resolved) ?: 720
        if (h in 144..4320 && h !in result) {
          result[h] = resolved
        }
        pendingHeight = null
      }
    }
    return result
  }

  private fun resolveRelativeUrl(baseUrl: String, candidate: String): String? {
    val c = candidate.trim()
    if (c.isEmpty() || c.startsWith("blob:") || c.startsWith("data:") || c.startsWith("javascript:")) return null
    if (c.startsWith("http://") || c.startsWith("https://")) return c
    return runCatching {
      if (c.startsWith("//")) {
        val scheme = URI(baseUrl).scheme ?: "https"
        "$scheme:$c"
      } else {
        URI(baseUrl).resolve(c).toString()
      }
    }.getOrNull()
  }

  private fun isLikelyAudioUrl(url: String): Boolean {
    val clean = url.lowercase().substringBefore("?").substringBefore("#")
    return clean.endsWith(".mp3") || clean.endsWith(".m4a") || clean.endsWith(".flac") ||
      clean.endsWith(".wav") || clean.endsWith(".opus") || clean.endsWith(".ogg") || clean.endsWith(".aac")
  }

  private fun isLikelyVideoOrStreamUrl(url: String): Boolean {
    val u = url.lowercase()
    val clean = u.substringBefore('?').substringBefore('#')
    if (clean.endsWith(".jpg") || clean.endsWith(".jpeg") || clean.endsWith(".png") || clean.endsWith(".gif") || clean.endsWith(".webp") || clean.endsWith(".svg") || clean.endsWith(".css") || clean.endsWith(".js")) {
      return false
    }
    return ".mp4" in u || ".m3u8" in u || ".webm" in u || ".mov" in u || ".mkv" in u ||
      "video" in u || "stream" in u || "cdn" in u || "media" in u || "play" in u || "/dload/" in u
  }

  private fun guessHeightFromUrl(url: String): Int? {
    val m = Regex("""(?:^|[/_.-])(2160|1440|1080|720|480|360|240)p?(?:[/_?.&-]|$)""", RegexOption.IGNORE_CASE).find(url)
    return m?.groupValues?.get(1)?.toIntOrNull()
  }

  private fun findPageTitleTag(html: String): String? =
    Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
      .find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }

  // ================================================================ Helpers
  private fun resolveFinalUrl(url: String): String = runCatching {
    val req = Request.Builder().url(url).header("User-Agent", DESKTOP_UA).build()
    httpClient.newCall(req).execute().use { resp -> resp.request.url.toString() }
  }.getOrDefault(url)

  private fun fetchHtml(url: String, userAgent: String): String =
    fetchHtmlWithHeaders(url, userAgent, emptyMap())

  private fun fetchHtmlWithHeaders(
    url: String,
    userAgent: String,
    extraHeaders: Map<String, String>,
  ): String = fetchHtmlWithFinalUrl(url, userAgent, extraHeaders).second

  private fun fetchHtmlWithFinalUrl(
    url: String,
    userAgent: String,
    extraHeaders: Map<String, String>,
  ): Pair<String, String> {
    val isSubRequest = extraHeaders.keys.any {
      it.equals("Referer", ignoreCase = true) || it.equals("X-Requested-With", ignoreCase = true)
    }
    val builder = Request.Builder()
      .url(url)
      .header("User-Agent", userAgent)
      .header(
        "Accept",
        if (isSubRequest) "*/*"
        else "text/html,application/xhtml+xml,application/xml,application/json;q=0.9,image/avif,image/webp,*/*;q=0.8",
      )
      .header("Accept-Language", "en-US,en;q=0.9")
      .header("sec-ch-ua", """"Chromium";v="131", "Google Chrome";v="131", "Not_A Brand";v="24"""")
      .header("sec-ch-ua-mobile", if ("Mobile" in userAgent) "?1" else "?0")
      .header("sec-ch-ua-platform", if ("Android" in userAgent) """"Android"""" else """"Windows"""")
    val webCookies = WebViewExtractorEngine.safeGetWebViewCookies(url)
    if (webCookies.isNotBlank() && extraHeaders.keys.none { it.equals("Cookie", ignoreCase = true) }) {
      builder.header("Cookie", webCookies)
    }
    if (!isSubRequest) {
      builder
        .header("sec-fetch-site", "none")
        .header("sec-fetch-mode", "navigate")
        .header("sec-fetch-user", "?1")
        .header("sec-fetch-dest", "document")
        .header("upgrade-insecure-requests", "1")
    }
    for ((k, v) in extraHeaders) {
      builder.header(k, v)
    }
    httpClient.newCall(builder.build()).execute().use { resp ->
      if (resp.code >= 400) {
        throw IOException("HTTP ${resp.code} from ${resp.request.url.host}")
      }
      return resp.request.url.toString() to resp.body?.string().orEmpty()
    }
  }

  /**
   * Remuxes an MPEG-TS (`.ts`) HLS stream file into a standards-compliant ISO BMFF `.mp4` container
   * (`ftyp` + `moov` + `mdat`) using Android's zero-reencode `MediaExtractor` + `MediaMuxer`.
   */
  internal fun remuxTransportStreamToMp4(inputTs: File, outputMp4: File): Boolean {
    if (!inputTs.exists() || inputTs.length() < 188L) return false
    val firstByte = runCatching { FileInputStream(inputTs).use { it.read() } }.getOrDefault(-1)
    if (firstByte != 0x47) return false // Not MPEG-2 Transport Stream
    outputMp4.delete()
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    return try {
      extractor.setDataSource(inputTs.absolutePath)
      val trackCount = extractor.trackCount
      if (trackCount <= 0) return false
      val trackMap = HashMap<Int, Int>()
      muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
      for (i in 0 until trackCount) {
        val fmt = extractor.getTrackFormat(i)
        val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("video/") || mime.startsWith("audio/")) {
          val dstIdx = runCatching { muxer.addTrack(fmt) }.getOrDefault(-1)
          if (dstIdx >= 0) {
            extractor.selectTrack(i)
            trackMap[i] = dstIdx
          }
        }
      }
      if (trackMap.isEmpty()) return false
      muxer.start()
      val buf = ByteBuffer.allocate(512 * 1024)
      val info = MediaCodec.BufferInfo()
      val lastPtsByTrack = HashMap<Int, Long>()
      while (true) {
        buf.clear()
        val srcTrack = extractor.sampleTrackIndex
        if (srcTrack < 0) break
        val size = extractor.readSampleData(buf, 0)
        if (size < 0) break
        val dstTrack = trackMap[srcTrack]
        if (dstTrack != null && size > 0) {
          val rawPts = extractor.sampleTime.coerceAtLeast(0L)
          val prevPts = lastPtsByTrack[dstTrack] ?: -1L
          val safePts = if (rawPts <= prevPts) prevPts + 1L else rawPts
          lastPtsByTrack[dstTrack] = safePts
          info.offset = 0
          info.size = size
          info.presentationTimeUs = safePts
          info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            MediaCodec.BUFFER_FLAG_KEY_FRAME
          } else 0
          muxer.writeSampleData(dstTrack, buf, info)
        }
        extractor.advance()
      }
      muxer.stop()
      outputMp4.exists() && outputMp4.length() > 1024L && NewPipeEngine.isMp4Container(outputMp4)
    } catch (_: Throwable) {
      outputMp4.delete()
      false
    } finally {
      runCatching { extractor.release() }
      runCatching { muxer?.release() }
    }
  }

  internal fun findFirstJsonUrl(html: String, patterns: List<String>): String? {
    for (pat in patterns) {
      val m = Regex(pat, RegexOption.IGNORE_CASE).find(html)
      if (m != null) {
        val raw = m.groupValues[1]
        val clean = unescapeJsonUrl(raw)
        if (clean.startsWith("http") || clean.startsWith("//")) return clean
      }
    }
    return null
  }

  internal fun findMeta(html: String, prop: String): String? {
    val p1 = Regex("""<meta[^>]+(?:property|name)=["']$prop["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
    if (p1 != null) return p1.groupValues[1]
    val p2 = Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$prop["']""", RegexOption.IGNORE_CASE).find(html)
    return p2?.groupValues?.get(1)
  }

  internal fun unescapeJsonUrl(raw: String): String {
    var s = raw
      .replace("""\\u0025""", "%")
      .replace("""\u0025""", "%")
      .replace("""\\u0026""", "&")
      .replace("""\u0026""", "&")
      .replace("""\\u003C""", "<")
      .replace("""\u003C""", "<")
      .replace("""\\u003E""", ">")
      .replace("""\u003E""", ">")
      .replace("""\\u003D""", "=")
      .replace("""\u003D""", "=")
      .replace("""\\\/""", "/")
      .replace("""\/""", "/")
      .replace("&amp;", "&")
    s = Regex("""\\u([0-9a-fA-F]{4})""").replace(s) { mr ->
      mr.groupValues[1].toInt(16).toChar().toString()
    }
    return s.trim()
  }

  internal fun decodeHtmlEntities(s: String): String {
    var out = s.replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#039;", "'")
      .replace("&#x27;", "'")
      .replace("&apos;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&nbsp;", " ")
    out = Regex("""&#x([0-9a-fA-F]{1,6});""").replace(out) { m ->
      val cp = m.groupValues[1].toIntOrNull(16)
      if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
    }
    out = Regex("""&#([0-9]{1,7});""").replace(out) { m ->
      val cp = m.groupValues[1].toIntOrNull(10)
      if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
    }
    return out.trim()
  }

  private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.content

  private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

  private fun checkCanceled(processId: String) {
    if (processId in canceledIds) {
      throw kotlinx.coroutines.CancellationException("Canceled")
    }
  }

  private fun sleepWithCancelCheck(processId: String, delayMs: Long) {
    val step = 100L
    var waited = 0L
    while (waited < delayMs) {
      checkCanceled(processId)
      Thread.sleep(minOf(step, delayMs - waited))
      waited += step
    }
  }

  /**
   * Direct MP4/audio downloader with:
   * - Byte-level HTTP Range Pause/Resume (`Range: bytes=$existing-`)
   * - HTTP 200 vs 206 verification (resets file stream if server ignores Range so file is never corrupted)
   * - 5x Exponential Backoff retry on mid-stream network drops (slow 3G resilience)
   */
  internal fun downloadFileWithProgress(
    processId: String,
    streamUrl: String,
    refererUrl: String,
    dest: File,
    onProgress: (Float, Long, String) -> Unit,
    clientOverride: OkHttpClient = httpClient,
    requestCookies: String = "",
    requestUserAgent: String = DESKTOP_UA,
  ) {
    val refererHeader = runCatching {
      val uri = URI(refererUrl)
      if (uri.scheme != null && uri.host != null) refererUrl else "https://www.google.com/"
    }.getOrDefault("https://www.google.com/")

    val startTime = System.currentTimeMillis()
    var attempt = 0
    var expectedTotal = -1L

    while (true) {
      checkCanceled(processId)
      var downloaded = if (dest.exists()) dest.length() else 0L
      if (expectedTotal > 0 && downloaded >= expectedTotal) {
        return
      }
      var startOffset = downloaded

      try {
        val reqBuilder = Request.Builder()
          .url(streamUrl)
          .header("User-Agent", requestUserAgent.ifBlank { DESKTOP_UA })
          .header("Referer", refererHeader)
          .header("Accept", "*/*")

        if (requestCookies.isNotBlank()) {
          reqBuilder.header("Cookie", requestCookies)
        }
        if (downloaded > 0) {
          reqBuilder.header("Range", "bytes=$downloaded-")
        }

        clientOverride.newCall(reqBuilder.build()).execute().use { resp ->
          if (resp.code == 401 || resp.code == 403 || resp.code == 410) {
            throw ExpiredStreamException("HTTP ${resp.code}")
          }
          if (resp.code == 416) {
            // Range Not Satisfiable — file is already complete
            return
          }
          if (!resp.isSuccessful && resp.code != 206) {
            throw IOException("HTTP ${resp.code}")
          }

          val body = resp.body ?: throw IOException("Empty response body")
          val isPartial = resp.code == 206 && downloaded > 0
          if (!isPartial) {
            downloaded = 0L
            startOffset = 0L
          }

          val contentLen = body.contentLength()
          val total = if (contentLen > 0) {
            if (isPartial) downloaded + contentLen else contentLen
          } else {
            expectedTotal
          }
          if (total > 0) expectedTotal = total

          FileOutputStream(dest, isPartial).use { fos ->
            body.byteStream().use { ins ->
              val buf = ByteArray(64 * 1024)
              while (true) {
                checkCanceled(processId)
                val r = ins.read(buf)
                if (r == -1) break
                fos.write(buf, 0, r)
                downloaded += r

                val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000.0).coerceAtLeast(0.2)
                val sessionBytes = (downloaded - startOffset).coerceAtLeast(0L)
                val speedBps = sessionBytes / elapsedSec
                val pct = if (total > 0) ((downloaded.toDouble() / total.toDouble()) * 100.0).toFloat() else 50f
                val eta = if (total > downloaded && speedBps > 1) ((total - downloaded) / speedBps).toLong() else 0L
                onProgress(
                  pct.coerceIn(1f, 99f),
                  eta,
                  "%.1f MB • %.1f MB/s".format(downloaded / (1024.0 * 1024.0), speedBps / (1024.0 * 1024.0)),
                )
              }
            }
          }
        }
        if (expectedTotal <= 0 || downloaded >= expectedTotal) {
          break
        }
      } catch (e: ExpiredStreamException) {
        throw e
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: IOException) {
        attempt++
        if (attempt >= MAX_RETRIES) throw e
        sleepWithCancelCheck(processId, attempt * 600L)
      }
    }
  }

  private data class HlsSegmentSpec(
    val url: String,
    val initMapUrl: String?,
    val keyUrl: String?,
    val explicitIv: ByteArray?,
    val sequenceNumber: Long,
  )

  private fun parseHexIv16(hexStr: String): ByteArray? {
    val clean = hexStr.trim().removePrefix("0x").removePrefix("0X").padStart(32, '0').takeLast(32)
    if (clean.length != 32) return null
    val out = ByteArray(16)
    for (i in 0 until 16) {
      val byteVal = clean.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
      out[i] = byteVal.toByte()
    }
    return out
  }

  private fun sequenceToIv16(seq: Long): ByteArray {
    val iv = ByteArray(16)
    for (i in 0 until 8) {
      iv[15 - i] = ((seq ushr (i * 8)) and 0xFFL).toByte()
    }
    return iv
  }

  /**
   * Pure-Kotlin HLS (.m3u8) playlist & segment downloader with:
   * - Master playlist resolution auto-selection
   * - Fragmented MP4 (`#EXT-X-MAP:URI="..."`) initialization header prepending
   * - Standard RFC 8216 `#EXT-X-KEY:METHOD=AES-128` transport decryption
   * - Segment-index Pause/Resume (persisted in [segIndexFile])
   * - 5x per-segment Exponential Backoff retry for slow 3G connections
   */
  internal fun downloadHlsM3u8ToFile(
    processId: String,
    m3u8Url: String,
    refererUrl: String,
    dest: File,
    segIndexFile: File,
    onProgress: (Float, Long, String) -> Unit,
    clientOverride: OkHttpClient = httpClient,
    requestCookies: String = "",
    requestUserAgent: String = DESKTOP_UA,
  ) {
    val uaHeader = requestUserAgent.ifBlank { DESKTOP_UA }
    fun fetchTextWithClient(targetUrl: String): String {
      val reqBuilder = Request.Builder()
        .url(targetUrl)
        .header("User-Agent", uaHeader)
        .header("Referer", refererUrl)
        .header("Accept", "*/*")
      if (requestCookies.isNotBlank()) {
        reqBuilder.header("Cookie", requestCookies)
      }
      clientOverride.newCall(reqBuilder.build()).execute().use { resp ->
        if (resp.code == 401 || resp.code == 403 || resp.code == 410) {
          throw ExpiredStreamException("Playlist HTTP ${resp.code}")
        }
        if (!resp.isSuccessful) throw IOException("Playlist HTTP ${resp.code}")
        return resp.body?.string().orEmpty()
      }
    }

    fun fetchBytesWithRetry(targetUrl: String): ByteArray {
      var attempt = 0
      val buf = ByteArray(64 * 1024)
      val out = ByteArrayOutputStreamWithCap()
      while (true) {
        checkCanceled(processId)
        try {
          out.reset()
          val reqBuilder = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", uaHeader)
            .header("Referer", refererUrl)
            .header("Accept", "*/*")
          if (requestCookies.isNotBlank()) {
            reqBuilder.header("Cookie", requestCookies)
          }
          clientOverride.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403 || resp.code == 410) {
              throw ExpiredStreamException("Segment HTTP ${resp.code}")
            }
            if (!resp.isSuccessful) throw IOException("Segment HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Empty segment")
            body.byteStream().use { ins ->
              while (true) {
                checkCanceled(processId)
                val r = ins.read(buf)
                if (r == -1) break
                out.write(buf, 0, r)
              }
            }
          }
          return out.toByteArray()
        } catch (e: ExpiredStreamException) {
          throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: IOException) {
          attempt++
          if (attempt >= MAX_RETRIES) throw e
          sleepWithCancelCheck(processId, attempt * 600L)
        }
      }
    }

    val initialText = fetchTextWithClient(m3u8Url)
    val nonCommentInitial = initialText.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
    if (nonCommentInitial.isEmpty()) throw ExpiredStreamException("Empty HLS playlist")

    val (activePlaylistUrl, mediaPlaylistText) = if (initialText.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
      val variants = parseHlsMasterQualities(m3u8Url, initialText)
      val bestSubUrl = variants.entries.maxByOrNull { it.key }?.value
        ?: nonCommentInitial.lastOrNull()?.let { if (it.startsWith("http")) it else URI(m3u8Url).resolve(it).toString() }
        ?: throw IOException("No variant stream found in master HLS playlist")
      bestSubUrl to fetchTextWithClient(bestSubUrl)
    } else {
      val subM3u8 = nonCommentInitial.lastOrNull { ".m3u8" in it.lowercase() }
      if (subM3u8 != null) {
        val resolvedSub = if (subM3u8.startsWith("http")) subM3u8 else URI(m3u8Url).resolve(subM3u8).toString()
        resolvedSub to fetchTextWithClient(resolvedSub)
      } else {
        m3u8Url to initialText
      }
    }

    val baseUri = URI(activePlaylistUrl)
    var mediaSeq = 0L
    var currentMapUrl: String? = null
    var currentKeyUrl: String? = null
    var currentIv: ByteArray? = null
    val segments = mutableListOf<HlsSegmentSpec>()

    for (rawLine in mediaPlaylistText.lines()) {
      val line = rawLine.trim()
      if (line.isEmpty()) continue
      if (line.startsWith("#")) {
        when {
          line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true) -> {
            mediaSeq = line.substringAfter(':').trim().toLongOrNull() ?: 0L
          }
          line.startsWith("#EXT-X-MAP:", ignoreCase = true) -> {
            val uriAttr = Regex("""URI\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)
            if (!uriAttr.isNullOrBlank()) {
              currentMapUrl = if (uriAttr.startsWith("http")) uriAttr else baseUri.resolve(uriAttr).toString()
            }
          }
          line.startsWith("#EXT-X-KEY:", ignoreCase = true) -> {
            val method = Regex("""METHOD\s*=\s*([^,\s]+)""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.uppercase()
            if (method == "AES-128") {
              val uriAttr = Regex("""URI\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)
              currentKeyUrl = uriAttr?.let { if (it.startsWith("http")) it else baseUri.resolve(it).toString() }
              val ivAttr = Regex("""IV\s*=\s*(0x[0-9a-fA-F]+)""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)
              currentIv = ivAttr?.let(::parseHexIv16)
            } else if (method == "NONE") {
              currentKeyUrl = null
              currentIv = null
            }
          }
        }
      } else {
        val segUrl = if (line.startsWith("http")) line else baseUri.resolve(line).toString()
        val seqNum = mediaSeq + segments.size
        segments.add(
          HlsSegmentSpec(
            url = segUrl,
            initMapUrl = currentMapUrl,
            keyUrl = currentKeyUrl,
            explicitIv = currentIv,
            sequenceNumber = seqNum,
          )
        )
      }
    }

    if (segments.isEmpty()) throw IOException("No segments found in HLS playlist")

    var completedSegs = if (dest.exists() && segIndexFile.exists()) {
      runCatching { segIndexFile.readText().trim().toInt() }.getOrDefault(0)
    } else {
      0
    }
    if (completedSegs <= 0 || completedSegs >= segments.size) {
      completedSegs = 0
      dest.delete()
      segIndexFile.delete()
    }

    val keyCache = HashMap<String, ByteArray>()
    var writtenInitMapUrl: String? = if (completedSegs > 0) segments[completedSegs - 1].initMapUrl else null
    val startTime = System.currentTimeMillis()
    var downloadedBytes = if (dest.exists()) dest.length() else 0L
    val startOffset = downloadedBytes

    FileOutputStream(dest, completedSegs > 0).use { fos ->
      for (idx in completedSegs until segments.size) {
        checkCanceled(processId)
        val seg = segments[idx]

        // Prepend fMP4 initialization header (#EXT-X-MAP) when starting or switching init map
        if (seg.initMapUrl != null && seg.initMapUrl != writtenInitMapUrl) {
          val initBytes = fetchBytesWithRetry(seg.initMapUrl)
          fos.write(initBytes)
          downloadedBytes += initBytes.size
          writtenInitMapUrl = seg.initMapUrl
        }

        val rawSegBytes = fetchBytesWithRetry(seg.url)
        val finalSegBytes = if (seg.keyUrl != null) {
          val keyBytes = keyCache.getOrPut(seg.keyUrl) { fetchBytesWithRetry(seg.keyUrl) }
          if (keyBytes.size == 16) {
            val iv = seg.explicitIv ?: sequenceToIv16(seg.sequenceNumber)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv))
            cipher.doFinal(rawSegBytes)
          } else {
            rawSegBytes
          }
        } else {
          rawSegBytes
        }

        fos.write(finalSegBytes)
        fos.flush()
        downloadedBytes += finalSegBytes.size
        runCatching { segIndexFile.writeText((idx + 1).toString()) }

        val doneCount = idx + 1
        val totalSegs = segments.size
        val pct = (doneCount.toFloat() / totalSegs.toFloat()) * 98f
        val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000.0).coerceAtLeast(0.2)
        val sessionBytes = (downloadedBytes - startOffset).coerceAtLeast(0L)
        val speedBps = sessionBytes / elapsedSec
        val doneThisSession = (doneCount - completedSegs).coerceAtLeast(1)
        val segsPerSec = doneThisSession / elapsedSec
        val eta = if (segsPerSec > 0.05) ((totalSegs - doneCount) / segsPerSec).toLong() else 0L

        onProgress(
          pct.coerceIn(1f, 99f),
          eta,
          "%.1f MB • %.1f MB/s • Seg %d/%d".format(
            downloadedBytes / (1024.0 * 1024.0),
            speedBps / (1024.0 * 1024.0),
            doneCount,
            totalSegs,
          ),
        )
      }
    }
  }

  private class ByteArrayOutputStreamWithCap : java.io.ByteArrayOutputStream(256 * 1024)

  internal fun sanitizeFileName(name: String): String =
    name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
      .replace(Regex("\\s+"), " ")
      .trim()
      .ifBlank { "social_video" }
}

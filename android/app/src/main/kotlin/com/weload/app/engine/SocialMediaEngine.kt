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
import java.net.Inet6Address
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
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
 * - Pornhub (pornhub.com / pornhub.org / pornhubpremium.com — 1080p, 720p, 480p, 240p MP4 & HLS)
 * - Facebook (Video, Watch, Reels, Share)
 * - Instagram (Reels, Post, IGTV, Share)
 * - Threads (threads.net / threads.com)
 * - LinkedIn (linkedin.com / lnkd.in posts & native videos)
 * - X / Twitter (x.com / twitter.com / t.co status videos & GIFs)
 * - TikTok (tiktok.com / vm.tiktok.com / vt.tiktok.com HD watermark-free)
 * - Reddit, Pinterest & generic OpenGraph/Schema.org video pages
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
    val cookies: String = "",
    val userAgent: String = DESKTOP_UA,
    val timestampMs: Long = System.currentTimeMillis(),
  )

  private class ExpiredStreamException(message: String) : IOException(message)

  private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

  private fun cookieDomainKey(host: String): String {
    val h = host.lowercase().removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
    val parts = h.split('.')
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
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
  private const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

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
      "audiomack.com" in u || "mixcloud.com" in u || "open.spotify.com" in u ||
      clean.endsWith(".mp3") || clean.endsWith(".m4a") || clean.endsWith(".flac") ||
      clean.endsWith(".wav") || clean.endsWith(".opus") || clean.endsWith(".ogg") || clean.endsWith(".aac")
  }

  fun fetchInfo(rawUrl: String): MediaInfo {
    val cleanUrl = rawUrl.trim()
    val u = cleanUrl.lowercase()

    // Check multi-track playlists/albums on Bandcamp (/album/) or SoundCloud (/sets/)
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

    val ext = if (options.type == MediaType.AUDIO) options.audioFormat.ext else "mp4"
    val desiredTitle = options.customTitle?.trim()?.takeIf { it.isNotEmpty() }
      ?: extracted?.title
      ?: WebViewExtractorEngine.inferSiteName(rawUrl) + "_" + WebViewExtractorEngine.parseViewKey(rawUrl)
    val safeTitle = sanitizeFileName(desiredTitle).take(90)
    val fileName = "$safeTitle.$ext"
    val mimeType = if (options.type == MediaType.AUDIO) {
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
    if (options.type == MediaType.VIDEO && !NewPipeEngine.isMp4Container(rawDownloadTarget)) {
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
    }

    val savedFiles = mutableListOf<File>()
    if (options.type == MediaType.AUDIO && options.embedCoverArt) {
      onProgress(97f, 0, "Adding Music Cover & metadata…")
      val thumbUrl = options.thumbnailUrl ?: extracted?.thumbnail
      val coverPair = thumbUrl?.let { NewPipeEngine.fetchCoverArtBytes(it, null) }
      val artist = options.artistName ?: extracted?.uploader
      val album = options.albumName
      if (options.audioFormat == AudioFormat.MP3) {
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

    val finalFile = NewPipeEngine.publishToPublicDir(tempFile, outDir, fileName, mimeType)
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

  private fun seedCookiesInJar(pageUrl: String, pairs: Map<String, String>) {
    val httpUrl = pageUrl.toHttpUrlOrNull() ?: return
    val domain = cookieDomainKey(httpUrl.host)
    val cookies = pairs.mapNotNull { (k, v) ->
      Cookie.Builder()
        .name(k)
        .value(v)
        .domain(domain)
        .path("/")
        .build()
    }
    httpClient.cookieJar.saveFromResponse(httpUrl, cookies)
  }

  private fun getCookieValue(pageUrl: String, cookieName: String): String? {
    val httpUrl = pageUrl.toHttpUrlOrNull() ?: return null
    return httpClient.cookieJar.loadForRequest(httpUrl).firstOrNull { it.name == cookieName }?.value
  }

  private val pornhubFamilyHostRegex = Regex(
    """(?:^|[./])(pornhub\w*|redtube|youporn|tube8|thumbzilla)\.""",
    RegexOption.IGNORE_CASE,
  )
  private val xvideosOrXnxxHostRegex = Regex("""(?:^|[./])(xvideos\d*|xv-ru|xnxx\d*)\.""", RegexOption.IGNORE_CASE)
  private val xhamsterHostRegex = Regex(
    """(?:^|[./])(xhamster\d*|xhwebsite|xhopen|xhaccess|xhtotal|xhspot|xhbranch|xhchannel|xhfeed)\.""",
    RegexOption.IGNORE_CASE,
  )

  private fun isWebViewPreferredAdultOrVideoSite(lowerUrl: String): Boolean {
    return pornhubFamilyHostRegex.containsMatchIn(lowerUrl) ||
      xvideosOrXnxxHostRegex.containsMatchIn(lowerUrl) ||
      xhamsterHostRegex.containsMatchIn(lowerUrl) ||
      "spankbang." in lowerUrl ||
      "eporner." in lowerUrl ||
      "beeg." in lowerUrl ||
      "motherless." in lowerUrl ||
      "txxx." in lowerUrl ||
      "hqporner." in lowerUrl ||
      "porntrex." in lowerUrl ||
      "xnxx." in lowerUrl
  }

  private fun extract(rawUrl: String): ExtractedSocialMedia {
    val cleanUrl = rawUrl.trim()
    val u = cleanUrl.lowercase()

    // 1. Primary PHDownloader Headless Chromium WebView + JS Probe + Stream Sniffer on Android
    val ctx = appContext
    if (ctx != null && !isAudioPlatformOrFileUrl(cleanUrl) && isWebViewPreferredAdultOrVideoSite(u)) {
      val webExtracted = WebViewExtractorEngine.extractVideoInfoBlocking(ctx, cleanUrl)
      if (webExtracted != null && webExtracted.variants.isNotEmpty()) {
        return fromWebViewVideo(webExtracted)
      }
    }

    try {
      val httpExtracted = when {
        pornhubFamilyHostRegex.containsMatchIn(u) ->
          extractPornhub(cleanUrl)
        xvideosOrXnxxHostRegex.containsMatchIn(u) ->
          extractXvideosOrXnxx(cleanUrl)
        xhamsterHostRegex.containsMatchIn(u) ->
          extractXHamster(cleanUrl)
        "spankbang." in u ->
          extractSpankBang(cleanUrl)
        "eporner." in u ->
          extractEporner(cleanUrl)
        "beeg." in u ->
          extractBeeg(cleanUrl)
        "motherless." in u ->
          extractMotherless(cleanUrl)
        "facebook.com" in u || "fb.watch" in u || "fb.gg" in u || "fb.com" in u ->
          runCatching { extractFacebook(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "Facebook") }
        "instagram.com" in u || "instagr.am" in u ->
          extractInstagram(cleanUrl)
        "threads.net" in u || "threads.com" in u ->
          runCatching { extractThreads(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "Threads") }
        "linkedin.com" in u || "lnkd.in" in u ->
          runCatching { extractLinkedIn(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "LinkedIn") }
        "x.com" in u || "twitter.com" in u || "t.co/" in u ->
          runCatching { extractTwitterX(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "X (Twitter)") }
        "tiktok.com" in u -> extractTikTok(cleanUrl)
        "reddit.com" in u || "redd.it" in u -> extractReddit(cleanUrl)
        "pinterest.com" in u || "pin.it" in u ->
          runCatching { extractPinterest(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "Pinterest") }
        "soundcloud.com" in u || "on.soundcloud.com" in u ->
          runCatching { extractSoundCloud(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "SoundCloud") }
        "bandcamp.com" in u ->
          runCatching { extractBandcamp(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "Bandcamp") }
        "open.spotify.com" in u ->
          runCatching { extractSpotify(cleanUrl) }.getOrElse { extractGenericHtml(cleanUrl, "Spotify") }
        else -> extractGenericHtml(cleanUrl, hostDisplayName(cleanUrl))
      }
      return httpExtracted
    } catch (httpErr: Throwable) {
      // 2. Universal WebView Fallback for ANY video webpage when plain HTTP fails (e.g. Cloudflare/JS player/SPA)
      if (ctx != null && !isAudioPlatformOrFileUrl(cleanUrl)) {
        val webFallback = WebViewExtractorEngine.extractVideoInfoBlocking(ctx, cleanUrl)
        if (webFallback != null && webFallback.variants.isNotEmpty()) {
          return fromWebViewVideo(webFallback)
        }
      }
      when (httpErr) {
        is SocketTimeoutException -> throw IOException(
          "Connection timed out (${hostDisplayName(cleanUrl)}) — এই সাইটটি আপনার ISP নেটওয়ার্কে ব্লক থাকতে পারে অথবা বিল্ট-ইন Browser ট্যাবে ওপেন করে Fetch & Download চাপুন।",
          httpErr,
        )
        is ConnectException -> throw IOException(
          "Connection blocked (${hostDisplayName(cleanUrl)}) — এই সাইটটি আপনার ISP নেটওয়ার্কে ব্লক করা আছে অথবা বিল্ট-ইন Browser ট্যাবে চেষ্টা করুন।",
          httpErr,
        )
        is UnknownHostException -> throw IOException(
          "DNS blocked or offline (${hostDisplayName(cleanUrl)}) — ইন্টারনেট বা সিস্টেম VPN (যেমন 1.1.1.1) চালু করে আবার চেষ্টা করুন।",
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

  // ================================================================ Pornhub / RedTube / YouPorn / Tube8 / Thumbzilla
  private fun extractPornhub(rawUrl: String): ExtractedSocialMedia {
    val viewKeyMatch = Regex("""(?:viewkey=|/embed/)([a-zA-Z0-9]+)""").find(rawUrl)
    val initialUrl = when {
      "/embed/" in rawUrl && "pornhub" in rawUrl.lowercase() && viewKeyMatch != null ->
        "https://www.pornhub.com/view_video.php?viewkey=${viewKeyMatch.groupValues[1]}"
      "://m." in rawUrl.lowercase() ->
        rawUrl.replaceFirst(Regex("://m\\.", RegexOption.IGNORE_CASE), "://www.")
      else -> rawUrl
    }

    val ageCookies = mapOf(
      "age_verified" to "1",
      "accessAgeDisclaimerPH" to "1",
      "accessAgeDisclaimerUK" to "1",
      "platform" to "pc",
    )
    seedCookiesInJar(initialUrl, ageCookies)

    val (finalPageUrl, html) = fetchHtmlWithFinalUrl(
      initialUrl,
      userAgent = DESKTOP_UA,
      extraHeaders = emptyMap(),
    )
    seedCookiesInJar(finalPageUrl, ageCookies)
    val pageHost = runCatching { URI(finalPageUrl).host?.lowercase().orEmpty() }.getOrDefault("")

    return runCatching {
      parsePornhubHtml(finalPageUrl, html) { mediaEndpointUrl ->
        val resolvedEndpoint = if (mediaEndpointUrl.startsWith("http")) {
          mediaEndpointUrl
        } else {
          URI(finalPageUrl).resolve(mediaEndpointUrl).toString()
        }
        val endpointHost = runCatching { URI(resolvedEndpoint).host?.lowercase().orEmpty() }.getOrDefault("")
        val headers = mutableMapOf("Referer" to finalPageUrl)
        // Only attach X-Requested-With on same-site AJAX JSON endpoints (/media/mp4, get_media), NEVER on external CDN .m3u8 URLs
        if (endpointHost == pageHost || "/media/" in resolvedEndpoint || "get_media" in resolvedEndpoint) {
          headers["X-Requested-With"] = "XMLHttpRequest"
          headers["Accept"] = "application/json, text/javascript, */*; q=0.01"
        }
        fetchHtmlWithHeaders(
          resolvedEndpoint,
          userAgent = DESKTOP_UA,
          extraHeaders = headers,
        )
      }
    }.getOrElse {
      parseUniversalWebHtml(
        pageUrl = finalPageUrl,
        html = html,
        defaultPlatform = hostDisplayName(finalPageUrl),
        fetchSubPage = { subUrl ->
          runCatching {
            fetchHtmlWithHeaders(subUrl, userAgent = DESKTOP_UA, extraHeaders = mapOf("Referer" to finalPageUrl))
          }.getOrNull()
        },
      )
    }
  }

  // ================================================================ XVideos & XNXX
  private fun extractXvideosOrXnxx(rawUrl: String): ExtractedSocialMedia {
    val html = fetchHtmlWithHeaders(
      rawUrl,
      userAgent = DESKTOP_UA,
      extraHeaders = emptyMap(),
    )
    return parseXvideosOrXnxxHtml(rawUrl, html) { hlsMasterUrl ->
      runCatching {
        fetchHtmlWithHeaders(hlsMasterUrl, userAgent = DESKTOP_UA, extraHeaders = mapOf("Referer" to rawUrl))
      }.getOrNull()
    }
  }

  internal fun parseXvideosOrXnxxHtml(
    pageUrl: String,
    html: String,
    fetchHlsMaster: (String) -> String? = { null },
  ): ExtractedSocialMedia {
    val highMp4 = Regex("""setVideoUrlHigh\(\s*['"]([^'"]+)['"]\s*\)""").find(html)?.groupValues?.get(1)?.let(::unescapeJsonUrl)
    val lowMp4 = Regex("""setVideoUrlLow\(\s*['"]([^'"]+)['"]\s*\)""").find(html)?.groupValues?.get(1)?.let(::unescapeJsonUrl)
    val hlsUrl = Regex("""setVideoHLS\(\s*['"]([^'"]+)['"]\s*\)""").find(html)?.groupValues?.get(1)?.let(::unescapeJsonUrl)
    val titleRaw = Regex("""setVideoTitle\(\s*['"]([^'"]+)['"]\s*\)""").find(html)?.groupValues?.get(1)
      ?: findMeta(html, "og:title")
      ?: hostDisplayName(pageUrl)
    val thumbRaw = Regex("""setThumbUrl169\(\s*['"]([^'"]+)['"]\s*\)""").find(html)?.groupValues?.get(1)
      ?: Regex("""setThumbUrl\(\s*['"]([^'"]+)['"]\s*\)""").find(html)?.groupValues?.get(1)
      ?: findMeta(html, "og:image")
    val durationSec = findMeta(html, "og:duration")?.toLongOrNull()

    val qMap = mutableMapOf<Int, String>()
    if (!hlsUrl.isNullOrBlank() && hlsUrl.startsWith("http")) {
      val masterText = fetchHlsMaster(hlsUrl)
      if (!masterText.isNullOrBlank()) {
        qMap.putAll(parseHlsMasterQualities(hlsUrl, masterText))
      }
      if (qMap.isEmpty()) {
        qMap[1080] = hlsUrl
      }
    }
    if (!highMp4.isNullOrBlank() && highMp4.startsWith("http")) {
      qMap[720] = highMp4
      if (1080 !in qMap) qMap[1080] = highMp4
    }
    if (!lowMp4.isNullOrBlank() && lowMp4.startsWith("http")) {
      qMap[360] = lowMp4
    }

    if (qMap.isEmpty()) {
      return parseUniversalWebHtml(pageUrl, html, hostDisplayName(pageUrl), fetchSubPage = fetchHlsMaster)
    }

    val sorted = qMap.keys.sortedDescending()
    val hd = highMp4 ?: qMap[sorted.first()]
    val sd = lowMp4 ?: qMap[sorted.last()]

    return ExtractedSocialMedia(
      url = pageUrl,
      title = decodeHtmlEntities(titleRaw),
      uploader = hostDisplayName(pageUrl),
      thumbnail = thumbRaw?.let(::unescapeJsonUrl),
      durationSec = durationSec,
      hdVideoUrl = hd,
      sdVideoUrl = sd,
      audioUrl = null,
      qualityMap = qMap,
    )
  }

  // ================================================================ xHamster (MP4 + HLS Master)
  private fun extractXHamster(rawUrl: String): ExtractedSocialMedia {
    seedCookiesInJar(rawUrl, mapOf("age_verified" to "1"))
    val html = fetchHtmlWithHeaders(
      rawUrl,
      userAgent = DESKTOP_UA,
      extraHeaders = emptyMap(),
    )
    return parseXHamsterHtml(rawUrl, html) { subUrl ->
      runCatching {
        fetchHtmlWithHeaders(subUrl, userAgent = DESKTOP_UA, extraHeaders = mapOf("Referer" to rawUrl))
      }.getOrNull()
    }
  }

  internal fun parseXHamsterHtml(
    pageUrl: String,
    html: String,
    fetchSubPage: (String) -> String? = { null },
  ): ExtractedSocialMedia {
    val qMap = mutableMapOf<Int, String>()

    // 1. Extract direct MP4 quality keys like "1080p":"https://...", "720p":"https://..."
    val qMatches = Regex(""""(\d{3,4})p"\s*:\s*"(https?:[^"]+\.mp4[^"]*)"""").findAll(html)
    for (m in qMatches) {
      val h = m.groupValues[1].toIntOrNull() ?: continue
      val u = unescapeJsonUrl(m.groupValues[2])
      if (h in 144..4320 && u.startsWith("http")) {
        qMap[h] = u
      }
    }

    // 2. Check {"quality":"720p","url":"https://..."} or {"url":"https://...","quality":"1080p"}
    val objMatches1 = Regex(""""quality"\s*:\s*"(\d{3,4})p?"[^}]*"url"\s*:\s*"(https?:[^"]+)"""").findAll(html)
    for (m in objMatches1) {
      val h = m.groupValues[1].toIntOrNull() ?: continue
      val u = unescapeJsonUrl(m.groupValues[2])
      if (h in 144..4320 && u.startsWith("http") && h !in qMap) qMap[h] = u
    }
    val objMatches2 = Regex(""""url"\s*:\s*"(https?:[^"]+)"[^}]*"quality"\s*:\s*"(\d{3,4})p?"""").findAll(html)
    for (m in objMatches2) {
      val u = unescapeJsonUrl(m.groupValues[1])
      val h = m.groupValues[2].toIntOrNull() ?: continue
      if (h in 144..4320 && u.startsWith("http") && h !in qMap) qMap[h] = u
    }

    // 3. Modern xHamster HLS master playlists inside xplayerSettings / window.initials (unescape \/ first & prioritize H.264 over AV1!)
    val slashCleanHtml = html.replace("""\/""", "/")
    val hlsCandidates = mutableListOf<String>()
    for (m in Regex(""""h264"\s*:\s*\{[^}]*"url"\s*:\s*"([^"]+\.m3u8[^"]*)"""").findAll(slashCleanHtml)) {
      resolveRelativeUrl(pageUrl, unescapeJsonUrl(m.groupValues[1]))?.let(hlsCandidates::add)
    }
    for (m in Regex(""""hls"\s*:\s*\{[^{}]*"url"\s*:\s*"([^"]+\.m3u8[^"]*)"""").findAll(slashCleanHtml)) {
      resolveRelativeUrl(pageUrl, unescapeJsonUrl(m.groupValues[1]))?.let(hlsCandidates::add)
    }
    for (m in Regex("""https?://[^\s"'<>\\]+\.m3u8(?:\?[^\s"'<>\\]*)?""").findAll(slashCleanHtml)) {
      val u = unescapeJsonUrl(m.value)
      if ("preview" !in u.lowercase() && "thumb" !in u.lowercase()) hlsCandidates.add(u)
    }
    // Prioritize H.264 HLS streams over H.265 / AV1 so older Android devices without AV1 hardware decode play smoothly
    val orderedHls = hlsCandidates.distinct().sortedBy { candidate ->
      val low = candidate.lowercase()
      when {
        "h264" in low -> 0
        "av1" in low -> 2
        else -> 1
      }
    }
    for (hlsMaster in orderedHls) {
      val masterText = fetchSubPage(hlsMaster)
      if (!masterText.isNullOrBlank()) {
        for ((vh, vu) in parseHlsMasterQualities(hlsMaster, masterText)) {
          if (vh !in qMap) qMap[vh] = vu
        }
      } else if (qMap.isEmpty()) {
        qMap[1080] = hlsMaster
      }
      if (qMap.size >= 2) break
    }

    if (qMap.isEmpty()) {
      return parseUniversalWebHtml(pageUrl, html, "xHamster", fetchSubPage = fetchSubPage)
    }

    val sorted = qMap.keys.sortedDescending()
    val hd = qMap[sorted.first()]
    val sd = qMap[sorted.firstOrNull { it <= 720 } ?: sorted.last()]
    val title = findMeta(html, "og:title") ?: findPageTitleTag(html) ?: "xHamster Video"
    val thumb = findMeta(html, "og:image")

    return ExtractedSocialMedia(
      url = pageUrl,
      title = decodeHtmlEntities(title),
      uploader = "xHamster",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = hd,
      sdVideoUrl = sd,
      audioUrl = null,
      qualityMap = qMap,
    )
  }

  // ================================================================ SpankBang (MP4 + HLS)
  private fun extractSpankBang(rawUrl: String): ExtractedSocialMedia {
    val html = fetchHtmlWithHeaders(
      rawUrl,
      userAgent = DESKTOP_UA,
      extraHeaders = emptyMap(),
    )
    return parseSpankBangHtml(rawUrl, html) { subUrl ->
      runCatching {
        fetchHtmlWithHeaders(subUrl, userAgent = DESKTOP_UA, extraHeaders = mapOf("Referer" to rawUrl))
      }.getOrNull()
    }
  }

  internal fun parseSpankBangHtml(
    pageUrl: String,
    html: String,
    fetchSubPage: (String) -> String? = { null },
  ): ExtractedSocialMedia {
    val qMap = mutableMapOf<Int, String>()
    val qualities = listOf(
      "4k" to 2160,
      "2160p" to 2160,
      "1080p" to 1080,
      "720p" to 720,
      "480p" to 480,
      "320p" to 320,
      "240p" to 240,
      "m3u8_4k" to 2160,
      "m3u8_2160p" to 2160,
      "m3u8_1080p" to 1080,
      "m3u8_720p" to 720,
      "m3u8_480p" to 480,
      "m3u8_240p" to 240,
    )
    for ((key, height) in qualities) {
      if (height in qMap) continue
      val m = Regex("""['"]$key['"]\s*:\s*\[\s*['"](https?:[^'"]+)['"]""", RegexOption.IGNORE_CASE).find(html)
      if (m != null) {
        val u = unescapeJsonUrl(m.groupValues[1])
        if (u.startsWith("http")) qMap[height] = u
      }
    }
    val m3u8Match = Regex("""['"]m3u8['"]\s*:\s*\[\s*['"](https?:[^'"]+)['"]""", RegexOption.IGNORE_CASE).find(html)
    if (m3u8Match != null) {
      val masterUrl = unescapeJsonUrl(m3u8Match.groupValues[1])
      if (masterUrl.startsWith("http")) {
        val masterText = fetchSubPage(masterUrl)
        if (!masterText.isNullOrBlank()) {
          for ((vh, vu) in parseHlsMasterQualities(masterUrl, masterText)) {
            if (vh !in qMap) qMap[vh] = vu
          }
        } else if (qMap.isEmpty()) {
          qMap[1080] = masterUrl
        }
      }
    }

    if (qMap.isEmpty()) {
      return parseUniversalWebHtml(pageUrl, html, "SpankBang", fetchSubPage = fetchSubPage)
    }

    val sorted = qMap.keys.sortedDescending()
    val hd = qMap[sorted.first()]
    val sd = qMap[sorted.firstOrNull { it <= 720 } ?: sorted.last()]
    val title = findMeta(html, "og:title") ?: findPageTitleTag(html) ?: "SpankBang Video"
    val thumb = findMeta(html, "og:image")

    return ExtractedSocialMedia(
      url = pageUrl,
      title = decodeHtmlEntities(title),
      uploader = "SpankBang",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = hd,
      sdVideoUrl = sd,
      audioUrl = null,
      qualityMap = qMap,
    )
  }

  // ================================================================ Eporner (4K–240p XHR + Direct MP4)
  internal fun epornerHashToBase36(hexHash: String): String? {
    val clean = hexHash.trim()
    if (clean.length < 32 || !clean.take(32).all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
    return buildString {
      for (offset in 0 until 32 step 8) {
        val part = clean.substring(offset, offset + 8).toLongOrNull(16) ?: return null
        append(part.toString(36))
      }
    }
  }

  private fun extractEporner(rawUrl: String): ExtractedSocialMedia {
    val html = fetchHtmlWithHeaders(rawUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
    val host = runCatching { URI(rawUrl).host ?: "www.eporner.com" }.getOrDefault("www.eporner.com")
    return parseEpornerHtml(rawUrl, html) { vid, b36Hash ->
      val xhrUrl = "https://$host/xhr/video/$vid?hash=$b36Hash&domain=$host&fallback=false&embed=false&supportedFormats=mp4,dash"
      runCatching {
        fetchHtmlWithHeaders(
          xhrUrl,
          userAgent = DESKTOP_UA,
          extraHeaders = mapOf("Referer" to rawUrl, "X-Requested-With" to "XMLHttpRequest"),
        )
      }.getOrNull()
    }
  }

  internal fun parseEpornerHtml(
    pageUrl: String,
    html: String,
    fetchXhrJson: (vid: String, base36Hash: String) -> String? = { _, _ -> null },
  ): ExtractedSocialMedia {
    val qMap = mutableMapOf<Int, String>()

    val vid = Regex("""EP\.video\.player\.vid\s*=\s*['"]([A-Za-z0-9]+)['"]""").find(html)?.groupValues?.get(1)
      ?: Regex("""\bvid\s*[:=]\s*['"]([A-Za-z0-9]{6,20})['"]""").find(html)?.groupValues?.get(1)
      ?: Regex("""/(?:video-|hd-porn/)([A-Za-z0-9]+)""").find(pageUrl)?.groupValues?.get(1)
    val hexHash = Regex("""EP\.video\.player\.hash\s*=\s*['"]([0-9a-fA-F]{32})['"]""").find(html)?.groupValues?.get(1)
      ?: Regex("""\bhash\s*[:=]\s*['"]([0-9a-fA-F]{32})['"]""").find(html)?.groupValues?.get(1)

    if (!vid.isNullOrBlank() && !hexHash.isNullOrBlank()) {
      val b36 = epornerHashToBase36(hexHash)
      if (b36 != null) {
        val xhrText = fetchXhrJson(vid, b36)
        if (!xhrText.isNullOrBlank()) {
          runCatching {
            val root = json.parseToJsonElement(xhrText).jsonObject
            val sources = root["sources"] as? JsonObject
            val mp4Obj = sources?.get("mp4") as? JsonObject
            if (mp4Obj != null) {
              for ((label, elem) in mp4Obj) {
                val src = (elem as? JsonObject)?.str("src")?.let(::unescapeJsonUrl) ?: continue
                val h = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE).find(label)?.groupValues?.get(1)?.toIntOrNull()
                  ?: guessHeightFromUrl(src)
                  ?: 720
                if (src.startsWith("http") && h in 144..4320) qMap[h] = src
              }
            }
            if (qMap.isEmpty()) {
              val hlsObj = sources?.get("hls") as? JsonObject
              val autoHls = (hlsObj?.get("auto") as? JsonObject)?.str("src")?.let(::unescapeJsonUrl)
              if (!autoHls.isNullOrBlank() && autoHls.startsWith("http")) qMap[1080] = autoHls
            }
          }
        }
      }
    }

    // Also scan /dload/ direct MP4 download links present in HTML
    for (m in Regex("""href\s*=\s*["']([^"']*/dload/[^"']+)["']""", RegexOption.IGNORE_CASE).findAll(html)) {
      val resolved = resolveRelativeUrl(pageUrl, unescapeJsonUrl(m.groupValues[1])) ?: continue
      val h = guessHeightFromUrl(resolved) ?: 720
      if (h !in qMap) qMap[h] = resolved
    }

    if (qMap.isEmpty()) {
      return parseUniversalWebHtml(pageUrl, html, "Eporner")
    }

    val sorted = qMap.keys.sortedDescending()
    val hd = qMap[sorted.first()]
    val sd = qMap[sorted.firstOrNull { it <= 720 } ?: sorted.last()]
    val title = (findMeta(html, "og:title") ?: findPageTitleTag(html) ?: "Eporner Video")
      .let(::decodeHtmlEntities)
      .removeSuffix(" - EPORNER")
      .trim()
    val thumb = findMeta(html, "og:image")?.let(::decodeHtmlEntities)

    return ExtractedSocialMedia(
      url = pageUrl,
      title = title,
      uploader = "Eporner",
      thumbnail = thumb,
      hdVideoUrl = hd,
      sdVideoUrl = sd,
      audioUrl = null,
      qualityMap = qMap,
    )
  }

  // ================================================================ Beeg (CDN MP4 / HLS Facts)
  private fun extractBeeg(rawUrl: String): ExtractedSocialMedia {
    val html = fetchHtmlWithHeaders(rawUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
    return parseBeegHtml(rawUrl, html) { apiUrl ->
      runCatching {
        fetchHtmlWithHeaders(apiUrl, userAgent = DESKTOP_UA, extraHeaders = mapOf("Referer" to rawUrl))
      }.getOrNull()
    }
  }

  internal fun parseBeegHtml(
    pageUrl: String,
    html: String,
    fetchApiJson: (String) -> String? = { null },
  ): ExtractedSocialMedia {
    val qMap = mutableMapOf<Int, String>()
    var title: String? = null

    fun scanBeegPayload(payload: String) {
      val heightKeys = listOf(2160, 1440, 1080, 720, 480, 360, 240)
      for (h in heightKeys) {
        val m = Regex(""""(?:fl_cdn_$h|$h)"\s*:\s*"([^"]+)"""").find(payload) ?: continue
        val rawPath = unescapeJsonUrl(m.groupValues[1]).trimStart('/')
        val fullUrl = if (rawPath.startsWith("http")) rawPath else "https://video.beeg.com/$rawPath"
        if (h !in qMap) qMap[h] = fullUrl
      }
      val multi = Regex(""""fl_cdn_multi"\s*:\s*"([^"]+)"""").find(payload)?.groupValues?.get(1)
      if (qMap.isEmpty() && !multi.isNullOrBlank()) {
        val rawPath = unescapeJsonUrl(multi).trimStart('/')
        qMap[1080] = if (rawPath.startsWith("http")) rawPath else "https://video.beeg.com/$rawPath"
      }
      if (title == null) {
        title = Regex(""""sf_name"\s*:\s*"([^"]+)"""").find(payload)?.groupValues?.get(1)?.let(::unescapeJsonUrl)
      }
    }

    scanBeegPayload(html)
    if (qMap.isEmpty()) {
      val videoId = Regex("""beeg\.com/-?0*(\d+)""", RegexOption.IGNORE_CASE).find(pageUrl)?.groupValues?.get(1)
      if (!videoId.isNullOrBlank()) {
        val factsJson = fetchApiJson("https://store.externulls.com/facts/file/$videoId")
        if (!factsJson.isNullOrBlank()) scanBeegPayload(factsJson)
      }
    }

    if (qMap.isEmpty()) {
      return parseUniversalWebHtml(pageUrl, html, "Beeg")
    }

    val sorted = qMap.keys.sortedDescending()
    val hd = qMap[sorted.first()]
    val sd = qMap[sorted.firstOrNull { it <= 720 } ?: sorted.last()]
    val finalTitle = decodeHtmlEntities(title ?: findMeta(html, "og:title") ?: findPageTitleTag(html) ?: "Beeg Video")
    val thumb = findMeta(html, "og:image")?.let(::decodeHtmlEntities)

    return ExtractedSocialMedia(
      url = pageUrl,
      title = finalTitle,
      uploader = "Beeg",
      thumbnail = thumb,
      hdVideoUrl = hd,
      sdVideoUrl = sd,
      audioUrl = null,
      qualityMap = qMap,
    )
  }

  // ================================================================ Motherless
  private fun extractMotherless(rawUrl: String): ExtractedSocialMedia {
    val html = fetchHtmlWithHeaders(rawUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
    return parseMotherlessHtml(rawUrl, html)
  }

  internal fun parseMotherlessHtml(pageUrl: String, html: String): ExtractedSocialMedia {
    val fileUrl = Regex("""__fileurl\s*=\s*['"](https?:[^'"]+)['"]""").find(html)?.groupValues?.get(1)?.let(::unescapeJsonUrl)
    if (!fileUrl.isNullOrBlank() && fileUrl.startsWith("http")) {
      val title = decodeHtmlEntities(findMeta(html, "og:title") ?: findPageTitleTag(html) ?: "Motherless Video")
      val thumb = findMeta(html, "og:image")?.let(::decodeHtmlEntities)
      val h = guessHeightFromUrl(fileUrl) ?: 1080
      val qMap = mapOf(h to fileUrl, 720 to fileUrl)
      return ExtractedSocialMedia(
        url = pageUrl,
        title = title,
        uploader = "Motherless",
        thumbnail = thumb,
        hdVideoUrl = fileUrl,
        sdVideoUrl = fileUrl,
        audioUrl = null,
        qualityMap = qMap,
      )
    }
    return parseUniversalWebHtml(pageUrl, html, "Motherless")
  }

  internal fun extractBalancedJsonArrayAfterKey(text: String, key: String): String? {
    val keyMatch = Regex(""""${Regex.escape(key)}"\s*:\s*\[""").find(text) ?: return null
    val openIdx = text.indexOf('[', keyMatch.range.first)
    if (openIdx < 0) return null
    var depth = 0
    var inStr = false
    var escaped = false
    for (i in openIdx until text.length) {
      val c = text[i]
      if (inStr) {
        if (escaped) {
          escaped = false
        } else if (c == '\\') {
          escaped = true
        } else if (c == '"') {
          inStr = false
        }
      } else {
        when (c) {
          '"' -> inStr = true
          '[' -> depth++
          ']' -> {
            depth--
            if (depth == 0) return text.substring(openIdx, i + 1)
          }
        }
      }
    }
    return null
  }

  internal fun extractBalancedJsonObjectAfterRegex(text: String, prefixRegex: Regex): String? {
    val m = prefixRegex.find(text) ?: return null
    val openIdx = text.indexOf('{', m.range.first)
    if (openIdx < 0) return null
    var depth = 0
    var inStr = false
    var escaped = false
    for (i in openIdx until text.length) {
      val c = text[i]
      if (inStr) {
        if (escaped) {
          escaped = false
        } else if (c == '\\') {
          escaped = true
        } else if (c == '"') {
          inStr = false
        }
      } else {
        when (c) {
          '"' -> inStr = true
          '{' -> depth++
          '}' -> {
            depth--
            if (depth == 0) return text.substring(openIdx, i + 1)
          }
        }
      }
    }
    return null
  }

  private fun parseMaxQualityArrayHeight(element: JsonElement?): Int? {
    if (element is JsonArray) {
      return element.mapNotNull { parseQualityHeight(it) }.maxOrNull()
    }
    return parseQualityHeight(element)
  }

  internal fun parsePornhubHtml(
    pageUrl: String,
    html: String,
    fetchMediaJson: (String) -> String,
  ): ExtractedSocialMedia {
    val fvJsonStr = extractBalancedJsonObjectAfterRegex(html, Regex("""(?:var\s+)?flashvars_\d+\s*=\s*\{"""))

    val mp4ByHeight = mutableMapOf<Int, String>()
    val hlsByHeight = mutableMapOf<Int, String>()
    var title: String? = null
    var thumb: String? = null
    var durationSec: Long? = null

    fun processMediaDefinitions(mediaDefs: List<JsonObject>) {
      for (md in mediaDefs) {
        val fmt = md.str("format")?.lowercase() ?: continue
        val vUrl = md.str("videoUrl")?.takeIf { it.startsWith("http") || it.startsWith("/") } ?: continue
        val qInt = parseQualityHeight(md["quality"])
        val qMax = parseMaxQualityArrayHeight(md["quality"])

        if (fmt == "mp4") {
          if ("/media/mp4" in vUrl || "get_media" in vUrl || !vUrl.contains(".mp4")) {
            runCatching {
              val mediaJson = fetchMediaJson(vUrl)
              val arr = json.parseToJsonElement(mediaJson).jsonArray
              for (item in arr.mapNotNull { it as? JsonObject }) {
                val directUrl = item.str("videoUrl")?.takeIf { it.startsWith("http") } ?: continue
                val h = item.str("height")?.toIntOrNull()
                  ?: parseQualityHeight(item["quality"])
                  ?: 720
                mp4ByHeight[h] = directUrl
              }
            }
          } else if (qInt != null && vUrl.startsWith("http")) {
            mp4ByHeight[qInt] = vUrl
          }
        } else if (fmt == "hls" && (vUrl.startsWith("http") || vUrl.startsWith("/"))) {
          val fullHlsUrl = resolveRelativeUrl(pageUrl, vUrl) ?: vUrl
          if (qInt != null && fullHlsUrl.startsWith("http")) {
            hlsByHeight[qInt] = fullHlsUrl
          } else {
            var addedVariant = false
            runCatching {
              val mediaResp = fetchMediaJson(vUrl)
              val trimmed = mediaResp.trimStart()
              if (trimmed.startsWith("#EXTM3U", ignoreCase = true)) {
                val parsedVariants = parseHlsMasterQualities(fullHlsUrl, mediaResp)
                if (parsedVariants.isNotEmpty() && trimmed.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                  for ((vh, vu) in parsedVariants) {
                    hlsByHeight[vh] = vu
                    addedVariant = true
                  }
                }
              } else if (trimmed.startsWith("[")) {
                val arr = json.parseToJsonElement(mediaResp).jsonArray
                for (item in arr.mapNotNull { it as? JsonObject }) {
                  val directUrl = item.str("videoUrl")?.takeIf { it.startsWith("http") } ?: continue
                  val h = item.str("height")?.toIntOrNull()
                    ?: parseQualityHeight(item["quality"])
                    ?: 720
                  hlsByHeight[h] = directUrl
                  addedVariant = true
                }
              }
            }
            if (!addedVariant && fullHlsUrl.startsWith("http") && ".m3u8" in fullHlsUrl.lowercase()) {
              val fallbackH = qMax ?: guessHeightFromUrl(fullHlsUrl) ?: 1080
              if (fallbackH !in hlsByHeight) hlsByHeight[fallbackH] = fullHlsUrl
            }
          }
        }
      }
    }

    if (fvJsonStr != null) {
      runCatching {
        val fv = json.parseToJsonElement(fvJsonStr).jsonObject
        title = fv.str("video_title")
        thumb = fv.str("image_url")
        durationSec = fv.str("video_duration")?.toLongOrNull()

        val mediaDefs = (fv["mediaDefinitions"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        processMediaDefinitions(mediaDefs)
      }
    }

    // Balanced-bracket fallback for RedTube / YouPorn / Tube8 / Thumbzilla (handles nested "quality":[240,480,720,1080])
    if (mp4ByHeight.isEmpty() && hlsByHeight.isEmpty()) {
      val mdJsonArray = extractBalancedJsonArrayAfterKey(html, "mediaDefinitions")
      if (mdJsonArray != null) {
        runCatching {
          val arr = json.parseToJsonElement(mdJsonArray).jsonArray
          processMediaDefinitions(arr.mapNotNull { it as? JsonObject })
        }
      }
    }

    val mergedMap = mutableMapOf<Int, String>()
    for ((h, u) in hlsByHeight) mergedMap[h] = u
    for ((h, u) in mp4ByHeight) mergedMap[h] = u

    if (mergedMap.isEmpty()) {
      val fallbackMp4 = findFirstJsonUrl(
        html,
        listOf(
          """"videoUrl"\s*:\s*"(https:[^"]+\.mp4[^"]*)"""",
          """"contentUrl"\s*:\s*"(https:[^"]+\.mp4[^"]*)"""",
        ),
      )
      if (fallbackMp4 != null) {
        mergedMap[720] = fallbackMp4
      }
    }

    if (mergedMap.isEmpty()) {
      throw IllegalStateException("Could not extract video stream from ${hostDisplayName(pageUrl)}.")
    }

    val sortedHeights = mergedMap.keys.sortedDescending()
    val hdUrl = mergedMap[sortedHeights.first()]
    val sdUrl = mergedMap[sortedHeights.firstOrNull { it <= 720 } ?: sortedHeights.last()]

    val finalTitle = decodeHtmlEntities(
      title ?: findMeta(html, "og:title") ?: findPageTitleTag(html) ?: "${hostDisplayName(pageUrl)} Video"
    )
      .removeSuffix(" - Pornhub.com")
      .removeSuffix(" - RedTube.com")
      .removeSuffix(" - YouPorn.com")
      .removeSuffix(" - Tube8.com")
      .removeSuffix(" | Thumbzilla")
      .trim()
    val finalThumb = (thumb ?: findMeta(html, "og:image"))?.let(::decodeHtmlEntities)

    return ExtractedSocialMedia(
      url = pageUrl,
      title = finalTitle,
      uploader = hostDisplayName(pageUrl),
      thumbnail = finalThumb,
      durationSec = durationSec,
      hdVideoUrl = hdUrl,
      sdVideoUrl = sdUrl,
      audioUrl = null,
      qualityMap = mergedMap,
    )
  }

  private fun parseQualityHeight(element: JsonElement?): Int? {
    if (element == null) return null
    if (element is JsonPrimitive) {
      return element.content.filter { it.isDigit() }.toIntOrNull()?.takeIf { it in 144..4320 }
    }
    return null
  }

  // ================================================================ Facebook
  private fun extractFacebook(url: String): ExtractedSocialMedia {
    val resolvedUrl = if ("/share/" in url || "fb.watch" in url || "fb.com" in url) resolveFinalUrl(url) else url
    val desktopTargetUrl = resolvedUrl
      .replace("://m.facebook.com/", "://www.facebook.com/")
      .replace("://web.facebook.com/", "://www.facebook.com/")
    val html = fetchHtml(desktopTargetUrl, userAgent = DESKTOP_UA)

    val hdPatterns = listOf(
      """"browser_native_hd_url"\s*:\s*"([^"]+)"""",
      """"playable_url_quality_hd"\s*:\s*"([^"]+)"""",
      """"hd_src_no_ratelimit"\s*:\s*"([^"]+)"""",
      """"hd_src"\s*:\s*"([^"]+)"""",
      """"progressive_url"\s*:\s*"([^"]+)"\s*,\s*"failure_reason"\s*:\s*null\s*,\s*"metadata"\s*:\s*\{\s*"quality"\s*:\s*"HD"""",
    )
    val sdPatterns = listOf(
      """"browser_native_sd_url"\s*:\s*"([^"]+)"""",
      """"playable_url"\s*:\s*"([^"]+)"""",
      """"sd_src_no_ratelimit"\s*:\s*"([^"]+)"""",
      """"sd_src"\s*:\s*"([^"]+)"""",
      """"progressive_url"\s*:\s*"([^"]+)"""",
      """"base_url"\s*:\s*"(https:[^"]+\.mp4[^"]*)"""",
      """property="og:video"\s+content="([^"]+)"""",
      """property="og:video:secure_url"\s+content="([^"]+)"""",
    )

    var hd = findFirstJsonUrl(html, hdPatterns)
    var sd = findFirstJsonUrl(html, sdPatterns)

    if (hd == null && sd == null) {
      val mHtml = fetchHtml(resolvedUrl, userAgent = MOBILE_UA)
      hd = findFirstJsonUrl(mHtml, hdPatterns)
      sd = findFirstJsonUrl(mHtml, sdPatterns)
    }

    val title = findMeta(html, "og:title")
      ?: findMeta(html, "twitter:title")
      ?: "Facebook Video"
    val thumb = findMeta(html, "og:image")

    if (hd == null && sd == null) {
      throw IllegalStateException("Could not extract Facebook video stream (Ensure the video is public).")
    }

    val qMap = mutableMapOf<Int, String>()
    if (hd != null) qMap[1080] = hd
    if (sd != null) qMap[720] = sd
    if (hd != null && 480 !in qMap) qMap[480] = sd ?: hd

    return ExtractedSocialMedia(
      url = resolvedUrl,
      title = decodeHtmlEntities(title),
      uploader = "Facebook",
      thumbnail = thumb?.let(::decodeHtmlEntities),
      hdVideoUrl = hd ?: sd,
      sdVideoUrl = sd ?: hd,
      audioUrl = null,
      qualityMap = qMap,
    )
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

          val varsJson = """{"media_id":"$mediaId"}"""
          val formBody = buildString {
            append("lsd=").append(URLEncoder.encode(lsd, "UTF-8"))
            append("&fb_api_caller_class=RelayModern")
            append("&fb_api_req_friendly_name=PolarisLoggedOutDesktopWWWPostRootContentQuery")
            append("&server_timestamps=true")
            append("&variables=").append(URLEncoder.encode(varsJson, "UTF-8"))
            append("&doc_id=27130156389949648")
          }

          val req = Request.Builder()
            .url("https://www.instagram.com/api/graphql")
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("sec-ch-ua", """"Chromium";v="124", "Google Chrome";v="124", "Not-A.Brand";v="99"""")
            .header("sec-ch-ua-mobile", "?0")
            .header("sec-ch-ua-platform", """"Windows"""")
            .header("sec-fetch-site", "none")
            .header("sec-fetch-mode", "navigate")
            .header("sec-fetch-user", "?1")
            .header("sec-fetch-dest", "document")
            .header("upgrade-insecure-requests", "1")
            .header("X-IG-App-ID", "936619743392459")
            .header("X-FB-LSD", lsd)
            .header("X-CSRFToken", csrf)
            .header("X-ASBD-ID", "359341")
            .header("X-IG-WWW-Claim", "0")
            .header("X-FB-Friendly-Name", "PolarisLoggedOutDesktopWWWPostRootContentQuery")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Origin", "https://www.instagram.com")
            .header("Referer", "https://www.instagram.com/reel/$shortcode")
            .apply {
              if (cookieHeader.isNotEmpty()) header("Cookie", cookieHeader)
            }
            .post(formBody.toByteArray(Charsets.UTF_8).toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()

          val gqlResp = httpClient.newCall(req).execute().use { resp ->
            gqlDebug = "code=${resp.code} cookies=${igCookies.keys}"
            resp.body?.string().orEmpty()
          }
          gqlDebug += " len=${gqlResp.length} hasVV=${"video_versions" in gqlResp}"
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
  private fun extractTwitterX(rawUrl: String): ExtractedSocialMedia {
    val resolvedUrl = if ("t.co/" in rawUrl.lowercase()) resolveFinalUrl(rawUrl) else rawUrl
    val statusId = Regex("""(?:status|statuses)/(\d+)""").find(resolvedUrl)?.groupValues?.get(1)
      ?: throw IllegalStateException("Could not find X / Twitter status ID in URL.")

    runCatching {
      val apiJson = fetchHtml("https://api.vxtwitter.com/Twitter/status/$statusId", userAgent = DESKTOP_UA)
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
          qualityMap = mapOf(1080 to videoUrl, 720 to videoUrl),
        )
      }
    }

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

    return extractGenericHtml(rawUrl, "TikTok")
  }

  private fun resolveTikwmUrl(u: String): String =
    if (u.startsWith("http")) u else "https://www.tikwm.com$u"

  // ================================================================ Reddit
  private fun extractReddit(rawUrl: String): ExtractedSocialMedia {
    val resolvedUrl = resolveFinalUrl(rawUrl)
    val base = resolvedUrl.substringBefore("?").trimEnd('/')
    runCatching {
      val jsonText = fetchHtml("$base.json", userAgent = DESKTOP_UA)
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
        return ExtractedSocialMedia(
          url = resolvedUrl,
          title = unescapeJsonUrl(title),
          uploader = "Reddit",
          thumbnail = thumb,
          hdVideoUrl = fallbackUrl,
          sdVideoUrl = fallbackUrl,
          audioUrl = null,
          qualityMap = mapOf(1080 to fallbackUrl, 720 to fallbackUrl),
        )
      }
    }
    return extractGenericHtml(resolvedUrl, "Reddit")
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
      ?: progressiveApi
      ?: hlsApi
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

  // ================================================================ Spotify Track Extractor (Official 1:1 Cover + Audio Stream)
  private fun extractSpotify(rawUrl: String): ExtractedSocialMedia {
    val html = fetchHtmlWithHeaders(rawUrl, userAgent = DESKTOP_UA, extraHeaders = emptyMap())
    return parseSpotifyTrackHtml(rawUrl, html)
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

  // ================================================================ Universal Any-Site / Adult / HTML5 Video & Audio Extractor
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

    // 3b. Kernel Video Sharing (KVS) flashvars (txxx, upornia, porntrex, vjav, hdzog, xozilla, zbporn, rule34video, etc.)
    val kvsEntries = listOf(
      "video_alt_url3" to 2160,
      "video_alt_url2" to 1080,
      "video_alt_url" to 720,
      "video_url" to 480,
    )
    for ((kvsKey, defaultH) in kvsEntries) {
      val m = Regex("""\b$kvsKey\s*:\s*['"]([^'"]+)['"]""").find(html) ?: continue
      val rawKvs = unescapeJsonUrl(m.groupValues[1]).removePrefix("function/0/")
      val resolved = resolveRelativeUrl(pageUrl, rawKvs) ?: continue
      if (!isLikelyVideoOrStreamUrl(resolved)) continue
      val labelMatch = Regex("""\b${kvsKey}_text\s*:\s*['"]([^'"]+)['"]""").find(html)?.groupValues?.get(1)
      val h = labelMatch?.let { Regex("""(\d{3,4})""").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        ?.takeIf { it in 144..4320 }
        ?: guessHeightFromUrl(resolved)
        ?: defaultH
      if (h !in qMap) qMap[h] = resolved
    }

    // 3c. JSON-LD <script type="application/ld+json"> VideoObject extraction (contentUrl, thumbnailUrl, name, duration)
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
        """__fileurl\s*=\s*['"](https?:[^'"]+)['"]""",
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
        """href=["'](https?:[^"']+/dload/[^"']+\.mp4[^"']*)["']""",
      ),
    )?.let { resolveRelativeUrl(pageUrl, it) }
    if (!primaryUrl.isNullOrBlank() && isLikelyVideoOrStreamUrl(primaryUrl)) {
      val h = guessHeightFromUrl(primaryUrl) ?: 1080
      if (h !in qMap) qMap[h] = primaryUrl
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

    // 7. Embedded <iframe src="..." / data-src="..."> player fallback (1 level deep — covers HQPorner/mydaddy.cc, tube embeds, etc.)
    if (qMap.isEmpty() && extractedAudioUrl == null && allowIframeRecurse) {
      val iframeUrls = Regex("""<iframe\b[^>]*\b(?:src|data-src)\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        .findAll(html)
        .mapNotNull { resolveRelativeUrl(pageUrl, unescapeJsonUrl(it.groupValues[1])) }
        .filter { u ->
          val low = u.lowercase()
          !low.contains("googletagmanager") && !low.contains("doubleclick") &&
            !low.contains("facebook.com/plugins") && !low.contains("/ads") && !low.contains("exoclick") && !low.contains("juicyads")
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
    if (u.endsWith(".jpg") || u.endsWith(".jpeg") || u.endsWith(".png") || u.endsWith(".gif") || u.endsWith(".webp") || u.endsWith(".svg") || u.endsWith(".css") || u.endsWith(".js")) {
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
      .header("sec-ch-ua", """"Chromium";v="124", "Google Chrome";v="124", "Not-A.Brand";v="99"""")
      .header("sec-ch-ua-mobile", if ("Mobile" in userAgent) "?1" else "?0")
      .header("sec-ch-ua-platform", if ("Android" in userAgent) """"Android"""" else """"Windows"""")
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

  private fun checkCanceled(processId: String) {
    if (canceledIds.remove(processId)) {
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
      val startOffset = downloaded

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

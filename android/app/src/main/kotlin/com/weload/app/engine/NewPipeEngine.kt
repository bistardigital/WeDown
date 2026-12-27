package com.weload.app.engine

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.Inet6Address
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * 100% pure-Kotlin/JVM YouTube extractor and downloader powered by:
 * 1. Direct YouTube Innertube API (ANDROID_VR & IOS clients) for fast, pre-signed MP4/M4A streams
 * 2. NewPipeExtractor fallback for playlists & web streams
 * 3. Byte-level HTTP Range Pause/Resume + 5x exponential backoff retry for slow 3G/flaky networks
 * 4. Automatic signed-URL refresh on HTTP 403/410 expiration during long pauses
 */
object NewPipeEngine {

  @Volatile private var appContext: Context? = null
  private val initialized = AtomicBoolean(false)
  private val canceledIds = ConcurrentHashMap.newKeySet<String>()
  private val videoCache = ConcurrentHashMap<String, YtExtractedData>()
  private val json = Json { ignoreUnknownKeys = true }

  private const val CACHE_TTL_MS = 10 * 60 * 1000L
  private const val MAX_CHUNK_RETRIES = 5

  internal data class YtStream(
    val itag: Int,
    val url: String,
    val mimeType: String,
    val height: Int,
    val bitrate: Int,
    val contentLength: Long,
    val isVideo: Boolean,
    val isAudio: Boolean,
    val isMp4: Boolean,
    val isM4a: Boolean,
    val userAgent: String,
  )

  private data class YtExtractedData(
    val videoId: String,
    val url: String,
    val title: String,
    val uploader: String?,
    val thumbnail: String?,
    val durationSec: Long?,
    val streams: List<YtStream>,
    val timestampMs: Long = System.currentTimeMillis(),
  )

  @Volatile private var cachedVisitorData: String? = null
  @Volatile private var cachedVisitorDataTimeMs: Long = 0L

  private val ipv4FirstDns = object : Dns {
    override fun lookup(hostname: String) =
      Dns.SYSTEM.lookup(hostname).sortedByDescending { it is java.net.Inet4Address }
  }

  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .dns(ipv4FirstDns)
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(45, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .followRedirects(true)
    .followSslRedirects(true)
    .build()

  fun init(context: Context) {
    appContext = context.applicationContext
    ensureInit()
  }

  fun ensureInit() {
    if (initialized.compareAndSet(false, true)) {
      NewPipe.init(OkHttpNpDownloader(httpClient), Localization.DEFAULT)
    }
  }

  fun cancel(processId: String): Boolean = canceledIds.add(processId)

  fun clearCaches() {
    videoCache.clear()
    cachedVisitorData = null
    cachedVisitorDataTimeMs = 0L
  }

  /** Removes any partial files for a canceled or deleted task. */
  fun cleanupTaskFiles(processId: String) {
    val dir = appContext?.cacheDir?.let { File(it, "yt_work") } ?: return
    if (!dir.exists()) return
    dir.listFiles()?.forEach { f ->
      if (processId in f.name) {
        runCatching { f.delete() }
      }
    }
  }

  /** True for channel / profile / artist URLs: /channel/UC..., /browse/UC..., /@handle, /c/name, /user/name. */
  internal fun isChannelUrl(rawUrl: String): Boolean {
    val u = rawUrl.trim().lowercase().substringBefore('#')
    if (!("youtube.com" in u)) return false
    if ("watch?v=" in u || "/playlist?" in u || "/shorts/" in u) return false
    return Regex("""youtube\.com/(channel/uc[a-z0-9_-]+|browse/uc[a-z0-9_-]+|@[^/?\s]+|c/[^/?\s]+|user/[^/?\s]+)""").containsMatchIn(u)
  }

  private fun resolveChannelId(rawUrl: String): String? {
    val clean = rawUrl.trim().substringBefore('#').substringBefore('?')
    Regex("""/(?:channel|browse)/(UC[A-Za-z0-9_-]{22})""").find(clean)?.groupValues?.get(1)?.let { return it }

    val base = Regex("""(https?://(?:www\.|music\.|m\.)?youtube\.com/(?:@[^/?#]+|c/[^/?#]+|user/[^/?#]+))""")
      .find(clean)?.groupValues?.get(1) ?: clean
    val webBase = base.replace("music.youtube.com", "www.youtube.com").replace("m.youtube.com", "www.youtube.com")

    // Fast HTML extraction avoids NewPipe reCAPTCHA failures on @handle links
    runCatching {
      val req = Request.Builder()
        .url(webBase)
        .header("User-Agent", DESKTOP_USER_AGENT)
        .header("Accept-Language", "en-US,en;q=0.9")
        .build()
      val html = httpClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) resp.body?.string() else null
      }
      if (!html.isNullOrBlank()) {
        val metaId = Regex("""<meta[^>]+itemprop=["']identifier["'][^>]+content=["'](UC[A-Za-z0-9_-]{22})["']""", RegexOption.IGNORE_CASE)
          .find(html)?.groupValues?.get(1)
        if (!metaId.isNullOrBlank()) return metaId
        val extId = Regex(""""externalId"\s*:\s*"(UC[A-Za-z0-9_-]{22})"""").find(html)?.groupValues?.get(1)
        if (!extId.isNullOrBlank()) return extId
        val canonId = Regex("""/channel/(UC[A-Za-z0-9_-]{22})""").find(html)?.groupValues?.get(1)
        if (!canonId.isNullOrBlank()) return canonId
      }
    }

    return runCatching {
      org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(ServiceList.YouTube, webBase).id
    }.getOrNull()?.takeIf { it.startsWith("UC") && it.length > 2 }
  }

  private fun postWebRemix(endpoint: String, payloadJson: String, queryString: String = "prettyPrint=false"): String? {
    val visitor = cachedVisitorData ?: fetchVisitorData(null)
    return runCatching {
      val reqBuilder = Request.Builder()
        .url("https://music.youtube.com/youtubei/v1/$endpoint?$queryString")
        .header("User-Agent", DESKTOP_USER_AGENT)
        .header("Content-Type", "application/json")
        .header("Origin", "https://music.youtube.com")
        .header("Referer", "https://music.youtube.com/")
        .header("Accept-Language", "en-US,en;q=0.9")
      if (!visitor.isNullOrBlank()) {
        reqBuilder.header("X-Goog-Visitor-Id", visitor)
      }
      val req = reqBuilder
        .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()
      httpClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) resp.body?.string() else null
      }
    }.getOrNull()
  }

  private fun buildWebRemixContext(): JsonObject = buildJsonObject {
    put("client", buildJsonObject {
      put("clientName", "WEB_REMIX")
      put("clientVersion", WEB_REMIX_CLIENT_VERSION)
      put("hl", "en")
      put("gl", "US")
    })
  }

  private fun buildWebContext(): JsonObject = buildJsonObject {
    put("client", buildJsonObject {
      put("clientName", "WEB")
      put("clientVersion", WEB_CLIENT_VERSION)
      put("hl", "en")
      put("gl", "US")
    })
  }

  private fun fetchYtMusicArtistInfo(rawUrl: String, channelId: String): MediaInfo? {
    val body = postWebRemix(
      endpoint = "browse",
      payloadJson = buildJsonObject {
        put("browseId", channelId)
        put("context", buildWebRemixContext())
      }.toString(),
    ) ?: return null

    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    val parsed = parseWebRemixMusicJson(body, ytMusic = true)
    val artistName = parsed.artistTitle ?: parsed.playlistTitle ?: "Artist"
    val artistThumb = parsed.playlistThumb?.let { upgradeYouTubeThumbnailUrl(it, null) }

    // Prefer the artist's dedicated "Top songs" / "Songs" browseId (e.g. VLOLAK5uy_... -> 100+ songs!)
    val songsBrowseId = findArtistSongsPlaylistBrowseId(root)
    if (!songsBrowseId.isNullOrBlank()) {
      val cleanSongsId = songsBrowseId.removePrefix("VL")
      val songsPlaylist = runCatching {
        fetchYtMusicPlaylistViaWebRemix(rawUrl, songsBrowseId, cleanSongsId, ytMusic = true)
      }.getOrNull()
      if (songsPlaylist != null && songsPlaylist.entries.isNotEmpty()) {
        return songsPlaylist.copy(
          url = rawUrl.trim(),
          title = if (songsPlaylist.title.isBlank() || songsPlaylist.title == "YouTube Music Playlist") {
            "$artistName - Songs"
          } else {
            "$artistName - ${songsPlaylist.title}"
          },
          uploader = artistName,
          thumbnail = artistThumb ?: songsPlaylist.thumbnail,
          isAudioCentric = true,
        )
      }
    }

    // Fallback: inline songs/videos found on the artist page itself
    val uniqueEntries = parsed.entries.distinctBy { it.url }
    if (uniqueEntries.isEmpty()) return null
    return MediaInfo(
      url = rawUrl.trim(),
      title = "$artistName - Songs",
      uploader = artistName,
      thumbnail = artistThumb ?: uniqueEntries.firstOrNull()?.thumbnail,
      durationSec = uniqueEntries.mapNotNull { it.durationSec }.takeIf { it.isNotEmpty() }?.sum(),
      isPlaylist = true,
      entries = uniqueEntries,
      isAudioCentric = true,
      playlistId = songsBrowseId?.removePrefix("VL") ?: channelId,
    )
  }

  private fun findArtistSongsPlaylistBrowseId(root: JsonObject): String? {
    var songsBrowseId: String? = null
    var firstShelfBrowseId: String? = null

    fun extractText(el: kotlinx.serialization.json.JsonElement?): String? {
      val jo = el as? JsonObject ?: return null
      jo.str("simpleText")?.let { return it }
      val runs = jo["runs"] as? JsonArray ?: return null
      return runs.mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("").takeIf { it.isNotBlank() }
    }

    fun browseIdFromEndpoint(el: kotlinx.serialization.json.JsonElement?): String? {
      val nav = el as? JsonObject ?: return null
      val be = nav["browseEndpoint"] as? JsonObject ?: return null
      return be.str("browseId")?.takeIf { it.startsWith("VL") || it.startsWith("OLAK5uy_") || it.startsWith("PL") }
    }

    fun walk(node: kotlinx.serialization.json.JsonElement?) {
      if (songsBrowseId != null) return
      when (node) {
        is JsonObject -> {
          (node["musicShelfRenderer"] as? JsonObject)?.let { shelf ->
            val shelfTitle = extractText(shelf["title"])?.lowercase().orEmpty()
            val titleNav = ((shelf["title"] as? JsonObject)?.get("runs") as? JsonArray)
              ?.firstOrNull()?.let { (it as? JsonObject)?.get("navigationEndpoint") }
            val bid = browseIdFromEndpoint(shelf["bottomEndpoint"]) ?: browseIdFromEndpoint(titleNav)
            if (!bid.isNullOrBlank()) {
              if (firstShelfBrowseId == null) firstShelfBrowseId = bid
              if ("song" in shelfTitle) {
                songsBrowseId = bid
                return
              }
            }
          }
          for ((_, v) in node) {
            walk(v)
            if (songsBrowseId != null) return
          }
        }
        is JsonArray -> node.forEach(::walk)
        else -> Unit
      }
    }
    walk(root)
    return songsBrowseId ?: firstShelfBrowseId
  }

  fun fetchInfo(rawUrl: String, preferPlaylist: Boolean = false): MediaInfo {
    ensureInit()
    val ytMusic = isYtMusicUrl(rawUrl)
    if (isChannelUrl(rawUrl)) {
      val channelId = resolveChannelId(rawUrl)
        ?: throw IllegalStateException("Could not resolve this channel / artist profile. Try copying the channel link or playlist link.")
      if (ytMusic) {
        val artistInfo = runCatching { fetchYtMusicArtistInfo(rawUrl, channelId) }.getOrNull()
        if (artistInfo != null && artistInfo.entries.isNotEmpty()) {
          return artistInfo
        }
      }
      val uploadsId = "UU" + channelId.substring(2)
      val uploadsInfo = runCatching { fetchPlaylistInfo(rawUrl, uploadsId, null, ytMusic) }.getOrNull()
      if (uploadsInfo != null && uploadsInfo.entries.isNotEmpty()) {
        return uploadsInfo
      }
      // Last-resort fallback for standard YouTube channels that happen to have a YT Music artist profile
      if (!ytMusic) {
        val ytmFallback = runCatching { fetchYtMusicArtistInfo(rawUrl, channelId) }.getOrNull()
        if (ytmFallback != null && ytmFallback.entries.isNotEmpty()) {
          return ytmFallback
        }
      }
      throw IllegalStateException("No public songs or videos found on this channel / artist profile.")
    }
    val videoId = extractVideoId(rawUrl)
    val listId = extractPlaylistId(rawUrl)
    val url = normalizeUrl(rawUrl, preferPlaylist = preferPlaylist)

    val shouldExtractPlaylist = listId != null && (
      videoId == null ||
        preferPlaylist ||
        isPlaylistOnlyUrl(url) ||
        "/playlist" in rawUrl.lowercase() ||
        "/browse/" in rawUrl.lowercase()
      )

    if (shouldExtractPlaylist) {
      val playlistInfo = runCatching {
        fetchPlaylistInfo(rawUrl, listId, videoId, ytMusic)
      }.getOrNull()
      if (playlistInfo != null && playlistInfo.entries.isNotEmpty()) {
        return playlistInfo
      }
      if (videoId == null) {
        throw IllegalStateException("Could not load playlist items for $listId")
      }
    }

    val extracted = extractSingleVideo(url, forceRefresh = false)
    val heights = extracted.streams
      .filter { it.isVideo && it.height >= 144 }
      .map { snapHeight(it.height) }
      .distinct()
      .sortedDescending()

    return MediaInfo(
      url = if (ytMusic) rawUrl.trim() else extracted.url,
      title = extracted.title,
      uploader = extracted.uploader?.removeSuffix(" - Topic"),
      thumbnail = upgradeYouTubeThumbnailUrl(extracted.thumbnail, extracted.videoId),
      durationSec = extracted.durationSec,
      isPlaylist = false,
      videoHeights = heights.ifEmpty { listOf(1080, 720, 480, 360) },
      isAudioCentric = ytMusic,
      playlistId = listId,
    )
  }

  private fun fetchPlaylistInfo(
    rawUrl: String,
    listId: String,
    seedVideoId: String?,
    ytMusic: Boolean,
  ): MediaInfo {
    val cleanId = listId.removePrefix("VL")
    val browseId = when {
      cleanId.startsWith("MPREb_") || cleanId.startsWith("MPAD") || listId.startsWith("VL") -> listId
      else -> "VL$cleanId"
    }

    // 1. For YouTube Music playlists, albums (MPREb_/OLAK5uy_), and curated RDCLAK5uy_ lists,
    // WEB_REMIX /browse is the primary authoritative endpoint (WEB /browse returns empty for these!).
    if (ytMusic || cleanId.startsWith("MPREb_") || cleanId.startsWith("MPAD") || cleanId.startsWith("RDCLAK5uy_")) {
      val isRadioMix = cleanId.startsWith("RD") && !cleanId.startsWith("RDCLAK5uy_")
      if (!isRadioMix) {
        val remixResult = runCatching {
          fetchYtMusicPlaylistViaWebRemix(rawUrl, browseId, cleanId, ytMusic = true)
        }.getOrNull()
        if (remixResult != null && remixResult.entries.isNotEmpty()) {
          return remixResult
        }
      }
    }

    val yt = ServiceList.YouTube
    val playlistUrl = if (cleanId.startsWith("MPREb_")) {
      "https://music.youtube.com/browse/$cleanId"
    } else {
      "https://www.youtube.com/playlist?list=$cleanId"
    }

    // 2. Try NewPipeExtractor multi-page playlist extraction for standard PL / OL / UU / FL playlists
    if (!cleanId.startsWith("RD") && !cleanId.startsWith("MPREb_") && !cleanId.startsWith("MPAD")) {
      val npResult = runCatching {
        val pl = PlaylistInfo.getInfo(yt, playlistUrl)
        val rawItems = mutableListOf<StreamInfoItem>()
        rawItems.addAll(pl.relatedItems.filterIsInstance<StreamInfoItem>())
        var nextPage = pl.nextPage
        var pageCount = 0
        while (nextPage != null && rawItems.size < 500 && pageCount < 8) {
          pageCount++
          val more = runCatching { PlaylistInfo.getMoreItems(yt, playlistUrl, nextPage) }.getOrNull() ?: break
          rawItems.addAll(more.items.filterIsInstance<StreamInfoItem>())
          nextPage = if (more.hasNextPage()) more.nextPage else null
        }

        val entries = rawItems.mapIndexed { idx, item ->
          val vid = runCatching { yt.streamLHFactory.getId(item.url) }.getOrNull() ?: extractVideoId(item.url)
          val itemUrl = if (ytMusic && vid != null) {
            "https://music.youtube.com/watch?v=$vid"
          } else {
            item.url
          }
          PlaylistEntry(
            id = vid ?: "$idx",
            title = item.name ?: "Track ${idx + 1}",
            url = itemUrl,
            durationSec = item.duration.takeIf { it > 0 },
            thumbnail = item.thumbnails.maxByOrNull { it.height }?.url
              ?: vid?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" },
            uploader = item.uploaderName?.removeSuffix(" - Topic"),
          )
        }.distinctBy { it.url }

        if (entries.isEmpty()) throw IllegalStateException("Empty NewPipe playlist")
        MediaInfo(
          url = if (ytMusic) rawUrl.trim() else (pl.url ?: playlistUrl),
          title = pl.name ?: if (ytMusic) "YT Music Playlist" else "Playlist",
          uploader = pl.uploaderName?.removeSuffix(" - Topic") ?: entries.firstOrNull()?.uploader,
          thumbnail = pl.thumbnails.maxByOrNull { it.height }?.url ?: entries.firstOrNull()?.thumbnail,
          durationSec = entries.mapNotNull { it.durationSec }.takeIf { it.isNotEmpty() }?.sum(),
          isPlaylist = true,
          entries = entries,
          isAudioCentric = ytMusic || cleanId.startsWith("OLAK5uy_"),
          playlistId = cleanId,
        )
      }.getOrNull()

      if (npResult != null && npResult.entries.isNotEmpty()) {
        return npResult
      }
    }

    // 3. Fallback: Direct YouTube Innertube API (WEB_REMIX/WEB /next for Mixes & /browse for playlists)
    return fetchPlaylistViaInnertube(rawUrl, cleanId, seedVideoId, ytMusic)
  }

  internal data class ParsedMusicPage(
    val playlistTitle: String?,
    val artistTitle: String?,
    val playlistAuthor: String?,
    val playlistThumb: String?,
    val entries: List<PlaylistEntry>,
    val continuationToken: String?,
  )

  private fun fetchYtMusicPlaylistViaWebRemix(
    rawUrl: String,
    browseId: String,
    listId: String,
    ytMusic: Boolean,
  ): MediaInfo {
    val body = postWebRemix(
      endpoint = "browse",
      payloadJson = buildJsonObject {
        put("browseId", browseId)
        put("context", buildWebRemixContext())
      }.toString(),
    ) ?: throw IllegalStateException("Empty YouTube Music response for $browseId")

    val first = parseWebRemixMusicJson(body, ytMusic)
    val entries = first.entries.toMutableList()
    var nextToken = first.continuationToken
    var rounds = 0
    while (!nextToken.isNullOrBlank() && rounds < 40 && entries.size < 3000) {
      rounds++
      val encTok = java.net.URLEncoder.encode(nextToken, "UTF-8")
      val moreBody = postWebRemix(
        endpoint = "browse",
        payloadJson = buildJsonObject {
          put("context", buildWebRemixContext())
        }.toString(),
        queryString = "ctoken=$encTok&continuation=$encTok&type=next&prettyPrint=false",
      ) ?: break
      val moreParsed = parseWebRemixMusicJson(moreBody, ytMusic)
      val known = entries.map { it.url }.toHashSet()
      val fresh = moreParsed.entries.filter { it.url !in known }
      if (fresh.isEmpty()) break
      entries.addAll(fresh)
      nextToken = moreParsed.continuationToken
    }

    val uniqueEntries = entries.distinctBy { it.url }
    if (uniqueEntries.isEmpty()) {
      throw IllegalStateException("No tracks found in YouTube Music playlist $listId")
    }

    val thumb = (first.playlistThumb ?: uniqueEntries.firstOrNull()?.thumbnail)
      ?.let { upgradeYouTubeThumbnailUrl(it, null) }
    val resolvedTitle = first.playlistTitle?.takeIf { it.isNotBlank() }
      ?: first.artistTitle?.takeIf { it.isNotBlank() }
      ?: "YouTube Music Playlist"

    return MediaInfo(
      url = rawUrl.trim(),
      title = resolvedTitle,
      uploader = first.playlistAuthor?.removeSuffix(" - Topic") ?: uniqueEntries.firstOrNull()?.uploader,
      thumbnail = thumb,
      durationSec = uniqueEntries.mapNotNull { it.durationSec }.takeIf { it.isNotEmpty() }?.sum(),
      isPlaylist = true,
      entries = uniqueEntries,
      isAudioCentric = true,
      playlistId = listId,
    )
  }

  internal fun parseWebRemixMusicJson(rawJson: String, ytMusic: Boolean = true): ParsedMusicPage {
    val root = json.parseToJsonElement(rawJson).jsonObject
    var plTitle: String? = null
    var artistTitle: String? = null
    var plAuthor: String? = null
    var plThumb: String? = null
    var contToken: String? = null
    val entries = mutableListOf<PlaylistEntry>()

    fun extractText(obj: kotlinx.serialization.json.JsonElement?): String? {
      val jo = obj as? JsonObject ?: return null
      jo.str("simpleText")?.let { if (it.isNotBlank()) return it }
      val runs = jo["runs"] as? JsonArray ?: return null
      return runs.mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("").takeIf { it.isNotBlank() }
    }

    fun parseDurationText(txt: String?): Long? {
      if (txt.isNullOrBlank()) return null
      val match = Regex("""\b(\d{1,2}:\d{2}(?::\d{2})?)\b""").find(txt) ?: return null
      val parts = match.groupValues[1].split(":").mapNotNull { it.toLongOrNull() }
      return when (parts.size) {
        2 -> parts[0] * 60L + parts[1]
        3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
        else -> null
      }
    }

    fun bestThumb(thumbContainer: kotlinx.serialization.json.JsonElement?): String? {
      val tc = thumbContainer as? JsonObject ?: return null
      val nested = (tc["musicThumbnailRenderer"] as? JsonObject)?.get("thumbnail") as? JsonObject ?: tc
      val arr = nested["thumbnails"] as? JsonArray ?: return null
      return arr.mapNotNull { it as? JsonObject }
        .maxByOrNull { maxOf(it.int("width") ?: 0, it.int("height") ?: 0) }
        ?.str("url")
    }

    fun extractVideoIdFromElement(el: kotlinx.serialization.json.JsonElement?): String? {
      when (el) {
        is JsonObject -> {
          (el["watchEndpoint"] as? JsonObject)?.str("videoId")?.takeIf { it.length == 11 }?.let { return it }
          el.str("videoId")?.takeIf { it.length == 11 }?.let { return it }
          for ((_, v) in el) {
            extractVideoIdFromElement(v)?.let { return it }
          }
        }
        is JsonArray -> {
          for (item in el) {
            extractVideoIdFromElement(item)?.let { return it }
          }
        }
        else -> Unit
      }
      return null
    }

    fun parseMusicResponsiveItem(item: JsonObject) {
      val vid = (item["playlistItemData"] as? JsonObject)?.str("videoId")?.takeIf { it.length == 11 }
        ?: extractVideoIdFromElement(item["overlay"])
        ?: extractVideoIdFromElement(item["flexColumns"])
        ?: return
      val flexCols = item["flexColumns"] as? JsonArray
      val titleText = flexCols?.getOrNull(0)
        ?.let { (it as? JsonObject)?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject }
        ?.get("text")?.let(::extractText)
        ?: "Track ${entries.size + 1}"
      val subRaw = flexCols?.getOrNull(1)
        ?.let { (it as? JsonObject)?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject }
        ?.get("text")?.let(::extractText)
      val subParts = subRaw?.split("•")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
      val author = subParts.firstOrNull { p ->
        val low = p.lowercase()
        !Regex("""^\d{1,2}:\d{2}""").containsMatchIn(p) &&
          !low.endsWith("views") && !low.endsWith("plays") &&
          low != "song" && low != "video" && low != "single" && low != "ep" && low != "album"
      }?.removeSuffix(" - Topic")
      val fixedDur = (item["fixedColumns"] as? JsonArray)
        ?.firstOrNull()
        ?.let { (it as? JsonObject)?.get("musicResponsiveListItemFixedColumnRenderer") as? JsonObject }
        ?.get("text")?.let(::extractText)
        ?.let(::parseDurationText)
      val dur = fixedDur ?: subParts.firstNotNullOfOrNull(::parseDurationText)
      val thumb = bestThumb(item["thumbnail"]) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
      val itemUrl = if (ytMusic) "https://music.youtube.com/watch?v=$vid" else "https://www.youtube.com/watch?v=$vid"
      entries.add(
        PlaylistEntry(
          id = vid,
          title = titleText,
          url = itemUrl,
          durationSec = dur,
          thumbnail = upgradeYouTubeThumbnailUrl(thumb, null),
          uploader = author,
        )
      )
    }

    fun walk(node: kotlinx.serialization.json.JsonElement?) {
      when (node) {
        is JsonObject -> {
          (node["musicImmersiveHeaderRenderer"] as? JsonObject)?.let { hdr ->
            if (artistTitle == null) artistTitle = extractText(hdr["title"])
            if (plThumb == null) plThumb = bestThumb(hdr["thumbnail"])
          }
          (node["musicVisualHeaderRenderer"] as? JsonObject)?.let { hdr ->
            if (artistTitle == null) artistTitle = extractText(hdr["title"])
            if (plThumb == null) plThumb = bestThumb(hdr["thumbnail"])
          }
          (node["musicResponsiveHeaderRenderer"] as? JsonObject)?.let { hdr ->
            if (plTitle == null) plTitle = extractText(hdr["title"])
            if (plAuthor == null) {
              plAuthor = extractText(hdr["straplineTextOne"])
                ?: extractText(hdr["subtitle"])?.split("•")?.firstOrNull()?.trim()
            }
            if (plThumb == null) plThumb = bestThumb(hdr["thumbnail"])
          }
          (node["musicDetailHeaderRenderer"] as? JsonObject)?.let { hdr ->
            if (plTitle == null) plTitle = extractText(hdr["title"])
            if (plAuthor == null) plAuthor = extractText(hdr["subtitle"])?.split("•")?.firstOrNull()?.trim()
            if (plThumb == null) plThumb = bestThumb(hdr["thumbnail"])
          }
          (node["musicHeaderRenderer"] as? JsonObject)?.let { hdr ->
            if (plTitle == null) plTitle = extractText(hdr["title"])
          }
          (node["playlistPanelRenderer"] as? JsonObject)?.let { panel ->
            if (plTitle == null) plTitle = panel.str("title") ?: extractText(panel["title"])
            if (plAuthor == null) plAuthor = extractText(panel["ownerName"])
          }
          (node["playlistHeaderRenderer"] as? JsonObject)?.let { hdr ->
            if (plTitle == null) plTitle = extractText(hdr["title"])
            if (plAuthor == null) plAuthor = extractText(hdr["ownerText"])
          }
          (node["nextContinuationData"] as? JsonObject)?.str("continuation")?.takeIf { it.isNotBlank() }?.let {
            if (contToken == null) contToken = it
          }
          (node["continuationItemRenderer"] as? JsonObject)?.let { cir ->
            val tok = ((cir["continuationEndpoint"] as? JsonObject)?.get("continuationCommand") as? JsonObject)
              ?.str("token")?.takeIf { it.isNotBlank() }
            if (tok != null && contToken == null) contToken = tok
          }
          (node["musicResponsiveListItemRenderer"] as? JsonObject)?.let { item ->
            parseMusicResponsiveItem(item)
            return
          }
          (node["musicTwoRowItemRenderer"] as? JsonObject)?.let { item ->
            val navVid = ((item["navigationEndpoint"] as? JsonObject)?.get("watchEndpoint") as? JsonObject)
              ?.str("videoId")?.takeIf { it.length == 11 }
            if (navVid != null) {
              val title = extractText(item["title"]) ?: "Track ${entries.size + 1}"
              val author = extractText(item["subtitle"])?.split("•")?.firstOrNull()?.trim()?.removeSuffix(" - Topic")
              val thumb = bestThumb(item["thumbnailRenderer"]) ?: "https://i.ytimg.com/vi/$navVid/hqdefault.jpg"
              val itemUrl = if (ytMusic) "https://music.youtube.com/watch?v=$navVid" else "https://www.youtube.com/watch?v=$navVid"
              entries.add(
                PlaylistEntry(
                  id = navVid,
                  title = title,
                  url = itemUrl,
                  durationSec = null,
                  thumbnail = upgradeYouTubeThumbnailUrl(thumb, null),
                  uploader = author,
                )
              )
            }
            return
          }
          (node["playlistVideoRenderer"] as? JsonObject)?.let { item ->
            val vid = item.str("videoId")
            if (!vid.isNullOrBlank()) {
              val title = extractText(item["title"]) ?: "Track ${entries.size + 1}"
              val author = extractText(item["shortBylineText"])?.removeSuffix(" - Topic")
              val dur = item.str("lengthSeconds")?.toLongOrNull()
                ?: parseDurationText(extractText(item["lengthText"]))
              val thumb = bestThumb(item["thumbnail"]) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
              val itemUrl = if (ytMusic) "https://music.youtube.com/watch?v=$vid" else "https://www.youtube.com/watch?v=$vid"
              entries.add(
                PlaylistEntry(
                  id = vid,
                  title = title,
                  url = itemUrl,
                  durationSec = dur,
                  thumbnail = thumb,
                  uploader = author,
                )
              )
            }
            return
          }
          (node["playlistPanelVideoRenderer"] as? JsonObject)?.let { item ->
            val vid = item.str("videoId")
            if (!vid.isNullOrBlank()) {
              val title = extractText(item["title"]) ?: "Track ${entries.size + 1}"
              val author = (extractText(item["shortBylineText"]) ?: extractText(item["longBylineText"]))?.removeSuffix(" - Topic")
              val dur = parseDurationText(extractText(item["lengthText"]))
              val thumb = bestThumb(item["thumbnail"]) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
              val itemUrl = if (ytMusic) "https://music.youtube.com/watch?v=$vid" else "https://www.youtube.com/watch?v=$vid"
              entries.add(
                PlaylistEntry(
                  id = vid,
                  title = title,
                  url = itemUrl,
                  durationSec = dur,
                  thumbnail = thumb,
                  uploader = author,
                )
              )
            }
            return
          }
          for ((_, v) in node) walk(v)
        }
        is JsonArray -> node.forEach(::walk)
        else -> Unit
      }
    }

    walk(root)
    return ParsedMusicPage(
      playlistTitle = plTitle,
      artistTitle = artistTitle,
      playlistAuthor = plAuthor,
      playlistThumb = plThumb,
      entries = entries,
      continuationToken = contToken,
    )
  }

  private fun fetchPlaylistViaInnertube(
    rawUrl: String,
    listId: String,
    seedVideoId: String?,
    ytMusic: Boolean,
  ): MediaInfo {
    val entries = mutableListOf<PlaylistEntry>()
    var playlistTitle: String? = null
    var playlistAuthor: String? = null
    var playlistThumb: String? = null
    var lastContinuation: String? = null

    fun postWebInnertube(endpoint: String, payloadJson: String): String? = runCatching {
      val reqBuilder = Request.Builder()
        .url("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
        .header("User-Agent", DESKTOP_USER_AGENT)
        .header("Content-Type", "application/json")
      cachedVisitorData?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("X-Goog-Visitor-Id", it) }
      val req = reqBuilder
        .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()
      httpClient.newCall(req).execute().use { resp -> if (resp.isSuccessful) resp.body?.string() else null }
    }.getOrNull()

    // Strategy A: Innertube /next endpoint (uses WEB_REMIX for YT Music -> 50 tracks vs 25!)
    if (seedVideoId != null || listId.startsWith("RD")) {
      runCatching {
        val nextPayload = buildJsonObject {
          if (seedVideoId != null) put("videoId", seedVideoId)
          put("playlistId", listId)
          put("context", if (ytMusic) buildWebRemixContext() else buildWebContext())
        }.toString()
        val bodyStr = if (ytMusic) postWebRemix("next", nextPayload) else postWebInnertube("next", nextPayload)
        if (!bodyStr.isNullOrBlank()) {
          val parsed = parseWebRemixMusicJson(bodyStr, ytMusic)
          if (parsed.entries.isNotEmpty()) {
            playlistTitle = parsed.playlistTitle ?: parsed.artistTitle
            playlistAuthor = parsed.playlistAuthor
            playlistThumb = parsed.playlistThumb
            lastContinuation = parsed.continuationToken
            entries.addAll(parsed.entries)
          }
        }
      }
    }

    // Strategy B: Innertube /browse endpoint (works for PL..., OLAK5uy_..., MPREb_..., VL...)
    if (entries.isEmpty()) {
      val browseId = when {
        listId.startsWith("MPREb_") || listId.startsWith("MPAD") || listId.startsWith("VL") -> listId
        else -> "VL$listId"
      }
      runCatching {
        val payload = buildJsonObject {
          put("browseId", browseId)
          put("context", if (ytMusic) buildWebRemixContext() else buildWebContext())
        }.toString()
        val bodyStr = if (ytMusic) postWebRemix("browse", payload) else postWebInnertube("browse", payload)
        if (!bodyStr.isNullOrBlank()) {
          val parsed = parseWebRemixMusicJson(bodyStr, ytMusic)
          if (parsed.entries.isNotEmpty()) {
            playlistTitle = parsed.playlistTitle ?: parsed.artistTitle ?: playlistTitle
            playlistAuthor = parsed.playlistAuthor ?: playlistAuthor
            playlistThumb = parsed.playlistThumb ?: playlistThumb
            lastContinuation = parsed.continuationToken
            entries.addAll(parsed.entries)
          }
        }
      }
    }

    // Load beyond the first page: Mixes via repeated /next seeded by the last track,
    // regular playlists / albums via continuation token.
    if (entries.isNotEmpty() && listId.startsWith("RD") && !listId.startsWith("RDCLAK5uy_")) {
      var rounds = 0
      while (rounds < 12 && entries.size < 300) {
        rounds++
        val lastId = extractVideoId(entries.last().url) ?: break
        val payload = buildJsonObject {
          put("videoId", lastId)
          put("playlistId", listId)
          put("context", if (ytMusic) buildWebRemixContext() else buildWebContext())
        }.toString()
        val body = if (ytMusic) postWebRemix("next", payload) else postWebInnertube("next", payload)
        if (body.isNullOrBlank()) break
        val more = runCatching { parseWebRemixMusicJson(body, ytMusic).entries }.getOrDefault(emptyList())
        val known = entries.map { it.url }.toHashSet()
        val fresh = more.filter { it.url !in known }
        if (fresh.isEmpty()) break
        entries.addAll(fresh)
      }
    } else if (entries.isNotEmpty()) {
      var rounds = 0
      while (!lastContinuation.isNullOrBlank() && rounds < 40 && entries.size < 3000) {
        rounds++
        val token = lastContinuation ?: break
        val body = if (ytMusic) {
          val encTok = java.net.URLEncoder.encode(token, "UTF-8")
          postWebRemix(
            "browse",
            buildJsonObject { put("context", buildWebRemixContext()) }.toString(),
            "ctoken=$encTok&continuation=$encTok&type=next&prettyPrint=false",
          )
        } else {
          postWebInnertube(
            "browse",
            buildJsonObject {
              put("continuation", token)
              put("context", buildWebContext())
            }.toString(),
          )
        } ?: break
        val parsedMore = runCatching { parseWebRemixMusicJson(body, ytMusic) }.getOrNull() ?: break
        val known = entries.map { it.url }.toHashSet()
        val fresh = parsedMore.entries.filter { it.url !in known }
        if (fresh.isEmpty()) break
        entries.addAll(fresh)
        lastContinuation = parsedMore.continuationToken
      }
    }

    val uniqueEntries = entries.distinctBy { it.url }
    if (uniqueEntries.isEmpty()) {
      throw IllegalStateException("No tracks found in playlist $listId")
    }

    val resolvedTitle = playlistTitle?.takeIf { it.isNotBlank() }
      ?: if (ytMusic) "YouTube Music Playlist" else "YouTube Playlist"

    return MediaInfo(
      url = rawUrl.trim(),
      title = resolvedTitle,
      uploader = playlistAuthor?.removeSuffix(" - Topic") ?: uniqueEntries.firstOrNull()?.uploader,
      thumbnail = (playlistThumb ?: uniqueEntries.firstOrNull()?.thumbnail)?.let { upgradeYouTubeThumbnailUrl(it, null) },
      durationSec = uniqueEntries.mapNotNull { it.durationSec }.takeIf { it.isNotEmpty() }?.sum(),
      isPlaylist = true,
      entries = uniqueEntries,
      isAudioCentric = ytMusic || listId.startsWith("OLAK5uy_") || listId.startsWith("MPREb_") || listId.startsWith("RDAMVM") || listId.startsWith("RDCLAK5uy_"),
      playlistId = listId,
    )
  }

  internal fun parseInnertubePlaylistJson(
    rawJson: String,
    ytMusic: Boolean,
  ): Pair<Triple<String?, String?, String?>, List<PlaylistEntry>> {
    val root = json.parseToJsonElement(rawJson).jsonObject
    var plTitle: String? = null
    var plAuthor: String? = null
    var plThumb: String? = null
    val entries = mutableListOf<PlaylistEntry>()

    // Check metadata / header for playlist title
    val metadataTitle = ((root["metadata"] as? JsonObject)
      ?.get("playlistMetadataRenderer") as? JsonObject)
      ?.str("title")
    if (!metadataTitle.isNullOrBlank()) plTitle = metadataTitle

    fun extractText(obj: kotlinx.serialization.json.JsonElement?): String? {
      val jo = obj as? JsonObject ?: return null
      jo.str("simpleText")?.let { return it }
      val runs = jo["runs"] as? JsonArray ?: return null
      return runs.mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("").takeIf { it.isNotBlank() }
    }

    fun parseDurationText(txt: String?): Long? {
      if (txt.isNullOrBlank()) return null
      val parts = txt.trim().split(":").mapNotNull { it.trim().toLongOrNull() }
      return when (parts.size) {
        2 -> parts[0] * 60L + parts[1]
        3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
        else -> null
      }
    }

    fun walk(node: kotlinx.serialization.json.JsonElement?) {
      when (node) {
        is JsonObject -> {
          (node["playlistPanelRenderer"] as? JsonObject)?.let { panel ->
            if (plTitle == null) plTitle = panel.str("title") ?: extractText(panel["title"])
            if (plAuthor == null) plAuthor = extractText(panel["ownerName"])
          }
          (node["playlistHeaderRenderer"] as? JsonObject)?.let { hdr ->
            if (plTitle == null) plTitle = extractText(hdr["title"])
            if (plAuthor == null) plAuthor = extractText(hdr["ownerText"])
          }
          (node["playlistVideoRenderer"] as? JsonObject)?.let { item ->
            val vid = item.str("videoId")
            if (!vid.isNullOrBlank()) {
              val title = extractText(item["title"]) ?: "Track ${entries.size + 1}"
              val author = extractText(item["shortBylineText"])?.removeSuffix(" - Topic")
              val dur = item.str("lengthSeconds")?.toLongOrNull()
                ?: parseDurationText(extractText(item["lengthText"]))
              val thumb = ((item["thumbnail"] as? JsonObject)?.get("thumbnails") as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                ?.maxByOrNull { it.int("height") ?: 0 }
                ?.str("url")
                ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
              val itemUrl = if (ytMusic) "https://music.youtube.com/watch?v=$vid" else "https://www.youtube.com/watch?v=$vid"
              entries.add(
                PlaylistEntry(
                  id = vid,
                  title = title,
                  url = itemUrl,
                  durationSec = dur,
                  thumbnail = thumb,
                  uploader = author,
                )
              )
            }
          }
          (node["playlistPanelVideoRenderer"] as? JsonObject)?.let { item ->
            val vid = item.str("videoId")
            if (!vid.isNullOrBlank()) {
              val title = extractText(item["title"]) ?: "Track ${entries.size + 1}"
              val author = (extractText(item["shortBylineText"]) ?: extractText(item["longBylineText"]))?.removeSuffix(" - Topic")
              val dur = parseDurationText(extractText(item["lengthText"]))
              val thumb = ((item["thumbnail"] as? JsonObject)?.get("thumbnails") as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                ?.maxByOrNull { it.int("height") ?: 0 }
                ?.str("url")
                ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
              val itemUrl = if (ytMusic) "https://music.youtube.com/watch?v=$vid" else "https://www.youtube.com/watch?v=$vid"
              entries.add(
                PlaylistEntry(
                  id = vid,
                  title = title,
                  url = itemUrl,
                  durationSec = dur,
                  thumbnail = thumb,
                  uploader = author,
                )
              )
            }
          }
          for ((_, v) in node) walk(v)
        }
        is JsonArray -> node.forEach(::walk)
        else -> Unit
      }
    }

    walk(root)
    return Triple(plTitle, plAuthor, plThumb) to entries
  }

  fun download(
    processId: String,
    rawUrl: String,
    options: DownloadOptions,
    outDir: File,
    onProgress: (Float, Long, String) -> Unit,
  ): List<File> {
    ensureInit()
    canceledIds.remove(processId)
    outDir.mkdirs()

    val url = normalizeUrl(rawUrl)
    onProgress(-1f, 0, "Preparing stream…")

    var data = extractSingleVideo(url, forceRefresh = false)
    checkCanceled(processId)

    val desiredTitle = options.customTitle?.trim()?.takeIf { it.isNotEmpty() } ?: data.title
    val safeTitle = sanitizeFileName(desiredTitle).take(100)
    val idSuffix = if (options.customTitle.isNullOrBlank()) {
      data.videoId.takeIf { it.isNotBlank() }?.let { " [$it]" } ?: ""
    } else {
      ""
    }
    val baseName = "$safeTitle$idSuffix"

    return try {
      when (options.type) {
        MediaType.AUDIO -> downloadAudio(processId, data, options, desiredTitle, outDir, baseName, onProgress)
        MediaType.VIDEO -> downloadVideo(processId, data, options.videoHeight, outDir, baseName, onProgress)
      }
    } catch (e: ExpiredStreamUrlException) {
      // Signed URL expired after a long pause; refresh once and resume from current byte offset!
      checkCanceled(processId)
      data = extractSingleVideo(url, forceRefresh = true)
      when (options.type) {
        MediaType.AUDIO -> downloadAudio(processId, data, options, desiredTitle, outDir, baseName, onProgress)
        MediaType.VIDEO -> downloadVideo(processId, data, options.videoHeight, outDir, baseName, onProgress)
      }
    }
  }

  private class ExpiredStreamUrlException(message: String) : IOException(message)

  private fun extractSingleVideo(url: String, forceRefresh: Boolean): YtExtractedData {
    var resolvedUrl = url
    var videoId = extractVideoId(resolvedUrl)
    if (videoId == null) {
      runCatching {
        val req = Request.Builder().url(resolvedUrl).header("User-Agent", DESKTOP_USER_AGENT).build()
        httpClient.newCall(req).execute().use { resp ->
          resolvedUrl = resp.request.url.toString()
        }
      }
      videoId = extractVideoId(resolvedUrl)
    }
    if (!forceRefresh && videoId != null) {
      videoCache[videoId]?.takeIf { System.currentTimeMillis() - it.timestampMs < CACHE_TTL_MS }?.let {
        return it
      }
    }

    if (videoId != null) {
      val visitorData = fetchVisitorData(videoId, forceRefresh = forceRefresh)

      // 1. Primary: YouTube Innertube ANDROID_VR (1.65.10) — returns muxed + adaptive 4K/1080p MP4/M4A/Opus
      val vrData = runCatching {
        fetchViaInnertube(
          videoId = videoId,
          watchUrl = url,
          clientName = "ANDROID_VR",
          clientVersion = "1.65.10",
          deviceMake = "Oculus",
          deviceModel = "Quest 3",
          osName = "Android",
          osVersion = "12L",
          androidSdkVersion = 32,
          userAgent = VR_USER_AGENT,
          visitorData = visitorData,
        )
      }.getOrNull()

      val vrHasMuxed = vrData?.streams?.any { it.isVideo && it.isAudio } == true
      val vrHasAudio = vrData?.streams?.any { it.isAudio } == true
      val vrHasVideo = vrData?.streams?.any { it.isVideo } == true

      // 2. Secondary: ANDROID (20.10.38) when VR fails or lacks muxed fallback
      val androidData = if (vrData == null || !vrHasMuxed || !vrHasAudio || !vrHasVideo) {
        runCatching {
          fetchViaInnertube(
            videoId = videoId,
            watchUrl = url,
            clientName = "ANDROID",
            clientVersion = "20.10.38",
            deviceMake = "Google",
            deviceModel = "Pixel 8",
            osName = "Android",
            osVersion = "14",
            androidSdkVersion = 34,
            userAgent = ANDROID_USER_AGENT,
            visitorData = visitorData,
          )
        }.getOrNull()
      } else null

      // 3. Tertiary: IOS (20.03.02) if both VR & ANDROID failed
      val iosData = if (vrData == null && androidData == null) {
        runCatching {
          fetchViaInnertube(
            videoId = videoId,
            watchUrl = url,
            clientName = "IOS",
            clientVersion = "20.03.02",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.2.1.22C161",
            androidSdkVersion = null,
            userAgent = IOS_USER_AGENT,
            visitorData = visitorData,
          )
        }.getOrNull()
      } else null

      // 4. Quaternary: VISIONOS (0.1) with visitorData if all mobile clients failed
      val visionData = if (vrData == null && androidData == null && iosData == null) {
        runCatching {
          fetchViaInnertube(
            videoId = videoId,
            watchUrl = url,
            clientName = "VISIONOS",
            clientVersion = "0.1",
            deviceMake = "Apple",
            deviceModel = "RealityDevice14,1",
            osName = "visionOS",
            osVersion = "1.3.21O771",
            androidSdkVersion = null,
            userAgent = VISIONOS_USER_AGENT,
            visitorData = visitorData,
          )
        }.getOrNull()
      } else null

      val baseMeta = vrData ?: androidData ?: iosData ?: visionData
      if (baseMeta != null) {
        val muxedStreams = buildList {
          vrData?.streams?.filter { it.isVideo && it.isAudio }?.let(::addAll)
          androidData?.streams?.filter { it.isVideo && it.isAudio }?.let(::addAll)
        }
        val combinedStreams = buildList {
          addAll(muxedStreams)
          vrData?.streams?.let(::addAll)
          androidData?.streams?.let(::addAll)
          iosData?.streams?.let(::addAll)
          visionData?.streams?.let(::addAll)
        }.distinctBy { it.url }

        if (combinedStreams.isNotEmpty()) {
          val combined = baseMeta.copy(streams = combinedStreams)
          videoCache[videoId] = combined
          return combined
        }
      }
    }

    // 3. Fallback: NewPipeExtractor
    val info = StreamInfo.getInfo(ServiceList.YouTube, url)
    val streams = mutableListOf<YtStream>()
    for (v in info.videoStreams) {
      if (!v.isUrl) continue
      val h = v.height.takeIf { it > 0 } ?: 360
      streams.add(
        YtStream(
          itag = v.itag,
          url = v.content,
          mimeType = v.format?.mimeType ?: "video/mp4",
          height = h,
          bitrate = v.bitrate,
          contentLength = -1L,
          isVideo = true,
          isAudio = true,
          isMp4 = v.format == MediaFormat.MPEG_4,
          isM4a = false,
          userAgent = DESKTOP_USER_AGENT,
        )
      )
    }
    for (v in info.videoOnlyStreams) {
      if (!v.isUrl) continue
      val h = v.height.takeIf { it > 0 } ?: 360
      streams.add(
        YtStream(
          itag = v.itag,
          url = v.content,
          mimeType = v.format?.mimeType ?: "video/mp4",
          height = h,
          bitrate = v.bitrate,
          contentLength = -1L,
          isVideo = true,
          isAudio = false,
          isMp4 = v.format == MediaFormat.MPEG_4,
          isM4a = false,
          userAgent = DESKTOP_USER_AGENT,
        )
      )
    }
    for (a in info.audioStreams) {
      if (!a.isUrl) continue
      streams.add(
        YtStream(
          itag = a.itag,
          url = a.content,
          mimeType = a.format?.mimeType ?: "audio/mp4",
          height = 0,
          bitrate = a.averageBitrate * 1000,
          contentLength = -1L,
          isVideo = false,
          isAudio = true,
          isMp4 = false,
          isM4a = a.format == MediaFormat.M4A,
          userAgent = DESKTOP_USER_AGENT,
        )
      )
    }

    if (streams.isEmpty()) {
      throw IllegalStateException("No downloadable YouTube streams found.")
    }

    val result = YtExtractedData(
      videoId = info.id ?: (videoId ?: ""),
      url = info.url ?: url,
      title = info.name ?: "YouTube Video",
      uploader = info.uploaderName,
      thumbnail = info.thumbnails.maxByOrNull { it.height }?.url,
      durationSec = info.duration.takeIf { it > 0 },
      streams = streams,
    )
    if (videoId != null) videoCache[videoId] = result
    return result
  }

  private fun fetchVisitorData(videoId: String?, forceRefresh: Boolean = false): String? {
    val now = System.currentTimeMillis()
    if (!forceRefresh) {
      cachedVisitorData?.takeIf { now - cachedVisitorDataTimeMs < CACHE_TTL_MS }?.let { return it }
    }
    val fromSw = runCatching {
      val req = Request.Builder()
        .url("https://www.youtube.com/sw.js_data")
        .header("User-Agent", DESKTOP_USER_AGENT)
        .build()
      httpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) null
        else resp.body?.string()?.let { body ->
          Regex("""Cgt[A-Za-z0-9_%-]+""").find(body)?.value
        }
      }
    }.getOrNull()

    if (!fromSw.isNullOrBlank()) {
      cachedVisitorData = fromSw
      cachedVisitorDataTimeMs = now
      return fromSw
    }

    if (!videoId.isNullOrBlank()) {
      val fromWatch = runCatching {
        val req = Request.Builder()
          .url("https://www.youtube.com/watch?v=$videoId")
          .header("User-Agent", DESKTOP_USER_AGENT)
          .build()
        httpClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) null
          else resp.body?.string()?.let { html ->
            Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""").find(html)?.groupValues?.get(1)
          }
        }
      }.getOrNull()
      if (!fromWatch.isNullOrBlank()) {
        cachedVisitorData = fromWatch
        cachedVisitorDataTimeMs = now
        return fromWatch
      }
    }
    return cachedVisitorData
  }

  private fun fetchViaInnertube(
    videoId: String,
    watchUrl: String,
    clientName: String,
    clientVersion: String,
    deviceMake: String,
    deviceModel: String,
    osName: String,
    osVersion: String,
    androidSdkVersion: Int?,
    userAgent: String,
    visitorData: String? = null,
  ): YtExtractedData {
    val payload = buildJsonObject {
      put("videoId", videoId)
      put("contentCheckOk", true)
      put("racyCheckOk", true)
      put("context", buildJsonObject {
        put("client", buildJsonObject {
          put("clientName", clientName)
          put("clientVersion", clientVersion)
          put("deviceMake", deviceMake)
          put("deviceModel", deviceModel)
          put("osName", osName)
          put("osVersion", osVersion)
          if (androidSdkVersion != null) put("androidSdkVersion", androidSdkVersion)
          if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
          put("hl", "en")
          put("gl", "US")
        })
      })
    }.toString()

    val reqBuilder = Request.Builder()
      .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
      .header("User-Agent", userAgent)
      .header("Content-Type", "application/json")
      .header("Origin", "https://www.youtube.com")
    if (!visitorData.isNullOrBlank()) {
      reqBuilder.header("X-Goog-Visitor-Id", visitorData)
    }
    val req = reqBuilder
      .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
      .build()

    val respJson = httpClient.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) throw IOException("Innertube HTTP ${resp.code}")
      resp.body?.string() ?: throw IOException("Empty Innertube body")
    }

    val root = json.parseToJsonElement(respJson).jsonObject
    val statusObj = root["playabilityStatus"] as? JsonObject
    val status = statusObj?.str("status")
    if (status != "OK") {
      val reason = statusObj?.str("reason") ?: "Status: $status"
      throw IllegalStateException(reason)
    }

    val videoDetails = root["videoDetails"] as? JsonObject
    val title = videoDetails?.str("title") ?: "YouTube Video"
    val author = videoDetails?.str("author")
    val lengthSec = videoDetails?.str("lengthSeconds")?.toLongOrNull()?.takeIf { it > 0 }
    val thumb = ((videoDetails?.get("thumbnail") as? JsonObject)?.get("thumbnails") as? JsonArray)
      ?.mapNotNull { it as? JsonObject }
      ?.maxByOrNull { it.int("height") ?: 0 }
      ?.str("url")
      ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    val streamingData = root["streamingData"] as? JsonObject
      ?: throw IllegalStateException("Missing streamingData")

    val allFormats = mutableListOf<JsonObject>()
    (streamingData["formats"] as? JsonArray)?.mapNotNullTo(allFormats) { it as? JsonObject }
    (streamingData["adaptiveFormats"] as? JsonArray)?.mapNotNullTo(allFormats) { it as? JsonObject }

    val streams = mutableListOf<YtStream>()
    for (fmt in allFormats) {
      val streamUrl = fmt.str("url") ?: continue
      val mime = fmt.str("mimeType") ?: ""
      val itag = fmt.int("itag") ?: 0
      val rawW = fmt.int("width") ?: 0
      val rawH = fmt.int("height") ?: 0
      val height = if (rawW > 0 && rawH > 0) minOf(rawW, rawH) else rawH
      val bitrate = fmt.int("averageBitrate") ?: fmt.int("bitrate") ?: 0
      val clen = fmt.str("contentLength")?.toLongOrNull() ?: -1L

      val isVideo = mime.startsWith("video/")
      val isAudio = mime.startsWith("audio/") || (isVideo && "mp4a" in mime)
      val isMp4 = mime.startsWith("video/mp4")
      val isM4a = mime.startsWith("audio/mp4")

      streams.add(
        YtStream(
          itag = itag,
          url = streamUrl,
          mimeType = mime,
          height = height,
          bitrate = bitrate,
          contentLength = clen,
          isVideo = isVideo,
          isAudio = isAudio,
          isMp4 = isMp4,
          isM4a = isM4a,
          userAgent = userAgent,
        )
      )
    }

    if (streams.isEmpty()) {
      throw IllegalStateException("No direct URLs in Innertube response")
    }

    return YtExtractedData(
      videoId = videoId,
      url = watchUrl,
      title = title,
      uploader = author,
      thumbnail = thumb,
      durationSec = lengthSec,
      streams = streams,
    )
  }

  private fun downloadAudio(
    processId: String,
    data: YtExtractedData,
    options: DownloadOptions,
    desiredTitle: String,
    outDir: File,
    baseName: String,
    onProgress: (Float, Long, String) -> Unit,
  ): List<File> {
    val format = options.audioFormat
    val audio = if (format == AudioFormat.MP3 || format == AudioFormat.M4A) {
      pickBestM4aAudio(data.streams) ?: pickBestAudio(data.streams, format)
    } else {
      pickBestAudio(data.streams, format)
    } ?: throw IllegalStateException("No audio stream found for this video")

    var ext = format.ext
    var mimeType = when (format) {
      AudioFormat.MP3 -> "audio/mpeg"
      AudioFormat.M4A -> "audio/mp4"
      AudioFormat.OPUS -> "audio/ogg"
    }
    val workDir = getWorkDir(outDir)
    val tempOut = File(workDir, "yt_audio_$processId.$ext")

    if (audio.isVideo) {
      val tempMuxed = File(workDir, "yt_muxed_audio_$processId.mp4")
      downloadStreamToFile(processId, audio.url, audio.userAgent, audio.contentLength, tempMuxed, 0f, 90f, onProgress)
      onProgress(93f, 0, "Extracting pure audio track…")
      val extractedOk = if (format == AudioFormat.MP3) {
        extractAdtsAudioFromMp4(tempMuxed, tempOut) || extractAudioTrackFromMp4(tempMuxed, tempOut)
      } else {
        extractAudioTrackFromMp4(tempMuxed, tempOut)
      }
      if (!extractedOk) {
        tempMuxed.copyTo(tempOut, overwrite = true)
      }
      tempMuxed.delete()
    } else {
      try {
        downloadStreamToFile(processId, audio.url, audio.userAgent, audio.contentLength, tempOut, 0f, 92f, onProgress)
      } catch (e: ExpiredStreamUrlException) {
        tempOut.delete()
        val altAudio = data.streams.firstOrNull { !it.isVideo && it.isAudio && it.url != audio.url && it.userAgent != audio.userAgent }
        if (altAudio != null) {
          val altRes = runCatching {
            downloadStreamToFile(processId, altAudio.url, altAudio.userAgent, altAudio.contentLength, tempOut, 0f, 92f, onProgress)
          }
          val altErr = altRes.exceptionOrNull()
          if (altErr is InterruptedException) throw altErr
          if (altErr != null) {
            tempOut.delete()
            val muxedFallback = data.streams.firstOrNull { it.isVideo && it.isAudio } ?: throw e
            val tempMuxed = File(workDir, "yt_muxed_audio_$processId.mp4")
            downloadStreamToFile(processId, muxedFallback.url, muxedFallback.userAgent, muxedFallback.contentLength, tempMuxed, 0f, 90f, onProgress)
            if (!extractAudioTrackFromMp4(tempMuxed, tempOut)) {
              tempMuxed.copyTo(tempOut, overwrite = true)
            }
            tempMuxed.delete()
          }
        } else {
          val muxedFallback = data.streams.firstOrNull { it.isVideo && it.isAudio } ?: throw e
          val tempMuxed = File(workDir, "yt_muxed_audio_$processId.mp4")
          downloadStreamToFile(processId, muxedFallback.url, muxedFallback.userAgent, muxedFallback.contentLength, tempMuxed, 0f, 90f, onProgress)
          if (!extractAudioTrackFromMp4(tempMuxed, tempOut)) {
            tempMuxed.copyTo(tempOut, overwrite = true)
          }
          tempMuxed.delete()
        }
      }
      if (isMp4Container(tempOut)) {
        if (format == AudioFormat.MP3) {
          val tempAdts = File(workDir, "yt_adts_$processId.aac")
          if (extractAdtsAudioFromMp4(tempOut, tempAdts)) {
            tempAdts.copyTo(tempOut, overwrite = true)
            tempAdts.delete()
          } else {
            tempAdts.delete()
            val tempCleanM4a = File(workDir, "yt_clean_m4a_$processId.m4a")
            if (extractAudioTrackFromMp4(tempOut, tempCleanM4a)) {
              tempCleanM4a.copyTo(tempOut, overwrite = true)
            }
            tempCleanM4a.delete()
          }
        } else {
          val tempCleanM4a = File(workDir, "yt_clean_m4a_$processId.m4a")
          if (extractAudioTrackFromMp4(tempOut, tempCleanM4a)) {
            tempCleanM4a.copyTo(tempOut, overwrite = true)
          }
          tempCleanM4a.delete()
        }
      } else if (format == AudioFormat.MP3 && isWebmOrOggContainer(tempOut)) {
        // Avoid mislabeling a WebM/Opus container as .mp3 when no M4A/AAC stream was available
        ext = "opus"
        mimeType = "audio/ogg"
      }
    }

    val savedFiles = mutableListOf<File>()
    if (options.embedCoverArt) {
      onProgress(96f, 0, "Adding Music Cover & metadata…")
      val thumbUrl = options.thumbnailUrl
        ?: upgradeYouTubeThumbnailUrl(data.thumbnail, data.videoId)
      val coverPair = thumbUrl?.let { fetchCoverArtBytes(it, data.videoId) }
      val artist = (options.artistName ?: data.uploader)?.removeSuffix(" - Topic")
      val album = options.albumName
      if (format == AudioFormat.MP3 && ext == "mp3") {
        embedId3v2CoverAndMetadata(
          audioFile = tempOut,
          title = desiredTitle,
          artist = artist,
          album = album,
          coverBytes = coverPair?.first,
          coverMime = coverPair?.second ?: "image/jpeg",
        )
      }
      if (coverPair != null) {
        runCatching {
          val tempCover = File(workDir, "yt_cover_$processId.jpg")
          tempCover.writeBytes(coverPair.first)
          val coverFileName = if (!album.isNullOrBlank()) "cover.jpg" else "$baseName [Cover].jpg"
          val coverFile = publishToPublicDir(tempCover, outDir, coverFileName, coverPair.second)
          tempCover.delete()
          savedFiles.add(coverFile)
        }
      }
    }

    val finalFile = publishToPublicDir(tempOut, outDir, "$baseName.$ext", mimeType)
    tempOut.delete()
    onProgress(100f, 0, "Completed")
    return listOf(finalFile) + savedFiles
  }

  private fun downloadVideo(
    processId: String,
    data: YtExtractedData,
    targetHeight: Int?,
    outDir: File,
    baseName: String,
    onProgress: (Float, Long, String) -> Unit,
  ): List<File> {
    val maxH = targetHeight ?: Int.MAX_VALUE
    val muxedMp4 = data.streams.filter { it.isVideo && it.isAudio && it.isMp4 }
    val videoOnlyMp4 = data.streams.filter { it.isVideo && !it.isAudio && it.isMp4 && "av01" !in it.mimeType }

    val bestMuxed = muxedMp4.filter { snapHeight(it.height) <= maxH }
      .maxWithOrNull(compareBy<YtStream> { snapHeight(it.height) }.thenBy { it.bitrate })
    val bestVideoOnly = videoOnlyMp4.filter { snapHeight(it.height) <= maxH }
      .maxWithOrNull(compareBy<YtStream> { snapHeight(it.height) }.thenBy { it.bitrate })
    val bestAudio = pickBestM4aAudio(data.streams)

    val workDir = getWorkDir(outDir)
    val tempFinal = File(workDir, "yt_final_$processId.mp4")
    var muxedFailed = false

    if (bestMuxed != null && (bestVideoOnly == null || bestAudio == null || snapHeight(bestMuxed.height) >= snapHeight(bestVideoOnly.height))) {
      val muxedCandidates = muxedMp4
        .filter { snapHeight(it.height) <= maxH }
        .sortedWith(compareByDescending<YtStream> { snapHeight(it.height) }.thenByDescending { it.bitrate })
        .distinctBy { it.url }
      for (mc in muxedCandidates) {
        val muxRes = runCatching {
          tempFinal.delete()
          downloadStreamToFile(processId, mc.url, mc.userAgent, mc.contentLength, tempFinal, 0f, 98f, onProgress)
          val finalFile = publishToPublicDir(tempFinal, outDir, "$baseName.mp4", "video/mp4")
          tempFinal.delete()
          onProgress(100f, 0, "Completed")
          listOf(finalFile)
        }
        val err = muxRes.exceptionOrNull()
        if (err is InterruptedException) throw err
        if (muxRes.isSuccess) return muxRes.getOrThrow()
        tempFinal.delete()
        if (err !is ExpiredStreamUrlException) throw (err ?: IOException("Video download failed"))
      }
      // All muxed candidates returned 403/410 — fall through to adaptive video+audio!
      muxedFailed = true
    }

    val preferredVideoOnly = if (muxedFailed) {
      videoOnlyMp4.filter { snapHeight(it.height) <= maxH }
        .maxWithOrNull(compareBy<YtStream> { if (it.userAgent == VR_USER_AGENT) 1 else 0 }.thenBy { snapHeight(it.height) }.thenBy { it.bitrate })
    } else bestVideoOnly

    val vStream = preferredVideoOnly
      ?: data.streams.filter { it.isVideo && !it.isAudio && "av01" !in it.mimeType && snapHeight(it.height) <= maxH }
        .maxWithOrNull(compareBy<YtStream> { snapHeight(it.height) }.thenBy { it.bitrate })
      ?: data.streams.filter { it.isVideo && "av01" !in it.mimeType && snapHeight(it.height) <= maxH }
        .maxWithOrNull(compareBy<YtStream> { snapHeight(it.height) }.thenBy { it.bitrate })
      ?: data.streams.filter { it.isVideo && "av01" !in it.mimeType }
        .maxWithOrNull(compareBy<YtStream> { snapHeight(it.height) }.thenBy { it.bitrate })
      ?: data.streams.firstOrNull { it.isVideo }
      ?: throw IllegalStateException("No video stream found")

    if (bestAudio == null || vStream.isAudio) {
      downloadStreamToFile(processId, vStream.url, vStream.userAgent, vStream.contentLength, tempFinal, 0f, 98f, onProgress)
      val finalFile = publishToPublicDir(tempFinal, outDir, "$baseName.mp4", "video/mp4")
      tempFinal.delete()
      onProgress(100f, 0, "Completed")
      return listOf(finalFile)
    }

    val tmpVideo = File(workDir, "tmp_v_$processId.mp4")
    val tmpAudio = File(workDir, "tmp_a_$processId.m4a")

    try {
      downloadStreamToFile(processId, vStream.url, vStream.userAgent, vStream.contentLength, tmpVideo, 0f, 75f, onProgress)
      checkCanceled(processId)
      downloadStreamToFile(processId, bestAudio.url, bestAudio.userAgent, bestAudio.contentLength, tmpAudio, 75f, 92f, onProgress)
      checkCanceled(processId)
    } catch (e: ExpiredStreamUrlException) {
      tmpVideo.delete()
      tmpAudio.delete()
      val altVideo = videoOnlyMp4.filter { snapHeight(it.height) <= maxH && it.url != vStream.url && it.userAgent != vStream.userAgent }
        .maxWithOrNull(compareBy<YtStream> { snapHeight(it.height) }.thenBy { it.bitrate })
      val altAudio = data.streams.filter { it.isAudio && !it.isVideo && it.isM4a && it.url != bestAudio.url }
        .maxByOrNull { it.bitrate } ?: bestAudio
      val altSucceeded = if (altVideo != null) {
        val altRes = runCatching {
          downloadStreamToFile(processId, altVideo.url, altVideo.userAgent, altVideo.contentLength, tmpVideo, 0f, 75f, onProgress)
          checkCanceled(processId)
          downloadStreamToFile(processId, altAudio.url, altAudio.userAgent, altAudio.contentLength, tmpAudio, 75f, 92f, onProgress)
          checkCanceled(processId)
          true
        }
        val altErr = altRes.exceptionOrNull()
        if (altErr is InterruptedException) throw altErr
        altRes.getOrDefault(false)
      } else false

      if (!altSucceeded) {
        tmpVideo.delete()
        tmpAudio.delete()
        if (!muxedFailed && bestMuxed != null) {
          downloadStreamToFile(processId, bestMuxed.url, bestMuxed.userAgent, bestMuxed.contentLength, tempFinal, 0f, 98f, onProgress)
          val finalFile = publishToPublicDir(tempFinal, outDir, "$baseName.mp4", "video/mp4")
          tempFinal.delete()
          onProgress(100f, 0, "Completed")
          return listOf(finalFile)
        }
        throw e
      }
    }

    onProgress(95f, 0, "Merging video & audio…")
    val muxedOk = runCatching {
      muxVideoAndAudio(tmpVideo, tmpAudio, tempFinal)
      tempFinal.exists() && tempFinal.length() > 0
    }.getOrDefault(false)

    if (!muxedOk) {
      tempFinal.delete()
      val muxedFallbackOk = if (!muxedFailed && bestMuxed != null) {
        val fbRes = runCatching {
          downloadStreamToFile(processId, bestMuxed.url, bestMuxed.userAgent, bestMuxed.contentLength, tempFinal, 92f, 98f, onProgress)
          tempFinal.exists() && tempFinal.length() > 0
        }
        val fbErr = fbRes.exceptionOrNull()
        if (fbErr is InterruptedException) throw fbErr
        fbRes.getOrDefault(false)
      } else false

      if (!muxedFallbackOk) {
        tempFinal.delete()
        tmpVideo.copyTo(tempFinal, overwrite = true)
      }
    }
    val finalFile = publishToPublicDir(tempFinal, outDir, "$baseName.mp4", "video/mp4")
    tmpVideo.delete()
    tmpAudio.delete()
    tempFinal.delete()
    onProgress(100f, 0, "Completed")
    return listOf(finalFile)
  }

  private fun getWorkDir(fallback: File): File {
    val dir = appContext?.cacheDir?.let { File(it, "yt_work") } ?: fallback
    dir.mkdirs()
    return dir
  }

  /**
   * Copies the completed file from internal cacheDir into public Download/SocialDownloader/...
   * Synchronized to prevent filename collisions when multiple concurrent downloads finish at the same millisecond.
   */
  @Synchronized
  fun publishToPublicDir(tempFile: File, outDir: File, fileName: String, mimeType: String): File {
    outDir.mkdirs()
    val directTarget = resolveAvailableFile(outDir, fileName)
    val directSuccess = runCatching {
      FileInputStream(tempFile).use { input ->
        FileOutputStream(directTarget).use { output ->
          input.copyTo(output, 64 * 1024)
        }
      }
      directTarget.exists() && directTarget.length() > 0
    }.getOrDefault(false)

    if (directSuccess) return directTarget

    val ctx = appContext
    if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val downloadsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
      val subPath = outDir.absolutePath.removePrefix(downloadsRoot).trimStart('/', '\\').replace('\\', '/')
      val relPath = if (subPath.isNotEmpty()) "${Environment.DIRECTORY_DOWNLOADS}/$subPath" else Environment.DIRECTORY_DOWNLOADS

      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, directTarget.name)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      val resolver = ctx.contentResolver
      val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      if (uri != null) {
        resolver.openOutputStream(uri)?.use { out ->
          FileInputStream(tempFile).use { input ->
            input.copyTo(out, 64 * 1024)
          }
        }
        val doneValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        resolver.update(uri, doneValues, null, null)

        val actualFile = runCatching {
          resolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DISPLAY_NAME),
            null,
            null,
            null,
          )?.use { cursor ->
            if (cursor.moveToFirst()) {
              val dataPath = cursor.getString(0)
              val displayName = cursor.getString(1)
              when {
                !dataPath.isNullOrBlank() -> File(dataPath)
                !displayName.isNullOrBlank() -> File(outDir, displayName)
                else -> directTarget
              }
            } else directTarget
          } ?: directTarget
        }.getOrDefault(directTarget)

        return actualFile
      }
    }

    throw IOException("Could not save file to Downloads folder.")
  }

  private fun resolveAvailableFile(dir: File, fileName: String): File {
    var candidate = File(dir, fileName)
    if (!candidate.exists()) return candidate
    if (runCatching { candidate.delete() }.getOrDefault(false) && !candidate.exists()) {
      return candidate
    }
    val base = fileName.substringBeforeLast('.')
    val ext = fileName.substringAfterLast('.', "")
    for (i in 1..999) {
      val nextName = if (ext.isNotEmpty()) "$base ($i).$ext" else "$base ($i)"
      candidate = File(dir, nextName)
      if (!candidate.exists()) return candidate
    }
    return candidate
  }

  /**
   * Downloads a YouTube stream in 4 MB HTTP Range chunks with:
   * - Byte-level Pause/Resume (resumes from dest.length() if partial file exists)
   * - 5x Exponential Backoff retry per chunk for slow 3G / packet drops
   * - HTTP 401/403/410 detection to trigger automatic signed-URL refresh
   */
  private fun downloadStreamToFile(
    processId: String,
    streamUrl: String,
    userAgent: String,
    knownContentLength: Long,
    dest: File,
    startPct: Float,
    endPct: Float,
    onProgress: (Float, Long, String) -> Unit,
  ) {
    dest.parentFile?.mkdirs()

    val totalBytes = if (knownContentLength > 0) knownContentLength else probeContentLength(streamUrl, userAgent)
    val chunkSize = 4L * 1024L * 1024L
    var downloaded = if (dest.exists()) dest.length() else 0L

    if (totalBytes > 0 && downloaded >= totalBytes) {
      reportProgress(totalBytes, totalBytes, System.currentTimeMillis(), startPct, endPct, onProgress)
      return
    }
    if (totalBytes in 1 until downloaded) {
      dest.delete()
      downloaded = 0L
    }

    val startTime = System.currentTimeMillis()
    var startOffset = downloaded

    if (totalBytes > 0) {
      var out = FileOutputStream(dest, downloaded > 0)
      try {
        while (downloaded < totalBytes) {
          checkCanceled(processId)
          val endByte = minOf(downloaded + chunkSize - 1, totalBytes - 1)
          var attempt = 0
          while (true) {
            checkCanceled(processId)
            try {
              val req = Request.Builder()
                .url(streamUrl)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=$downloaded-$endByte")
                .build()
              httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403 || resp.code == 410) {
                  throw ExpiredStreamUrlException("HTTP ${resp.code}")
                }
                if (!resp.isSuccessful && resp.code != 206) {
                  throw IOException("HTTP Error ${resp.code}")
                }
                // Guard against servers ignoring Range and returning 200 OK mid-download (prevents file corruption)
                if (downloaded > 0L && resp.code == 200) {
                  runCatching { out.close() }
                  downloaded = 0L
                  startOffset = 0L
                  out = FileOutputStream(dest, false)
                }
                val body = resp.body ?: throw IOException("Empty response body")
                val buf = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                  var read: Int
                  while (input.read(buf).also { read = it } != -1) {
                    checkCanceled(processId)
                    out.write(buf, 0, read)
                    downloaded += read
                    reportProgress(downloaded, totalBytes, startTime, startPct, endPct, onProgress, startOffset)
                  }
                }
              }
              break
            } catch (e: ExpiredStreamUrlException) {
              throw e
            } catch (e: InterruptedException) {
              throw e
            } catch (e: IOException) {
              attempt++
              if (attempt >= MAX_CHUNK_RETRIES) throw e
              sleepWithCancelCheck(processId, attempt * 600L)
            }
          }
        }
      } finally {
        runCatching { out.close() }
      }
    } else {
      var attempt = 0
      while (true) {
        checkCanceled(processId)
        try {
          val reqBuilder = Request.Builder().url(streamUrl).header("User-Agent", userAgent)
          if (downloaded > 0) {
            reqBuilder.header("Range", "bytes=$downloaded-")
          }
          httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403 || resp.code == 410) {
              throw ExpiredStreamUrlException("HTTP ${resp.code}")
            }
            if (!resp.isSuccessful && resp.code != 206) throw IOException("HTTP Error ${resp.code}")
            val body = resp.body ?: throw IOException("Empty response body")
            val isPartial = resp.code == 206 && downloaded > 0
            if (!isPartial) {
              downloaded = 0L
              startOffset = 0L
            }
            val len = body.contentLength().let { if (it > 0 && isPartial) it + downloaded else it }

            FileOutputStream(dest, isPartial).use { out ->
              val buf = ByteArray(64 * 1024)
              body.byteStream().use { input ->
                var read: Int
                while (input.read(buf).also { read = it } != -1) {
                  checkCanceled(processId)
                  out.write(buf, 0, read)
                  downloaded += read
                  reportProgress(downloaded, len, startTime, startPct, endPct, onProgress, startOffset)
                }
              }
            }
          }
          break
        } catch (e: ExpiredStreamUrlException) {
          throw e
        } catch (e: InterruptedException) {
          throw e
        } catch (e: IOException) {
          attempt++
          if (attempt >= MAX_CHUNK_RETRIES) throw e
          sleepWithCancelCheck(processId, attempt * 600L)
        }
      }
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

  private fun probeContentLength(url: String, userAgent: String): Long {
    Regex("""[?&]clen=(\d+)""").find(url)?.groupValues?.get(1)?.toLongOrNull()?.let {
      if (it > 0) return it
    }
    return runCatching {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", userAgent)
        .header("Range", "bytes=0-0")
        .build()
      httpClient.newCall(req).execute().use { resp ->
        resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
      }
    }.getOrDefault(-1L)
  }

  private fun reportProgress(
    downloaded: Long,
    total: Long,
    startTime: Long,
    startPct: Float,
    endPct: Float,
    onProgress: (Float, Long, String) -> Unit,
    startOffset: Long = 0L,
  ) {
    val elapsedSec = ((System.currentTimeMillis() - startTime) / 1000.0).coerceAtLeast(0.2)
    val bytesThisSession = (downloaded - startOffset).coerceAtLeast(0L)
    val speedBps = (bytesThisSession / elapsedSec).toLong()
    val pct = if (total > 0) {
      startPct + (downloaded.toFloat() / total.toFloat()) * (endPct - startPct)
    } else startPct
    val eta = if (total > downloaded && speedBps > 0) (total - downloaded) / speedBps else 0L
    val detail = buildString {
      if (total > 0) append("%.1f MB".format(total / 1048576.0))
      else append("%.1f MB".format(downloaded / 1048576.0))
      if (speedBps > 0) append(" • ").append("%.1f MB/s".format(speedBps / 1048576.0))
    }
    onProgress(pct.coerceIn(0f, 100f), eta, detail)
  }

  /** Hardware-free pure Android MP4 video + M4A audio muxer using android.media.MediaMuxer. */
  @SuppressLint("WrongConstant")
  internal fun muxVideoAndAudio(videoFile: File, audioFile: File, outputFile: File) {
    outputFile.delete()
    val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val vExtractor = MediaExtractor()
    val aExtractor = MediaExtractor()
    try {
      vExtractor.setDataSource(videoFile.absolutePath)
      aExtractor.setDataSource(audioFile.absolutePath)

      var vTrackIndex = -1
      for (i in 0 until vExtractor.trackCount) {
        val fmt = vExtractor.getTrackFormat(i)
        if (fmt.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
          vExtractor.selectTrack(i)
          vTrackIndex = muxer.addTrack(fmt)
          break
        }
      }

      var aTrackIndex = -1
      for (i in 0 until aExtractor.trackCount) {
        val fmt = aExtractor.getTrackFormat(i)
        if (fmt.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
          aExtractor.selectTrack(i)
          aTrackIndex = muxer.addTrack(fmt)
          break
        }
      }

      require(vTrackIndex >= 0 && aTrackIndex >= 0) { "Invalid tracks for MediaMuxer" }
      muxer.start()

      val buffer = ByteBuffer.allocate(1024 * 1024)
      val info = MediaCodec.BufferInfo()

      var lastVideoPts = -1L
      while (true) {
        buffer.clear()
        val size = vExtractor.readSampleData(buffer, 0)
        if (size < 0) break
        info.offset = 0
        info.size = size
        val pts = vExtractor.sampleTime.coerceAtLeast(if (lastVideoPts >= 0) lastVideoPts + 1 else 0L)
        lastVideoPts = pts
        info.presentationTimeUs = pts
        info.flags = if ((vExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
          MediaCodec.BUFFER_FLAG_KEY_FRAME
        } else 0
        muxer.writeSampleData(vTrackIndex, buffer, info)
        vExtractor.advance()
      }

      var lastAudioPts = -1L
      while (true) {
        buffer.clear()
        val size = aExtractor.readSampleData(buffer, 0)
        if (size < 0) break
        info.offset = 0
        info.size = size
        val pts = aExtractor.sampleTime.coerceAtLeast(if (lastAudioPts >= 0) lastAudioPts + 1 else 0L)
        lastAudioPts = pts
        info.presentationTimeUs = pts
        info.flags = if ((aExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
          MediaCodec.BUFFER_FLAG_KEY_FRAME
        } else 0
        muxer.writeSampleData(aTrackIndex, buffer, info)
        aExtractor.advance()
      }

      muxer.stop()
    } finally {
      runCatching { vExtractor.release() }
      runCatching { aExtractor.release() }
      runCatching { muxer.release() }
    }
  }

  /** Extracts the pure hardware AAC/audio track from a muxed MP4 file without re-encoding. */
  @SuppressLint("WrongConstant")
  internal fun extractAudioTrackFromMp4(videoFile: File, outputAudioFile: File): Boolean {
    if (!videoFile.exists() || videoFile.length() == 0L) return false
    outputAudioFile.delete()
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    return try {
      extractor.setDataSource(videoFile.absolutePath)
      var audioTrackIndex = -1
      var muxerTrackIndex = -1
      for (i in 0 until extractor.trackCount) {
        val fmt = extractor.getTrackFormat(i)
        val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("audio/")) {
          extractor.selectTrack(i)
          audioTrackIndex = i
          muxer = MediaMuxer(outputAudioFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
          muxerTrackIndex = muxer.addTrack(fmt)
          break
        }
      }
      if (audioTrackIndex < 0 || muxer == null || muxerTrackIndex < 0) {
        return false
      }
      muxer.start()
      val buffer = ByteBuffer.allocate(512 * 1024)
      val info = MediaCodec.BufferInfo()
      var lastPts = -1L
      while (true) {
        buffer.clear()
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) break
        info.offset = 0
        info.size = size
        val pts = extractor.sampleTime.coerceAtLeast(if (lastPts >= 0) lastPts + 1 else 0L)
        lastPts = pts
        info.presentationTimeUs = pts
        info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
          MediaCodec.BUFFER_FLAG_KEY_FRAME
        } else 0
        muxer.writeSampleData(muxerTrackIndex, buffer, info)
        extractor.advance()
      }
      muxer.stop()
      outputAudioFile.exists() && outputAudioFile.length() > 0L
    } catch (_: Throwable) {
      outputAudioFile.delete()
      false
    } finally {
      runCatching { extractor.release() }
      runCatching { muxer?.release() }
    }
  }

  /**
   * Selects the highest-bitrate audio stream from YouTube / YouTube Music:
   * - For M4A: prefers highest-bitrate AAC/M4A (itag 141 256kbps / itag 140 128kbps)
   * - For OPUS: prefers highest-bitrate Opus/WebM (itag 774 256kbps / itag 251 160kbps)
   * - For MP3 (Best Audio): picks the highest bitrate audio-only stream across all formats
   */
  internal fun pickBestAudio(streams: List<YtStream>, format: AudioFormat = AudioFormat.MP3): YtStream? {
    val audioOnly = streams.filter { it.isAudio && !it.isVideo }
    val chosen = when (format) {
      AudioFormat.M4A ->
        audioOnly.filter { it.isM4a }.maxByOrNull { it.bitrate }
          ?: audioOnly.maxByOrNull { it.bitrate }
      AudioFormat.OPUS ->
        audioOnly.filter { "opus" in it.mimeType.lowercase() || "webm" in it.mimeType.lowercase() }
          .maxByOrNull { it.bitrate }
          ?: audioOnly.maxByOrNull { it.bitrate }
      AudioFormat.MP3 ->
        audioOnly.maxByOrNull { it.bitrate }
    }
    return chosen ?: streams.filter { it.isAudio }.maxByOrNull { it.bitrate }
  }

  private fun pickBestM4aAudio(streams: List<YtStream>): YtStream? {
    val audioOnly = streams.filter { it.isAudio && !it.isVideo }
    return audioOnly.filter { it.isM4a }.maxByOrNull { it.bitrate }
      ?: audioOnly.maxByOrNull { it.bitrate }
      ?: streams.filter { it.isAudio }.maxByOrNull { it.bitrate }
  }

  private val standardHeights = listOf(4320, 2160, 1440, 1080, 720, 480, 360, 240, 144)
  internal fun snapHeight(h: Int): Int = standardHeights.firstOrNull { h >= it * 0.9 } ?: h

  internal fun isYtMusicUrl(rawUrl: String): Boolean =
    "music.youtube.com" in rawUrl.lowercase()

  internal fun extractVideoId(url: String): String? =
    Regex("""(?:v=|youtu\.be/|/shorts/|/live/|/embed/)([A-Za-z0-9_-]{11})""").find(url)?.groupValues?.get(1)

  internal fun extractPlaylistId(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    val listMatch = Regex("""[?&]list=([A-Za-z0-9_-]+)""").find(trimmed)
    if (listMatch != null) return listMatch.groupValues[1]
    val browseMatch = Regex("""/browse/(?:VL)?([A-Za-z0-9_-]+)""").find(trimmed)
    if (browseMatch != null) {
      val id = browseMatch.groupValues[1]
      if (id.startsWith("PL") || id.startsWith("OL") || id.startsWith("MPREb_") || id.startsWith("MPAD") || id.startsWith("RD") || id.startsWith("UU") || id.startsWith("FL")) {
        return id
      }
    }
    return null
  }

  internal fun normalizeUrl(rawUrl: String, preferPlaylist: Boolean = false): String {
    val trimmed = rawUrl.trim()
    val videoId = extractVideoId(trimmed)
    val listId = extractPlaylistId(trimmed)

    if (preferPlaylist && listId != null) {
      return if (listId.startsWith("MPREb_")) {
        "https://music.youtube.com/browse/$listId"
      } else {
        "https://www.youtube.com/playlist?list=$listId"
      }
    }

    if (videoId != null && (listId == null || listId.startsWith("RD"))) {
      return "https://www.youtube.com/watch?v=$videoId"
    }
    if (listId != null && ("/playlist" in trimmed || "/browse/" in trimmed || listId.startsWith("PL") || listId.startsWith("OL") || listId.startsWith("MPREb_"))) {
      return if (listId.startsWith("MPREb_")) {
        "https://music.youtube.com/browse/$listId"
      } else {
        "https://www.youtube.com/playlist?list=$listId"
      }
    }
    return trimmed
  }

  private fun isPlaylistOnlyUrl(url: String): Boolean {
    val u = url.lowercase()
    return ("/playlist?" in u && "list=" in u) || "/browse/mpreb_" in u || "/browse/vl" in u
  }

  internal fun upgradeYouTubeThumbnailUrl(thumbnailUrl: String?, videoId: String? = null): String? {
    if (!thumbnailUrl.isNullOrBlank() && ("googleusercontent.com/" in thumbnailUrl || "ggpht.com/" in thumbnailUrl)) {
      if (Regex("""=w\d+-h\d+""").containsMatchIn(thumbnailUrl)) {
        return thumbnailUrl.replace(Regex("""=w\d+-h\d+[^"&]*"""), "=w1200-h1200-l90-rj")
      }
      return thumbnailUrl
    }
    if (!videoId.isNullOrBlank() && (thumbnailUrl.isNullOrBlank() || "ytimg.com/vi/" in thumbnailUrl)) {
      return "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg"
    }
    return thumbnailUrl
  }

  /**
   * Extracts raw AAC frames from an MP4/M4A file and wraps each sample in a 7-byte ADTS header (`0xFF 0xF1`).
   * An ADTS AAC stream is a pure frame stream (like MP3) with no byte-0 `stco` chunk table, so prepending
   * an ID3v2.3 tag header (`TIT2`, `TPE1`, `TALB`, `APIC` Cover Art) is 100% container-safe!
   */
  internal fun extractAdtsAudioFromMp4(inputMp4: File, outputAdts: File): Boolean {
    if (!inputMp4.exists() || inputMp4.length() == 0L) return false
    outputAdts.delete()
    val extractor = MediaExtractor()
    return try {
      extractor.setDataSource(inputMp4.absolutePath)
      var audioTrack = -1
      var sampleRate = 44100
      var channelCount = 2
      for (i in 0 until extractor.trackCount) {
        val fmt = extractor.getTrackFormat(i)
        val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("audio/mp4a")) {
          extractor.selectTrack(i)
          audioTrack = i
          if (fmt.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)) {
            sampleRate = fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
          }
          if (fmt.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) {
            channelCount = fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 7)
          }
          break
        }
      }
      if (audioTrack < 0) return false
      val freqIdx = when (sampleRate) {
        96000 -> 0
        88200 -> 1
        64000 -> 2
        48000 -> 3
        44100 -> 4
        32000 -> 5
        24000 -> 6
        22050 -> 7
        16000 -> 8
        12000 -> 9
        11025 -> 10
        8000 -> 11
        7350 -> 12
        else -> 4
      }
      val profile = 2 // AAC LC
      val buffer = ByteBuffer.allocate(256 * 1024)
      val adtsHeader = ByteArray(7)
      val sampleBytes = ByteArray(256 * 1024)
      FileOutputStream(outputAdts).use { out ->
        while (true) {
          buffer.clear()
          val sampleSize = extractor.readSampleData(buffer, 0)
          if (sampleSize < 0) break
          if (sampleSize > 0 && sampleSize <= sampleBytes.size) {
            val packetLen = sampleSize + 7
            adtsHeader[0] = 0xFF.toByte()
            adtsHeader[1] = 0xF1.toByte() // MPEG-4, Layer 0, no CRC
            adtsHeader[2] = (((profile - 1) shl 6) or (freqIdx shl 2) or (channelCount shr 2)).toByte()
            adtsHeader[3] = (((channelCount and 3) shl 6) or (packetLen shr 11)).toByte()
            adtsHeader[4] = ((packetLen and 0x7FF) shr 3).toByte()
            adtsHeader[5] = (((packetLen and 7) shl 5) or 0x1F).toByte()
            adtsHeader[6] = 0xFC.toByte()
            out.write(adtsHeader, 0, 7)
            buffer.get(sampleBytes, 0, sampleSize)
            out.write(sampleBytes, 0, sampleSize)
          }
          extractor.advance()
        }
      }
      outputAdts.exists() && outputAdts.length() > 0L
    } catch (_: Throwable) {
      outputAdts.delete()
      false
    } finally {
      runCatching { extractor.release() }
    }
  }

  internal fun isMp4Container(file: File): Boolean {
    if (!file.exists() || file.length() < 8L) return false
    return runCatching {
      val header = ByteArray(8)
      val n = FileInputStream(file).use { it.read(header) }
      n == 8 &&
        header[4] == 'f'.code.toByte() &&
        header[5] == 't'.code.toByte() &&
        header[6] == 'y'.code.toByte() &&
        header[7] == 'p'.code.toByte()
    }.getOrDefault(false)
  }

  internal fun isWebmOrOggContainer(file: File): Boolean {
    if (!file.exists() || file.length() < 4L) return false
    return runCatching {
      val h = ByteArray(4)
      val n = FileInputStream(file).use { it.read(h) }
      if (n < 4) return@runCatching false
      val isEbml = h[0] == 0x1A.toByte() && h[1] == 0x45.toByte() && h[2] == 0xDF.toByte() && h[3] == 0xA3.toByte()
      val isOgg = h[0] == 'O'.code.toByte() && h[1] == 'g'.code.toByte() && h[2] == 'g'.code.toByte() && h[3] == 'S'.code.toByte()
      isEbml || isOgg
    }.getOrDefault(false)
  }

  /**
   * Crops a widescreen (e.g. 16:9 YouTube `1280x720`) thumbnail into a centered 1:1 square JPEG
   * album cover for music players. Falls back to [imageBytes] if already square or in JVM unit tests.
   */
  internal fun cropCenterSquareJpeg(imageBytes: ByteArray): ByteArray {
    if (imageBytes.size < 64) return imageBytes
    return runCatching {
      val bmp = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
        ?: return imageBytes
      val w = bmp.width
      val h = bmp.height
      if (w <= 0 || h <= 0 || w == h) return imageBytes
      val size = minOf(w, h)
      val x = (w - size) / 2
      val y = (h - size) / 2
      val square = android.graphics.Bitmap.createBitmap(bmp, x, y, size, size)
      val out = java.io.ByteArrayOutputStream()
      square.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
      val cropped = out.toByteArray()
      if (cropped.size > 512) cropped else imageBytes
    }.getOrDefault(imageBytes)
  }

  /**
   * Searches YouTube via Innertube `/youtubei/v1/search` and returns the top matching 11-character `videoId`.
   * Used to resolve Spotify track metadata (`Artist - Title`) to a high-bitrate audio stream.
   */
  internal fun searchYouTubeVideoId(query: String): String? {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) return null
    val payload = buildJsonObject {
      put("query", cleanQuery)
      put("context", buildWebContext())
    }.toString()
    return runCatching {
      val req = Request.Builder()
        .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
        .header("User-Agent", DESKTOP_USER_AGENT)
        .header("Content-Type", "application/json")
        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()
      val respJson = httpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        resp.body?.string()
      } ?: return null
      parseInnertubeSearchVideoId(respJson)
    }.getOrNull()
  }

  internal fun parseInnertubeSearchVideoId(rawJson: String): String? {
    val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
    var foundId: String? = null
    fun walk(node: kotlinx.serialization.json.JsonElement?) {
      if (foundId != null) return
      when (node) {
        is JsonObject -> {
          (node["videoRenderer"] as? JsonObject)?.str("videoId")?.takeIf { it.length == 11 }?.let {
            foundId = it
            return
          }
          for ((_, v) in node) {
            walk(v)
            if (foundId != null) return
          }
        }
        is JsonArray -> {
          for (item in node) {
            walk(item)
            if (foundId != null) return
          }
        }
        else -> Unit
      }
    }
    walk(root)
    return foundId ?: Regex(""""videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""").find(rawJson)?.groupValues?.get(1)
  }

  internal fun fetchCoverArtBytes(
    thumbnailUrl: String,
    videoId: String? = null,
    cropSquare: Boolean = true,
  ): Pair<ByteArray, String>? {
    val candidates = buildList {
      if (!videoId.isNullOrBlank()) {
        add("https://i.ytimg.com/vi/$videoId/maxresdefault.jpg")
        add("https://i.ytimg.com/vi/$videoId/hqdefault.jpg")
      }
      add(thumbnailUrl)
      if ("maxresdefault.jpg" in thumbnailUrl) {
        add(thumbnailUrl.replace("maxresdefault.jpg", "hqdefault.jpg"))
      }
    }.distinct()

    for (url in candidates) {
      val result = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", DESKTOP_USER_AGENT).build()
        httpClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@use null
          val rawBytes = resp.body?.bytes() ?: return@use null
          if (rawBytes.size < 512) return@use null
          val bytes = if (cropSquare) cropCenterSquareJpeg(rawBytes) else rawBytes
          val mime = if (bytes !== rawBytes) {
            "image/jpeg"
          } else {
            resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
              ?.takeIf { it.startsWith("image/") }
              ?: if (bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) "image/png" else "image/jpeg"
          }
          bytes to mime
        }
      }.getOrNull()
      if (result != null) return result
    }
    return null
  }

  /**
   * Downloads and saves standalone high-resolution Music Cover / Video Thumbnail to [outDir].
   */
  fun downloadCoverArt(rawThumbnailUrl: String, title: String, outDir: File, cropSquare: Boolean = true): File {
    ensureInit()
    outDir.mkdirs()
    val vid = Regex("""/vi/([A-Za-z0-9_-]{11})/""").find(rawThumbnailUrl)?.groupValues?.get(1)
    val (bytes, mime) = fetchCoverArtBytes(rawThumbnailUrl, vid, cropSquare = cropSquare)
      ?: throw IOException("Could not download music cover image")
    val ext = if ("png" in mime) "png" else "jpg"
    val safeTitle = sanitizeFileName(title).take(90)
    val workDir = getWorkDir(outDir)
    val tempFile = File(workDir, "cover_${System.currentTimeMillis()}.$ext")
    tempFile.writeBytes(bytes)
    val published = publishToPublicDir(tempFile, outDir, "$safeTitle [Cover].$ext", mime)
    tempFile.delete()
    return published
  }

  /**
   * Prepends a standards-compliant ID3v2.3 tag header (`TIT2` Title, `TPE1` Artist, `TALB` Album/Playlist,
   * and `APIC` Attached Picture Front Cover `0x03`) to [audioFile] so music players display the Music Cover Art!
   * Automatically converts MP4/M4A containers to streamable ADTS AAC frames first, and guards against
   * shifting byte-0 headers of fixed-offset containers (`ftyp` MP4, `0x1A45DFA3` WebM, `OggS`).
   */
  internal fun embedId3v2CoverAndMetadata(
    audioFile: File,
    title: String,
    artist: String?,
    album: String?,
    coverBytes: ByteArray?,
    coverMime: String = "image/jpeg",
  ): Boolean {
    if (!audioFile.exists() || audioFile.length() == 0L) return false
    if (isMp4Container(audioFile) || isWebmOrOggContainer(audioFile)) {
      // Never shift byte-0 offsets of an MP4/M4A/WebM/Ogg container so Android MPEG4Extractor plays it cleanly
      return false
    }
    return runCatching {
      val frames = java.io.ByteArrayOutputStream()

      fun writeTextFrame(frameId: String, value: String?) {
        val clean = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val textBytes = clean.toByteArray(Charsets.UTF_16LE)
        val payloadLen = 1 + 2 + textBytes.size // encoding (0x01) + BOM (FF FE) + UTF-16LE bytes
        frames.write(frameId.toByteArray(Charsets.US_ASCII), 0, 4)
        frames.write((payloadLen ushr 24) and 0xFF)
        frames.write((payloadLen ushr 16) and 0xFF)
        frames.write((payloadLen ushr 8) and 0xFF)
        frames.write(payloadLen and 0xFF)
        frames.write(0x00)
        frames.write(0x00)
        frames.write(0x01) // UTF-16 with BOM
        frames.write(0xFF)
        frames.write(0xFE)
        frames.write(textBytes)
      }

      writeTextFrame("TIT2", title)
      writeTextFrame("TPE1", artist)
      writeTextFrame("TALB", album)

      if (coverBytes != null && coverBytes.isNotEmpty()) {
        val mimeBytes = coverMime.ifBlank { "image/jpeg" }.toByteArray(Charsets.ISO_8859_1)
        // encoding (0x00) + mime + 0x00 + picType (0x03 Front Cover) + desc (0x00) + coverBytes
        val payloadLen = 1 + mimeBytes.size + 1 + 1 + 1 + coverBytes.size
        frames.write("APIC".toByteArray(Charsets.US_ASCII), 0, 4)
        frames.write((payloadLen ushr 24) and 0xFF)
        frames.write((payloadLen ushr 16) and 0xFF)
        frames.write((payloadLen ushr 8) and 0xFF)
        frames.write(payloadLen and 0xFF)
        frames.write(0x00)
        frames.write(0x00)
        frames.write(0x00) // ISO-8859-1
        frames.write(mimeBytes)
        frames.write(0x00)
        frames.write(0x03) // 0x03 = Cover (front)
        frames.write(0x00) // empty description
        frames.write(coverBytes)
      }

      val frameData = frames.toByteArray()
      if (frameData.isEmpty()) return@runCatching false

      val tagSize = frameData.size
      val header = ByteArray(10)
      header[0] = 'I'.code.toByte()
      header[1] = 'D'.code.toByte()
      header[2] = '3'.code.toByte()
      header[3] = 0x03 // ID3v2.3
      header[4] = 0x00
      header[5] = 0x00
      // 28-bit synchsafe integer size
      header[6] = ((tagSize ushr 21) and 0x7F).toByte()
      header[7] = ((tagSize ushr 14) and 0x7F).toByte()
      header[8] = ((tagSize ushr 7) and 0x7F).toByte()
      header[9] = (tagSize and 0x7F).toByte()

      val tempTagged = File(audioFile.parentFile, "${audioFile.name}.id3tmp")
      FileInputStream(audioFile).use { input ->
        // If audioFile already has an ID3v2 header, skip it before writing the new one
        val probe = ByteArray(10)
        val readHeader = input.read(probe)
        val skipBytes = if (
          readHeader == 10 &&
          probe[0] == 'I'.code.toByte() &&
          probe[1] == 'D'.code.toByte() &&
          probe[2] == '3'.code.toByte()
        ) {
          val oldSize = ((probe[6].toInt() and 0x7F) shl 21) or
            ((probe[7].toInt() and 0x7F) shl 14) or
            ((probe[8].toInt() and 0x7F) shl 7) or
            (probe[9].toInt() and 0x7F)
          oldSize.toLong()
        } else {
          -1L
        }

        FileOutputStream(tempTagged).use { out ->
          out.write(header)
          out.write(frameData)
          if (skipBytes >= 0L) {
            var remaining = skipBytes
            while (remaining > 0L) {
              val skipped = input.skip(remaining)
              if (skipped <= 0L) break
              remaining -= skipped
            }
          } else if (readHeader > 0) {
            out.write(probe, 0, readHeader)
          }
          val buf = ByteArray(64 * 1024)
          var r: Int
          while (input.read(buf).also { r = it } != -1) {
            out.write(buf, 0, r)
          }
        }
      }
      if (tempTagged.exists() && tempTagged.length() > tagSize) {
        tempTagged.copyTo(audioFile, overwrite = true)
        tempTagged.delete()
        true
      } else {
        tempTagged.delete()
        false
      }
    }.getOrDefault(false)
  }

  internal fun sanitizeFileName(name: String): String =
    name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank { "video" }

  private fun checkCanceled(processId: String) {
    if (processId in canceledIds) {
      throw InterruptedException("Canceled")
    }
  }

  private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.content

  private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

  private const val VISIONOS_USER_AGENT =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15"
  private const val ANDROID_USER_AGENT =
    "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
  private const val VR_USER_AGENT =
    "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
  private const val IOS_USER_AGENT =
    "com.google.ios.youtube/20.03.02 (iPhone16,2; U; CPU iOS 18_2_1 like Mac OS X;)"
  private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
  private const val WEB_CLIENT_VERSION = "2.20261201.01.00"
  private const val WEB_REMIX_CLIENT_VERSION = "1.20261201.01.00"

  private class OkHttpNpDownloader(private val client: OkHttpClient) : Downloader() {
    override fun execute(request: NpRequest): NpResponse {
      val method = request.httpMethod()
      val data = request.dataToSend()
      val body = if (data != null) data.toRequestBody(null)
      else if (method == "POST") ByteArray(0).toRequestBody(null)
      else null

      val builder = Request.Builder()
        .url(request.url())
        .method(method, body)
        .header("User-Agent", DESKTOP_USER_AGENT)

      for ((k, values) in request.headers()) {
        builder.removeHeader(k)
        for (v in values) builder.addHeader(k, v)
      }

      client.newCall(builder.build()).execute().use { resp ->
        if (resp.code == 429) {
          throw ReCaptchaException("reCAPTCHA Challenge requested", request.url())
        }
        val responseBody = resp.body?.string() ?: ""
        return NpResponse(
          resp.code,
          resp.message,
          resp.headers.toMultimap(),
          responseBody,
          resp.request.url.toString(),
        )
      }
    }
  }
}

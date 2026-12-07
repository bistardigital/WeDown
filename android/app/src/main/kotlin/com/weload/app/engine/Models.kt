package com.weload.app.engine

import kotlinx.serialization.Serializable

/** What the user wants to download. */
@Serializable
enum class MediaType { VIDEO, AUDIO }

@Serializable
enum class AudioFormat(val ext: String, val label: String) {
  MP3("mp3", "MP3 (320kbps)"),
  M4A("m4a", "M4A (AAC Best)"),
  OPUS("opus", "OPUS (Hi-Fi)"),
}

/** Individual Direct MP4 or HLS Stream quality variant (merged from PHDownloader / Videoload). */
@Serializable
data class VideoStreamVariant(
  val quality: String,          // e.g. "1080p", "720p", "480p", "240p"
  val height: Int,              // e.g. 1080, 720, 480, 240
  val formatType: String,       // "MP4" or "HLS"
  val videoUrl: String,
  val isDefault: Boolean = false,
) {
  val badgeText: String
    get() = if (formatType.equals("MP4", ignoreCase = true)) "Direct MP4" else "HLS Stream"

  val qualityDescription: String
    get() = when {
      height >= 2160 -> "4K Ultra HD"
      height >= 1440 -> "2K QHD"
      height >= 1080 -> "Full HD"
      height >= 720 -> "HD Ready"
      height >= 480 -> "Standard (SD)"
      else -> "Data Saver"
    }
}

@Serializable
data class DownloadOptions(
  val type: MediaType,
  /** Max video resolution (smallest side). null = best available. Ignored for audio. */
  val videoHeight: Int? = null,
  val audioFormat: AudioFormat = AudioFormat.MP3,
  /** Optional custom title / filename chosen by the user before or after queuing. */
  val customTitle: String? = null,
  /** Embed Music Cover Art & ID3 metadata into downloaded audio files (and save companion cover). */
  val embedCoverArt: Boolean = true,
  /** High-res thumbnail / music cover art URL for embedding. */
  val thumbnailUrl: String? = null,
  /** Artist / Uploader name for audio metadata. */
  val artistName: String? = null,
  /** Album / Playlist name for audio metadata. */
  val albumName: String? = null,
  /** Optional pre-resolved direct MP4 or HLS .m3u8 stream URL from WebView/Browser extractor. */
  val directStreamUrl: String? = null,
  /** "MP4" or "HLS" when [directStreamUrl] is provided. */
  val streamFormatType: String? = null,
  /** WebView session cookies captured during extraction for authenticated/token-bound CDNs. */
  val requestCookies: String? = null,
  /** Exact WebView User-Agent captured during extraction. */
  val requestUserAgent: String? = null,
) {
  fun qualityLabel(): String = when (type) {
    MediaType.VIDEO -> {
      val q = videoHeight?.let { "${it}p" } ?: "Best"
      val badge = streamFormatType?.uppercase()?.takeIf { it == "MP4" || it == "HLS" }
      if (badge != null) "$q $badge" else q
    }
    MediaType.AUDIO -> audioFormat.label
  }
}

/** Metadata returned by the engine for a link (single video/audio OR playlist). */
data class MediaInfo(
  val url: String,
  val title: String,
  val uploader: String?,
  val thumbnail: String?,
  val durationSec: Long?,
  val isPlaylist: Boolean,
  val entries: List<PlaylistEntry> = emptyList(),
  /** Available video resolutions (e.g. 2160, 1080, 720...) – single videos only. */
  val videoHeights: List<Int> = emptyList(),
  /** Detailed MP4 / HLS stream variants when resolved via WebView/Social extractor. */
  val streamVariants: List<VideoStreamVariant> = emptyList(),
  /** Session cookies captured from WebView / HTTP CookieJar. */
  val cookies: String = "",
  /** User-Agent used during stream extraction. */
  val userAgent: String = "",
  /** True when the link is from YouTube Music, Spotify, SoundCloud, Bandcamp, or a direct audio link. */
  val isAudioCentric: Boolean = false,
  /** Non-null if the URL contains a YouTube / YT Music playlist or mix ID (`list=...`). */
  val playlistId: String? = null,
)

data class PlaylistEntry(
  val id: String?,
  val title: String,
  val url: String,
  val durationSec: Long?,
  val thumbnail: String?,
  val uploader: String?,
)

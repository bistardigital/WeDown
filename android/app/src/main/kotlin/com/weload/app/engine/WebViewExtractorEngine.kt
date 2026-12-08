package com.weload.app.engine

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

data class ExtractedWebVideo(
  val pageUrl: String,
  val viewKey: String,
  val title: String,
  val durationSec: Long,
  val thumbnailUrl: String,
  val uploader: String,
  val cookies: String,
  val userAgent: String,
  val variants: List<VideoStreamVariant>,
)

/**
 * Universal Multi-Site Headless WebView + JS Probe + Live Stream Sniffer
 * (Merged 100% from PHDownloader_Project / Videoload v1.5).
 *
 * Supports Pornhub, XVideos, XNXX, xHamster, SpankBang, Eporner, RedTube,
 * YouPorn, Tube8, Thumbzilla, Beeg, Txxx, Dailymotion, Vimeo, and any HTML5 video site.
 */
object WebViewExtractorEngine {

  const val DEFAULT_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

  const val DEFAULT_DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

  fun extractUrlFromText(rawText: String): String {
    val trimmed = rawText.trim()
    val regex = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    return regex.find(trimmed)?.value ?: trimmed
  }

  fun inferSiteName(url: String): String {
    return try {
      val host = (java.net.URI(url).host ?: "").lowercase().removePrefix("www.").removePrefix("m.")
      when {
        host.contains("pornhub") -> "Pornhub"
        host.contains("xvideos") -> "XVideos"
        host.contains("xnxx") -> "XNXX"
        host.contains("xhamster") || host.startsWith("xh") -> "xHamster"
        host.contains("spankbang") -> "SpankBang"
        host.contains("eporner") -> "Eporner"
        host.contains("redtube") -> "RedTube"
        host.contains("youporn") -> "YouPorn"
        host.contains("tube8") -> "Tube8"
        host.contains("thumbzilla") -> "Thumbzilla"
        host.contains("beeg") -> "Beeg"
        host.contains("txxx") -> "Txxx"
        host.contains("motherless") -> "Motherless"
        host.contains("vimeo") -> "Vimeo"
        host.contains("dailymotion") -> "Dailymotion"
        host.contains("duckduckgo") -> "DuckDuckGo"
        host.contains("youtube") || host.contains("youtu.be") -> "YouTube"
        host.isNotBlank() -> host.substringBefore('.').replaceFirstChar { it.uppercase() }
        else -> "WeLoad"
      }
    } catch (_: Throwable) {
      "WeLoad"
    }
  }

  /**
   * Ensures age-verification and disclaimer cookies are set across major video sites
   * so mobile browsing and extraction are not blocked by age gates.
   */
  fun ensureAgeCookies(targetUrl: String = "https://www.pornhub.com", mobileMode: Boolean = true) {
    try {
      val cm = CookieManager.getInstance() ?: return
      cm.setAcceptCookie(true)
      val phDomains = listOf(
        "https://www.pornhub.com",
        "https://pornhub.com",
        "https://www.pornhub.org",
        "https://rt.pornhub.com",
        "https://es.pornhub.com",
        "https://de.pornhub.com",
        "https://fr.pornhub.com",
        targetUrl,
      )
      val platformCookie = if (mobileMode) {
        "platform=mobile; path=/; domain=.pornhub.com"
      } else {
        "platform=pc; path=/; domain=.pornhub.com"
      }
      val phCookies = listOf(
        "accessAgeDisclaimerPH=1; path=/; domain=.pornhub.com",
        "accessAgeDisclaimerUK=1; path=/; domain=.pornhub.com",
        "age_verified=1; path=/; domain=.pornhub.com",
        "accessPH=1; path=/; domain=.pornhub.com",
        "cookieConsent=3; path=/; domain=.pornhub.com",
        platformCookie,
        "accessAgeDisclaimerPH=1; path=/; domain=.pornhub.org",
        "age_verified=1; path=/; domain=.pornhub.org",
      )
      for (d in phDomains) {
        for (c in phCookies) {
          cm.setCookie(d, c)
        }
      }

      val multiSiteCookies = listOf(
        "https://www.xvideos.com" to "age_verified=1; path=/; domain=.xvideos.com",
        "https://www.xnxx.com" to "age_verified=1; path=/; domain=.xnxx.com",
        "https://xhamster.com" to "age_verified=1; path=/; domain=.xhamster.com",
        "https://spankbang.com" to "age_pass=1; path=/; domain=.spankbang.com",
        "https://www.eporner.com" to "age_verified=1; path=/; domain=.eporner.com",
        "https://www.redtube.com" to "age_verified=1; accessAgeDisclaimerRT=1; path=/; domain=.redtube.com",
        "https://www.youporn.com" to "age_verified=1; accessAgeDisclaimerYP=1; path=/; domain=.youporn.com",
      )
      for ((domain, cookie) in multiSiteCookies) {
        cm.setCookie(domain, cookie)
      }
      cm.flush()
    } catch (_: Throwable) {
      // Safe no-op in pure JVM unit tests where android.webkit.CookieManager is not mocked
    }
  }

  fun safeGetWebViewCookies(url: String): String {
    return try {
      CookieManager.getInstance()?.getCookie(url) ?: ""
    } catch (_: Throwable) {
      ""
    }
  }

  fun parseViewKey(url: String): String {
    return try {
      val jUri = java.net.URI(url)
      val query = jUri.rawQuery.orEmpty()
      fun qp(key: String): String? =
        Regex("""(?:^|&)$key=([^&]+)""").find(query)?.groupValues?.get(1)
      val path = jUri.path.orEmpty()
      qp("viewkey")
        ?: qp("v")
        ?: qp("id")
        ?: Regex("""viewkey=([a-zA-Z0-9_-]+)""").find(url)?.groupValues?.get(1)
        ?: Regex("""/embed/([a-zA-Z0-9_-]+)""").find(url)?.groupValues?.get(1)
        ?: Regex("""/video[._-]?([a-zA-Z0-9_-]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)
        ?: Regex("""/videos/[^/]+-([a-zA-Z0-9]+)$""").find(path)?.groupValues?.get(1)
        ?: path.trimEnd('/').substringAfterLast('/').takeIf { it.length in 3..32 && !it.contains(".php") }
        ?: System.currentTimeMillis().toString()
    } catch (_: Throwable) {
      System.currentTimeMillis().toString()
    }
  }

  fun extractVideoInfoBlocking(
    context: Context?,
    rawInputUrl: String,
    onStatusUpdate: (String) -> Unit = {},
  ): ExtractedWebVideo? {
    if (context == null) return null
    return runCatching {
      runBlocking(Dispatchers.IO) {
        extractVideoInfo(context, rawInputUrl, onStatusUpdate).getOrNull()
      }
    }.getOrNull()
  }

  suspend fun extractVideoInfo(
    context: Context?,
    rawInputUrl: String,
    onStatusUpdate: (String) -> Unit = {},
  ): Result<ExtractedWebVideo> = withContext(Dispatchers.IO) {
    val cleanUrl = extractUrlFromText(rawInputUrl)
    if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
      return@withContext Result.failure(IllegalArgumentException("Please enter a valid video URL starting with https://"))
    }

    ensureAgeCookies(cleanUrl, mobileMode = true)
    val viewKey = parseViewKey(cleanUrl)
    val siteName = inferSiteName(cleanUrl)

    // Fast-path if the user pasted a direct .mp4 or .m3u8 stream link
    val lowerUrl = cleanUrl.lowercase().substringBefore('?')
    if (lowerUrl.endsWith(".mp4") || lowerUrl.endsWith(".m3u8") || lowerUrl.endsWith(".webm")) {
      val isHls = lowerUrl.endsWith(".m3u8")
      val h = inferHeightFromUrl(cleanUrl)
      val rawFmt = VideoStreamVariant(
        quality = "${h}p",
        height = h,
        formatType = if (isHls) "HLS" else "MP4",
        videoUrl = cleanUrl,
      )
      val cookies = safeGetWebViewCookies(cleanUrl)
      val expanded = expandAndSortFormats(listOf(rawFmt), cleanUrl, cookies, DEFAULT_MOBILE_UA)
      return@withContext Result.success(
        ExtractedWebVideo(
          pageUrl = cleanUrl,
          viewKey = viewKey,
          title = "${siteName}_Video_$viewKey",
          durationSec = 0L,
          thumbnailUrl = "",
          uploader = siteName,
          cookies = cookies,
          userAgent = DEFAULT_MOBILE_UA,
          variants = expanded.ifEmpty { listOf(rawFmt) },
        )
      )
    }

    onStatusUpdate("Scanning $siteName video page & player streams...")
    val webViewResult = if (context != null) {
      runCatching {
        withTimeoutOrNull(22_000L) {
          extractViaHeadlessWebView(context, cleanUrl, siteName, onStatusUpdate)
        }
      }.getOrNull()
    } else {
      null
    }

    val baseInfo = if (webViewResult != null && webViewResult.variants.isNotEmpty()) {
      webViewResult
    } else {
      onStatusUpdate("Trying multi-site HTTP stream & HTML5 parser...")
      extractViaDirectHttp(cleanUrl, viewKey, siteName) ?: webViewResult
    }

    if (baseInfo == null || baseInfo.variants.isEmpty()) {
      return@withContext Result.failure(
        IllegalStateException(
          "Could not extract video streams from this URL ($siteName). Open the page in the Browser tab, play the video briefly, and tap Fetch & Download."
        )
      )
    }

    onStatusUpdate("Resolving quality variants (1080p / 720p / 480p)...")
    val enrichedFormats = expandAndSortFormats(
      rawFormats = baseInfo.variants,
      pageUrl = baseInfo.pageUrl,
      cookies = baseInfo.cookies,
      userAgent = baseInfo.userAgent,
    )

    Result.success(baseInfo.copy(variants = enrichedFormats))
  }

  @SuppressLint("SetJavaScriptEnabled")
  private suspend fun extractViaHeadlessWebView(
    context: Context,
    targetUrl: String,
    siteName: String,
    onStatusUpdate: (String) -> Unit,
  ): ExtractedWebVideo? = withContext(Dispatchers.Main) {
    suspendCancellableCoroutine { cont ->
      var completed = false
      val mainHandler = try {
        Handler(Looper.getMainLooper())
      } catch (_: Throwable) {
        cont.resume(null)
        return@suspendCancellableCoroutine
      }
      val webView = try {
        WebView(context.applicationContext)
      } catch (_: Throwable) {
        cont.resume(null)
        return@suspendCancellableCoroutine
      }

      fun finishWith(result: ExtractedWebVideo?) {
        if (completed) return
        completed = true
        mainHandler.removeCallbacksAndMessages(null)
        try {
          webView.stopLoading()
          webView.destroy()
        } catch (_: Throwable) {
        }
        if (cont.isActive) {
          cont.resume(result)
        }
      }

      try {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)
      } catch (_: Throwable) {
      }

      webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        mediaPlaybackRequiresUserGesture = false
        userAgentString = DEFAULT_MOBILE_UA
        blockNetworkImage = true
      }

      val sniffedUrls = mutableSetOf<String>()

      val bridge = object {
        @JavascriptInterface
        fun onResult(jsonPayload: String) {
          mainHandler.post {
            val parsed = parseBridgeJson(
              jsonPayload = jsonPayload,
              fallbackUrl = targetUrl,
              siteName = siteName,
              sniffedUrls = sniffedUrls,
              userAgent = webView.settings.userAgentString ?: DEFAULT_MOBILE_UA,
            )
            if (parsed != null && parsed.variants.isNotEmpty()) {
              finishWith(parsed)
            }
          }
        }
      }

      webView.addJavascriptInterface(bridge, "PHBridge")

      val probeScript = """
        (function() {
            if (window.__vlUniversalProbeRunning) return;
            var attempts = 0;

            function getMeta(prop) {
                var el = document.querySelector('meta[property="' + prop + '"], meta[name="' + prop + '"]');
                return el ? (el.getAttribute('content') || '') : '';
            }

            function getCleanTitle() {
                var t = getMeta('og:title') || getMeta('twitter:title') || document.title || 'Video';
                return t.replace(/\s*-\s*(Pornhub|XVIDEOS|XNXX|xHamster|SpankBang|Eporner|RedTube|YouPorn).*$/i, '').trim();
            }

            function getUploader() {
                var el = document.querySelector('.video-detailed-info .usernameBadgesWrapper a, .userInfo .usernameWrap a, a.bolded, .usernameWrap a, .uploader-name, [class*="uploader"] a');
                return el ? (el.textContent || '').trim() : '$siteName';
            }

            function addDef(list, q, url, fmt) {
                if (!url || typeof url !== 'string') return;
                var clean = url.replace(/\\\//g, '/').trim();
                if (clean.indexOf('//') === 0) clean = 'https:' + clean;
                if (clean.indexOf('http') !== 0) return;
                if (clean.indexOf('preview') !== -1 && clean.indexOf('.mp4') !== -1 && list.length > 0) return;
                var isHls = (fmt && String(fmt).toLowerCase() === 'hls') || clean.indexOf('.m3u8') !== -1;
                list.push({
                    quality: String(q || '720').replace(/[^0-9]/g, '') || '720',
                    videoUrl: clean,
                    format: isHls ? 'hls' : 'mp4'
                });
            }

            async function checkUniversalStreams() {
                attempts++;
                try {
                    var defs = [];
                    var customTitle = '';
                    var customThumb = '';
                    var customDur = 0;

                    // 1. Pornhub / RedTube / YouPorn / Tube8 flashvars_* or MGP
                    var fvKey = Object.keys(window).find(function(k) { return k.indexOf('flashvars') === 0; });
                    var fv = fvKey ? window[fvKey] : null;
                    if (!fv && window.MGP && window.MGP.players) {
                        var pKeys = Object.keys(window.MGP.players);
                        if (pKeys.length > 0 && window.MGP.players[pKeys[0]].settings) {
                            fv = window.MGP.players[pKeys[0]].settings();
                        }
                    }
                    if (fv && fv.mediaDefinitions && fv.mediaDefinitions.length > 0) {
                        window.__vlUniversalProbeRunning = true;
                        await resolveFlashvarsDefinitions(fv);
                        return;
                    }

                    // 2. Pornhub qualityItems_*
                    var qiKey = Object.keys(window).find(function(k) { return k.indexOf('qualityItems_') === 0; });
                    if (qiKey && Array.isArray(window[qiKey]) && window[qiKey].length > 0) {
                        for (var i = 0; i < window[qiKey].length; i++) {
                            var item = window[qiKey][i];
                            addDef(defs, item.text || item.quality, item.url, item.url && item.url.indexOf('.m3u8') !== -1 ? 'hls' : 'mp4');
                        }
                    }

                    // 3. XVideos / XNXX html5player
                    if (window.html5player) {
                        var hp = window.html5player;
                        if (hp.url_high) addDef(defs, '720', hp.url_high, 'mp4');
                        if (hp.url_low) addDef(defs, '360', hp.url_low, 'mp4');
                        if (hp.url_hls) addDef(defs, '1080', hp.url_hls, 'hls');
                        if (hp.video_title) customTitle = hp.video_title;
                        if (hp.url_thumb) customThumb = hp.url_thumb;
                    }

                    // 4. xHamster initials.xplayerSettings
                    if (window.initials && window.initials.xplayerSettings && window.initials.xplayerSettings.sources) {
                        var xSrc = window.initials.xplayerSettings.sources;
                        if (xSrc.standard) {
                            Object.keys(xSrc.standard).forEach(function(fmtKey) {
                                var arr = xSrc.standard[fmtKey];
                                if (Array.isArray(arr)) {
                                    arr.forEach(function(s) {
                                        addDef(defs, s.quality || s.label || '720', s.url || s.fallback, fmtKey);
                                    });
                                }
                            });
                        }
                        if (xSrc.hls && xSrc.hls.url) {
                            addDef(defs, '1080', xSrc.hls.url, 'hls');
                        }
                    }

                    // 5. SpankBang stream_data
                    if (window.stream_data) {
                        var sd = window.stream_data;
                        ['4k', '2160p', '1080p', '720p', '480p', '320p', '240p', 'm3u8', 'main'].forEach(function(k) {
                            var val = sd[k];
                            if (Array.isArray(val) && val.length > 0 && val[0]) {
                                addDef(defs, k === '4k' ? '2160' : k, val[0], k === 'm3u8' ? 'hls' : 'mp4');
                            } else if (typeof val === 'string' && val.indexOf('http') === 0) {
                                addDef(defs, k === '4k' ? '2160' : k, val, k === 'm3u8' ? 'hls' : 'mp4');
                            }
                        });
                    }

                    // 6. JWPlayer / Plyr / VideoJS instances
                    if (typeof window.jwplayer === 'function') {
                        try {
                            var jw = window.jwplayer();
                            if (jw && typeof jw.getPlaylist === 'function') {
                                var pl = jw.getPlaylist();
                                if (Array.isArray(pl) && pl.length > 0 && Array.isArray(pl[0].sources)) {
                                    pl[0].sources.forEach(function(s) {
                                        addDef(defs, s.label || s.height || '720', s.file || s.src, s.type);
                                    });
                                }
                            }
                        } catch (eJw) {}
                    }

                    // 7. JSON-LD VideoObject (Schema.org contentUrl)
                    var ldScripts = document.querySelectorAll('script[type="application/ld+json"]');
                    for (var l = 0; l < ldScripts.length; l++) {
                        try {
                            var ld = JSON.parse(ldScripts[l].textContent || '{}');
                            if (ld && (ld.contentUrl || (ld.video && ld.video.contentUrl))) {
                                var cUrl = ld.contentUrl || ld.video.contentUrl;
                                addDef(defs, '720', cUrl, cUrl.indexOf('.m3u8') !== -1 ? 'hls' : 'mp4');
                                if (ld.name && !customTitle) customTitle = ld.name;
                                if (ld.thumbnailUrl && !customThumb) {
                                    customThumb = Array.isArray(ld.thumbnailUrl) ? ld.thumbnailUrl[0] : ld.thumbnailUrl;
                                }
                            }
                        } catch (eLd) {}
                    }

                    // 8. Generic HTML5 <video> and <source> elements
                    var videoEls = document.querySelectorAll('video, video source');
                    for (var v = 0; v < videoEls.length; v++) {
                        var el = videoEls[v];
                        var vUrl = el.src || el.currentSrc || el.getAttribute('src') || el.getAttribute('data-src') || '';
                        var qLabel = el.getAttribute('size') || el.getAttribute('label') || el.getAttribute('data-quality') || el.getAttribute('res') || '720';
                        if (vUrl && vUrl.indexOf('blob:') !== 0) {
                            addDef(defs, qLabel, vUrl, vUrl.indexOf('.m3u8') !== -1 ? 'hls' : 'mp4');
                        }
                    }

                    // 9. Scan inline <script> blocks for direct .mp4 / .m3u8 URLs if nothing found yet
                    if (defs.length === 0 && attempts >= 3) {
                        var scripts = document.querySelectorAll('script:not([src])');
                        var urlRegex = /https?:\/\/[^\s"'<>\\]+\.(?:mp4|m3u8)(?:\?[^\s"'<>\\]*)?/gi;
                        for (var sIdx = 0; sIdx < scripts.length; sIdx++) {
                            var txt = (scripts[sIdx].textContent || '').replace(/\\\//g, '/');
                            var matches = txt.match(urlRegex);
                            if (matches) {
                                for (var mIdx = 0; mIdx < matches.length; mIdx++) {
                                    var mUrl = matches[mIdx];
                                    if (mUrl.indexOf('preview') === -1 && mUrl.indexOf('thumb') === -1) {
                                        addDef(defs, '720', mUrl, mUrl.indexOf('.m3u8') !== -1 ? 'hls' : 'mp4');
                                    }
                                }
                            }
                        }
                    }

                    if (defs.length > 0) {
                        window.__vlUniversalProbeRunning = true;
                        sendPayload({
                            title: customTitle || getCleanTitle(),
                            thumb: customThumb || getMeta('og:image') || getMeta('twitter:image') || '',
                            duration: Number(customDur || getMeta('video:duration') || 0),
                            uploader: getUploader(),
                            defs: defs
                        });
                        return;
                    }
                } catch (e) {}

                if (attempts < 32) {
                    setTimeout(checkUniversalStreams, 450);
                }
            }

            async function resolveFlashvarsDefinitions(fv) {
                var rawDefs = fv.mediaDefinitions || [];
                var finalDefs = [];
                for (var i = 0; i < rawDefs.length; i++) {
                    var d = rawDefs[i];
                    if (!d || !d.videoUrl) continue;
                    var u = String(d.videoUrl);
                    var fmt = String(d.format || '').toLowerCase();
                    if (u.indexOf('get_media') !== -1 || u.indexOf('/media/mp4') !== -1 || (fmt === 'mp4' && Array.isArray(d.quality))) {
                        try {
                            var resp = await fetch(u, { credentials: 'include' });
                            if (resp.ok) {
                                var arr = await resp.json();
                                if (Array.isArray(arr)) {
                                    for (var j = 0; j < arr.length; j++) {
                                        if (arr[j] && arr[j].videoUrl) {
                                            finalDefs.push(arr[j]);
                                        }
                                    }
                                }
                            }
                        } catch (err) {}
                    } else {
                        finalDefs.push(d);
                    }
                }
                if (finalDefs.length === 0) {
                    finalDefs = rawDefs;
                }
                sendPayload({
                    title: fv.video_title || getCleanTitle(),
                    thumb: fv.image_url || getMeta('og:image') || '',
                    duration: Number(fv.video_duration || getMeta('video:duration') || 0),
                    uploader: getUploader(),
                    defs: finalDefs
                });
            }

            function sendPayload(obj) {
                if (window.PHBridge && window.PHBridge.onResult) {
                    window.PHBridge.onResult(JSON.stringify(obj));
                }
            }

            checkUniversalStreams();
        })();
      """.trimIndent()

      webView.webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(
          view: WebView?,
          request: WebResourceRequest?,
        ): android.webkit.WebResourceResponse? {
          val reqUrl = request?.url?.toString() ?: ""
          val lower = reqUrl.lowercase()
          if ((lower.contains(".m3u8") || lower.contains(".mp4") || lower.contains("get_media") || lower.contains("/media/mp4")) &&
            !lower.contains("preview") &&
            !lower.contains("thumb")
          ) {
            synchronized(sniffedUrls) {
              sniffedUrls.add(reqUrl)
            }
          }
          return super.shouldInterceptRequest(view, request)
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
          super.onPageStarted(view, url, favicon)
          onStatusUpdate("Loading $siteName page & probing video player...")
          mainHandler.postDelayed({
            if (!completed) {
              view?.evaluateJavascript(probeScript, null)
            }
          }, 900L)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
          super.onPageFinished(view, url)
          if (!completed) {
            onStatusUpdate("Extracting video streams from $siteName...")
            view?.evaluateJavascript(probeScript, null)
          }
        }
      }

      mainHandler.postDelayed({
        if (!completed) {
          if (sniffedUrls.isNotEmpty()) {
            val fallbackFormats = synchronized(sniffedUrls) {
              sniffedUrls.map { u ->
                val h = inferHeightFromUrl(u)
                VideoStreamVariant(
                  quality = "${h}p",
                  height = h,
                  formatType = if (u.contains(".m3u8")) "HLS" else "MP4",
                  videoUrl = u,
                )
              }
            }
            finishWith(
              ExtractedWebVideo(
                pageUrl = targetUrl,
                viewKey = parseViewKey(targetUrl),
                title = "$siteName Video (${parseViewKey(targetUrl)})",
                durationSec = 0L,
                thumbnailUrl = "",
                uploader = siteName,
                cookies = safeGetWebViewCookies(targetUrl),
                userAgent = DEFAULT_MOBILE_UA,
                variants = fallbackFormats,
              )
            )
          } else {
            finishWith(null)
          }
        }
      }, 18_500L)

      cont.invokeOnCancellation {
        mainHandler.post {
          try {
            webView.stopLoading()
            webView.destroy()
          } catch (_: Throwable) {
          }
        }
      }

      webView.loadUrl(targetUrl)
    }
  }

  private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

  private fun JsonObject.str(key: String, default: String = ""): String =
    (this[key] as? JsonPrimitive)?.content ?: default

  private fun parseBridgeJson(
    jsonPayload: String,
    fallbackUrl: String,
    siteName: String,
    sniffedUrls: Set<String>,
    userAgent: String,
  ): ExtractedWebVideo? {
    return try {
      val obj = jsonParser.parseToJsonElement(jsonPayload).jsonObject
      val rawTitle = obj.str("title", "$siteName Video")
        .replace(
          Regex(
            """\s*-\s*(Pornhub\.com|Pornhub|XVIDEOS\.COM|XNXX\.COM|xHamster|SpankBang|Eporner|RedTube|YouPorn).*$""",
            RegexOption.IGNORE_CASE,
          ),
          "",
        )
        .trim()
      val thumb = obj.str("thumb").replace("\\/", "/")
      val duration = (obj["duration"] as? JsonPrimitive)?.longOrNull
        ?: obj.str("duration").toDoubleOrNull()?.toLong()
        ?: 0L
      val uploader = obj.str("uploader", siteName).ifBlank { siteName }
      val defsArr = (obj["defs"] as? JsonArray) ?: JsonArray(emptyList())

      val formats = mutableListOf<VideoStreamVariant>()
      for (elem in defsArr) {
        val d = elem as? JsonObject ?: continue
        val videoUrl = d.str("videoUrl").replace("\\/", "/").trim()
        if (videoUrl.isBlank() || !videoUrl.startsWith("http")) continue

        val formatStr = d.str("format").lowercase()
        val isHls = formatStr == "hls" || videoUrl.contains(".m3u8")
        val formatType = if (isHls) "HLS" else "MP4"

        val height: Int = when (val qualityVal = d["quality"]) {
          is JsonPrimitive -> qualityVal.content.filter { it.isDigit() }.toIntOrNull() ?: 0
          is JsonArray -> {
            if (qualityVal.size == 1) {
              (qualityVal[0] as? JsonPrimitive)?.content?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            } else 0
          }
          is JsonObject, null -> 0
        }

        if (videoUrl.contains("get_media") || videoUrl.contains("/media/mp4")) {
          formats.add(
            VideoStreamVariant(
              quality = "GET_MEDIA",
              height = 0,
              formatType = "GET_MEDIA",
              videoUrl = videoUrl,
            )
          )
          continue
        }

        val resolvedHeight = if (height > 0) height else inferHeightFromUrl(videoUrl)
        val qualityLabel = if (resolvedHeight > 0) "${resolvedHeight}p" else "Auto"
        val isDef = (d["defaultQuality"] as? JsonPrimitive)?.booleanOrNull ?: false
        formats.add(
          VideoStreamVariant(
            quality = qualityLabel,
            height = resolvedHeight,
            formatType = formatType,
            videoUrl = videoUrl,
            isDefault = isDef,
          )
        )
      }

      synchronized(sniffedUrls) {
        for (u in sniffedUrls) {
          val h = inferHeightFromUrl(u)
          formats.add(
            VideoStreamVariant(
              quality = "${h}p",
              height = h,
              formatType = if (u.contains(".m3u8")) "HLS" else "MP4",
              videoUrl = u,
            )
          )
        }
      }

      if (formats.isEmpty()) return null

      val cookies = safeGetWebViewCookies(fallbackUrl)
      ExtractedWebVideo(
        pageUrl = fallbackUrl,
        viewKey = parseViewKey(fallbackUrl),
        title = rawTitle.ifBlank { "${siteName}_${parseViewKey(fallbackUrl)}" },
        durationSec = duration,
        thumbnailUrl = thumb,
        uploader = uploader,
        cookies = cookies,
        userAgent = userAgent,
        variants = formats,
      )
    } catch (_: Throwable) {
      null
    }
  }

  private fun extractViaDirectHttp(
    pageUrl: String,
    viewKey: String,
    siteName: String,
  ): ExtractedWebVideo? {
    return try {
      val cookies = safeGetWebViewCookies(pageUrl).ifBlank {
        "accessAgeDisclaimerPH=1; age_verified=1; platform=mobile"
      }
      val html = httpGetString(pageUrl, pageUrl, cookies, DEFAULT_MOBILE_UA) ?: return null

      val title = (Regex(
        """<meta\s+(?:property|name)=["'](?:og:title|twitter:title)["']\s+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
      ).find(html)?.groupValues?.get(1)
        ?: Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
        ?: "${siteName}_$viewKey")
        .replace("&amp;", "&")
        .replace("&#039;", "'")
        .replace("&quot;", "\"")
        .replace(
          Regex(
            """\s*-\s*(Pornhub\.com|Pornhub|XVIDEOS\.COM|XNXX\.COM|xHamster|SpankBang|Eporner).*$""",
            RegexOption.IGNORE_CASE,
          ),
          "",
        )
        .trim()

      val thumb = (Regex(
        """<meta\s+(?:property|name)=["'](?:og:image|twitter:image)["']\s+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
      ).find(html)?.groupValues?.get(1)
        ?: Regex("""setThumbUrl(?:169)?\(['"]([^'"]+)['"]\)""").find(html)?.groupValues?.get(1)
        ?: "").replace("\\/", "/")

      val duration = Regex("""["']video_duration["']\s*:\s*["']?(\d+)["']?""")
        .find(html)?.groupValues?.get(1)?.toLongOrNull()
        ?: Regex("""<meta\s+property=["']video:duration["']\s+content=["'](\d+)["']""", RegexOption.IGNORE_CASE)
          .find(html)?.groupValues?.get(1)?.toLongOrNull()
        ?: 0L

      val formats = mutableListOf<VideoStreamVariant>()

      val flashvarsMatch = Regex("""var\s+flashvars_\d+\s*=\s*(\{.*?\});\s*\n""", RegexOption.DOT_MATCHES_ALL)
        .find(html)
      if (flashvarsMatch != null) {
        try {
          val fvJson = jsonParser.parseToJsonElement(flashvarsMatch.groupValues[1]).jsonObject
          val mediaDefs = (fvJson["mediaDefinitions"] as? JsonArray) ?: JsonArray(emptyList())
          for (elem in mediaDefs) {
            val d = elem as? JsonObject ?: continue
            val vUrl = d.str("videoUrl").replace("\\/", "/").trim()
            if (!vUrl.startsWith("http")) continue
            if (vUrl.contains("get_media") || vUrl.contains("/media/mp4")) {
              formats.add(VideoStreamVariant("GET_MEDIA", 0, "GET_MEDIA", vUrl))
            } else {
              val fmt = if (d.str("format").equals("hls", true) || vUrl.contains(".m3u8")) "HLS" else "MP4"
              val q = d.str("quality").filter { it.isDigit() }.toIntOrNull() ?: inferHeightFromUrl(vUrl)
              formats.add(VideoStreamVariant("${q}p", q, fmt, vUrl))
            }
          }
        } catch (_: Throwable) {
        }
      }

      Regex("""setVideoUrlHigh\(['"](https?://[^'"]+)['"]\)""").find(html)?.groupValues?.get(1)?.let { u ->
        formats.add(VideoStreamVariant("720p", 720, "MP4", u))
      }
      Regex("""setVideoUrlLow\(['"](https?://[^'"]+)['"]\)""").find(html)?.groupValues?.get(1)?.let { u ->
        formats.add(VideoStreamVariant("360p", 360, "MP4", u))
      }
      Regex("""setVideoHLS\(['"](https?://[^'"]+)['"]\)""").find(html)?.groupValues?.get(1)?.let { u ->
        formats.add(VideoStreamVariant("1080p", 1080, "HLS", u))
      }

      val sourceMatches = Regex(
        """<source[^>]+src=["'](https?://[^"']+\.(?:mp4|m3u8)[^"']*)["'][^>]*>""",
        RegexOption.IGNORE_CASE,
      ).findAll(html)
      for (m in sourceMatches) {
        val tag = m.value
        val u = m.groupValues[1].replace("&amp;", "&")
        val q = Regex("""(?:size|label|res|data-quality)=["']?(\d{3,4})""", RegexOption.IGNORE_CASE)
          .find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: inferHeightFromUrl(u)
        val fmt = if (u.contains(".m3u8")) "HLS" else "MP4"
        formats.add(VideoStreamVariant("${q}p", q, fmt, u))
      }

      if (formats.isEmpty()) {
        val unescapedHtml = html.replace("\\/", "/")
        val rawUrlMatches = Regex(
          """https?://[^\s"'<>\\]+\.(?:mp4|m3u8)(?:\?[^\s"'<>\\]*)?""",
          RegexOption.IGNORE_CASE,
        ).findAll(unescapedHtml)
        for (m in rawUrlMatches) {
          val u = m.value.replace("&amp;", "&")
          val lower = u.lowercase()
          if (lower.contains("preview") || lower.contains("thumb") || lower.contains("sprite") || lower.contains("banner")) {
            continue
          }
          val fmt = if (lower.contains(".m3u8")) "HLS" else "MP4"
          val h = inferHeightFromUrl(u)
          formats.add(VideoStreamVariant("${h}p", h, fmt, u))
        }
      }

      if (formats.isEmpty()) return null

      ExtractedWebVideo(
        pageUrl = pageUrl,
        viewKey = viewKey,
        title = title,
        durationSec = duration,
        thumbnailUrl = thumb,
        uploader = siteName,
        cookies = cookies,
        userAgent = DEFAULT_MOBILE_UA,
        variants = formats,
      )
    } catch (_: Throwable) {
      null
    }
  }

  fun expandAndSortFormats(
    rawFormats: List<VideoStreamVariant>,
    pageUrl: String,
    cookies: String,
    userAgent: String,
  ): List<VideoStreamVariant> {
    val expanded = mutableListOf<VideoStreamVariant>()

    for (fmt in rawFormats) {
      if (fmt.formatType == "GET_MEDIA" || fmt.videoUrl.contains("get_media") || fmt.videoUrl.contains("/media/mp4")) {
        try {
          val jsonStr = httpGetString(fmt.videoUrl, pageUrl, cookies, userAgent)
          if (!jsonStr.isNullOrBlank()) {
            val arr = jsonParser.parseToJsonElement(jsonStr).jsonArray
            for (elem in arr) {
              val item = elem as? JsonObject ?: continue
              val u = item.str("videoUrl").replace("\\/", "/").trim()
              if (u.startsWith("http")) {
                val h = item.str("quality").filter { it.isDigit() }.toIntOrNull()
                  ?: item.str("height").filter { it.isDigit() }.toIntOrNull()
                  ?: inferHeightFromUrl(u)
                val type = if (u.contains(".m3u8") || item.str("format").equals("hls", true)) "HLS" else "MP4"
                val isDef = (item["defaultQuality"] as? JsonPrimitive)?.booleanOrNull ?: false
                expanded.add(
                  VideoStreamVariant(
                    quality = "${h}p",
                    height = h,
                    formatType = type,
                    videoUrl = u,
                    isDefault = isDef,
                  )
                )
              }
            }
          }
        } catch (_: Throwable) {
        }
      } else if (fmt.formatType == "HLS" && fmt.videoUrl.contains(".m3u8")) {
        if (fmt.height > 0 && !fmt.videoUrl.contains("master")) {
          expanded.add(fmt)
        }
        try {
          val m3u8Text = httpGetString(fmt.videoUrl, pageUrl, cookies, userAgent)
          if (!m3u8Text.isNullOrBlank() && m3u8Text.contains("#EXT-X-STREAM-INF")) {
            val variants = parseMasterM3u8Variants(m3u8Text, fmt.videoUrl)
            expanded.addAll(variants)
          } else if (expanded.none { it.videoUrl == fmt.videoUrl }) {
            val h = if (fmt.height > 0) fmt.height else inferHeightFromUrl(fmt.videoUrl)
            expanded.add(fmt.copy(quality = "${h}p", height = h))
          }
        } catch (_: Throwable) {
          if (expanded.none { it.videoUrl == fmt.videoUrl }) {
            val h = if (fmt.height > 0) fmt.height else inferHeightFromUrl(fmt.videoUrl)
            expanded.add(fmt.copy(quality = "${h}p", height = h))
          }
        }
      } else {
        val h = if (fmt.height > 0) fmt.height else inferHeightFromUrl(fmt.videoUrl)
        expanded.add(fmt.copy(quality = "${h}p", height = h))
      }
    }

    val deduped = LinkedHashMap<String, VideoStreamVariant>()
    for (f in expanded) {
      if (f.videoUrl.isBlank() || f.formatType == "GET_MEDIA") continue
      val key = "${f.formatType}_${f.height}"
      if (!deduped.containsKey(key)) {
        deduped[key] = f
      }
    }

    return deduped.values.sortedWith(
      compareByDescending<VideoStreamVariant> { it.formatType == "MP4" }
        .thenByDescending { it.height }
    )
  }

  fun parseMasterM3u8Variants(m3u8Content: String, masterUrl: String): List<VideoStreamVariant> {
    val lines = m3u8Content.lines().map { it.trim() }
    val results = mutableListOf<VideoStreamVariant>()
    var pendingHeight = 0

    for (line in lines) {
      if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
        val resMatch = Regex("""RESOLUTION=\d+x(\d+)""", RegexOption.IGNORE_CASE).find(line)
        val nameMatch = Regex("""NAME="(\d+)p?"""", RegexOption.IGNORE_CASE).find(line)
        pendingHeight = resMatch?.groupValues?.get(1)?.toIntOrNull()
          ?: nameMatch?.groupValues?.get(1)?.toIntOrNull()
          ?: 0
      } else if (line.isNotEmpty() && !line.startsWith("#")) {
        val resolvedUrl = resolveRelativeUrl(masterUrl, line)
        val h = if (pendingHeight > 0) pendingHeight else inferHeightFromUrl(resolvedUrl)
        results.add(
          VideoStreamVariant(
            quality = "${h}p",
            height = h,
            formatType = "HLS",
            videoUrl = resolvedUrl,
          )
        )
        pendingHeight = 0
      }
    }
    return results
  }

  fun resolveRelativeUrl(baseUrl: String, relativeOrAbsolute: String): String {
    if (relativeOrAbsolute.startsWith("http://") || relativeOrAbsolute.startsWith("https://")) {
      return relativeOrAbsolute
    }
    return try {
      URL(URL(baseUrl), relativeOrAbsolute).toString()
    } catch (_: Throwable) {
      val slashIdx = baseUrl.lastIndexOf('/')
      val baseDir = if (slashIdx != -1) baseUrl.substring(0, slashIdx + 1) else "$baseUrl/"
      baseDir + relativeOrAbsolute
    }
  }

  fun inferHeightFromUrl(url: String): Int {
    val m = Regex("""[/_.-](2160|1440|1080|720|480|360|240)[pP/_.-]""").find(url)
    if (m != null) {
      return m.groupValues[1].toIntOrNull() ?: 720
    }
    val lower = url.lowercase()
    return when {
      lower.contains("2160") || lower.contains("4k") -> 2160
      lower.contains("1440") -> 1440
      lower.contains("1080") -> 1080
      lower.contains("720") || lower.contains("high") -> 720
      lower.contains("480") -> 480
      lower.contains("360") || lower.contains("low") -> 360
      lower.contains("240") -> 240
      else -> 720
    }
  }

  fun httpGetString(
    urlStr: String,
    referer: String,
    cookies: String,
    userAgent: String,
  ): String? {
    var conn: HttpURLConnection? = null
    return try {
      conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 12_000
        readTimeout = 12_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", userAgent.ifBlank { DEFAULT_MOBILE_UA })
        if (referer.isNotBlank()) setRequestProperty("Referer", referer)
        if (cookies.isNotBlank()) setRequestProperty("Cookie", cookies)
        setRequestProperty("Accept", "*/*")
      }
      val code = conn.responseCode
      val stream = if (code in 200..299) conn.inputStream else conn.errorStream
      if (stream == null) return null
      BufferedReader(InputStreamReader(stream)).use { it.readText() }
    } catch (_: Throwable) {
      null
    } finally {
      conn?.disconnect()
    }
  }
}

package com.weload.app.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.weload.app.engine.ExtractedWebVideo
import com.weload.app.engine.VideoStreamVariant
import com.weload.app.engine.WebViewExtractorEngine
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.json.JSONArray
import org.json.JSONObject

data class BookmarkItem(
  val id: String = UUID.randomUUID().toString(),
  val title: String,
  val url: String,
  val createdAt: Long = System.currentTimeMillis(),
) {
  fun toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("title", title)
    put("url", url)
    put("createdAt", createdAt)
  }

  companion object {
    fun fromJson(obj: JSONObject) = BookmarkItem(
      id = obj.optString("id", UUID.randomUUID().toString()),
      title = obj.optString("title", "Bookmark"),
      url = obj.optString("url", ""),
      createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
    )
  }
}

data class BrowserHistoryItem(
  val id: String = UUID.randomUUID().toString(),
  val title: String,
  val url: String,
  val visitedAt: Long = System.currentTimeMillis(),
) {
  fun toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("title", title)
    put("url", url)
    put("visitedAt", visitedAt)
  }

  companion object {
    fun fromJson(obj: JSONObject) = BrowserHistoryItem(
      id = obj.optString("id", UUID.randomUUID().toString()),
      title = obj.optString("title", "Page"),
      url = obj.optString("url", ""),
      visitedAt = obj.optLong("visitedAt", System.currentTimeMillis()),
    )
  }
}

class BrowserTabSession(
  val id: String = UUID.randomUUID().toString(),
  initialUrl: String,
  initialTitle: String = "DuckDuckGo",
  val webView: WebView,
) {
  val url: MutableState<String> = mutableStateOf(initialUrl)
  val title: MutableState<String> = mutableStateOf(initialTitle)
  val progress: MutableIntState = mutableIntStateOf(100)
  val canGoBack: MutableState<Boolean> = mutableStateOf(false)
  val canGoForward: MutableState<Boolean> = mutableStateOf(false)
  val isDesktopMode: MutableState<Boolean> = mutableStateOf(false)
  val liveDetectedVideo: MutableState<ExtractedWebVideo?> = mutableStateOf(null)
  val sniffedStreamUrls: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet<String>())
}

/**
 * Full Multi-Tab Mobile Browser + 3-Layer AdBlocker Shield + Live Video Stream Sniffer
 * (Merged 100% from PHDownloader_Project / Videoload v1.5).
 */
class BrowserTabManager(private val activityContext: Context) {

  private val prefs = activityContext.getSharedPreferences("weload_browser_tabs_v15", Context.MODE_PRIVATE)

  val tabs = mutableStateListOf<BrowserTabSession>()
  val bookmarks = mutableStateListOf<BookmarkItem>()
  val history = mutableStateListOf<BrowserHistoryItem>()
  val activeTabId: MutableState<String> = mutableStateOf("")
  val isIncognito: MutableState<Boolean> = mutableStateOf(false)

  // Search Engine Preference: "DUCKDUCKGO" (default), "PORNHUB", "GOOGLE", or "YOUTUBE"
  val searchEngine: MutableState<String> =
    mutableStateOf(prefs.getString("search_engine", "DUCKDUCKGO") ?: "DUCKDUCKGO")

  // 3-Switch AdBlocker Settings & Stats
  val adBlockEnabled: MutableState<Boolean> = mutableStateOf(prefs.getBoolean("adblock_enabled", true))
  val popupBlockEnabled: MutableState<Boolean> = mutableStateOf(prefs.getBoolean("popup_block_enabled", true))
  val prerollSkipEnabled: MutableState<Boolean> = mutableStateOf(prefs.getBoolean("preroll_skip_enabled", true))
  val blockedAdsCount: MutableIntState = mutableIntStateOf(prefs.getInt("blocked_ads_count", 0))

  fun setSearchEngineMode(mode: String) {
    searchEngine.value = mode
    prefs.edit().putString("search_engine", mode).apply()
  }

  // Triggered when user taps an injected "Download" button on a video or card inside the webpage
  val requestedFetchUrl: MutableState<String?> = mutableStateOf(null)
  val longPressedLinkUrl: MutableState<String?> = mutableStateOf(null)
  val fullscreenCustomView: MutableState<View?> = mutableStateOf(null)
  private var customViewCallback: WebChromeClient.CustomViewCallback? = null
  private val streamExpandExecutor = Executors.newSingleThreadExecutor()
  @Volatile private var browserTabVisible: Boolean = false

  val webViewContainer: FrameLayout = FrameLayout(activityContext).apply {
    layoutParams = ViewGroup.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT,
      ViewGroup.LayoutParams.MATCH_PARENT,
    )
    setBackgroundColor(android.graphics.Color.parseColor("#0B0C14"))
  }

  init {
    restoreBookmarksFromPrefs()
    restoreHistoryFromPrefs()
    restoreTabsFromPrefs()
    if (tabs.isEmpty()) {
      createNewTab(
        url = DEFAULT_HOME_URL,
        selectImmediately = true,
      )
    }
  }

  val activeTab: BrowserTabSession?
    get() = tabs.find { it.id == activeTabId.value } ?: tabs.firstOrNull()

  fun setAdBlockSetting(
    adBlock: Boolean = adBlockEnabled.value,
    popupBlock: Boolean = popupBlockEnabled.value,
    prerollSkip: Boolean = prerollSkipEnabled.value,
  ) {
    adBlockEnabled.value = adBlock
    popupBlockEnabled.value = popupBlock
    prerollSkipEnabled.value = prerollSkip
    prefs.edit()
      .putBoolean("adblock_enabled", adBlock)
      .putBoolean("popup_block_enabled", popupBlock)
      .putBoolean("preroll_skip_enabled", prerollSkip)
      .apply()
    activeTab?.webView?.reload()
  }

  private fun incrementBlockedAdCounter() {
    val next = blockedAdsCount.intValue + 1
    blockedAdsCount.intValue = next
    if (next % 5 == 0) {
      prefs.edit().putInt("blocked_ads_count", next).apply()
    }
  }

  fun selectTab(tabId: String) {
    if (tabs.none { it.id == tabId }) return
    activeTabId.value = tabId
    updateWebViewVisibility()
    persistTabsToPrefs()
  }

  fun createNewTab(
    url: String = DEFAULT_HOME_URL,
    selectImmediately: Boolean = true,
  ): BrowserTabSession {
    val cleanUrl = if (url.isBlank()) DEFAULT_HOME_URL else url
    val webView = WebView(activityContext)
    val session = BrowserTabSession(
      initialUrl = cleanUrl,
      initialTitle = "Loading...",
      webView = webView,
    )
    configureWebView(session)

    webViewContainer.addView(
      webView,
      FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      ),
    )

    tabs.add(session)
    if (selectImmediately || activeTabId.value.isBlank()) {
      activeTabId.value = session.id
    }
    updateWebViewVisibility()
    webView.loadUrl(cleanUrl)
    persistTabsToPrefs()
    return session
  }

  fun closeTab(tabId: String) {
    val index = tabs.indexOfFirst { it.id == tabId }
    if (index == -1) return
    val removed = tabs.removeAt(index)
    try {
      webViewContainer.removeView(removed.webView)
      removed.webView.stopLoading()
      removed.webView.destroy()
    } catch (_: Throwable) {
    }

    if (tabs.isEmpty()) {
      createNewTab(DEFAULT_HOME_URL, selectImmediately = true)
    } else if (activeTabId.value == tabId) {
      val nextIdx = index.coerceAtMost(tabs.size - 1)
      activeTabId.value = tabs[nextIdx].id
    }
    updateWebViewVisibility()
    persistTabsToPrefs()
  }

  fun closeAllTabs() {
    val copy = tabs.toList()
    tabs.clear()
    copy.forEach { t ->
      try {
        webViewContainer.removeView(t.webView)
        t.webView.stopLoading()
        t.webView.destroy()
      } catch (_: Throwable) {
      }
    }
    createNewTab(DEFAULT_HOME_URL, selectImmediately = true)
  }

  fun loadUrlInActiveTab(rawInput: String) {
    val tab = activeTab ?: createNewTab(selectImmediately = true)
    val input = rawInput.trim()
    val targetUrl = when {
      input.startsWith("http://") || input.startsWith("https://") -> input
      input.contains(".") && !input.contains(" ") -> "https://$input"
      searchEngine.value == "PORNHUB" ->
        "https://www.pornhub.com/video/search?search=${android.net.Uri.encode(input)}"
      searchEngine.value == "GOOGLE" ->
        "https://www.google.com/search?q=${android.net.Uri.encode(input)}"
      searchEngine.value == "YOUTUBE" ->
        "https://m.youtube.com/results?search_query=${android.net.Uri.encode(input)}"
      else ->
        "https://duckduckgo.com/?q=${android.net.Uri.encode(input)}&kp=-2"
    }
    tab.webView.loadUrl(targetUrl)
  }

  fun searchOnDuckDuckGo(query: String) {
    val q = query.trim()
    val url = if (q.isBlank()) {
      DEFAULT_HOME_URL
    } else {
      "https://duckduckgo.com/?q=${android.net.Uri.encode(q)}&kp=-2"
    }
    loadUrlInActiveTab(url)
  }

  fun isBookmarked(url: String): Boolean {
    if (url.isBlank()) return false
    return bookmarks.any { it.url.equals(url, ignoreCase = true) }
  }

  fun toggleBookmark(title: String, url: String): Boolean {
    if (url.isBlank()) return false
    val existingIdx = bookmarks.indexOfFirst { it.url.equals(url, ignoreCase = true) }
    return if (existingIdx != -1) {
      bookmarks.removeAt(existingIdx)
      persistBookmarksToPrefs()
      false
    } else {
      val cleanTitle = title.ifBlank { url }
      bookmarks.add(0, BookmarkItem(title = cleanTitle, url = url))
      persistBookmarksToPrefs()
      true
    }
  }

  fun removeBookmark(id: String) {
    bookmarks.removeAll { it.id == id }
    persistBookmarksToPrefs()
  }

  fun recordHistory(title: String, url: String) {
    if (isIncognito.value || url.isBlank() || url == "about:blank") return
    val latest = history.firstOrNull()
    if (latest != null && latest.url.equals(url, ignoreCase = true)) {
      history[0] = latest.copy(
        title = title.ifBlank { latest.title },
        visitedAt = System.currentTimeMillis(),
      )
    } else {
      history.removeAll { it.url.equals(url, ignoreCase = true) }
      history.add(0, BrowserHistoryItem(title = title.ifBlank { url }, url = url))
      if (history.size > 200) {
        history.removeRange(200, history.size)
      }
    }
    persistHistoryToPrefs()
  }

  fun removeHistoryItem(id: String) {
    history.removeAll { it.id == id }
    persistHistoryToPrefs()
  }

  fun clearHistory() {
    history.clear()
    persistHistoryToPrefs()
    tabs.forEach {
      try {
        it.webView.clearHistory()
        it.canGoBack.value = false
        it.canGoForward.value = false
      } catch (_: Throwable) {
      }
    }
  }

  fun clearBrowserCache() {
    try {
      activeTab?.webView?.clearCache(true)
      WebViewExtractorEngine.ensureAgeCookies(mobileMode = true)
      Toast.makeText(activityContext, "Browser cache cleared", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {
    }
  }

  fun reloadActiveTab(hardReload: Boolean = false) {
    val tab = activeTab ?: return
    try {
      if (tab.progress.intValue in 1..99 && !hardReload) {
        tab.webView.stopLoading()
        tab.progress.intValue = 100
        return
      }
      tab.liveDetectedVideo.value = null
      tab.sniffedStreamUrls.clear()
      tab.progress.intValue = 10
      if (hardReload) {
        tab.webView.clearCache(true)
        WebViewExtractorEngine.ensureAgeCookies(tab.url.value, mobileMode = !tab.isDesktopMode.value)
      }
      val current = tab.webView.url ?: tab.url.value
      if (!current.isNullOrBlank() && current != "about:blank") {
        tab.webView.reload()
      } else {
        tab.webView.loadUrl(tab.url.value.ifBlank { DEFAULT_HOME_URL })
      }
    } catch (_: Throwable) {
    }
  }

  fun toggleDesktopMode(tab: BrowserTabSession) {
    val nextDesktop = !tab.isDesktopMode.value
    tab.isDesktopMode.value = nextDesktop
    WebViewExtractorEngine.ensureAgeCookies(tab.url.value, mobileMode = !nextDesktop)
    tab.webView.settings.apply {
      userAgentString = if (nextDesktop) {
        WebViewExtractorEngine.DEFAULT_DESKTOP_UA
      } else {
        WebViewExtractorEngine.DEFAULT_MOBILE_UA
      }
      useWideViewPort = true
      loadWithOverviewMode = true
    }
    tab.webView.reload()
  }

  fun exitFullscreenVideo() {
    try {
      customViewCallback?.onCustomViewHidden()
    } catch (_: Throwable) {
    }
    customViewCallback = null
    fullscreenCustomView.value = null
  }

  fun setBrowserVisible(visible: Boolean) {
    browserTabVisible = visible
    val currentId = activeTabId.value
    tabs.forEach { tab ->
      runCatching {
        if (visible && tab.id == currentId) {
          tab.webView.visibility = View.VISIBLE
          tab.webView.onResume()
        } else {
          if (!visible) {
            tab.webView.onPause()
          } else {
            tab.webView.visibility = View.GONE
            tab.webView.onPause()
          }
        }
      }
    }
  }

  fun destroyAll() {
    runCatching { streamExpandExecutor.shutdownNow() }
    tabs.forEach { t ->
      runCatching {
        webViewContainer.removeView(t.webView)
        t.webView.stopLoading()
        t.webView.destroy()
      }
    }
    tabs.clear()
  }

  private fun updateWebViewVisibility() {
    val currentId = activeTabId.value
    tabs.forEach { tab ->
      if (tab.id == currentId) {
        tab.webView.visibility = View.VISIBLE
        if (browserTabVisible) {
          runCatching { tab.webView.onResume() }
        }
      } else {
        tab.webView.visibility = View.GONE
        runCatching { tab.webView.onPause() }
      }
    }
  }

  private fun persistBookmarksToPrefs() {
    try {
      val arr = JSONArray()
      bookmarks.forEach { arr.put(it.toJson()) }
      prefs.edit().putString("bookmarks_json", arr.toString()).apply()
    } catch (_: Throwable) {
    }
  }

  private fun restoreBookmarksFromPrefs() {
    try {
      val raw = prefs.getString("bookmarks_json", "") ?: ""
      if (raw.isBlank()) return
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        bookmarks.add(BookmarkItem.fromJson(obj))
      }
    } catch (_: Throwable) {
    }
  }

  private fun persistHistoryToPrefs() {
    try {
      val arr = JSONArray()
      history.take(200).forEach { arr.put(it.toJson()) }
      prefs.edit().putString("history_json", arr.toString()).apply()
    } catch (_: Throwable) {
    }
  }

  private fun restoreHistoryFromPrefs() {
    try {
      val raw = prefs.getString("history_json", "") ?: ""
      if (raw.isBlank()) return
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        history.add(BrowserHistoryItem.fromJson(obj))
      }
    } catch (_: Throwable) {
    }
  }

  private fun persistTabsToPrefs() {
    try {
      val arr = JSONArray()
      tabs.forEach { t ->
        arr.put(
          JSONObject().apply {
            put("id", t.id)
            put("url", t.url.value)
            put("title", t.title.value)
          }
        )
      }
      prefs.edit()
        .putString("tabs_json", arr.toString())
        .putString("active_tab_id", activeTabId.value)
        .apply()
    } catch (_: Throwable) {
    }
  }

  private fun restoreTabsFromPrefs() {
    try {
      val raw = prefs.getString("tabs_json", "") ?: ""
      val savedActive = prefs.getString("active_tab_id", "") ?: ""
      if (raw.isBlank()) return
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val url = obj.optString("url", DEFAULT_HOME_URL)
        val title = obj.optString("title", "DuckDuckGo")
        val id = obj.optString("id", UUID.randomUUID().toString())

        val webView = WebView(activityContext)
        val session = BrowserTabSession(
          id = id,
          initialUrl = url,
          initialTitle = title,
          webView = webView,
        )
        configureWebView(session)
        webViewContainer.addView(
          webView,
          FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          ),
        )
        tabs.add(session)
        webView.loadUrl(url)
      }
      if (tabs.isNotEmpty()) {
        activeTabId.value = if (tabs.any { it.id == savedActive }) {
          savedActive
        } else {
          tabs.first().id
        }
        updateWebViewVisibility()
      }
    } catch (_: Throwable) {
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private fun configureWebView(session: BrowserTabSession) {
    val wv = session.webView
    wv.setBackgroundColor(android.graphics.Color.parseColor("#0B0C14"))

    WebViewExtractorEngine.ensureAgeCookies(session.url.value, mobileMode = true)
    try {
      val cm = CookieManager.getInstance()
      cm.setAcceptCookie(true)
      cm.setAcceptThirdPartyCookies(wv, true)
    } catch (_: Throwable) {
    }

    wv.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      @Suppress("DEPRECATION")
      databaseEnabled = true
      loadsImagesAutomatically = true
      cacheMode = WebSettings.LOAD_DEFAULT
      userAgentString = WebViewExtractorEngine.DEFAULT_MOBILE_UA
      useWideViewPort = true
      loadWithOverviewMode = true
      setSupportZoom(true)
      builtInZoomControls = true
      displayZoomControls = false
      mediaPlaybackRequiresUserGesture = false
      mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
      setSupportMultipleWindows(true)
      javaScriptCanOpenWindowsAutomatically = false
    }

    wv.setOnLongClickListener { view ->
      val webView = view as? WebView ?: return@setOnLongClickListener false
      val hit = webView.hitTestResult
      if (hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
        hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
      ) {
        val msg = Handler(Looper.getMainLooper()).obtainMessage()
        webView.requestFocusNodeHref(msg)
        val anchorHref = msg.data?.getString("url")
        val resolvedLink = if (!anchorHref.isNullOrBlank() && anchorHref.startsWith("http")) {
          anchorHref
        } else {
          val extra = hit.extra ?: ""
          if (extra.startsWith("http") && !isDirectImageAssetUrl(extra)) extra else ""
        }
        if (resolvedLink.isNotBlank()) {
          longPressedLinkUrl.value = resolvedLink
          return@setOnLongClickListener true
        }
      }
      false
    }

    wv.addJavascriptInterface(
      object {
        @JavascriptInterface
        fun onVideoDetected(jsonStr: String) {
          val ua = if (session.isDesktopMode.value) {
            WebViewExtractorEngine.DEFAULT_DESKTOP_UA
          } else {
            WebViewExtractorEngine.DEFAULT_MOBILE_UA
          }
          val parsed = parseDetectedVideoJson(
            jsonStr = jsonStr,
            sniffedUrls = session.sniffedStreamUrls,
            userAgent = ua,
          )
          if (parsed != null && parsed.variants.isNotEmpty()) {
            wv.post {
              session.liveDetectedVideo.value = parsed
              if (parsed.title.isNotBlank()) {
                session.title.value = parsed.title
              }
            }
            // Expand HLS master playlists / get_media endpoints in background so all 1080p/720p/480p/240p options appear!
            if (parsed.variants.any { it.formatType == "HLS" || it.formatType == "GET_MEDIA" }) {
              runCatching {
                streamExpandExecutor.execute {
                  val expanded = WebViewExtractorEngine.expandAndSortFormats(
                    rawFormats = parsed.variants,
                    pageUrl = parsed.pageUrl,
                    cookies = parsed.cookies,
                    userAgent = parsed.userAgent,
                  )
                  if (expanded.size > parsed.variants.size) {
                    wv.post {
                      if (session.url.value == parsed.pageUrl) {
                        session.liveDetectedVideo.value = parsed.copy(variants = expanded)
                      }
                    }
                  }
                }
              }
            }
          }
        }

        @JavascriptInterface
        fun onQuickDownloadClicked(videoPageUrl: String) {
          wv.post {
            val target = if (videoPageUrl.startsWith("http")) {
              videoPageUrl
            } else {
              WebViewExtractorEngine.resolveRelativeUrl(session.url.value, videoPageUrl)
            }
            requestedFetchUrl.value = target
          }
        }

        @JavascriptInterface
        fun onAdBlockedByScript(count: Int) {
          if (count > 0) {
            wv.post {
              incrementBlockedAdCounter()
            }
          }
        }
      },
      "PHLiveBrowser",
    )

    wv.webChromeClient = object : WebChromeClient() {
      override fun onProgressChanged(view: WebView?, newProgress: Int) {
        super.onProgressChanged(view, newProgress)
        session.progress.intValue = newProgress
        session.canGoBack.value = view?.canGoBack() == true
        session.canGoForward.value = view?.canGoForward() == true
        if (newProgress >= 45) {
          injectBrowserEnhancements(view)
        }
      }

      override fun onReceivedTitle(view: WebView?, title: String?) {
        super.onReceivedTitle(view, title)
        if (!title.isNullOrBlank()) {
          val cleanTitle = title.replace(" - Pornhub.com", "", ignoreCase = true).trim()
          session.title.value = cleanTitle
          recordHistory(cleanTitle, session.url.value)
          persistTabsToPrefs()
        }
      }

      override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        if (view != null) {
          customViewCallback = callback
          fullscreenCustomView.value = view
        } else {
          super.onShowCustomView(view, callback)
        }
      }

      override fun onHideCustomView() {
        super.onHideCustomView()
        fullscreenCustomView.value = null
        customViewCallback = null
      }

      override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
      ): Boolean {
        if (view == null) return false
        if (popupBlockEnabled.value && !isUserGesture) {
          incrementBlockedAdCounter()
          return false
        }

        val hrefMsg = Handler(Looper.getMainLooper()).obtainMessage()
        view.requestFocusNodeHref(hrefMsg)
        val anchorUrl = hrefMsg.data?.getString("url")?.trim() ?: ""
        val fallbackExtra = view.hitTestResult.extra?.trim() ?: ""

        val candidateUrl = when {
          anchorUrl.startsWith("http") -> anchorUrl
          fallbackExtra.startsWith("http") && !isDirectImageAssetUrl(fallbackExtra) -> fallbackExtra
          else -> ""
        }

        if (candidateUrl.isBlank()) {
          if (popupBlockEnabled.value) {
            incrementBlockedAdCounter()
          }
          return false
        }

        if ((adBlockEnabled.value || popupBlockEnabled.value) &&
          isBlockedAdOrRedirect(candidateUrl, session.url.value)
        ) {
          incrementBlockedAdCounter()
          return false
        }

        session.webView.loadUrl(candidateUrl)
        return false
      }
    }

    wv.webViewClient = object : WebViewClient() {
      override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
      ): Boolean {
        val reqUrl = request?.url?.toString() ?: return false
        if (!reqUrl.startsWith("http://") && !reqUrl.startsWith("https://")) {
          incrementBlockedAdCounter()
          return true
        }
        if (request.isForMainFrame && isDirectImageAssetUrl(reqUrl)) {
          return true
        }
        if (adBlockEnabled.value && isBlockedAdRequest(reqUrl, session.url.value)) {
          incrementBlockedAdCounter()
          return true
        }
        if (popupBlockEnabled.value && request.isForMainFrame &&
          isBlockedAdOrRedirect(reqUrl, session.url.value)
        ) {
          incrementBlockedAdCounter()
          return true
        }
        return false
      }

      override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
      ): WebResourceResponse? {
        val reqUrl = request?.url?.toString() ?: ""
        if (reqUrl.isNotEmpty()) {
          if (adBlockEnabled.value && isBlockedAdRequest(reqUrl, session.url.value)) {
            wv.post { incrementBlockedAdCounter() }
            return WebResourceResponse(
              "text/plain",
              "UTF-8",
              ByteArrayInputStream(ByteArray(0)),
            )
          }
          if (prerollSkipEnabled.value && isPrerollVastRequest(reqUrl)) {
            wv.post { incrementBlockedAdCounter() }
            val emptyVast = """<?xml version="1.0" encoding="UTF-8"?><VAST version="3.0"></VAST>"""
            return WebResourceResponse(
              "application/xml",
              "UTF-8",
              ByteArrayInputStream(emptyVast.toByteArray()),
            )
          }

          val lower = reqUrl.lowercase()
          if ((lower.contains(".mp4") || lower.contains(".m3u8")) &&
            !lower.contains("preview") &&
            !lower.contains("thumb") &&
            !isBlockedAdRequest(reqUrl, session.url.value)
          ) {
            session.sniffedStreamUrls.add(reqUrl)
            wv.post {
              updateSniffedFallbackIfNeeded(session)
            }
          }
        }
        return super.shouldInterceptRequest(view, request)
      }

      override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (!url.isNullOrBlank()) {
          if (url != session.url.value) {
            session.liveDetectedVideo.value = null
            session.sniffedStreamUrls.clear()
          }
          session.url.value = url
          session.canGoBack.value = view?.canGoBack() == true
          session.canGoForward.value = view?.canGoForward() == true
          injectBrowserEnhancements(view)
        }
      }

      override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        if (!url.isNullOrBlank()) {
          if (url != session.url.value) {
            session.liveDetectedVideo.value = null
            session.sniffedStreamUrls.clear()
          }
          session.url.value = url
          session.canGoBack.value = view?.canGoBack() == true
          session.canGoForward.value = view?.canGoForward() == true
          injectBrowserEnhancements(view)
          persistTabsToPrefs()
        }
      }

      override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        session.canGoBack.value = view?.canGoBack() == true
        session.canGoForward.value = view?.canGoForward() == true
        val rawPageTitle = view?.title
        if (!rawPageTitle.isNullOrBlank()) {
          val cleanTitle = rawPageTitle
            .replace(
              Regex(
                """\s*-\s*(Pornhub\.com|Pornhub|XVIDEOS\.COM|XNXX\.COM|xHamster|SpankBang|Eporner).*$""",
                RegexOption.IGNORE_CASE,
              ),
              "",
            )
            .trim()
          session.title.value = cleanTitle
          if (!url.isNullOrBlank()) {
            recordHistory(cleanTitle, url)
          }
        }
        runCatching { CookieManager.getInstance().flush() }
        injectBrowserEnhancements(view)
        persistTabsToPrefs()
      }
    }
  }

  private fun updateSniffedFallbackIfNeeded(session: BrowserTabSession) {
    val currentDetected = session.liveDetectedVideo.value
    if (currentDetected != null && currentDetected.variants.isNotEmpty()) return
    if (session.sniffedStreamUrls.isEmpty()) return

    val formats = LinkedHashMap<String, VideoStreamVariant>()
    for (u in session.sniffedStreamUrls.toList()) {
      val isHls = u.contains(".m3u8")
      val fmtType = if (isHls) "HLS" else "MP4"
      val h = WebViewExtractorEngine.inferHeightFromUrl(u)
      val key = "${fmtType}_$h"
      if (!formats.containsKey(key)) {
        formats[key] = VideoStreamVariant(
          quality = "${h}p",
          height = h,
          formatType = fmtType,
          videoUrl = u,
        )
      }
    }
    if (formats.isNotEmpty()) {
      val pageUrl = session.url.value
      val siteName = WebViewExtractorEngine.inferSiteName(pageUrl)
      session.liveDetectedVideo.value = ExtractedWebVideo(
        pageUrl = pageUrl,
        viewKey = WebViewExtractorEngine.parseViewKey(pageUrl),
        title = session.title.value.ifBlank { "${siteName}_${WebViewExtractorEngine.parseViewKey(pageUrl)}" },
        durationSec = 0L,
        thumbnailUrl = "",
        uploader = siteName,
        cookies = WebViewExtractorEngine.safeGetWebViewCookies(pageUrl),
        userAgent = WebViewExtractorEngine.DEFAULT_MOBILE_UA,
        variants = formats.values.sortedByDescending { it.height },
      )
    }
  }

  private fun injectBrowserEnhancements(view: WebView?) {
    if (view == null) return
    val script = buildEnhancementScript(
      adBlockOn = adBlockEnabled.value,
      popupBlockOn = popupBlockEnabled.value,
      prerollSkipOn = prerollSkipEnabled.value,
    )
    view.evaluateJavascript(script, null)
  }

  companion object {
    const val DEFAULT_HOME_URL = "https://duckduckgo.com/?kp=-2"

    private val AD_DOMAINS_AND_KEYWORDS = listOf(
      "trafficjunky.net",
      "trafficjunky.com",
      "ptj.tjunky.com",
      "adtng.com",
      "hwcdn.adtng.com",
      "exoclick.com",
      "exosrv.com",
      "realsrv.com",
      "syndication.realsrv.com",
      "juicyads.com",
      "popads.net",
      "popcash.net",
      "clickadu.com",
      "hilltopads.net",
      "tsyndicate.com",
      "adsco.re",
      "doubleclick.net",
      "googlesyndication.com",
      "googletagmanager.com",
      "google-analytics.com",
      "adsterra.com",
      "propellerads.com",
      "eroadvertising.com",
      "plugrush.com",
      "trafficstars.com",
      "trafficfactory.biz",
      "trafficfactory.com",
      "crakrevenue.com",
      "stripchat.com",
      "chaturbate.com",
      "livejasmin.com",
      "jerkmate.com",
      "bongacams.com",
      "bonga",
      "cam4.com",
      "myfreecams.com",
      "camsoda.com",
      "flirt4free.com",
      "imlive.com",
      "streamate.com",
      "xlovecam.com",
      "brazzersnetwork.com",
      "brazzers.com",
      "realitykings.com",
      "mofosnetwork.com",
      "twistysnetwork.com",
      "babesnetwork.com",
      "digitalplayground.com",
      "men.com",
      "nutaku.net",
      "nutaku.com",
      "adultfriendfinder.com",
      "ashleymadison.com",
      "fuckbook.com",
      "horny",
      "adxpansion.com",
      "ero-advertising.com",
      "adnium.com",
      "sunnyads.com",
      "richpush.co",
      "evadav.com",
      "galaksion.com",
      "mondiad.com",
      "onclickalgo.com",
      "onclkds.com",
      "acscdn.com",
      "puhtml.com",
      "a-ads.com",
      "bitmedia.io",
      "/popunder",
      "/adserver",
      "/adframe",
      "/adproxy",
      "/out.php",
      "/click.php",
      "banner_ad",
      "adsbytrafficjunky",
      "ad_zone",
      "pop_under",
      "clickunder",
    )

    private val SAFE_CONTENT_DOMAINS = listOf(
      "pornhub.com",
      "pornhub.org",
      "phncdn.com",
      "xvideos.com",
      "xvideos-cdn.com",
      "xnxx.com",
      "xnxx-cdn.com",
      "xhamster.com",
      "xhcdn.com",
      "spankbang.com",
      "sb-cd.com",
      "eporner.com",
      "redtube.com",
      "rdtcdn.com",
      "youporn.com",
      "ypncdn.com",
      "tube8.com",
      "thumbzilla.com",
      "beeg.com",
      "motherless.com",
      "duckduckgo.com",
      "google.com",
      "youtube.com",
      "youtu.be",
      "facebook.com",
      "instagram.com",
      "tiktok.com",
      "x.com",
      "twitter.com",
      "reddit.com",
      "vimeo.com",
      "dailymotion.com",
    )

    fun isDirectImageAssetUrl(url: String): Boolean {
      val clean = url.lowercase().substringBefore('?').substringBefore('#')
      return clean.endsWith(".jpg") ||
        clean.endsWith(".jpeg") ||
        clean.endsWith(".png") ||
        clean.endsWith(".webp") ||
        clean.endsWith(".gif") ||
        clean.endsWith(".avif") ||
        clean.endsWith(".bmp") ||
        clean.endsWith(".svg")
    }

    fun isBlockedAdRequest(url: String, currentPageUrl: String = ""): Boolean {
      val lower = url.lowercase()
      if ((lower.contains("phncdn.com") || lower.contains("xvideos-cdn.com") || lower.contains("xnxx-cdn.com") ||
          lower.contains("xhcdn.com") || lower.contains("sb-cd.com") || lower.contains("rdtcdn.com") || lower.contains("ypncdn.com")) &&
        (lower.contains(".mp4") || lower.contains(".m3u8") || lower.contains(".ts") ||
          lower.contains(".jpg") || lower.contains(".webp") || lower.contains(".js") || lower.contains(".css"))
      ) {
        if (!lower.contains("pre_roll") && !lower.contains("preroll") && !lower.contains("vast") && !lower.contains("ad_")) {
          return false
        }
      }
      return AD_DOMAINS_AND_KEYWORDS.any { lower.contains(it) }
    }

    fun isBlockedAdOrRedirect(targetUrl: String, currentPageUrl: String): Boolean {
      if (isBlockedAdRequest(targetUrl, currentPageUrl)) return true
      if (isDirectImageAssetUrl(targetUrl)) return true

      val targetHost = try { java.net.URI(targetUrl).host?.lowercase() ?: "" } catch (_: Exception) { "" }
      val currentHost = try { java.net.URI(currentPageUrl).host?.lowercase() ?: "" } catch (_: Exception) { "" }
      if (targetHost.isBlank()) return true

      if (currentHost.contains("duckduckgo") || currentHost.contains("google") || currentHost.isBlank()) {
        return false
      }

      val currentRoot = currentHost.removePrefix("www.").removePrefix("m.").removePrefix("rt.")
        .removePrefix("es.").removePrefix("de.").removePrefix("fr.").removePrefix("nl.").removePrefix("jp.")
      if (currentRoot.isNotBlank() && targetHost.contains(currentRoot)) {
        return false
      }
      if (SAFE_CONTENT_DOMAINS.any { targetHost.contains(it) }) {
        return false
      }

      // Block known affiliate/ad-redirect subdomain prefixes when browsing video sites, while allowing normal web domains
      val lowerUrl = targetUrl.lowercase()
      val suspiciousRedirect = targetHost.startsWith("ads.") ||
        targetHost.startsWith("ad.") ||
        targetHost.startsWith("go.") ||
        targetHost.startsWith("trk.") ||
        targetHost.startsWith("track.") ||
        targetHost.startsWith("click.") ||
        targetHost.startsWith("syndication.") ||
        lowerUrl.contains("aff_id=") ||
        lowerUrl.contains("clickid=") ||
        lowerUrl.contains("popunder")
      return suspiciousRedirect
    }

    fun isPrerollVastRequest(url: String): Boolean {
      val lower = url.lowercase()
      return lower.contains("vast.xml") ||
        lower.contains("/vast?") ||
        lower.contains("/vast/") ||
        lower.contains("preroll") ||
        lower.contains("pre_roll") ||
        lower.contains("ima3.js") ||
        (lower.contains("trafficjunky") && lower.contains("xml"))
    }

    fun buildEnhancementScript(
      adBlockOn: Boolean,
      popupBlockOn: Boolean,
      prerollSkipOn: Boolean,
    ): String = """
      (function() {
          if (!document.querySelector('meta[name="viewport"]')) {
              var vp = document.createElement('meta');
              vp.name = 'viewport';
              vp.content = 'width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes';
              if (document.head) document.head.appendChild(vp);
          }

          if ($popupBlockOn && !window.__phPopupKilled) {
              window.__phPopupKilled = true;
              window.open = function() {
                  if (window.PHLiveBrowser && window.PHLiveBrowser.onAdBlockedByScript) {
                      window.PHLiveBrowser.onAdBlockedByScript(1);
                  }
                  return null;
              };

              document.addEventListener('click', function(e) {
                  var el = e.target;
                  if (!el) return;
                  if (el.getAttribute && (el.getAttribute('data-ph-dl-badge') === '1' || el.id === '__phInPageDownloadBtn')) {
                      return;
                  }
                  var anchor = el.closest ? el.closest('a[href]') : null;
                  if (anchor) {
                      var href = anchor.getAttribute('href') || '';
                      var lowerHref = href.toLowerCase();
                      if (lowerHref.indexOf('trafficjunky') !== -1 ||
                          lowerHref.indexOf('exoclick') !== -1 ||
                          lowerHref.indexOf('realsrv') !== -1 ||
                          lowerHref.indexOf('juicyads') !== -1 ||
                          lowerHref.indexOf('stripchat') !== -1 ||
                          lowerHref.indexOf('livejasmin') !== -1 ||
                          lowerHref.indexOf('jerkmate') !== -1 ||
                          lowerHref.indexOf('chaturbate') !== -1 ||
                          lowerHref.indexOf('bongacams') !== -1 ||
                          lowerHref.indexOf('clickadu') !== -1 ||
                          lowerHref.indexOf('popads') !== -1 ||
                          lowerHref.indexOf('/out.php') !== -1) {
                          e.preventDefault();
                          e.stopPropagation();
                          if (window.PHLiveBrowser && window.PHLiveBrowser.onAdBlockedByScript) {
                              window.PHLiveBrowser.onAdBlockedByScript(1);
                          }
                          return false;
                      }
                      if (anchor.getAttribute('target') === '_blank') {
                          anchor.removeAttribute('target');
                      }
                  }
              }, true);
          }

          if ($adBlockOn) {
              if (!document.getElementById('__phAdBlockStyle')) {
                  var st = document.createElement('style');
                  st.id = '__phAdBlockStyle';
                  st.textContent = `
                      .ad-link, .adContainer, .tj-ads, .underplayerAd, .reklama,
                      div[id^="tj_"], iframe[src*="trafficjunky"], iframe[src*="adtng"],
                      iframe[src*="exoclick"], iframe[src*="realsrv"], iframe[src*="juicyads"],
                      iframe[src*="tsyndicate"], iframe[src*="plugrush"], iframe[src*="adsterra"],
                      .adsbytrafficjunky, .sniperModeEngaged, .premiumPromoBanner,
                      #abAlert, .networkBar, .frontListingWrapper .ad, .adSpot,
                      .preroll-wrapper, .mgp_adRoll, .mgp_PauseRoll, .playerFlvAd,
                      a[href*="trafficjunky"], a[href*="adtng"], a[href*="jerkmate"],
                      a[href*="stripchat"], a[href*="livejasmin"], a[href*="brazzers"],
                      a[href*="chaturbate"], a[href*="bongacams"], a[href*="exoclick"],
                      div[class*="ad-container"], div[class*="adWrapper"], div[class*="ad_box"],
                      .abovePlayerAd, .belowPlayerAd, .hd-clear-ad, .ad-bg, .exo-native-widget,
                      .sponsor-banner, .bottom-ad, .top-ad, #ad-bottom, #ad-header {
                          display: none !important;
                          height: 0 !important;
                          max-height: 0 !important;
                          visibility: hidden !important;
                          pointer-events: none !important;
                      }
                      body { overflow-x: hidden !important; }
                  `;
                  if (document.head) document.head.appendChild(st);
              }

              var badNodes = document.querySelectorAll(
                  'iframe[src*="trafficjunky"], iframe[src*="adtng"], iframe[src*="exoclick"], iframe[src*="realsrv"], iframe[src*="juicyads"], .adsbytrafficjunky, div[id^="tj_"]'
              );
              for (var k = 0; k < badNodes.length; k++) {
                  try { badNodes[k].remove(); } catch (e) {}
              }

              var allDivs = document.querySelectorAll('body > div, body > a, body > iframe');
              for (var dIdx = 0; dIdx < allDivs.length; dIdx++) {
                  var node = allDivs[dIdx];
                  if (!node || node.id === '__phInPageDownloadBtn') continue;
                  var cs = window.getComputedStyle(node);
                  if ((cs.position === 'fixed' || cs.position === 'absolute') &&
                      parseInt(cs.zIndex || '0', 10) > 900 &&
                      (parseFloat(cs.opacity || '1') < 0.05 || cs.backgroundColor === 'rgba(0, 0, 0, 0)') &&
                      node.offsetWidth >= window.innerWidth * 0.8 &&
                      node.offsetHeight >= window.innerHeight * 0.6) {
                      try {
                          node.remove();
                          if (window.PHLiveBrowser && window.PHLiveBrowser.onAdBlockedByScript) {
                              window.PHLiveBrowser.onAdBlockedByScript(1);
                          }
                      } catch (eOv) {}
                  }
              }
          }

          if ($prerollSkipOn) {
              var skipBtns = document.querySelectorAll('.mgp_skipAdButton, .skipAd, .prerollSkip, [class*="skipAd"], .video-ad-skip');
              for (var s = 0; s < skipBtns.length; s++) {
                  try { skipBtns[s].click(); } catch (e) {}
              }
          }

          function injectVideoDownloadButtons() {
              var playerWrap = document.querySelector('#player, .playerWrapper, #videoShow, .video-wrapper, #mobilePlayer, #html5video, .player-container, #video-player-bg, #main_video_player, #movie');
              if (playerWrap && !document.getElementById('__phInPageDownloadBtn')) {
                  var bar = document.createElement('div');
                  bar.id = '__phInPageDownloadBtn';
                  bar.style.cssText = 'margin: 8px 10px; padding: 11px 16px; background: linear-gradient(90deg, #6366F1, #8B5CF6); color: #FFF; font-weight: 800; font-size: 14px; border-radius: 10px; display: flex; align-items: center; justify-content: space-between; cursor: pointer; box-shadow: 0 3px 10px rgba(99,102,241,0.45); z-index: 9999;';
                  bar.innerHTML = '<span>⬇ WeLoad Video (1080p / 720p / 480p)</span><span style="background:#0B0C14;color:#A5B4FC;padding:3px 8px;border-radius:6px;font-size:11px;">FETCH MP4</span>';
                  bar.onclick = function(e) {
                      e.preventDefault();
                      e.stopPropagation();
                      if (window.PHLiveBrowser && window.PHLiveBrowser.onQuickDownloadClicked) {
                          window.PHLiveBrowser.onQuickDownloadClicked(window.location.href);
                      }
                  };
                  if (playerWrap.parentNode) {
                      playerWrap.parentNode.insertBefore(bar, playerWrap.nextSibling);
                  }
              }

              var cardSelector = [
                  'a[href*="view_video.php?viewkey="]',
                  '.thumb-block .thumb a',
                  '.mozaique .thumb-block a',
                  'a.video-thumb__image-container',
                  '.video-item a.thumb',
                  '.mbimg a',
                  'a.video_link',
                  'a[href*="/video-"][href*="/"]'
              ].join(', ');
              var videoLinks = document.querySelectorAll(cardSelector);
              for (var i = 0; i < videoLinks.length; i++) {
                  var linkEl = videoLinks[i];
                  var href = linkEl.getAttribute('href');
                  if (!href || href.indexOf('javascript:') === 0 || href === '#') continue;
                  var img = linkEl.querySelector('img, picture');
                  if (!img) continue;
                  if (linkEl.getAttribute('target') === '_blank') {
                      linkEl.removeAttribute('target');
                  }
                  if (linkEl.getAttribute('data-ph-dl-injected') === '1') continue;
                  linkEl.setAttribute('data-ph-dl-injected', '1');
                  var computedPos = window.getComputedStyle(linkEl).position;
                  if (computedPos === 'static' || !computedPos) {
                      linkEl.style.position = 'relative';
                  }

                  var dlBadge = document.createElement('div');
                  dlBadge.textContent = '⬇ Download';
                  dlBadge.setAttribute('data-ph-dl-badge', '1');
                  dlBadge.setAttribute('data-href', href);
                  dlBadge.style.cssText = 'position: absolute; top: 6px; right: 6px; background: rgba(99, 102, 241, 0.95); color: #FFF; font-weight: 800; font-size: 11px; padding: 4px 8px; border-radius: 6px; z-index: 50; box-shadow: 0 2px 6px rgba(0,0,0,0.6); cursor: pointer;';
                  dlBadge.onclick = function(ev) {
                      ev.preventDefault();
                      ev.stopPropagation();
                      var targetHref = this.getAttribute('data-href');
                      if (window.PHLiveBrowser && window.PHLiveBrowser.onQuickDownloadClicked) {
                          window.PHLiveBrowser.onQuickDownloadClicked(targetHref);
                      }
                      return false;
                  };
                  linkEl.appendChild(dlBadge);
              }
          }

          function addLiveDef(list, q, url, fmt) {
              if (!url || typeof url !== 'string') return;
              var clean = url.replace(/\\\//g, '/').trim();
              if (clean.indexOf('//') === 0) clean = 'https:' + clean;
              if (clean.indexOf('http') !== 0) return;
              var isHls = (fmt && String(fmt).toLowerCase() === 'hls') || clean.indexOf('.m3u8') !== -1;
              list.push({
                  quality: String(q || '720').replace(/[^0-9]/g, '') || '720',
                  videoUrl: clean,
                  format: isHls ? 'hls' : 'mp4'
              });
          }

          async function detectLiveStreams() {
              try {
                  var fvKey = Object.keys(window).find(function(k) { return k.indexOf('flashvars') === 0; });
                  var fv = fvKey ? window[fvKey] : null;
                  var rawDefs = [];
                  var title = document.title || 'Video';
                  var thumb = '';
                  var duration = 0;

                  var ogTitle = document.querySelector('meta[property="og:title"], meta[name="twitter:title"]');
                  if (ogTitle && ogTitle.content) title = ogTitle.content;
                  var ogImg = document.querySelector('meta[property="og:image"], meta[name="twitter:image"]');
                  if (ogImg && ogImg.content) thumb = ogImg.content;
                  var ogDur = document.querySelector('meta[property="video:duration"]');
                  if (ogDur && ogDur.content) duration = Number(ogDur.content) || 0;

                  if (fv && fv.mediaDefinitions) {
                      title = fv.video_title || title;
                      thumb = fv.image_url || thumb;
                      duration = Number(fv.video_duration || duration) || 0;
                      rawDefs = fv.mediaDefinitions;
                  } else {
                      var qiKey = Object.keys(window).find(function(k) { return k.indexOf('qualityItems_') === 0; });
                      if (qiKey && Array.isArray(window[qiKey])) {
                          rawDefs = window[qiKey].map(function(item) {
                              return {
                                  quality: String(item.text || item.quality || '720').replace(/[^0-9]/g, ''),
                                  videoUrl: item.url || '',
                                  format: (item.url && item.url.indexOf('.m3u8') !== -1) ? 'hls' : 'mp4'
                              };
                          });
                      }
                  }

                  if (window.html5player) {
                      var hp = window.html5player;
                      if (hp.url_high) addLiveDef(rawDefs, '720', hp.url_high, 'mp4');
                      if (hp.url_low) addLiveDef(rawDefs, '360', hp.url_low, 'mp4');
                      if (hp.url_hls) addLiveDef(rawDefs, '1080', hp.url_hls, 'hls');
                      if (hp.video_title) title = hp.video_title;
                      if (hp.url_thumb) thumb = hp.url_thumb;
                  }

                  if (window.initials && window.initials.xplayerSettings && window.initials.xplayerSettings.sources) {
                      var xSrc = window.initials.xplayerSettings.sources;
                      if (xSrc.standard) {
                          Object.keys(xSrc.standard).forEach(function(fmtKey) {
                              var arr = xSrc.standard[fmtKey];
                              if (Array.isArray(arr)) {
                                  arr.forEach(function(s) {
                                      addLiveDef(rawDefs, s.quality || s.label || '720', s.url || s.fallback, fmtKey);
                                  });
                              }
                          });
                      }
                      if (xSrc.hls && xSrc.hls.url) {
                          addLiveDef(rawDefs, '1080', xSrc.hls.url, 'hls');
                      }
                  }

                  if (window.stream_data) {
                      var sd = window.stream_data;
                      ['4k', '2160p', '1080p', '720p', '480p', '320p', '240p', 'm3u8', 'main'].forEach(function(k) {
                          var val = sd[k];
                          if (Array.isArray(val) && val.length > 0 && val[0]) {
                              addLiveDef(rawDefs, k === '4k' ? '2160' : k, val[0], k === 'm3u8' ? 'hls' : 'mp4');
                          } else if (typeof val === 'string' && val.indexOf('http') === 0) {
                              addLiveDef(rawDefs, k === '4k' ? '2160' : k, val, k === 'm3u8' ? 'hls' : 'mp4');
                          }
                      });
                  }

                  var videoEls = document.querySelectorAll('video, video source');
                  for (var v = 0; v < videoEls.length; v++) {
                      var el = videoEls[v];
                      var vSrc = el.src || el.currentSrc || el.getAttribute('src') || el.getAttribute('data-src') || '';
                      var qLabel = el.getAttribute('size') || el.getAttribute('label') || el.getAttribute('data-quality') || '720';
                      if (vSrc && vSrc.indexOf('http') === 0) {
                          addLiveDef(rawDefs, qLabel, vSrc, vSrc.indexOf('.m3u8') !== -1 ? 'hls' : 'mp4');
                      }
                  }

                  if (!rawDefs || rawDefs.length === 0) return;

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
                                          if (arr[j] && arr[j].videoUrl) finalDefs.push(arr[j]);
                                      }
                                  }
                              }
                          } catch (e) {}
                      } else {
                          finalDefs.push(d);
                      }
                  }

                  if (finalDefs.length === 0) finalDefs = rawDefs;

                  var uploaderEl = document.querySelector('.usernameBadgesWrapper a, .usernameWrap a, a.bolded, .uploader-name');
                  var uploader = uploaderEl ? (uploaderEl.textContent || '').trim() : (window.location.hostname || 'WeLoad');

                  if (window.PHLiveBrowser && window.PHLiveBrowser.onVideoDetected) {
                      window.PHLiveBrowser.onVideoDetected(JSON.stringify({
                          pageUrl: window.location.href,
                          title: title,
                          thumb: thumb,
                          duration: duration,
                          uploader: uploader,
                          defs: finalDefs
                      }));
                  }
              } catch (err) {}
          }

          injectVideoDownloadButtons();
          detectLiveStreams();
          setTimeout(function() {
              injectVideoDownloadButtons();
              detectLiveStreams();
          }, 1200);
      })();
    """.trimIndent()

    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun JsonObject.str(key: String, default: String = ""): String =
      (this[key] as? JsonPrimitive)?.content ?: default

    fun parseDetectedVideoJson(
      jsonStr: String,
      sniffedUrls: Set<String>,
      userAgent: String,
    ): ExtractedWebVideo? {
      return try {
        val obj = jsonParser.parseToJsonElement(jsonStr).jsonObject
        val pageUrl = obj.str("pageUrl", "https://www.pornhub.com")
        val siteName = WebViewExtractorEngine.inferSiteName(pageUrl)
        val title = obj.str("title", "$siteName Video")
          .replace(
            Regex(
              """\s*-\s*(Pornhub\.com|Pornhub|XVIDEOS\.COM|XNXX\.COM|xHamster|SpankBang|Eporner).*$""",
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
        val defs = (obj["defs"] as? JsonArray) ?: JsonArray(emptyList())

        val formats = LinkedHashMap<String, VideoStreamVariant>()
        for (elem in defs) {
          val d = elem as? JsonObject ?: continue
          val videoUrl = d.str("videoUrl").replace("\\/", "/").trim()
          if (!videoUrl.startsWith("http") || videoUrl.contains("get_media") || videoUrl.contains("/media/mp4")) continue

          val fmtStr = d.str("format").lowercase()
          val isHls = fmtStr == "hls" || videoUrl.contains(".m3u8")
          val formatType = if (isHls) "HLS" else "MP4"

          val height: Int = when (val qObj = d["quality"]) {
            is JsonPrimitive -> qObj.content.filter { it.isDigit() }.toIntOrNull() ?: 0
            is JsonArray -> {
              if (qObj.size == 1) {
                (qObj[0] as? JsonPrimitive)?.content?.filter { it.isDigit() }?.toIntOrNull() ?: 0
              } else 0
            }
            is JsonObject, null -> 0
          }
          val resolvedHeight = if (height > 0) height else WebViewExtractorEngine.inferHeightFromUrl(videoUrl)
          val key = "${formatType}_$resolvedHeight"
          val isDef = (d["defaultQuality"] as? JsonPrimitive)?.booleanOrNull ?: false
          if (!formats.containsKey(key)) {
            formats[key] = VideoStreamVariant(
              quality = "${resolvedHeight}p",
              height = resolvedHeight,
              formatType = formatType,
              videoUrl = videoUrl,
              isDefault = isDef,
            )
          }
        }

        for (u in sniffedUrls) {
          val isHls = u.contains(".m3u8")
          val fmtType = if (isHls) "HLS" else "MP4"
          val h = WebViewExtractorEngine.inferHeightFromUrl(u)
          val key = "${fmtType}_$h"
          if (!formats.containsKey(key)) {
            formats[key] = VideoStreamVariant(
              quality = "${h}p",
              height = h,
              formatType = fmtType,
              videoUrl = u,
            )
          }
        }

        val sorted = formats.values.sortedWith(
          compareByDescending<VideoStreamVariant> { it.formatType == "MP4" }
            .thenByDescending { it.height }
        )
        if (sorted.isEmpty()) return null

        val cookies = WebViewExtractorEngine.safeGetWebViewCookies(pageUrl)
        ExtractedWebVideo(
          pageUrl = pageUrl,
          viewKey = WebViewExtractorEngine.parseViewKey(pageUrl),
          title = title.ifBlank { "Video_${WebViewExtractorEngine.parseViewKey(pageUrl)}" },
          durationSec = duration,
          thumbnailUrl = thumb,
          uploader = uploader,
          cookies = cookies,
          userAgent = userAgent,
          variants = sorted,
        )
      } catch (_: Throwable) {
        null
      }
    }
  }
}

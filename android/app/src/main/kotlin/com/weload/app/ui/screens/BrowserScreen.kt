package com.weload.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.weload.app.browser.BrowserTabManager
import com.weload.app.data.AppSettings
import com.weload.app.engine.ExtractedWebVideo
import com.weload.app.engine.MediaEngine
import com.weload.app.engine.VideoStreamVariant
import com.weload.app.engine.WebViewExtractorEngine
import com.weload.app.ui.formatDuration
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private val ShieldGreen = Color(0xFF22C55E)
private val DangerRed = Color(0xFFEF4444)

@Composable
fun QualityOptionRow(
  variant: VideoStreamVariant,
  isSelected: Boolean,
  onClick: () -> Unit,
) {
  val primary = MaterialTheme.colorScheme.primary
  val containerBg = if (isSelected) {
    primary.copy(alpha = 0.14f)
  } else {
    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
  }
  val borderColor = if (isSelected) primary else MaterialTheme.colorScheme.outlineVariant

  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(containerBg)
      .border(
        width = if (isSelected) 1.5.dp else 1.dp,
        color = borderColor,
        shape = RoundedCornerShape(12.dp),
      )
      .clickable { onClick() }
      .padding(horizontal = 10.dp, vertical = 10.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.weight(1f),
    ) {
      RadioButton(
        selected = isSelected,
        onClick = onClick,
        modifier = Modifier.size(22.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = variant.quality,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 15.sp,
            color = if (isSelected) primary else MaterialTheme.colorScheme.onSurface,
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = variant.qualityDescription,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Text(
          text = if (variant.formatType.equals("MP4", ignoreCase = true)) {
            "Direct MP4 • Fast Pause/Resume"
          } else {
            "HLS Stream • Auto-Merged to MP4"
          },
          fontSize = 11.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
        )
      }
    }

    val isMp4 = variant.formatType.equals("MP4", ignoreCase = true)
    Text(
      text = variant.badgeText,
      fontSize = 10.sp,
      fontWeight = FontWeight.Bold,
      color = if (isMp4) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
      modifier = Modifier
        .clip(RoundedCornerShape(6.dp))
        .background(if (isMp4) primary else MaterialTheme.colorScheme.surfaceVariant)
        .padding(horizontal = 7.dp, vertical = 4.dp),
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
  isBrowserVisible: Boolean,
  browserTabManager: BrowserTabManager,
  onExtractVideoUrl: (String) -> Unit,
  onDirectEnqueueDownload: (ExtractedWebVideo, VideoStreamVariant, String?) -> Unit,
  onOpenDownloadsTab: () -> Unit,
  activeDownloadCount: Int,
) {
  val context = LocalContext.current
  val focusManager = LocalFocusManager.current
  val coroutineScope = rememberCoroutineScope()
  val activeTab = browserTabManager.activeTab
  val primary = MaterialTheme.colorScheme.primary

  val currentUrl = activeTab?.url?.value ?: BrowserTabManager.DEFAULT_HOME_URL
  val currentTitle = activeTab?.title?.value ?: "DuckDuckGo"
  val canGoBack = activeTab?.canGoBack?.value ?: false
  val canGoForward = activeTab?.canGoForward?.value ?: false
  val pageProgress = activeTab?.progress?.intValue ?: 100
  val isDesktopMode = activeTab?.isDesktopMode?.value ?: false
  val isIncognito = browserTabManager.isIncognito.value
  val keepBrowserCookies by AppSettings.keepBrowserCookies.collectAsState()
  val liveDetectedVideo = activeTab?.liveDetectedVideo?.value
  val isCurrentBookmarked = browserTabManager.isBookmarked(currentUrl)
  val adBlockEnabled = browserTabManager.adBlockEnabled.value
  val popupBlockEnabled = browserTabManager.popupBlockEnabled.value
  val prerollSkipEnabled = browserTabManager.prerollSkipEnabled.value
  val blockedAdsCount = browserTabManager.blockedAdsCount.intValue

  var addressBarText by remember { mutableStateOf(currentUrl) }
  var isEditingAddressBar by remember { mutableStateOf(false) }

  LaunchedEffect(currentUrl, activeTab?.id, isEditingAddressBar) {
    if (!isEditingAddressBar) {
      addressBarText = currentUrl
    }
  }

  var showQualitySheet by remember { mutableStateOf(false) }
  var sheetSelectedIndex by remember { mutableIntStateOf(0) }
  var showTabSwitcherSheet by remember { mutableStateOf(false) }
  var showBookmarksHistorySheet by remember { mutableStateOf(false) }
  var bookmarksHistoryInitialTab by remember { mutableIntStateOf(0) }
  var showOverflowMenu by remember { mutableStateOf(false) }
  var showFindInPageBar by remember { mutableStateOf(false) }
  var findQuery by remember { mutableStateOf("") }
  var showAdBlockDialog by remember { mutableStateOf(false) }

  // In-Browser Video Fetcher Sheet State
  var showInBrowserFetcherSheet by remember { mutableStateOf(false) }
  var fetcherTargetUrl by remember { mutableStateOf("") }
  var isFetchingInSheet by remember { mutableStateOf(false) }
  var fetcherStatusText by remember { mutableStateOf("") }
  var fetcherErrorText by remember { mutableStateOf<String?>(null) }
  var fetcherVideoInfo by remember { mutableStateOf<ExtractedWebVideo?>(null) }
  var fetcherSelectedFormatIdx by remember { mutableIntStateOf(0) }
  var fetcherEditableTitle by remember { mutableStateOf("") }

  fun launchInBrowserVideoFetcher(targetUrl: String) {
    val clean = WebViewExtractorEngine.extractUrlFromText(targetUrl)
    if (clean.isBlank()) return
    fetcherTargetUrl = clean
    fetcherSelectedFormatIdx = 0
    fetcherErrorText = null

    val currentDetected = activeTab?.liveDetectedVideo?.value
    val currentKey = WebViewExtractorEngine.parseViewKey(clean)
    val detectedKey = currentDetected?.let { WebViewExtractorEngine.parseViewKey(it.pageUrl) }
    if (currentDetected != null && currentDetected.variants.isNotEmpty() &&
      ((currentKey.isNotBlank() && currentKey == detectedKey) || currentDetected.pageUrl == clean)
    ) {
      fetcherVideoInfo = currentDetected
      fetcherEditableTitle = currentDetected.title
      isFetchingInSheet = false
      showInBrowserFetcherSheet = true
      return
    }

    fetcherVideoInfo = null
    fetcherEditableTitle = ""
    isFetchingInSheet = true
    fetcherStatusText = "Fetching 1080p / 720p / 480p qualities..."
    showInBrowserFetcherSheet = true

    coroutineScope.launch {
      val lowerClean = clean.lowercase()
      val isYouTubeOrMusic = "youtube.com" in lowerClean || "youtu.be" in lowerClean ||
        "open.spotify.com" in lowerClean || "spotify.link" in lowerClean || "soundcloud.com" in lowerClean || "bandcamp.com" in lowerClean

      suspend fun fallbackViaUnifiedMediaEngine(): Result<ExtractedWebVideo> = runCatching {
        fetcherStatusText = "Extracting streams via WeLoad Unified Engine..."
        val mediaInfo = MediaEngine.fetchInfo(clean, preferPlaylist = false)
        val variants = if (mediaInfo.streamVariants.isNotEmpty()) {
          mediaInfo.streamVariants
        } else {
          val heights = mediaInfo.videoHeights.ifEmpty { listOf(1080, 720, 480, 360) }
          heights.map { h ->
            VideoStreamVariant(
              quality = "${h}p",
              height = h,
              formatType = "MP4",
              videoUrl = mediaInfo.url,
            )
          }
        }
        ExtractedWebVideo(
          pageUrl = mediaInfo.url,
          viewKey = WebViewExtractorEngine.parseViewKey(mediaInfo.url),
          title = mediaInfo.title,
          durationSec = mediaInfo.durationSec ?: 0L,
          thumbnailUrl = mediaInfo.thumbnail.orEmpty(),
          uploader = mediaInfo.uploader ?: WebViewExtractorEngine.inferSiteName(mediaInfo.url),
          cookies = mediaInfo.cookies.ifBlank { WebViewExtractorEngine.safeGetWebViewCookies(clean) },
          userAgent = mediaInfo.userAgent.ifBlank { WebViewExtractorEngine.DEFAULT_MOBILE_UA },
          variants = variants,
        )
      }

      val res = if (isYouTubeOrMusic) {
        fallbackViaUnifiedMediaEngine()
      } else {
        val webRes = WebViewExtractorEngine.extractVideoInfo(
          context = context,
          rawInputUrl = clean,
          onStatusUpdate = { msg -> fetcherStatusText = msg },
        )
        if (webRes.isSuccess) webRes else fallbackViaUnifiedMediaEngine().fold(
          onSuccess = { Result.success(it) },
          onFailure = { webRes },
        )
      }

      isFetchingInSheet = false
      res.onSuccess { info ->
        fetcherVideoInfo = info
        fetcherEditableTitle = info.title
        fetcherSelectedFormatIdx = 0
      }.onFailure { err ->
        fetcherErrorText = err.message ?: "Could not fetch video qualities from this link."
      }
    }
  }

  val requestedFetchUrl = browserTabManager.requestedFetchUrl.value
  LaunchedEffect(requestedFetchUrl) {
    if (!requestedFetchUrl.isNullOrBlank()) {
      val urlToFetch = requestedFetchUrl
      browserTabManager.requestedFetchUrl.value = null
      launchInBrowserVideoFetcher(urlToFetch)
    }
  }

  val longPressedUrl = browserTabManager.longPressedLinkUrl.value
  val searchEngineMode = browserTabManager.searchEngine.value

  val isVideoPage = remember(currentUrl, liveDetectedVideo) {
    val lower = currentUrl.lowercase()
    liveDetectedVideo != null ||
      lower.contains("/embed/") ||
      lower.contains("/video") ||
      lower.contains("/watch") ||
      lower.contains("/reel") ||
      lower.contains("/shorts/")
  }

  BackHandler(enabled = isBrowserVisible && (showFindInPageBar || canGoBack)) {
    if (showFindInPageBar) {
      showFindInPageBar = false
      activeTab?.webView?.clearMatches()
    } else {
      activeTab?.webView?.goBack()
    }
  }

  Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
      // 1. Top Address & Quick Action Bar
      Surface(
        color = if (isIncognito) Color(0xFF1F1629) else MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 4.dp, vertical = 6.dp),
          ) {
            IconButton(
              onClick = {
                focusManager.clearFocus()
                browserTabManager.loadUrlInActiveTab(BrowserTabManager.DEFAULT_HOME_URL)
              },
              modifier = Modifier.size(32.dp),
            ) {
              Icon(
                imageVector = if (isIncognito) Icons.Default.VisibilityOff else Icons.Default.Home,
                contentDescription = "Home",
                tint = primary,
                modifier = Modifier.size(18.dp),
              )
            }

            // Pill Search / URL Address Bar with Search Engine Selector Badge
            Row(
              verticalAlignment = Alignment.CenterVertically,
              modifier = Modifier
                .weight(1f)
                .height(36.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                  width = 1.dp,
                  color = if (isEditingAddressBar) primary else MaterialTheme.colorScheme.outlineVariant,
                  shape = RoundedCornerShape(18.dp),
                )
                .padding(horizontal = 8.dp),
            ) {
              val engineBadgeText = when (searchEngineMode) {
                "GOOGLE" -> "G"
                "YOUTUBE" -> "YT"
                else -> "🦆DDG"
              }
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                  .clip(RoundedCornerShape(10.dp))
                  .background(primary.copy(alpha = 0.16f))
                  .clickable {
                    val next = when (searchEngineMode) {
                      "DUCKDUCKGO" -> "GOOGLE"
                      "GOOGLE" -> "YOUTUBE"
                      else -> "DUCKDUCKGO"
                    }
                    browserTabManager.setSearchEngineMode(next)
                    val label = when (next) {
                      "DUCKDUCKGO" -> "DuckDuckGo Search"
                      "GOOGLE" -> "Google Search"
                      else -> "YouTube Search"
                    }
                    Toast.makeText(context, "Search Engine: $label", Toast.LENGTH_SHORT).show()
                  }
                  .padding(horizontal = 6.dp, vertical = 2.dp),
              ) {
                Text(
                  text = engineBadgeText,
                  color = primary,
                  fontWeight = FontWeight.ExtraBold,
                  fontSize = 10.sp,
                )
              }
              Spacer(modifier = Modifier.width(6.dp))
              BasicTextField(
                value = addressBarText,
                onValueChange = { addressBarText = it },
                singleLine = true,
                textStyle = TextStyle(
                  color = MaterialTheme.colorScheme.onSurface,
                  fontSize = 13.sp,
                ),
                cursorBrush = SolidColor(primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(
                  onGo = {
                    isEditingAddressBar = false
                    focusManager.clearFocus()
                    browserTabManager.loadUrlInActiveTab(addressBarText)
                  }
                ),
                modifier = Modifier
                  .weight(1f)
                  .onFocusChanged { state ->
                    isEditingAddressBar = state.isFocused
                  },
              )
              if (addressBarText.isNotEmpty() && isEditingAddressBar) {
                IconButton(
                  onClick = { addressBarText = "" },
                  modifier = Modifier.size(28.dp),
                ) {
                  Icon(
                    Icons.Default.Close,
                    contentDescription = "Clear",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                  )
                }
              } else {
                IconButton(
                  onClick = {
                    focusManager.clearFocus()
                    browserTabManager.reloadActiveTab(hardReload = false)
                  },
                  modifier = Modifier.size(28.dp),
                ) {
                  Icon(
                    imageVector = if (pageProgress in 1..99) Icons.Default.Close else Icons.Default.Refresh,
                    contentDescription = if (pageProgress in 1..99) "Stop Loading" else "Reload Page",
                    tint = if (pageProgress in 1..99) DangerRed else primary,
                    modifier = Modifier.size(17.dp),
                  )
                }
              }
            }

            // Bookmark Star Toggle Button (★ / ☆)
            IconButton(
              onClick = {
                val added = browserTabManager.toggleBookmark(currentTitle, currentUrl)
                Toast.makeText(
                  context,
                  if (added) "Added to Bookmarks" else "Removed from Bookmarks",
                  Toast.LENGTH_SHORT,
                ).show()
              },
              modifier = Modifier.size(30.dp),
            ) {
              Icon(
                imageVector = if (isCurrentBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                contentDescription = "Bookmark Page",
                tint = if (isCurrentBookmarked) primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(19.dp),
              )
            }

            // AdBlocker Shield Button + Blocked Counter Badge
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .height(26.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                  if (adBlockEnabled) ShieldGreen.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant
                )
                .border(
                  width = 1.dp,
                  color = if (adBlockEnabled) ShieldGreen else MaterialTheme.colorScheme.outline,
                  shape = RoundedCornerShape(12.dp),
                )
                .clickable {
                  focusManager.clearFocus()
                  showAdBlockDialog = true
                }
                .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
              ) {
                Icon(
                  imageVector = Icons.Default.Shield,
                  contentDescription = "AdBlocker Shield",
                  tint = if (adBlockEnabled) ShieldGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(13.dp),
                )
                Text(
                  text = if (adBlockEnabled) {
                    if (blockedAdsCount > 999) "999+" else blockedAdsCount.toString()
                  } else {
                    "OFF"
                  },
                  color = if (adBlockEnabled) ShieldGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                  fontWeight = FontWeight.ExtraBold,
                  fontSize = 10.sp,
                )
              }
            }

            // + New Tab Button
            IconButton(
              onClick = {
                focusManager.clearFocus()
                browserTabManager.createNewTab(BrowserTabManager.DEFAULT_HOME_URL, selectImmediately = true)
              },
              modifier = Modifier.size(28.dp),
            ) {
              Icon(
                Icons.Default.Add,
                contentDescription = "New Tab",
                tint = primary,
                modifier = Modifier.size(19.dp),
              )
            }

            // Tab Counter Badge [N]
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .padding(horizontal = 2.dp)
                .size(24.dp)
                .clip(RoundedCornerShape(6.dp))
                .border(1.5.dp, primary, RoundedCornerShape(6.dp))
                .clickable {
                  focusManager.clearFocus()
                  showTabSwitcherSheet = true
                },
            ) {
              Text(
                text = browserTabManager.tabs.size.toString(),
                color = primary,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 11.sp,
              )
            }

            // ⋮ More Browser Menu
            Box {
              IconButton(
                onClick = {
                  focusManager.clearFocus()
                  showOverflowMenu = true
                },
                modifier = Modifier.size(30.dp),
              ) {
                Icon(
                  Icons.Default.MoreVert,
                  contentDescription = "Browser Menu",
                  tint = MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.size(19.dp),
                )
              }

              DropdownMenu(
                expanded = showOverflowMenu,
                onDismissRequest = { showOverflowMenu = false },
              ) {
                DropdownMenuItem(
                  text = {
                    Text(
                      text = if (adBlockEnabled) "AdBlocker Shield ($blockedAdsCount blocked)" else "AdBlocker Shield (OFF)",
                      color = if (adBlockEnabled) ShieldGreen else MaterialTheme.colorScheme.onSurface,
                      fontWeight = FontWeight.Bold,
                    )
                  },
                  leadingIcon = {
                    Icon(
                      Icons.Default.Shield,
                      null,
                      tint = if (adBlockEnabled) ShieldGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  },
                  onClick = {
                    showOverflowMenu = false
                    showAdBlockDialog = true
                  },
                )
                DropdownMenuItem(
                  text = { Text("Fetch Video on Page", color = primary, fontWeight = FontWeight.Bold) },
                  leadingIcon = { Icon(Icons.Default.Bolt, null, tint = primary) },
                  onClick = {
                    showOverflowMenu = false
                    launchInBrowserVideoFetcher(currentUrl)
                  },
                )
                DropdownMenuItem(
                  text = { Text("Hard Reload Page (Bypass Cache)") },
                  leadingIcon = { Icon(Icons.Default.Refresh, null, tint = primary) },
                  onClick = {
                    showOverflowMenu = false
                    browserTabManager.reloadActiveTab(hardReload = true)
                    Toast.makeText(context, "Hard reloading page...", Toast.LENGTH_SHORT).show()
                  },
                )
                DropdownMenuItem(
                  text = { Text("DuckDuckGo Search Home", color = primary, fontWeight = FontWeight.SemiBold) },
                  leadingIcon = { Icon(Icons.Default.TravelExplore, null, tint = primary) },
                  onClick = {
                    showOverflowMenu = false
                    browserTabManager.searchOnDuckDuckGo("")
                  },
                )
                DropdownMenuItem(
                  text = {
                    val engName = when (searchEngineMode) {
                      "GOOGLE" -> "Google"
                      "YOUTUBE" -> "YouTube"
                      else -> "DuckDuckGo"
                    }
                    Text("Default Search: $engName (Tap to switch)")
                  },
                  leadingIcon = { Icon(Icons.AutoMirrored.Filled.ManageSearch, null, tint = primary) },
                  onClick = {
                    val next = when (searchEngineMode) {
                      "DUCKDUCKGO" -> "GOOGLE"
                      "GOOGLE" -> "YOUTUBE"
                      else -> "DUCKDUCKGO"
                    }
                    browserTabManager.setSearchEngineMode(next)
                  },
                )
                HorizontalDivider()
                DropdownMenuItem(
                  text = { Text("New Tab") },
                  leadingIcon = { Icon(Icons.Default.AddBox, null, tint = primary) },
                  onClick = {
                    showOverflowMenu = false
                    browserTabManager.createNewTab(BrowserTabManager.DEFAULT_HOME_URL, selectImmediately = true)
                  },
                )
                DropdownMenuItem(
                  text = {
                    Text(if (isCurrentBookmarked) "Remove Bookmark" else "Bookmark This Page")
                  },
                  leadingIcon = {
                    Icon(
                      if (isCurrentBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                      null,
                      tint = primary,
                    )
                  },
                  onClick = {
                    showOverflowMenu = false
                    val added = browserTabManager.toggleBookmark(currentTitle, currentUrl)
                    Toast.makeText(
                      context,
                      if (added) "Bookmarked!" else "Bookmark removed",
                      Toast.LENGTH_SHORT,
                    ).show()
                  },
                )
                DropdownMenuItem(
                  text = { Text("Bookmarks (${browserTabManager.bookmarks.size})") },
                  leadingIcon = { Icon(Icons.Default.CollectionsBookmark, null, tint = primary) },
                  onClick = {
                    showOverflowMenu = false
                    bookmarksHistoryInitialTab = 0
                    showBookmarksHistorySheet = true
                  },
                )
                DropdownMenuItem(
                  text = { Text("Browsing History") },
                  leadingIcon = { Icon(Icons.Default.History, null, tint = primary) },
                  onClick = {
                    showOverflowMenu = false
                    bookmarksHistoryInitialTab = 1
                    showBookmarksHistorySheet = true
                  },
                )
                DropdownMenuItem(
                  text = { Text("Find in Page") },
                  leadingIcon = { Icon(Icons.Default.FindInPage, null) },
                  onClick = {
                    showOverflowMenu = false
                    showFindInPageBar = true
                  },
                )
                DropdownMenuItem(
                  text = {
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.SpaceBetween,
                      modifier = Modifier.fillMaxWidth(),
                    ) {
                      Text("Desktop Site")
                      Checkbox(checked = isDesktopMode, onCheckedChange = null)
                    }
                  },
                  leadingIcon = { Icon(Icons.Default.Computer, null, tint = if (isDesktopMode) primary else MaterialTheme.colorScheme.onSurface) },
                  onClick = {
                    showOverflowMenu = false
                    activeTab?.let { browserTabManager.toggleDesktopMode(it) }
                  },
                )
                DropdownMenuItem(
                  text = {
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.SpaceBetween,
                      modifier = Modifier.fillMaxWidth(),
                    ) {
                      Text("Incognito Mode")
                      Checkbox(checked = isIncognito, onCheckedChange = null)
                    }
                  },
                  leadingIcon = { Icon(Icons.Default.VisibilityOff, null, tint = if (isIncognito) primary else MaterialTheme.colorScheme.onSurface) },
                  onClick = {
                    showOverflowMenu = false
                    browserTabManager.isIncognito.value = !isIncognito
                    Toast.makeText(
                      context,
                      if (browserTabManager.isIncognito.value) "Incognito ON (History paused)" else "Incognito OFF",
                      Toast.LENGTH_SHORT,
                    ).show()
                  },
                )
                DropdownMenuItem(
                  text = {
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.SpaceBetween,
                      modifier = Modifier.fillMaxWidth(),
                    ) {
                      Text("Keep Login Cookies")
                      Checkbox(checked = keepBrowserCookies, onCheckedChange = null)
                    }
                  },
                  leadingIcon = { Icon(Icons.Default.Lock, null, tint = if (keepBrowserCookies) primary else MaterialTheme.colorScheme.onSurface) },
                  onClick = {
                    showOverflowMenu = false
                    val nextKeep = !keepBrowserCookies
                    AppSettings.setKeepBrowserCookies(nextKeep)
                    Toast.makeText(
                      context,
                      if (nextKeep) "Login cookies kept across launches (FB / IG / YT Music)" else "Fresh cookies on next launch",
                      Toast.LENGTH_SHORT,
                    ).show()
                  },
                )
                HorizontalDivider()
                DropdownMenuItem(
                  text = { Text("Copy Page Link") },
                  leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                  onClick = {
                    showOverflowMenu = false
                    browserCopyToClipboard(context, currentUrl)
                  },
                )
                DropdownMenuItem(
                  text = { Text("Share Page") },
                  leadingIcon = { Icon(Icons.Default.Share, null) },
                  onClick = {
                    showOverflowMenu = false
                    browserShareUrl(context, currentUrl, currentTitle)
                  },
                )
                DropdownMenuItem(
                  text = { Text("Open in External Browser") },
                  leadingIcon = { Icon(Icons.Default.OpenInBrowser, null) },
                  onClick = {
                    showOverflowMenu = false
                    runCatching {
                      context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)))
                    }
                  },
                )
                DropdownMenuItem(
                  text = { Text("Clear Browser Cache") },
                  leadingIcon = { Icon(Icons.Default.CleaningServices, null) },
                  onClick = {
                    showOverflowMenu = false
                    browserTabManager.clearBrowserCache()
                  },
                )
              }
            }
          }

          // Optional Find-in-Page Bar
          AnimatedVisibility(visible = showFindInPageBar) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
              Icon(Icons.Default.Search, null, tint = primary, modifier = Modifier.size(16.dp))
              BasicTextField(
                value = findQuery,
                onValueChange = {
                  findQuery = it
                  activeTab?.webView?.findAllAsync(it)
                },
                singleLine = true,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp),
                cursorBrush = SolidColor(primary),
                modifier = Modifier
                  .weight(1f)
                  .clip(RoundedCornerShape(8.dp))
                  .background(MaterialTheme.colorScheme.surface)
                  .padding(horizontal = 10.dp, vertical = 6.dp),
              )
              IconButton(
                onClick = { activeTab?.webView?.findNext(false) },
                modifier = Modifier.size(28.dp),
              ) {
                Icon(Icons.Default.KeyboardArrowUp, "Previous")
              }
              IconButton(
                onClick = { activeTab?.webView?.findNext(true) },
                modifier = Modifier.size(28.dp),
              ) {
                Icon(Icons.Default.KeyboardArrowDown, "Next")
              }
              IconButton(
                onClick = {
                  showFindInPageBar = false
                  findQuery = ""
                  activeTab?.webView?.clearMatches()
                },
                modifier = Modifier.size(28.dp),
              ) {
                Icon(Icons.Default.Close, "Close Find")
              }
            }
          }

          if (pageProgress in 1..99) {
            LinearProgressIndicator(
              progress = { pageProgress / 100f },
              color = primary,
              trackColor = Color.Transparent,
              modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
            )
          }
        }
      }

      // 2. Persistent Multi-Tab WebView Container
      AndroidView(
        factory = {
          (browserTabManager.webViewContainer.parent as? ViewGroup)?.removeView(
            browserTabManager.webViewContainer
          )
          browserTabManager.webViewContainer
        },
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f),
      )

      // 3. Dedicated Mobile Browser Control Bar (Back, Forward, Reload, Bookmarks, History, Download Pill)
      Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            IconButton(
              onClick = { if (activeTab?.webView?.canGoBack() == true) activeTab.webView.goBack() },
              enabled = canGoBack,
              modifier = Modifier.size(34.dp),
            ) {
              Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                modifier = Modifier.size(20.dp),
              )
            }

            IconButton(
              onClick = { if (activeTab?.webView?.canGoForward() == true) activeTab.webView.goForward() },
              enabled = canGoForward,
              modifier = Modifier.size(34.dp),
            ) {
              Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = "Forward",
                modifier = Modifier.size(20.dp),
              )
            }

            IconButton(
              onClick = {
                focusManager.clearFocus()
                browserTabManager.reloadActiveTab(hardReload = false)
              },
              modifier = Modifier.size(34.dp),
            ) {
              if (pageProgress in 1..99) {
                Box(contentAlignment = Alignment.Center) {
                  CircularProgressIndicator(
                    color = primary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(22.dp),
                  )
                  Icon(
                    Icons.Default.Close,
                    contentDescription = "Stop Loading",
                    tint = DangerRed,
                    modifier = Modifier.size(13.dp),
                  )
                }
              } else {
                Icon(
                  Icons.Default.Refresh,
                  contentDescription = "Reload Page",
                  tint = primary,
                  modifier = Modifier.size(20.dp),
                )
              }
            }

            IconButton(
              onClick = {
                bookmarksHistoryInitialTab = 0
                showBookmarksHistorySheet = true
              },
              modifier = Modifier.size(34.dp),
            ) {
              Icon(
                Icons.Default.CollectionsBookmark,
                contentDescription = "Bookmarks",
                tint = if (browserTabManager.bookmarks.isNotEmpty()) primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(19.dp),
              )
            }

            IconButton(
              onClick = {
                bookmarksHistoryInitialTab = 1
                showBookmarksHistorySheet = true
              },
              modifier = Modifier.size(34.dp),
            ) {
              Icon(
                Icons.Default.History,
                contentDescription = "History",
                modifier = Modifier.size(20.dp),
              )
            }

            if (activeDownloadCount > 0) {
              IconButton(
                onClick = onOpenDownloadsTab,
                modifier = Modifier.size(34.dp),
              ) {
                Icon(
                  Icons.Default.Downloading,
                  contentDescription = "Active Downloads",
                  tint = primary,
                  modifier = Modifier.size(20.dp),
                )
              }
            }
          }

          Button(
            onClick = {
              if (liveDetectedVideo != null && liveDetectedVideo.variants.isNotEmpty()) {
                sheetSelectedIndex = 0
                showQualitySheet = true
              } else {
                launchInBrowserVideoFetcher(currentUrl)
              }
            },
            colors = ButtonDefaults.buttonColors(
              containerColor = if (isVideoPage) primary else MaterialTheme.colorScheme.secondaryContainer,
              contentColor = if (isVideoPage) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
            ),
            shape = RoundedCornerShape(20.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.height(36.dp),
          ) {
            Icon(
              Icons.Default.Download,
              contentDescription = null,
              modifier = Modifier.size(17.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            val btnText = when {
              liveDetectedVideo != null && liveDetectedVideo.variants.isNotEmpty() -> {
                val best = liveDetectedVideo.variants.first().quality
                "Download ($best • ${liveDetectedVideo.variants.size})"
              }
              isVideoPage -> "Fetch & Download"
              else -> "Video Fetcher"
            }
            Text(
              text = btnText,
              fontWeight = FontWeight.ExtraBold,
              fontSize = 12.sp,
            )
          }
        }
      }
    }

    // Long-Press Link Context Sheet
    if (!longPressedUrl.isNullOrBlank()) {
      val targetLink = longPressedUrl
      ModalBottomSheet(
        onDismissRequest = { browserTabManager.longPressedLinkUrl.value = null },
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "Link Options",
            fontWeight = FontWeight.ExtraBold,
            fontSize = 15.sp,
            color = primary,
          )
          Text(
            text = targetLink,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

          ListItem(
            headlineContent = { Text("Open in New Tab", fontWeight = FontWeight.SemiBold) },
            leadingContent = { Icon(Icons.Default.AddBox, null, tint = primary) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .clickable {
                browserTabManager.longPressedLinkUrl.value = null
                browserTabManager.createNewTab(targetLink, selectImmediately = true)
              },
          )
          ListItem(
            headlineContent = { Text("Open in Background Tab", fontWeight = FontWeight.SemiBold) },
            supportingContent = { Text("Keep browsing current page while tab loads", fontSize = 11.sp) },
            leadingContent = { Icon(Icons.Default.Tab, null, tint = primary) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .clickable {
                browserTabManager.longPressedLinkUrl.value = null
                browserTabManager.createNewTab(targetLink, selectImmediately = false)
                Toast.makeText(context, "Opened in background tab (${browserTabManager.tabs.size} tabs)", Toast.LENGTH_SHORT).show()
              },
          )
          ListItem(
            headlineContent = { Text("Fetch & Download Video Here (In Browser)", color = primary, fontWeight = FontWeight.Bold) },
            supportingContent = { Text("Extract 1080p / 720p / 480p without leaving your tab", fontSize = 11.sp) },
            leadingContent = { Icon(Icons.Default.Download, null, tint = primary) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .clickable {
                browserTabManager.longPressedLinkUrl.value = null
                launchInBrowserVideoFetcher(targetLink)
              },
          )
          ListItem(
            headlineContent = { Text("Send Link to Home Analyzer") },
            leadingContent = { Icon(Icons.Default.Bolt, null, tint = primary) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .clickable {
                browserTabManager.longPressedLinkUrl.value = null
                onExtractVideoUrl(targetLink)
              },
          )
          ListItem(
            headlineContent = { Text("Bookmark Link") },
            leadingContent = { Icon(Icons.Default.BookmarkAdd, null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .clickable {
                browserTabManager.longPressedLinkUrl.value = null
                browserTabManager.toggleBookmark(targetLink, targetLink)
                Toast.makeText(context, "Link bookmarked!", Toast.LENGTH_SHORT).show()
              },
          )
          ListItem(
            headlineContent = { Text("Copy Link Address") },
            leadingContent = { Icon(Icons.Default.ContentCopy, null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .clickable {
                browserTabManager.longPressedLinkUrl.value = null
                browserCopyToClipboard(context, targetLink)
              },
          )
        }
      }
    }

    // Bookmarks & History Sheet
    if (showBookmarksHistorySheet) {
      BookmarksAndHistorySheet(
        initialTab = bookmarksHistoryInitialTab,
        browserTabManager = browserTabManager,
        onDismiss = { showBookmarksHistorySheet = false },
        onOpenUrl = { url, newTab ->
          showBookmarksHistorySheet = false
          if (newTab) {
            browserTabManager.createNewTab(url, selectImmediately = true)
          } else {
            browserTabManager.loadUrlInActiveTab(url)
          }
        },
      )
    }

    // Multi-Tab Switcher Sheet
    if (showTabSwitcherSheet) {
      ModalBottomSheet(
        onDismissRequest = { showTabSwitcherSheet = false },
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "Open Browser Tabs (${browserTabManager.tabs.size})",
              fontWeight = FontWeight.ExtraBold,
              fontSize = 16.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (browserTabManager.tabs.size > 1) {
                OutlinedButton(
                  onClick = {
                    browserTabManager.closeAllTabs()
                    showTabSwitcherSheet = false
                  },
                  shape = RoundedCornerShape(10.dp),
                  contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                  Text("Close All", fontSize = 12.sp)
                }
              }
              Button(
                onClick = {
                  browserTabManager.createNewTab(BrowserTabManager.DEFAULT_HOME_URL, selectImmediately = true)
                  showTabSwitcherSheet = false
                },
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("New Tab", fontWeight = FontWeight.Bold, fontSize = 13.sp)
              }
            }
          }

          HorizontalDivider()

          LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(max = 360.dp),
          ) {
            items(browserTabManager.tabs, key = { it.id }) { tabItem ->
              val isCurrent = tabItem.id == browserTabManager.activeTabId.value
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(12.dp))
                  .background(
                    if (isCurrent) primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                  )
                  .border(
                    width = if (isCurrent) 1.5.dp else 1.dp,
                    color = if (isCurrent) primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(12.dp),
                  )
                  .clickable {
                    browserTabManager.selectTab(tabItem.id)
                    showTabSwitcherSheet = false
                  }
                  .padding(horizontal = 12.dp, vertical = 10.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(
                    imageVector = if (tabItem.liveDetectedVideo.value != null) {
                      Icons.Default.PlayCircleFilled
                    } else {
                      Icons.Default.Public
                    },
                    contentDescription = null,
                    tint = if (isCurrent) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                  )
                  Spacer(modifier = Modifier.width(10.dp))
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = tabItem.title.value.ifBlank { "New Tab" },
                      fontWeight = FontWeight.Bold,
                      fontSize = 14.sp,
                      color = if (isCurrent) primary else MaterialTheme.colorScheme.onSurface,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text = tabItem.url.value,
                      fontSize = 11.sp,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }

                IconButton(
                  onClick = { browserTabManager.closeTab(tabItem.id) },
                  modifier = Modifier.size(30.dp),
                ) {
                  Icon(
                    Icons.Default.Close,
                    contentDescription = "Close Tab",
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
      }
    }

    // Instant In-Browser Quality Selector Bottom Sheet
    if (showQualitySheet && liveDetectedVideo != null) {
      val info = liveDetectedVideo
      val safeIdx = sheetSelectedIndex.coerceIn(0, (info.variants.size - 1).coerceAtLeast(0))
      val chosenFmt = info.variants.getOrNull(safeIdx)

      ModalBottomSheet(
        onDismissRequest = { showQualitySheet = false },
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Thumb(info.thumbnailUrl, Modifier.width(104.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = info.title,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(modifier = Modifier.height(4.dp))
              val durLabel = formatDuration(info.durationSec.takeIf { it > 0L })
              Text(
                text = listOfNotNull(info.uploader, durLabel.takeIf { it.isNotBlank() }).joinToString(" • "),
                fontSize = 12.sp,
                color = primary,
              )
            }
          }

          HorizontalDivider()

          Text(
            text = "Choose Resolution to Download",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
          )

          LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(max = 280.dp),
          ) {
            items(info.variants.size) { index ->
              val fmt = info.variants[index]
              QualityOptionRow(
                variant = fmt,
                isSelected = index == safeIdx,
                onClick = { sheetSelectedIndex = index },
              )
            }
          }

          Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            OutlinedButton(
              onClick = {
                showQualitySheet = false
                onExtractVideoUrl(info.pageUrl)
              },
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier
                .weight(1f)
                .height(48.dp),
            ) {
              Text("Full Analyzer", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }

            if (chosenFmt != null) {
              Button(
                onClick = {
                  showQualitySheet = false
                  onDirectEnqueueDownload(info, chosenFmt, null)
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                  .weight(1.6f)
                  .height(48.dp),
              ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                  text = "Download ${chosenFmt.quality}",
                  fontWeight = FontWeight.ExtraBold,
                  fontSize = 14.sp,
                )
              }
            }
          }
        }
      }
    }

    // In-Browser Video Fetcher Bottom Sheet (triggered by tapping any in-page "⬇ Download" button on thumbnails/player)
    if (showInBrowserFetcherSheet) {
      ModalBottomSheet(
        onDismissRequest = { showInBrowserFetcherSheet = false },
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.Bolt, contentDescription = null, tint = primary, modifier = Modifier.size(20.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "In-Browser Video Fetcher",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
              )
            }
            val detectedStreamsCount = activeTab?.sniffedStreamUrls?.size ?: 0
            if (detectedStreamsCount > 0) {
              Text(
                text = "$detectedStreamsCount Streams Sniffed",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = ShieldGreen,
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(ShieldGreen.copy(alpha = 0.14f))
                  .padding(horizontal = 8.dp, vertical = 3.dp),
              )
            }
          }

          if (isFetchingInSheet) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(14.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(16.dp),
            ) {
              CircularProgressIndicator(
                color = primary,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(28.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "Fetching Video Streams...",
                  fontWeight = FontWeight.Bold,
                  fontSize = 14.sp,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                  text = fetcherStatusText,
                  fontSize = 12.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          } else if (fetcherErrorText != null) {
            Column(
              verticalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(14.dp),
            ) {
              Text(
                text = fetcherErrorText ?: "Failed to fetch video streams.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onErrorContainer,
                fontWeight = FontWeight.SemiBold,
              )
              Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
              ) {
                OutlinedButton(
                  onClick = { launchInBrowserVideoFetcher(fetcherTargetUrl) },
                  shape = RoundedCornerShape(10.dp),
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                  Spacer(modifier = Modifier.width(6.dp))
                  Text("Retry Here", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                  onClick = {
                    showInBrowserFetcherSheet = false
                    onExtractVideoUrl(fetcherTargetUrl)
                  },
                  shape = RoundedCornerShape(10.dp),
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(Icons.Default.Bolt, null, modifier = Modifier.size(16.dp))
                  Spacer(modifier = Modifier.width(6.dp))
                  Text("Full Analyzer", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
              }
            }
          } else if (fetcherVideoInfo != null) {
            val info = fetcherVideoInfo!!
            val safeIdx = fetcherSelectedFormatIdx.coerceIn(0, (info.variants.size - 1).coerceAtLeast(0))
            val chosenFmt = info.variants.getOrNull(safeIdx)

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Thumb(info.thumbnailUrl, Modifier.width(104.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = fetcherEditableTitle.ifBlank { info.title },
                  fontWeight = FontWeight.Bold,
                  fontSize = 14.sp,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                val durLabel = formatDuration(info.durationSec.takeIf { it > 0L })
                Text(
                  text = listOfNotNull(info.uploader, durLabel.takeIf { it.isNotBlank() }).joinToString(" • "),
                  fontSize = 12.sp,
                  color = primary,
                )
              }
            }

            OutlinedTextField(
              value = fetcherEditableTitle,
              onValueChange = { fetcherEditableTitle = it },
              label = { Text("Video Filename (Optional Rename)", fontSize = 11.sp) },
              singleLine = true,
              shape = RoundedCornerShape(10.dp),
              trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  IconButton(
                    onClick = { browserCopyToClipboard(context, fetcherEditableTitle.ifBlank { info.title }) },
                    modifier = Modifier.size(30.dp),
                  ) {
                    Icon(Icons.Default.ContentCopy, "Copy Name", modifier = Modifier.size(16.dp))
                  }
                  IconButton(
                    onClick = { browserCopyToClipboard(context, info.pageUrl) },
                    modifier = Modifier.size(30.dp),
                  ) {
                    Icon(Icons.Default.Link, "Copy Link", tint = primary, modifier = Modifier.size(16.dp))
                  }
                }
              },
              modifier = Modifier.fillMaxWidth(),
            )

            HorizontalDivider()

            Text(
              text = "Select Quality to Download (${info.variants.size} streams found)",
              fontWeight = FontWeight.Bold,
              fontSize = 13.sp,
            )

            LazyColumn(
              verticalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.heightIn(max = 260.dp),
            ) {
              items(info.variants.size) { index ->
                val fmt = info.variants[index]
                QualityOptionRow(
                  variant = fmt,
                  isSelected = index == safeIdx,
                  onClick = { fetcherSelectedFormatIdx = index },
                )
              }
            }

            Row(
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              OutlinedButton(
                onClick = {
                  showInBrowserFetcherSheet = false
                  onExtractVideoUrl(info.pageUrl)
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                  .weight(1f)
                  .height(48.dp),
              ) {
                Text("Full Analyzer", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
              }

              if (chosenFmt != null) {
                Button(
                  onClick = {
                    showInBrowserFetcherSheet = false
                    val custom = fetcherEditableTitle.trim().takeIf { it.isNotEmpty() }
                    onDirectEnqueueDownload(info, chosenFmt, custom)
                  },
                  shape = RoundedCornerShape(12.dp),
                  modifier = Modifier
                    .weight(1.6f)
                    .height(48.dp),
                ) {
                  Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(
                    text = "Download ${chosenFmt.quality}",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 14.sp,
                  )
                }
              }
            }
          }
        }
      }
    }

    // 3-Switch AdBlocker Shield Control Dialog
    if (showAdBlockDialog) {
      AlertDialog(
        onDismissRequest = { showAdBlockDialog = false },
        title = {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              Icons.Default.Shield,
              contentDescription = null,
              tint = if (adBlockEnabled) ShieldGreen else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(24.dp),
            )
            Column {
              Text(
                text = "WeLoad AdBlocker Shield",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
              )
              Text(
                text = "$blockedAdsCount Ads, Popups & Trackers Blocked",
                fontSize = 12.sp,
                color = ShieldGreen,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("Block Ad Networks & Banners", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                  "Blocks ad networks, trackers & cosmetic banners",
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = adBlockEnabled,
                onCheckedChange = { enabled -> browserTabManager.setAdBlockSetting(adBlock = enabled) },
                colors = SwitchDefaults.colors(checkedTrackColor = ShieldGreen),
              )
            }

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("Block Popups & Redirects", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                  "Prevents window.open popunders & invisible click-hijack overlays",
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = popupBlockEnabled,
                onCheckedChange = { enabled -> browserTabManager.setAdBlockSetting(popupBlock = enabled) },
                colors = SwitchDefaults.colors(checkedTrackColor = ShieldGreen),
              )
            }

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("Skip Pre-Roll Video Ads", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                  "Intercepts VAST XML & auto-skips pre-roll player ads",
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Switch(
                checked = prerollSkipEnabled,
                onCheckedChange = { enabled -> browserTabManager.setAdBlockSetting(prerollSkip = enabled) },
                colors = SwitchDefaults.colors(checkedTrackColor = ShieldGreen),
              )
            }
          }
        },
        confirmButton = {
          Button(onClick = { showAdBlockDialog = false }, shape = RoundedCornerShape(10.dp)) {
            Text("Done", fontWeight = FontWeight.Bold)
          }
        },
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksAndHistorySheet(
  initialTab: Int,
  browserTabManager: BrowserTabManager,
  onDismiss: () -> Unit,
  onOpenUrl: (String, Boolean) -> Unit,
) {
  var tabIndex by remember { mutableIntStateOf(initialTab) }
  var searchQuery by remember { mutableStateOf("") }
  val dateFormat = remember { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()) }
  val primary = MaterialTheme.colorScheme.primary

  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        FilterChip(
          selected = tabIndex == 0,
          onClick = { tabIndex = 0 },
          label = { Text("Bookmarks (${browserTabManager.bookmarks.size})", fontWeight = FontWeight.Bold) },
          leadingIcon = { Icon(Icons.Default.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp)) },
        )
        FilterChip(
          selected = tabIndex == 1,
          onClick = { tabIndex = 1 },
          label = { Text("History (${browserTabManager.history.size})", fontWeight = FontWeight.Bold) },
          leadingIcon = { Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp)) },
        )
        Spacer(modifier = Modifier.weight(1f))
        if (tabIndex == 1 && browserTabManager.history.isNotEmpty()) {
          TextButton(onClick = { browserTabManager.clearHistory() }) {
            Text("Clear All", color = DangerRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
          }
        }
      }

      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        placeholder = {
          Text(
            if (tabIndex == 0) "Search bookmarks..." else "Search browsing history...",
            fontSize = 13.sp,
          )
        },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        leadingIcon = { Icon(Icons.Default.Search, null, tint = primary, modifier = Modifier.size(18.dp)) },
        trailingIcon = {
          if (searchQuery.isNotEmpty()) {
            IconButton(onClick = { searchQuery = "" }) {
              Icon(Icons.Default.Clear, null)
            }
          }
        },
        modifier = Modifier.fillMaxWidth(),
      )

      if (tabIndex == 0) {
        val filteredBookmarks = browserTabManager.bookmarks.filter {
          searchQuery.isBlank() ||
            it.title.contains(searchQuery, ignoreCase = true) ||
            it.url.contains(searchQuery, ignoreCase = true)
        }
        if (filteredBookmarks.isEmpty()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(160.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "No bookmarks saved yet.\nTap the ★ icon on the address bar to bookmark any page.",
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = 13.sp,
            )
          }
        } else {
          LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(max = 360.dp),
          ) {
            items(filteredBookmarks, key = { it.id }) { bm ->
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(12.dp))
                  .background(MaterialTheme.colorScheme.surfaceVariant)
                  .clickable { onOpenUrl(bm.url, false) }
                  .padding(horizontal = 12.dp, vertical = 10.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(Icons.Default.Bookmark, null, tint = primary, modifier = Modifier.size(19.dp))
                  Spacer(modifier = Modifier.width(10.dp))
                  Column(modifier = Modifier.weight(1f)) {
                    Text(bm.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(bm.url, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  }
                }
                IconButton(onClick = { onOpenUrl(bm.url, true) }, modifier = Modifier.size(30.dp)) {
                  Icon(Icons.Default.AddBox, "Open in New Tab", tint = primary, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { browserTabManager.removeBookmark(bm.id) }, modifier = Modifier.size(30.dp)) {
                  Icon(Icons.Default.DeleteOutline, "Remove", modifier = Modifier.size(18.dp))
                }
              }
            }
          }
        }
      } else {
        val filteredHistory = browserTabManager.history.filter {
          searchQuery.isBlank() ||
            it.title.contains(searchQuery, ignoreCase = true) ||
            it.url.contains(searchQuery, ignoreCase = true)
        }
        if (filteredHistory.isEmpty()) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(160.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "No browsing history recorded.",
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = 13.sp,
            )
          }
        } else {
          LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(max = 360.dp),
          ) {
            items(filteredHistory, key = { it.id }) { h ->
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(12.dp))
                  .background(MaterialTheme.colorScheme.surfaceVariant)
                  .clickable { onOpenUrl(h.url, false) }
                  .padding(horizontal = 12.dp, vertical = 10.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.weight(1f),
                ) {
                  Icon(Icons.Default.History, null, modifier = Modifier.size(19.dp))
                  Spacer(modifier = Modifier.width(10.dp))
                  Column(modifier = Modifier.weight(1f)) {
                    Text(h.title, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                      "${dateFormat.format(Date(h.visitedAt))} • ${h.url}",
                      fontSize = 11.sp,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
                IconButton(onClick = { onOpenUrl(h.url, true) }, modifier = Modifier.size(30.dp)) {
                  Icon(Icons.Default.AddBox, "Open in New Tab", tint = primary, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { browserTabManager.removeHistoryItem(h.id) }, modifier = Modifier.size(30.dp)) {
                  Icon(Icons.Default.Close, "Remove", modifier = Modifier.size(17.dp))
                }
              }
            }
          }
        }
      }
    }
  }
}

internal fun browserCopyToClipboard(context: Context, text: String) {
  runCatching {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("URL", text))
    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
  }
}

internal fun browserShareUrl(context: Context, url: String, title: String) {
  runCatching {
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_SUBJECT, title)
      putExtra(Intent.EXTRA_TEXT, url)
    }
    context.startActivity(Intent.createChooser(intent, "Share link"))
  }
}

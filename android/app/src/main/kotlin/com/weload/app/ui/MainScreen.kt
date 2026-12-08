package com.weload.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.weload.app.browser.BrowserTabManager
import com.weload.app.data.AppSettings
import com.weload.app.download.DownloadManager
import com.weload.app.ui.screens.BrowserScreen
import com.weload.app.ui.screens.DownloadsScreen
import com.weload.app.ui.screens.HistoryScreen
import com.weload.app.ui.screens.HomeScreen
import com.weload.app.ui.screens.SettingsScreen
import kotlinx.coroutines.launch

@Composable
fun MainScreen(
  vm: MainViewModel,
  browserTabManager: BrowserTabManager,
) {
  val snackbar = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  val tasks by DownloadManager.tasks.collectAsStateWithLifecycle()
  val lang by AppSettings.language.collectAsStateWithLifecycle()
  val langChosen by AppSettings.languageChosen.collectAsStateWithLifecycle()
  val activeCount = tasks.count { it.isActive }

  LaunchedEffect(browserTabManager) {
    vm.browserNavRequests.collect { targetUrl ->
      browserTabManager.loadUrlInActiveTab(targetUrl)
    }
  }

  fun showQueuedToast(count: Int) {
    if (count <= 0) return
    scope.launch {
      val result = snackbar.showSnackbar(
        "$count • ${S.t("queued_toast", lang)}",
        actionLabel = S.t("view_btn", lang),
        duration = SnackbarDuration.Short,
      )
      if (result == SnackbarResult.ActionPerformed) vm.tab = 2
    }
  }

  if (!langChosen) {
    FirstLaunchLanguageDialog(
      currentCode = lang,
      onConfirm = { chosenCode -> AppSettings.setLanguage(chosenCode) },
    )
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    bottomBar = {
      NavigationBar {
        NavigationBarItem(
          selected = vm.tab == 0,
          onClick = { vm.tab = 0 },
          icon = { Icon(AppIcons.Download, null) },
          label = { Text(S.t("nav_home", lang), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        NavigationBarItem(
          selected = vm.tab == 1,
          onClick = { vm.tab = 1 },
          icon = {
            BadgedBox(badge = {
              if (browserTabManager.tabs.size > 1) {
                Badge { Text("${browserTabManager.tabs.size}") }
              }
            }) {
              Icon(Icons.Default.Explore, null)
            }
          },
          label = { Text(S.t("nav_browser", lang), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        NavigationBarItem(
          selected = vm.tab == 2,
          onClick = { vm.tab = 2 },
          icon = {
            BadgedBox(badge = { if (activeCount > 0) Badge { Text("$activeCount") } }) {
              Icon(AppIcons.Queue, null)
            }
          },
          label = { Text(S.t("nav_downloads", lang), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        NavigationBarItem(
          selected = vm.tab == 3,
          onClick = { vm.tab = 3 },
          icon = { Icon(AppIcons.History, null) },
          label = { Text(S.t("nav_history", lang), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        NavigationBarItem(
          selected = vm.tab == 4,
          onClick = { vm.tab = 4 },
          icon = { Icon(Icons.Default.Settings, null) },
          label = { Text(S.t("nav_settings", lang), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
      }
    },
  ) { padding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(padding),
    ) {
      // Keep Built-in Browser WebView permanently mounted so switching tabs never reloads,
      // while pausing WebView media/JS timers whenever the user is on another tab!
      val isBrowserVisible = vm.tab == 1
      LaunchedEffect(isBrowserVisible) {
        browserTabManager.setBrowserVisible(isBrowserVisible)
      }
      Box(
        modifier = Modifier
          .fillMaxSize()
          .zIndex(if (isBrowserVisible) 1f else 0f)
          .alpha(if (isBrowserVisible) 1f else 0f),
      ) {
        BrowserScreen(
          isBrowserVisible = isBrowserVisible,
          browserTabManager = browserTabManager,
          onExtractVideoUrl = { url -> vm.openLink(url, autoStart = false) },
          onDirectEnqueueDownload = { webVideo, variant, customTitle ->
            val added = DownloadManager.enqueueWebVideoVariant(webVideo, variant, customTitle)
            showQueuedToast(if (added > 0) added else 1)
          },
          onOpenDownloadsTab = { vm.tab = 2 },
          activeDownloadCount = activeCount,
        )
      }

      if (!isBrowserVisible) {
        Surface(
          modifier = Modifier
            .fillMaxSize()
            .zIndex(2f),
          color = MaterialTheme.colorScheme.background,
        ) {
          when (vm.tab) {
            0 -> HomeScreen(vm, onQueued = ::showQueuedToast)
            2 -> DownloadsScreen(
              browserTabManager = browserTabManager,
              onDownloadFromLink = { url -> vm.openLink(url, autoStart = false) },
              onOpenInBrowser = { url -> vm.openInBrowser(url) },
            )
            3 -> HistoryScreen(onRedownload = { url -> vm.openLink(url, autoStart = false) })
            else -> SettingsScreen()
          }
        }
      }
    }
  }
}

@Composable
private fun FirstLaunchLanguageDialog(currentCode: String, onConfirm: (String) -> Unit) {
  var selected by remember { mutableStateOf(currentCode.ifBlank { "en" }) }

  AlertDialog(
    onDismissRequest = { onConfirm(selected) },
    title = {
      Text(S.t("choose_lang_title", selected), fontWeight = FontWeight.Bold)
    },
    text = {
      Column {
        Text(
          S.t("choose_lang_sub", selected),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(bottom = 8.dp),
        )
        Column(
          modifier = Modifier
            .heightIn(max = 310.dp)
            .verticalScroll(rememberScrollState()),
        ) {
          S.languages.forEach { option ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { selected = option.code }
                .padding(vertical = 4.dp, horizontal = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              RadioButton(
                selected = selected == option.code,
                onClick = { selected = option.code },
              )
              Spacer(Modifier.width(8.dp))
              Text(
                option.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected == option.code) FontWeight.Bold else FontWeight.Normal,
              )
            }
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = { onConfirm(selected) }) {
        Text(S.t("continue_btn", selected))
      }
    },
  )
}

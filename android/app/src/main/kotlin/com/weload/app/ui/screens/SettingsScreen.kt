package com.weload.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.weload.app.data.AppSettings
import com.weload.app.data.AppUpdater
import com.weload.app.data.GitHubReleaseInfo
import com.weload.app.engine.AudioFormat
import com.weload.app.engine.MediaEngine
import com.weload.app.ui.AppIcons
import com.weload.app.ui.S
import com.weload.app.ui.formatBytes
import java.io.File
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
  val engine by MediaEngine.state.collectAsStateWithLifecycle()
  val lang by AppSettings.language.collectAsStateWithLifecycle()
  val audioFormat by AppSettings.audioFormat.collectAsStateWithLifecycle()
  val concurrency by AppSettings.concurrency.collectAsStateWithLifecycle()
  val autoDownload by AppSettings.autoDownload.collectAsStateWithLifecycle()
  val keepBrowserCookies by AppSettings.keepBrowserCookies.collectAsStateWithLifecycle()
  val sponsorHeadline by AppSettings.sponsorHeadline.collectAsStateWithLifecycle()
  val sponsorUrl by AppSettings.sponsorUrl.collectAsStateWithLifecycle()

  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val installedVersion = remember { AppUpdater.getInstalledVersion(context) }

  var editHeadline by remember(sponsorHeadline) { mutableStateOf(sponsorHeadline) }
  var editUrl by remember(sponsorUrl) { mutableStateOf(sponsorUrl) }
  var refreshMsg by remember { mutableStateOf<String?>(null) }

  var checkingUpdate by remember { mutableStateOf(false) }
  var downloadingUpdate by remember { mutableStateOf(false) }
  var downloadProgress by remember { mutableFloatStateOf(0f) }
  var latestRelease by remember { mutableStateOf<GitHubReleaseInfo?>(null) }
  var downloadedApk by remember { mutableStateOf<File?>(null) }
  var updateStatusMsg by remember { mutableStateOf<String?>(null) }

  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(S.t("settings_title", lang), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

    Section(if (lang == "bn") "🚀 অ্যাপ আপডেট (GitHub)" else "🚀 App Update (GitHub)") {
      Text(
        text = if (lang == "bn") "বর্তমান ভার্সন: v$installedVersion" else "Current Version: v$installedVersion",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
          enabled = !checkingUpdate && !downloadingUpdate,
          onClick = {
            checkingUpdate = true
            updateStatusMsg = if (lang == "bn") "GitHub-এ নতুন আপডেট খোঁজা হচ্ছে…" else "Checking GitHub for updates…"
            scope.launch {
              AppUpdater.checkLatestRelease().onSuccess { rel ->
                latestRelease = rel
                val hasNew = AppUpdater.isNewerVersion(rel.version, installedVersion)
                updateStatusMsg = if (hasNew) {
                  val sizeStr = formatBytes(rel.apkSizeBytes).takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                  if (lang == "bn") "নতুন ভার্সন পাওয়া গেছে: ${rel.tagName}$sizeStr" else "New version available: ${rel.tagName}$sizeStr"
                } else {
                  if (lang == "bn") "✔ আপনি সর্বশেষ ভার্সন (v$installedVersion) ব্যবহার করছেন।" else "✔ You are on the latest version (v$installedVersion)."
                }
              }.onFailure { err ->
                updateStatusMsg = "⚠ ${err.message ?: "Could not check for updates"}"
              }
              checkingUpdate = false
            }
          },
        ) {
          if (checkingUpdate) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
          } else {
            Icon(Icons.Default.SystemUpdate, null, Modifier.size(18.dp))
          }
          Spacer(Modifier.width(8.dp))
          Text(if (lang == "bn") "আপডেট চেক করুন" else "Check for Update")
        }

        val readyApk = downloadedApk
        val rel = latestRelease
        if (readyApk != null && readyApk.exists()) {
          OutlinedButton(onClick = { AppUpdater.installDownloadedApk(context, readyApk) }) {
            Icon(Icons.Default.Download, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (lang == "bn") "ইনস্টল করুন" else "Install APK")
          }
        } else if (rel != null && AppUpdater.isNewerVersion(rel.version, installedVersion) && !rel.apkDownloadUrl.isNullOrBlank()) {
          Button(
            enabled = !downloadingUpdate,
            onClick = {
              downloadingUpdate = true
              downloadProgress = 0f
              updateStatusMsg = if (lang == "bn") "${rel.tagName} ডাউনলোড হচ্ছে…" else "Downloading ${rel.tagName}…"
              scope.launch {
                AppUpdater.downloadApk(context, rel) { p -> downloadProgress = p }
                  .onSuccess { apk ->
                    downloadedApk = apk
                    updateStatusMsg = if (lang == "bn") "ডাউনলোড সম্পন্ন! ইনস্টলার চালু হচ্ছে…" else "Download complete! Opening installer…"
                    AppUpdater.installDownloadedApk(context, apk)
                  }
                  .onFailure { err ->
                    updateStatusMsg = "⚠ ${err.message ?: "APK download failed"}"
                  }
                downloadingUpdate = false
              }
            },
          ) {
            Icon(Icons.Default.Download, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (lang == "bn") "ডাউনলোড ও ইনস্টল" else "Download & Install")
          }
        }
      }
      if (downloadingUpdate) {
        LinearProgressIndicator(
          progress = { downloadProgress.coerceIn(0f, 1f) },
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          "${(downloadProgress * 100).toInt()}%",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      updateStatusMsg?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
      }
    }

    Section("🌐 ${S.t("settings_lang_section", lang)}") {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        S.languages.forEach { option ->
          FilterChip(
            selected = lang == option.code,
            onClick = { AppSettings.setLanguage(option.code) },
            label = { Text(option.label) },
          )
        }
      }
    }

    Section(S.t("settings_engine_section", lang)) {
      val status = when (val e = engine) {
        MediaEngine.State.Initializing -> S.t("engine_init", lang)
        is MediaEngine.State.Ready -> e.version
        is MediaEngine.State.Failed -> "${S.t("engine_failed", lang)}${e.message}"
      }
      Text(status, style = MaterialTheme.typography.bodyMedium)
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(S.t("auto_download_label", lang), style = MaterialTheme.typography.bodyMedium)
          Text("YouTube, YT Music, Spotify, FB, IG, Threads, LinkedIn, X, TikTok & Any Site", style = MaterialTheme.typography.labelSmall)
        }
        Switch(checked = autoDownload, onCheckedChange = AppSettings::setAutoDownload)
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(
            if (lang == "bn") "বিল্ট-ইন ব্রাউজারের লগইন কুকি রাখুন" else "Keep Built-in Browser Login Cookies",
            style = MaterialTheme.typography.bodyMedium,
          )
          Text(
            if (lang == "bn") "বন্ধ = প্রতিবার নতুন ফ্রেশ সেশন; চালু = FB / IG / YT Music লগইন সেভ থাকবে"
            else "Off = fresh clean session on every launch; On = stay logged in for FB / IG / YT Music",
            style = MaterialTheme.typography.labelSmall,
          )
        }
        Switch(checked = keepBrowserCookies, onCheckedChange = AppSettings::setKeepBrowserCookies)
      }
      Button(
        onClick = {
          MediaEngine.refreshSessionCaches()
          refreshMsg = S.t("settings_refreshed_msg", lang)
        },
      ) {
        Icon(Icons.Default.Refresh, null)
        Spacer(Modifier.width(8.dp))
        Text(S.t("settings_update_btn", lang))
      }
      refreshMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }

    Section(S.t("settings_audio_section", lang)) {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AudioFormat.entries.forEach { f ->
          FilterChip(selected = audioFormat == f, onClick = { AppSettings.setAudioFormat(f) }, label = { Text(f.label) })
        }
      }
    }

    Section(S.t("settings_concurrency_section", lang)) {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (1..3).forEach { n ->
          FilterChip(selected = concurrency == n, onClick = { AppSettings.setConcurrency(n) }, label = { Text("$n") })
        }
      }
    }

    Section("💰 Monetization / Sponsor Banner") {
      OutlinedTextField(
        value = editHeadline,
        onValueChange = { editHeadline = it },
        label = { Text("Banner Headline") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = editUrl,
        onValueChange = { editUrl = it },
        label = { Text("Website / Ad URL (https://…)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      Button(onClick = { AppSettings.setSponsor(editHeadline.trim(), editUrl.trim()) }) {
        Text(S.t("save_btn", lang))
      }
    }

    Section(S.t("settings_folder_section", lang)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(AppIcons.Folder, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(AppSettings.rootDir.absolutePath, style = MaterialTheme.typography.bodySmall)
      }
      Text(
        S.t("settings_folder_desc", lang),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
  Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
      content()
    }
  }
}

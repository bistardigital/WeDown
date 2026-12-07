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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.weload.app.data.AppSettings
import com.weload.app.engine.AudioFormat
import com.weload.app.engine.MediaEngine
import com.weload.app.ui.AppIcons
import com.weload.app.ui.S

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
  val engine by MediaEngine.state.collectAsStateWithLifecycle()
  val lang by AppSettings.language.collectAsStateWithLifecycle()
  val audioFormat by AppSettings.audioFormat.collectAsStateWithLifecycle()
  val concurrency by AppSettings.concurrency.collectAsStateWithLifecycle()
  val autoDownload by AppSettings.autoDownload.collectAsStateWithLifecycle()
  val sponsorHeadline by AppSettings.sponsorHeadline.collectAsStateWithLifecycle()
  val sponsorUrl by AppSettings.sponsorUrl.collectAsStateWithLifecycle()

  var editHeadline by remember(sponsorHeadline) { mutableStateOf(sponsorHeadline) }
  var editUrl by remember(sponsorUrl) { mutableStateOf(sponsorUrl) }
  var refreshMsg by remember { mutableStateOf<String?>(null) }

  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(S.t("settings_title", lang), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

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

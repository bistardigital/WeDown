package com.weload.app.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.weload.app.browser.BrowserTabManager
import com.weload.app.data.AppSettings
import com.weload.app.download.DownloadManager
import com.weload.app.download.DownloadTask
import com.weload.app.download.TaskStatus
import com.weload.app.engine.MediaType
import com.weload.app.ui.AppIcons
import com.weload.app.ui.S
import com.weload.app.ui.openFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DownloadsScreen(
  browserTabManager: BrowserTabManager? = null,
  onDownloadFromLink: (String) -> Unit = {},
  onOpenInBrowser: (String) -> Unit = {},
) {
  val tasks by DownloadManager.tasks.collectAsStateWithLifecycle()
  val lang by AppSettings.language.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var renamingTask by remember { mutableStateOf<DownloadTask?>(null) }
  // 0 = All, 1 = Active, 2 = Saved, 3 = Failed, 4 = Browser History
  var filterMode by remember { mutableIntStateOf(0) }
  val dateFormat = remember { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()) }

  val activeCount = tasks.count { it.isActive || it.status == TaskStatus.PAUSED }
  val savedCount = tasks.count { it.status == TaskStatus.DONE }
  val failedCount = tasks.count { it.status == TaskStatus.FAILED }
  val browserHistCount = browserTabManager?.history?.size ?: 0

  val filteredTasks = remember(tasks, filterMode) {
    when (filterMode) {
      1 -> tasks.filter { it.isActive || it.status == TaskStatus.PAUSED }
      2 -> tasks.filter { it.status == TaskStatus.DONE }
      3 -> tasks.filter { it.status == TaskStatus.FAILED }
      else -> tasks
    }
  }

  Column(Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FilterChip(
        selected = filterMode == 0,
        onClick = { filterMode = 0 },
        label = { Text("${S.t("filter_all", lang)} (${tasks.size})", fontSize = 11.sp) },
      )
      FilterChip(
        selected = filterMode == 1,
        onClick = { filterMode = 1 },
        label = { Text("${S.t("filter_active", lang)} ($activeCount)", fontSize = 11.sp) },
      )
      FilterChip(
        selected = filterMode == 2,
        onClick = { filterMode = 2 },
        label = { Text("${S.t("filter_saved", lang)} ($savedCount)", fontSize = 11.sp) },
      )
      FilterChip(
        selected = filterMode == 3,
        onClick = { filterMode = 3 },
        label = { Text("${S.t("filter_failed", lang)} ($failedCount)", fontSize = 11.sp) },
      )
      if (browserTabManager != null) {
        FilterChip(
          selected = filterMode == 4,
          onClick = { filterMode = 4 },
          label = { Text("${S.t("filter_browser_hist", lang)} ($browserHistCount)", fontSize = 11.sp) },
        )
      }
    }

    if (filterMode == 4 && browserTabManager != null) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = S.t("filter_browser_hist", lang),
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.weight(1f),
        )
        if (browserTabManager.history.isNotEmpty()) {
          TextButton(onClick = { browserTabManager.clearHistory() }) {
            Text(S.t("clear_all", lang), color = MaterialTheme.colorScheme.error)
          }
        }
      }
      if (browserTabManager.history.isEmpty()) {
        EmptyState(Icons.Default.History, "No Browser History", "Visited pages in the Built-in Browser appear here")
      } else {
        LazyColumn(
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          items(browserTabManager.history, key = { it.id }) { h ->
            Card(modifier = Modifier.fillMaxWidth()) {
              Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Column(Modifier.weight(1f)) {
                    Text(h.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                      dateFormat.format(Date(h.visitedAt)),
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.primary,
                    )
                  }
                  IconButton(onClick = { browserTabManager.removeHistoryItem(h.id) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Close, "Remove", modifier = Modifier.size(16.dp))
                  }
                }
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { copyTextToClipboard(context, "URL", h.url, S.t("copied_link_toast", lang)) }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                  Icon(Icons.Default.Link, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                  Spacer(Modifier.width(6.dp))
                  Text(h.url, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                  Spacer(Modifier.width(6.dp))
                  Icon(Icons.Default.ContentCopy, "Copy", modifier = Modifier.size(14.dp))
                }
                Row(
                  horizontalArrangement = Arrangement.End,
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  OutlinedButton(
                    onClick = { onOpenInBrowser(h.url) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                  ) {
                    Icon(Icons.Default.OpenInBrowser, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(S.t("open_in_browser", lang), fontSize = 12.sp)
                  }
                  Spacer(Modifier.width(8.dp))
                  Button(
                    onClick = { onDownloadFromLink(h.url) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                  ) {
                    Icon(Icons.Default.Download, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(S.t("download_from_link_btn", lang), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                  }
                }
              }
            }
          }
        }
      }
      return
    }

    if (filteredTasks.isEmpty()) {
      EmptyState(AppIcons.Queue, S.t("no_downloads_title", lang), S.t("no_downloads_sub", lang))
      return
    }

    var sortMode by remember { mutableIntStateOf(0) }
    Row(
      Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      val active = tasks.count { it.isActive }
      Text(
        if (active > 0) "${S.t("active_count", lang)}: $active / ${S.t("total_count", lang)}: ${tasks.size}"
        else "${S.t("total_count", lang)}: ${tasks.size}",
        style = MaterialTheme.typography.titleSmall,
      )
      Spacer(Modifier.width(4.dp))
      TextButton(
        onClick = {
          DownloadManager.sortTasks(sortMode)
          sortMode = (sortMode + 1) % 3
        },
      ) {
        val sortLabel = when (sortMode) {
          0 -> if (lang == "bn") "↕ সক্রিয় আগে" else "↕ Active First"
          1 -> if (lang == "bn") "↕ নাম (A-Z)" else "↕ Name A-Z"
          else -> if (lang == "bn") "↕ ব্যর্থ আগে" else "↕ Failed First"
        }
        Text(sortLabel)
      }
      if (failedCount > 0) {
        TextButton(onClick = DownloadManager::retryAllFailed) {
          Text(if (lang == "bn") "↻ সব রিট্রাই" else "↻ Retry Failed")
        }
      }
      if (active > 0 || tasks.any { it.status == TaskStatus.PAUSED }) {
        TextButton(onClick = DownloadManager::cancelAll) { Text(S.t("cancel_all", lang)) }
      }
      if (savedCount > 0 || tasks.any { it.status == TaskStatus.CANCELED }) {
        TextButton(onClick = DownloadManager::clearFinished) { Text(S.t("clear_done", lang)) }
      }
    }

    LazyColumn(
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(filteredTasks, key = { it.id }) { task ->
        TaskCard(
          task = task,
          lang = lang,
          onOpen = { openFile(context, task.files.firstOrNull()) },
          onRenameClick = { renamingTask = task },
          onCopyName = {
            copyTextToClipboard(context, "Video Name", task.title, S.t("copied_name_toast", lang))
          },
          onCopyLink = {
            copyTextToClipboard(context, "Video Link", task.url, S.t("copied_link_toast", lang))
          },
          onDownloadFromLink = { onDownloadFromLink(task.url) },
          onOpenInBrowser = { onOpenInBrowser(task.url) },
        )
      }
    }
  }

  renamingTask?.let { target ->
    RenameItemDialog(
      initialTitle = target.title,
      lang = lang,
      onDismiss = { renamingTask = null },
      onConfirm = { newName ->
        if (DownloadManager.renameTask(target.id, newName)) {
          Toast.makeText(context, S.t("renamed_toast", lang), Toast.LENGTH_SHORT).show()
        }
        renamingTask = null
      },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskCard(
  task: DownloadTask,
  lang: String,
  onOpen: () -> Unit,
  onRenameClick: () -> Unit,
  onCopyName: () -> Unit,
  onCopyLink: () -> Unit,
  onDownloadFromLink: () -> Unit,
  onOpenInBrowser: () -> Unit,
) {
  val context = LocalContext.current
  var menuExpanded by remember { mutableStateOf(false) }
  var showLinksSection by remember { mutableStateOf(false) }

  Card {
    Column(Modifier.padding(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Thumb(task.thumbnail, Modifier.width(100.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Text(task.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              if (task.options.type == MediaType.AUDIO) AppIcons.MusicNote else AppIcons.Movie,
              null,
              Modifier.size(14.dp),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(4.dp))
            Text(
              "${task.options.qualityLabel()} • ${statusText(task, lang)}",
              style = MaterialTheme.typography.labelSmall,
              color = if (task.status == TaskStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (task.status == TaskStatus.RUNNING || task.status == TaskStatus.QUEUED || task.status == TaskStatus.PAUSED) {
            Spacer(Modifier.height(6.dp))
            if (task.status == TaskStatus.QUEUED && task.progress <= 0f) {
              LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
              LinearProgressIndicator(progress = { (task.progress / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          when (task.status) {
            TaskStatus.QUEUED, TaskStatus.RUNNING -> {
              IconButton(onClick = { DownloadManager.pause(task.id) }) { Icon(AppIcons.Pause, "Pause") }
              IconButton(onClick = { DownloadManager.cancel(task.id) }) { Icon(Icons.Default.Close, "Cancel") }
            }
            TaskStatus.PAUSED -> {
              IconButton(onClick = { DownloadManager.resume(task.id) }) { Icon(Icons.Default.PlayArrow, "Resume") }
              IconButton(onClick = { DownloadManager.remove(task.id) }) { Icon(Icons.Default.Delete, "Remove") }
            }
            TaskStatus.DONE -> {
              IconButton(onClick = onOpen) { Icon(Icons.Default.PlayArrow, "Open") }
              IconButton(onClick = { DownloadManager.remove(task.id) }) { Icon(Icons.Default.Delete, "Remove") }
            }
            TaskStatus.FAILED, TaskStatus.CANCELED -> {
              IconButton(onClick = { DownloadManager.retry(task.id) }) { Icon(Icons.Default.Refresh, "Retry") }
              IconButton(onClick = { DownloadManager.remove(task.id) }) { Icon(Icons.Default.Delete, "Remove") }
            }
          }
          Box {
            IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.MoreVert, "More") }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
              if (task.status == TaskStatus.DONE) {
                DropdownMenuItem(text = { Text(S.t("menu_open", lang)) }, onClick = { menuExpanded = false; onOpen() })
              }
              if (task.status == TaskStatus.FAILED || task.status == TaskStatus.CANCELED || task.status == TaskStatus.PAUSED) {
                DropdownMenuItem(
                  text = { Text(S.t("menu_retry_now", lang)) },
                  onClick = { menuExpanded = false; DownloadManager.retry(task.id) },
                )
              }
              DropdownMenuItem(
                text = { Text(S.t("open_in_browser", lang)) },
                onClick = { menuExpanded = false; onOpenInBrowser() },
              )
              DropdownMenuItem(
                text = { Text(S.t("menu_redownload", lang)) },
                onClick = { menuExpanded = false; onDownloadFromLink() },
              )
              DropdownMenuItem(
                text = { Text(if (lang == "bn") "↑ উপরে নিন (Move Up)" else "↑ Move Up") },
                onClick = { menuExpanded = false; DownloadManager.moveTaskUp(task.id) },
              )
              DropdownMenuItem(
                text = { Text(if (lang == "bn") "↓ নিচে নিন (Move Down)" else "↓ Move Down") },
                onClick = { menuExpanded = false; DownloadManager.moveTaskDown(task.id) },
              )
              DropdownMenuItem(
                text = { Text(S.t("menu_rename", lang)) },
                onClick = { menuExpanded = false; onRenameClick() },
              )
              DropdownMenuItem(
                text = { Text(S.t("menu_copy_name", lang)) },
                onClick = { menuExpanded = false; onCopyName() },
              )
              DropdownMenuItem(
                text = { Text(S.t("menu_copy_link", lang)) },
                onClick = { menuExpanded = false; onCopyLink() },
              )
              DropdownMenuItem(
                text = { Text(S.t("menu_remove_hist", lang), color = MaterialTheme.colorScheme.error) },
                onClick = { menuExpanded = false; DownloadManager.remove(task.id) },
              )
            }
          }
        }
      }

      // Expandable Show Links / Stream Details Panel
      AnimatedVisibility(visible = showLinksSection) {
        Column(
          verticalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .padding(10.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(Modifier.weight(1f)) {
              Text("Video / File Name", fontSize = 10.sp, fontWeight = FontWeight.Bold)
              Text(
                task.files.firstOrNull()?.substringAfterLast('/')?.substringAfterLast('\\') ?: task.title,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(onClick = onRenameClick, modifier = Modifier.size(28.dp)) {
                Icon(AppIcons.Edit, "Rename", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
              }
              IconButton(onClick = onCopyName, modifier = Modifier.size(28.dp)) {
                Icon(AppIcons.Copy, "Copy Name", modifier = Modifier.size(15.dp))
              }
            }
          }

          if (task.url.isNotBlank()) {
            HorizontalDivider()
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(Modifier.weight(1f)) {
                Text(
                  S.t("saved_page_link", lang),
                  fontSize = 10.sp,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                )
                Text(
                  task.url,
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onCopyLink, modifier = Modifier.size(28.dp)) {
                  Icon(Icons.Default.ContentCopy, "Copy Link", modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = onOpenInBrowser, modifier = Modifier.size(28.dp)) {
                  Icon(Icons.Default.OpenInBrowser, "Open in Browser", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDownloadFromLink, modifier = Modifier.size(28.dp)) {
                  Icon(Icons.Default.Download, "Re-extract", modifier = Modifier.size(16.dp))
                }
              }
            }
          }

          val directStream = task.options.directStreamUrl
          if (!directStream.isNullOrBlank()) {
            HorizontalDivider()
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(Modifier.weight(1f)) {
                Text(
                  "${S.t("direct_stream_link", lang)} (${task.options.qualityLabel()})",
                  fontSize = 10.sp,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.tertiary,
                )
                Text(
                  directStream,
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                  onClick = {
                    copyTextToClipboard(context, "Stream URL", directStream, S.t("copied_link_toast", lang))
                  },
                  modifier = Modifier.size(28.dp),
                ) {
                  Icon(Icons.Default.ContentCopy, "Copy Stream Link", modifier = Modifier.size(15.dp))
                }
                IconButton(
                  onClick = { browserShareUrl(context, directStream, task.title) },
                  modifier = Modifier.size(28.dp),
                ) {
                  Icon(Icons.Default.Share, "Share Stream Link", modifier = Modifier.size(15.dp))
                }
              }
            }
          }
        }
      }

      Spacer(Modifier.height(6.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        AssistChip(
          onClick = { showLinksSection = !showLinksSection },
          label = { Text(if (showLinksSection) S.t("hide_links", lang) else S.t("show_links", lang)) },
          leadingIcon = {
            Icon(
              if (showLinksSection) Icons.Default.ExpandLess else AppIcons.Link,
              null,
              Modifier.size(15.dp),
            )
          },
        )
        if (task.status == TaskStatus.FAILED || task.status == TaskStatus.CANCELED) {
          AssistChip(
            onClick = { DownloadManager.retry(task.id) },
            label = { Text(S.t("retry_btn", lang)) },
            leadingIcon = { Icon(Icons.Default.Refresh, null, Modifier.size(15.dp)) },
          )
          AssistChip(
            onClick = onOpenInBrowser,
            label = { Text(S.t("open_in_browser", lang)) },
            leadingIcon = { Icon(Icons.Default.OpenInBrowser, null, Modifier.size(15.dp)) },
          )
        }
        AssistChip(
          onClick = onRenameClick,
          label = { Text(S.t("rename_btn", lang)) },
          leadingIcon = { Icon(AppIcons.Edit, null, Modifier.size(15.dp)) },
        )
        AssistChip(
          onClick = onCopyLink,
          label = { Text(S.t("copy_link_btn", lang)) },
          leadingIcon = { Icon(AppIcons.Link, null, Modifier.size(15.dp)) },
        )
      }
    }
  }
}

@Composable
internal fun RenameItemDialog(
  initialTitle: String,
  lang: String,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var text by remember(initialTitle) { mutableStateOf(initialTitle) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(S.t("rename_dialog_title", lang)) },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(S.t("rename_dialog_hint", lang)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      Button(
        onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
        enabled = text.isNotBlank(),
      ) {
        Text(S.t("save_btn", lang))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(S.t("no_cancel", lang)) }
    },
  )
}

private fun statusText(task: DownloadTask, lang: String): String = when (task.status) {
  TaskStatus.QUEUED -> S.t("status_queued", lang)
  TaskStatus.RUNNING -> buildString {
    append("%.0f%%".format(task.progress))
    if (task.detail.isNotBlank()) append(" • ").append(task.detail)
    if (task.etaSec > 0) append(" • ").append(task.etaSec).append("s")
  }
  TaskStatus.PAUSED -> buildString {
    append(S.t("status_paused", lang))
    if (task.progress > 0f) append(" (%.0f%%)".format(task.progress))
  }
  TaskStatus.DONE -> S.t("status_done", lang)
  TaskStatus.FAILED -> "${S.t("status_failed", lang)}: ${task.error ?: ""}"
  TaskStatus.CANCELED -> S.t("status_canceled", lang)
}

@Composable
fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
  Column(
    Modifier.fillMaxSize().padding(32.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(icon, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline)
    Spacer(Modifier.height(12.dp))
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

package com.weload.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class GitHubReleaseInfo(
  val tagName: String,
  val version: String,
  val title: String,
  val notes: String,
  val htmlUrl: String,
  val apkDownloadUrl: String?,
  val apkSizeBytes: Long,
  val apkSha256: String? = null,
)

object AppUpdater {

  private const val LATEST_RELEASE_API = "https://api.github.com/repos/bistardigital/WeDown/releases/latest"
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }

  private val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(45, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  fun getInstalledVersion(context: Context): String {
    return runCatching {
      val info = context.packageManager.getPackageInfo(context.packageName, 0)
      info.versionName?.trim().orEmpty().ifBlank { "1.0.0" }
    }.getOrDefault("1.0.0")
  }

  /** Returns true if [remoteVersion] is strictly newer than [localVersion] (e.g., "v1.6.4" > "1.6.3"). */
  fun isNewerVersion(remoteVersion: String, localVersion: String): Boolean {
    val rParts = remoteVersion.trim().removePrefix("v").removePrefix("V")
      .split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    val lParts = localVersion.trim().removePrefix("v").removePrefix("V")
      .split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    val maxLen = maxOf(rParts.size, lParts.size)
    for (i in 0 until maxLen) {
      val rv = rParts.getOrElse(i) { 0 }
      val lv = lParts.getOrElse(i) { 0 }
      if (rv != lv) return rv > lv
    }
    return false
  }

  internal fun parseReleaseJson(rawJson: String): GitHubReleaseInfo {
    val obj = json.parseToJsonElement(rawJson).jsonObject
    fun JsonObject.str(key: String, default: String = ""): String =
      (this[key] as? JsonPrimitive)?.content ?: default

    val tag = obj.str("tag_name").trim()
    val version = tag.removePrefix("v").removePrefix("V")
    val title = obj.str("name", tag).ifBlank { tag }
    val notes = obj.str("body").trim()
    val htmlUrl = obj.str("html_url", "https://github.com/bistardigital/WeDown/releases")

    var apkUrl: String? = null
    var apkSize = 0L
    var apkSha256: String? = null
    val assets = (obj["assets"] as? JsonArray) ?: JsonArray(emptyList())
    for (elem in assets) {
      val asset = elem as? JsonObject ?: continue
      val name = asset.str("name").lowercase()
      if (name.endsWith(".apk")) {
        apkUrl = asset.str("browser_download_url").takeIf { it.startsWith("https://") }
        apkSize = (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0L
        val rawDigest = asset.str("digest").trim()
        apkSha256 = rawDigest.removePrefix("sha256:").removePrefix("SHA256:")
          .trim()
          .lowercase()
          .takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
        break
      }
    }

    return GitHubReleaseInfo(
      tagName = tag,
      version = version,
      title = title,
      notes = notes,
      htmlUrl = htmlUrl,
      apkDownloadUrl = apkUrl,
      apkSizeBytes = apkSize,
      apkSha256 = apkSha256,
    )
  }

  suspend fun checkLatestRelease(): Result<GitHubReleaseInfo> = withContext(Dispatchers.IO) {
    runCatching {
      val req = Request.Builder()
        .url(LATEST_RELEASE_API)
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "WeLoad-Android-Updater")
        .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          throw IllegalStateException("GitHub API HTTP ${resp.code}")
        }
        val body = resp.body?.string().orEmpty()
        if (body.isBlank()) throw IllegalStateException("Empty release response")
        parseReleaseJson(body)
      }
    }
  }

  suspend fun downloadApk(
    context: Context,
    release: GitHubReleaseInfo,
    onProgress: (Float) -> Unit,
  ): Result<File> = withContext(Dispatchers.IO) {
    runCatching {
      val url = release.apkDownloadUrl
        ?: throw IllegalStateException("No APK file found in release ${release.tagName}")
      val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
      updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
      val targetApk = File(updatesDir, "WeLoad-${release.version.ifBlank { "latest" }}.apk")

      val req = Request.Builder()
        .url(url)
        .header("User-Agent", "WeLoad-Android-Updater")
        .build()
      val digest = MessageDigest.getInstance("SHA-256")
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          throw IllegalStateException("Download failed (HTTP ${resp.code})")
        }
        val body = resp.body ?: throw IllegalStateException("Empty APK body")
        val total = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
        var downloaded = 0L
        FileOutputStream(targetApk).use { fos ->
          body.byteStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
              val read = ins.read(buf)
              if (read == -1) break
              fos.write(buf, 0, read)
              digest.update(buf, 0, read)
              downloaded += read
              if (total > 0L) {
                onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
              }
            }
          }
        }
      }
      val expectedSha256 = release.apkSha256
      if (!expectedSha256.isNullOrBlank()) {
        val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
          runCatching { targetApk.delete() }
          throw SecurityException("APK integrity check failed (SHA-256 mismatch)")
        }
      }
      onProgress(1f)
      targetApk
    }
  }

  fun installDownloadedApk(context: Context, apkFile: File) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
      Toast.makeText(
        context,
        "Please enable 'Allow from this source' for WeLoad, then tap Install again.",
        Toast.LENGTH_LONG,
      ).show()
      val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      runCatching { context.startActivity(permIntent) }
      return
    }

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
    val installIntent = Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(installIntent)
  }
}

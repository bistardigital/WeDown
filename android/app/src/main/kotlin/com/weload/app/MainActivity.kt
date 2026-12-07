package com.weload.app

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import com.weload.app.browser.BrowserTabManager
import com.weload.app.engine.WebViewExtractorEngine
import com.weload.app.ui.MainScreen
import com.weload.app.ui.MainViewModel
import com.weload.app.ui.extractUrl
import com.weload.app.ui.isSupportedSocialUrl
import com.weload.app.ui.theme.WeLoadTheme

class MainActivity : ComponentActivity() {

  private val vm: MainViewModel by viewModels()
  private lateinit var browserTabManager: BrowserTabManager

  private val permissionLauncher =
    registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { /* optional */ }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    WebViewExtractorEngine.ensureAgeCookies(mobileMode = true)
    browserTabManager = BrowserTabManager(this)
    requestPermissionsIfNeeded()
    handleIncomingIntent(intent)

    setContent {
      WeLoadTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          val customView = browserTabManager.fullscreenCustomView.value
          if (customView != null) {
            BackHandler {
              browserTabManager.exitFullscreenVideo()
            }
            Box(
              modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            ) {
              AndroidView(
                factory = {
                  (customView.parent as? ViewGroup)?.removeView(customView)
                  customView
                },
                modifier = Modifier.fillMaxSize(),
              )
            }
          } else {
            MainScreen(vm = vm, browserTabManager = browserTabManager)
          }
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIncomingIntent(intent)
  }

  override fun onDestroy() {
    if (isFinishing && ::browserTabManager.isInitialized) {
      browserTabManager.destroyAll()
    }
    super.onDestroy()
  }

  /**
   * Automatically grab & analyze copied social media links from the clipboard
   * whenever the user brings WeLoad into focus (unless actively browsing inside Built-in Browser tab).
   */
  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus && vm.tab != 1) {
      checkClipboardAndAutoGrab()
    }
  }

  private fun checkClipboardAndAutoGrab() {
    runCatching {
      val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
      val clip = cm.primaryClip ?: return
      if (clip.itemCount <= 0) return
      val rawText = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
      val url = extractUrl(rawText) ?: return
      if (isSupportedSocialUrl(url)) {
        vm.onClipboardUrl(url)
      }
    }
  }

  /** Handles both Share -> WeLoad (ACTION_SEND) and direct video URL opens (ACTION_VIEW). */
  private fun handleIncomingIntent(intent: Intent?) {
    when (intent?.action) {
      Intent.ACTION_SEND -> {
        vm.onShared(intent.getStringExtra(Intent.EXTRA_TEXT))
      }
      Intent.ACTION_VIEW -> {
        val dataUrl = intent.dataString
        if (!dataUrl.isNullOrBlank()) {
          vm.onShared(dataUrl)
        }
      }
    }
  }

  private fun requestPermissionsIfNeeded() {
    val perms = buildList {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
      if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    if (perms.isNotEmpty()) permissionLauncher.launch(perms.toTypedArray())
  }
}

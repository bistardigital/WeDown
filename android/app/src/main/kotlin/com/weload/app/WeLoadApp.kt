package com.weload.app

import android.app.Application
import com.weload.app.data.AppSettings
import com.weload.app.data.HistoryRepository
import com.weload.app.download.DownloadManager
import com.weload.app.engine.MediaEngine

class WeLoadApp : Application() {
  override fun onCreate() {
    super.onCreate()
    AppSettings.init(this)
    HistoryRepository.init(this)
    DownloadManager.init(this)
    MediaEngine.init(this)
  }
}

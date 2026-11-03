package com.smartmedication.assistant

import android.app.Application
import com.smartmedication.assistant.di.AppContainer

class SmaApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Phase 4 起在这里创建服药提醒通知渠道并重建闹钟。
    }
}

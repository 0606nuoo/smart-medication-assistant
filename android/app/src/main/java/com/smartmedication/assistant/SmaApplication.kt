package com.smartmedication.assistant

import android.app.Application

class SmaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Phase 4 起在这里创建服药提醒通知渠道并重建闹钟。
    }
}

package com.omahelfer.app

import android.app.Application
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings

class OmaHelferApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        AppLogger.info("App", "Oma-Helfer gestartet (v${BuildConfig.VERSION_NAME})")
        AppSettings(this).migrateIfNeeded()
    }
}

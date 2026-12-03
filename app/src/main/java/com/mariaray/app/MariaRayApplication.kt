package com.mariaray.app

import android.app.Application
import com.mariaray.app.core.diagnostics.CrashAndLogStore

class MariaRayApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashAndLogStore.installCrashHandler(this)
        CrashAndLogStore.recordEvent("APP", "Application started (${BuildConfig.VERSION_NAME})")
    }
}

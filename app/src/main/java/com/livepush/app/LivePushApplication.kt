package com.livepush.app

import android.app.Application
import com.livepush.BuildConfig
import com.livepush.util.CrashLogger
import dagger.hilt.android.HiltAndroidApp
import timber.log.Timber

@HiltAndroidApp
class LivePushApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        initTimber()
        CrashLogger.install(this)
    }

    private fun initTimber() {
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
    }
}

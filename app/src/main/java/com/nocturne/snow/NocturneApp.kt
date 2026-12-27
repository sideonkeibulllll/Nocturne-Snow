package com.nocturne.snow

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.nocturne.snow.data.AppForeground
import com.nocturne.snow.data.NotificationHelper
import com.nocturne.snow.data.Vault

class NocturneApp : Application() {
    lateinit var vault: Vault
        private set

    override fun onCreate() {
        super.onCreate()
        vault = Vault(this)
        runCatching { NotificationHelper.ensureChannels(this) }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (AppForeground.onActivityStarted()) vault.onAppForeground()
            }

            override fun onActivityStopped(activity: Activity) {
                if (AppForeground.onActivityStopped()) vault.onAppBackground()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}

package com.nocturne.snow

import android.app.Application
import com.nocturne.snow.data.Vault

class NocturneApp : Application() {
    lateinit var vault: Vault
        private set

    override fun onCreate() {
        super.onCreate()
        vault = Vault(this)
    }
}

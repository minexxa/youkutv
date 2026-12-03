package com.youku.tv

import android.app.Application
import com.youku.tv.auth.SessionManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        SessionManager.init(this)
    }

    companion object {
        lateinit var instance: App
            private set
    }
}

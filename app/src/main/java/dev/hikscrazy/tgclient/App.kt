package dev.hikscrazy.tgclient

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Tg.start(this)
    }
}

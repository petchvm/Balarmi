package com.balarmi

import android.app.Application
import android.content.Context
import com.balarmi.data.Prefs
import com.balarmi.watch.Watcher

class App : Application() {
    val prefs by lazy(LazyThreadSafetyMode.NONE) { Prefs(this) }
    val watcher by lazy(LazyThreadSafetyMode.NONE) { Watcher(this, prefs) }
}

val Context.app: App get() = applicationContext as App

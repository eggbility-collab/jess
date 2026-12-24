package com.eggbility.jess

import android.app.Application

class JessApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
    }
}

package com.universalmt5.app

import android.app.Application
import com.universalmt5.app.di.AppContainer

class UniversalMt5App : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

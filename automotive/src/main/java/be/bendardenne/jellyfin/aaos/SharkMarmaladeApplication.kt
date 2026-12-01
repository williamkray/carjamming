package be.bendardenne.jellyfin.aaos

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class SharkMarmaladeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Telemetry.init(this)
    }
}
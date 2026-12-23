package link.aurelixes.android

import android.app.Application

class AurelixApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer.createLive(this)
    }
}

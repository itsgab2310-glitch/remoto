package app.remoto

import android.app.Application
import app.remoto.feature.system.SystemSurfaces
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class RemotoApp : Application() {

    @Inject lateinit var systemSurfaces: SystemSurfaces

    override fun onCreate() {
        super.onCreate()
        // Notification remote, dynamic shortcuts and widget refresh follow the app's data for the process lifetime.
        systemSurfaces.start()
    }
}

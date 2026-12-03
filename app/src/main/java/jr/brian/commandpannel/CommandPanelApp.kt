package jr.brian.commandpannel

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import jr.brian.commandpannel.replay.studio.ReplayStudioDebugReceiver
import jr.brian.commandpannel.system.CrashLog
import jr.brian.commandpannel.system.MemoryTrim

@HiltAndroidApp
class CommandPanelApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // First, so a crash anywhere after it is saved for General > Crash reports.
        CrashLog.install(this)
        // Debug builds only (no-op in release): adb hooks for the Replay Studio clip library.
        ReplayStudioDebugReceiver.register(this)
    }

    /** Caches that can be rebuilt give their memory back when Android asks for it (#130). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        MemoryTrim.onTrimMemory(level)
    }
}

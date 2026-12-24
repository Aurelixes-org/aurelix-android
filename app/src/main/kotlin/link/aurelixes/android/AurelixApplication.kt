package link.aurelixes.android

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import android.util.Log
import link.aurelixes.android.core.vpn.VpnDiagnosticLogStore

class AurelixApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        // Never initialize AppContainer / TinkEncryptedTokenStore in the :bg VPN process.
        // SharedPreferences + Tink keysets are not multi-process safe, and :bg only runs AurelixVpnService.
        if (!isBackgroundVpnProcess()) {
            container = AppContainer.createLive(this)
        }
    }

    private fun installCrashLogger() {
        val processLabel = if (isBackgroundVpnProcess()) ":bg" else "main"
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val store = VpnDiagnosticLogStore(VpnDiagnosticLogStore.defaultFile(filesDir))
                val stack = Log.getStackTraceString(throwable)
                    .lines()
                    .take(40)
                store.appendAll(
                    "CRASH",
                    listOf("Uncaught exception in $processLabel thread=${thread.name}: ${throwable.javaClass.name}: ${throwable.message}") + stack,
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun isBackgroundVpnProcess(): Boolean {
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            val pid = Process.myPid()
            val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager
            am?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
        }
        return processName?.endsWith(":bg") == true
    }
}

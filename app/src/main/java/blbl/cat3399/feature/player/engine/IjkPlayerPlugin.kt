package blbl.cat3399.feature.player.engine

import android.content.Context
import blbl.cat3399.core.log.AppLog
import tv.danmaku.ijk.media.player.IjkMediaPlayer

internal object IjkPlayerPlugin {
    enum class InstallStatus {
        Unsupported,
        Installed,
    }

    // Android resolves the native library for this process from the installed APK.
    private val bundledStatus: InstallStatus by lazy {
        try {
            IjkMediaPlayer.loadLibrariesOnce(null)
            InstallStatus.Installed
        } catch (e: LinkageError) {
            AppLog.w("IjkEngine", "Bundled IjkPlayer unavailable", e)
            InstallStatus.Unsupported
        } catch (e: SecurityException) {
            AppLog.w("IjkEngine", "Bundled IjkPlayer load denied", e)
            InstallStatus.Unsupported
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun status(context: Context): InstallStatus = bundledStatus

    fun isInstalled(context: Context): Boolean = status(context) == InstallStatus.Installed
}

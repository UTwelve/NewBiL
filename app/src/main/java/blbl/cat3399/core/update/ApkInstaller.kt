package blbl.cat3399.core.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.withResumed
import blbl.cat3399.BuildConfig
import blbl.cat3399.core.ui.AppToast
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.MessageDigest

internal object ApkInstaller {
    internal data class Identity(
        val packageName: String,
        val versionName: String?,
        val code: Long,
        val signers: Set<String>,
        val debug: Boolean,
    )

    @Suppress("DEPRECATION")
    private fun PackageInfo.identity(): Identity {
        // Compare the complete current signer set, never a single signer or signing history.
        val certificates = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
        val flags = checkNotNull(applicationInfo) { "安装包信息不完整" }.flags
        return Identity(
            packageName, versionName, PackageInfoCompat.getLongVersionCode(this),
            certificates.orEmpty().map { it.toCharsString() }.toSet(),
            flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
        )
    }

    internal fun checkIdentity(installed: Identity, apk: Identity, update: ApkUpdater.RemoteUpdate) {
        check(installed.packageName == apk.packageName && installed.debug == apk.debug) { "安装包或渠道不匹配" }
        check(apk.versionName == update.versionName && ApkUpdater.isRemoteNewer(update.versionName, installed.versionName.orEmpty())) {
            "安装包版本不匹配或不是新版本"
        }
        check(apk.code > installed.code && (update.versionCode == null || update.versionCode == apk.code)) { "安装包版本号无效" }
        check(installed.signers.isNotEmpty() && installed.signers == apk.signers) { "安装包签名与当前应用不一致" }
    }

    internal suspend fun checkDigest(file: File, expected: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        check(actual.equals(expected, ignoreCase = true)) { "安装包 SHA-256 校验失败" }
    }

    @Suppress("DEPRECATION")
    suspend fun verify(context: Context, file: File, update: ApkUpdater.RemoteUpdate) {
        update.sha256?.let { checkDigest(file, it) }
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val archive = checkNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags)) { "无法验证 APK 或签名" }
        check(installed.packageName == BuildConfig.APPLICATION_ID) { "应用包名不匹配" }
        checkIdentity(installed.identity(), archive.identity(), update)
    }

    // API 21+: stream into a private system session. No shared file, file:// URI or storage permission.
    suspend fun install(context: ComponentActivity, file: File, update: ApkUpdater.RemoteUpdate) {
        verify(context, file, update)
        currentCoroutineContext().ensureActive()
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0L, file.length()).use { output ->
                    file.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count == -1) break
                            output.write(buffer, 0, count)
                        }
                    }
                    session.fsync(output)
                }
                // The platform fills in the install status and the user-confirmation Intent.
                val callback = PendingIntent.getBroadcast(
                    context, id, Intent(context, InstallStatusReceiver::class.java),
                    if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
                )
                val job = currentCoroutineContext()
                context.lifecycle.withResumed {
                    job.ensureActive()
                    session.commit(callback.intentSender)
                    committed = true
                }
            }
        } finally {
            if (!committed) runCatching { installer.abandonSession(id) }
        }
    }
}

class InstallStatusReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                try {
                    context.startActivity(checkNotNull(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
                    runCatching { context.packageManager.packageInstaller.abandonSession(id) }
                    AppToast.showLong(context, "无法打开系统安装确认，请检查设备的安装权限")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> AppToast.show(context, "已取消安装")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> AppToast.showLong(context, "系统阻止安装，请在安全设置中允许安装未知来源应用")
            PackageInstaller.STATUS_FAILURE_STORAGE -> AppToast.showLong(context, "存储空间不足，无法安装")
            else -> AppToast.showLong(context, "系统未能安装更新，请检查设备兼容性与安装权限")
        }
    }
}

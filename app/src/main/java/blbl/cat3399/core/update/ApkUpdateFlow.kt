package blbl.cat3399.core.update

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import blbl.cat3399.R
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.UpdateDestination
import blbl.cat3399.core.ui.AppToast
import blbl.cat3399.core.ui.popup.AppPopup
import blbl.cat3399.core.ui.popup.PopupAction
import blbl.cat3399.core.ui.popup.PopupActionRole
import blbl.cat3399.core.ui.popup.PopupHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object ApkUpdateFlow {
    private var activeJob: Job? = null

    fun showUpdatePrompt(
        activity: ComponentActivity,
        update: ApkUpdater.RemoteUpdate,
        onSkipVersion: (() -> Unit)? = null,
        onDismiss: (() -> Unit)? = null,
        onUpdate: (ApkUpdater.RemoteUpdate) -> Unit,
    ): PopupHandle? {
        val versions = update.availableVersions(BiliClient.prefs.includePrereleases)
        if (versions.isEmpty()) return null
        var selectedIndex = 0
        var selectedUpdate = versions[selectedIndex]
        var titleView: TextView? = null
        var changelogView: TextView? = null
        var installButton: TextView? = null

        fun renderSelectedVersion() {
            selectedUpdate = versions[selectedIndex]
            val titlePrefix = if (selectedIndex == 0) "发现新版本" else "版本"
            titleView?.text = "$titlePrefix ${selectedUpdate.displayVersion}"
            changelogView?.text = selectedUpdate.displayChangelog
            installButton?.text = if (ApkUpdater.hasCachedApk(activity, selectedUpdate)) "继续安装" else "下载并安装"
        }

        return AppPopup.custom(
            context = activity,
            title = "发现新版本 ${update.displayVersion}",
            cancelable = true,
            actions =
                listOf(
                    PopupAction(role = PopupActionRole.NEGATIVE, text = "稍后"),
                    PopupAction(role = PopupActionRole.NEUTRAL, text = "忽略 v${update.versionName.removePrefix("v").removePrefix("V")}") {
                        BiliClient.prefs.autoUpdateIgnoredVersionName = update.versionName
                        onSkipVersion?.invoke()
                    },
                    PopupAction(role = PopupActionRole.NEUTRAL, text = "上一版", dismissOnClick = false) {
                        if (selectedIndex >= versions.lastIndex) {
                            AppToast.show(activity, "已经是最早版本")
                        } else {
                            selectedIndex++
                            renderSelectedVersion()
                        }
                    },
                    PopupAction(role = PopupActionRole.NEUTRAL, text = "下一版", dismissOnClick = false) {
                        if (selectedIndex <= 0) {
                            AppToast.show(activity, "已经是最新版本")
                        } else {
                            selectedIndex--
                            renderSelectedVersion()
                        }
                    },
                    PopupAction(role = PopupActionRole.POSITIVE, text = "下载并安装") {
                        onUpdate(selectedUpdate)
                    },
                ),
            preferredActionRole = PopupActionRole.POSITIVE,
            onModalAttached = { modalRoot ->
                titleView = modalRoot.findViewById(R.id.tv_title)
                val actions = modalRoot.findViewById<ViewGroup>(R.id.actions)
                installButton = actions?.getChildAt(actions.childCount - 1)?.findViewById<TextView>(R.id.tv_text)
                renderSelectedVersion()
            },
            onDismiss = onDismiss,
        ) { dialogContext ->
            val scroll =
                ScrollView(dialogContext).apply {
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                }
            val tv =
                LayoutInflater.from(dialogContext)
                    .inflate(R.layout.view_popup_message, scroll, false) as TextView
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            tv.setLineSpacing(2f, 1.05f)
            changelogView = tv
            tv.text = selectedUpdate.displayChangelog
            scroll.addView(tv)
            scroll
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun hasInstallPermission(activity: ComponentActivity): Boolean {
        fun allowed() = if (Build.VERSION.SDK_INT >= 26) {
            activity.packageManager.canRequestPackageInstalls()
        } else {
            Settings.Secure.getInt(activity.contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0) == 1
        }
        if (allowed()) return true
        val returned = CompletableDeferred<Unit>()
        val launcher = activity.activityResultRegistry.register(
            "newbil.update.permission", ActivityResultContracts.StartActivityForResult(),
        ) { returned.complete(Unit) }
        try {
            val settings = if (Build.VERSION.SDK_INT >= 26) {
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
            } else {
                Intent(Settings.ACTION_SECURITY_SETTINGS)
            }
            launcher.launch(settings)
            returned.await()
            return allowed()
        } finally {
            launcher.unregister()
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun canSaveTo(activity: ComponentActivity, destination: UpdateDestination): Boolean {
        if (!destination.needsRuntimePermission(Build.VERSION.SDK_INT)) return true
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED) return true
        val granted = CompletableDeferred<Boolean>()
        val launcher = activity.activityResultRegistry.register(
            "newbil.update.export", ActivityResultContracts.RequestPermission(),
        ) { granted.complete(it) }
        return try {
            launcher.launch(permission)
            granted.await()
        } finally {
            launcher.unregister()
        }
    }

    fun startDownloadAndInstall(activity: ComponentActivity, update: ApkUpdater.RemoteUpdate): Job? {
        if (update.prerelease && !BiliClient.prefs.includePrereleases) {
            AppToast.show(activity, "更新渠道已变更，请重新检查更新")
            return null
        }
        if (!ApkUpdater.isRemoteNewer(update.versionName)) {
            AppToast.show(activity, "不支持重复安装或降级")
            return null
        }
        if (activeJob?.isCompleted == false) {
            AppToast.show(activity, "正在下载更新…")
            return null
        }

        val now = System.currentTimeMillis()
        val cooldownLeftMs = ApkUpdater.cooldownLeftMs(now)
        val cached = ApkUpdater.hasCachedApk(activity, update)
        if (!cached && cooldownLeftMs > 0) {
            AppToast.show(activity, "操作太频繁，请稍后再试（${(cooldownLeftMs / 1000).coerceAtLeast(1)}s）")
            return null
        }

        val destination = BiliClient.prefs.updateDestination
        var pending: Job? = null
        val popup =
            AppPopup.progress(
                context = activity,
                title = "应用更新",
                status = if (cached) "正在复验已下载的安装包…" else "准备下载 v${update.displayVersion}…",
                negativeText = "取消",
                cancelable = true,
                onNegative = { pending?.cancel() },
                onDismiss = { pending?.cancel() },
            ) ?: return null

        val job =
            activity.lifecycleScope.launch {
                try {
                    if (destination != UpdateDestination.CACHE) {
                        activity.lifecycle.withResumed { ensureActive() }
                        if (!canSaveTo(activity, destination)) {
                            AppToast.showLong(activity, "未获得存储权限。请允许写入或将更新包保存位置改为应用缓存。")
                            return@launch
                        }
                    }
                    ApkUpdater.markStarted(System.currentTimeMillis())
                    val apkFile =
                        ApkUpdater.downloadApkToCache(
                            context = activity,
                            update = update,
                        ) { dlState ->
                            when (dlState) {
                                ApkUpdater.Progress.Testing -> popup.updateStatus("正在测速并选择更新源…")
                                is ApkUpdater.Progress.Connecting -> {
                                    popup.updateProgress(null)
                                    val prefix = if (dlState.retry) "换源重试" else "正在连接"
                                    popup.updateStatus("$prefix ${dlState.host}…")
                                }
                                ApkUpdater.Progress.Restarting -> popup.updateStatus("更新源不支持续传，正在重新连接…")
                                ApkUpdater.Progress.CheckingCache -> {
                                    popup.updateProgress(100)
                                    popup.updateStatus("正在复验已下载的安装包…")
                                }
                                ApkUpdater.Progress.Verifying -> {
                                    popup.updateProgress(100)
                                    popup.updateStatus("下载完成，正在校验安装包…")
                                }
                                is ApkUpdater.Progress.Downloading -> {
                                    val pct = dlState.percent
                                    popup.updateProgress(pct)
                                    popup.updateStatus("下载中… ${pct?.let { "$it% " }.orEmpty()}${dlState.hint}")
                                }
                            }
                        }

                    if (destination != UpdateDestination.CACHE) {
                        popup.updateStatus("正在保存到${destination.label}…")
                        try {
                            withContext(Dispatchers.IO) {
                                ApkPublicCopy.save(activity.applicationContext, apkFile, update, destination)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            AppLog.w("Update", "APK export failed: ${failure.javaClass.simpleName}")
                            AppToast.showLong(activity, "无法保存到${destination.label}。请检查存储空间和权限，或改用应用缓存后重试。")
                            return@launch
                        }
                        AppToast.show(activity, "更新包已保存到${destination.label}")
                    }
                    activity.lifecycle.withResumed { ensureActive() }
                    popup.updateStatus("请在系统设置中允许 NewBiL 安装应用…")
                    if (!hasInstallPermission(activity)) {
                        AppToast.showLong(activity, "未获得安装权限，已取消安装。重试时可使用已下载的安装包。")
                        return@launch
                    }
                    activity.lifecycle.withResumed { ensureActive() }
                    popup.updateStatus("正在复验并准备系统安装确认…")
                    withContext(Dispatchers.IO) {
                        // commit() precedes user confirmation. Retain the verified cache for retries.
                        ApkInstaller.install(activity, apkFile, update)
                    }
                } catch (_: CancellationException) {
                    if (!activity.isDestroyed) AppToast.show(activity, "已取消更新")
                } catch (e: Exception) {
                    AppLog.w("Update", "update failed: ${e.javaClass.simpleName}")
                    val reason = when (e) {
                        is android.content.ActivityNotFoundException, is SecurityException -> "请在系统设置中允许 NewBiL 安装应用"
                        is IllegalStateException -> e.message ?: "无法验证安装包"
                        else -> "请检查网络、镜像设置和可用存储空间"
                    }
                    AppToast.showLong(activity, "更新失败：$reason")
                } finally {
                    pending = null
                    popup.dismiss()
                    if (activeJob === this.coroutineContext[Job]) {
                        activeJob = null
                    }
                }
            }
        pending = job
        activeJob = job
        return job
    }
}

package blbl.cat3399.feature.settings

import android.os.Build
import android.view.KeyEvent
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.BuildConfig
import blbl.cat3399.R
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.ui.FocusTreeUtils
import blbl.cat3399.core.ui.requestFocusAdapterPositionReliable
import blbl.cat3399.databinding.ActivitySettingsBinding
import blbl.cat3399.feature.player.AudioBalanceLevel
import blbl.cat3399.feature.player.AudioOutputMode
import blbl.cat3399.feature.player.engine.IjkPlayerPlugin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsRenderer(
    private val activity: SettingsActivity,
    private val binding: ActivitySettingsBinding,
    private val state: SettingsState,
    private val sections: List<String>,
    private val leftAdapter: SettingsLeftAdapter,
    private val rightAdapter: SettingsEntryAdapter,
    private val onSectionShown: (String) -> Unit,
) {
    private var focusListener: android.view.ViewTreeObserver.OnGlobalFocusChangeListener? = null
    private val deviceDecoders by lazy { queryDeviceDecoders() }
    private var deviceInfoJob: Job? = null

    fun installFocusListener() {
        if (focusListener != null) return
        focusListener =
            android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
                if (newFocus == null) return@OnGlobalFocusChangeListener
                when {
                    newFocus == binding.btnBack -> {
                        state.focusRequestToken++
                        state.pendingRestoreRightId = null
                        state.pendingRestoreBack = false
                    }

                    FocusTreeUtils.isDescendantOf(newFocus, binding.recyclerLeft) -> {
                        state.focusRequestToken++
                        state.pendingRestoreRightId = null
                        val holder = binding.recyclerLeft.findContainingViewHolder(newFocus) ?: return@OnGlobalFocusChangeListener
                        val pos =
                            holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }
                                ?: return@OnGlobalFocusChangeListener
                        state.lastFocusedLeftIndex = pos
                        if (state.pendingRestoreLeftIndex == pos) state.pendingRestoreLeftIndex = null
                    }

                    FocusTreeUtils.isDescendantOf(newFocus, binding.recyclerRight) -> {
                        val itemView = binding.recyclerRight.findContainingItemView(newFocus) ?: newFocus
                        val id = itemView.tag as? SettingId
                        if (id != null && rightAdapter.indexOfId(id) != RecyclerView.NO_POSITION) {
                            state.focusRequestToken++
                            state.rememberFocusedRightId(id)
                            state.pendingRestoreRightId = null
                        }
                    }
                }
            }.also { binding.root.viewTreeObserver.addOnGlobalFocusChangeListener(it) }
    }

    fun uninstallFocusListener() {
        focusListener?.let { binding.root.viewTreeObserver.removeOnGlobalFocusChangeListener(it) }
        focusListener = null
    }

    fun showSection(index: Int, keepScroll: Boolean = index == state.currentSectionIndex, focusId: SettingId? = null) {
        state.focusRequestToken++
        val lm = binding.recyclerRight.layoutManager as? LinearLayoutManager
        val scrollAnchor =
            if (keepScroll && lm != null) {
                val firstVisible = lm.findFirstVisibleItemPosition()
                if (firstVisible != RecyclerView.NO_POSITION) {
                    val anchorView = lm.findViewByPosition(firstVisible) ?: binding.recyclerRight.getChildAt(0)
                    if (anchorView != null) {
                        val anchorPos =
                            binding.recyclerRight.getChildAdapterPosition(anchorView).takeIf { it != RecyclerView.NO_POSITION }
                                ?: firstVisible
                        val anchorOffset = lm.getDecoratedTop(anchorView) - binding.recyclerRight.paddingTop
                        anchorPos to anchorOffset
                    } else {
                        null
                    }
                } else {
                    null
                }
            } else {
                null
            }

        state.currentSectionIndex = index
        if (index in 0 until leftAdapter.itemCount) {
            state.lastFocusedLeftIndex = index
            leftAdapter.setSelected(index)
        }
        val sectionName = sections.getOrNull(index)
        val entries = buildEntriesForSection(sectionName)
        rightAdapter.submit(entries)
        onSectionShown(sectionName.orEmpty())
        if (sectionName == "设备信息") refreshDeviceInfo()

        state.pendingRestoreRightId = focusId
        val token = ++state.sectionRenderToken
        binding.recyclerRight.post {
            if (token != state.sectionRenderToken) return@post
            if (keepScroll && lm != null) {
                scrollAnchor?.let { (position, offset) ->
                    lm.scrollToPositionWithOffset(position, offset)
                }
            }
            restorePendingFocus()
        }
    }

    fun refreshSection(focusId: SettingId? = null) {
        showSection(state.currentSectionIndex, focusId = focusId)
    }

    fun refreshAboutSectionKeepPosition() {
        if (sections.getOrNull(state.currentSectionIndex) != "关于应用") return
        showSection(
            state.currentSectionIndex,
            keepScroll = true,
            focusId = state.lastFocusedRightIdForCurrentSection(),
        )
    }

    fun ensureInitialFocus() {
        if (activity.currentFocus != null) return
        if (restorePendingFocus()) return
        focusLeftAt(state.lastFocusedLeftIndex.coerceAtLeast(0))
    }

    fun restorePendingFocus(): Boolean {
        if (state.pendingRestoreBack) {
            state.pendingRestoreBack = false
            binding.btnBack.requestFocus()
            return true
        }

        state.pendingRestoreRightId?.let { pendingRightId ->
            if (focusRightById(pendingRightId)) return true
            state.pendingRestoreRightId = null
        }

        val currentFocus = activity.currentFocus
        if (currentFocus?.isAttachedToWindow == true) {
            when {
                currentFocus == binding.btnBack -> return true
                FocusTreeUtils.isDescendantOf(currentFocus, binding.recyclerLeft) -> return true
                FocusTreeUtils.isDescendantOf(currentFocus, binding.recyclerRight) -> return true
            }
        }

        val rightId = state.lastFocusedRightIdForCurrentSection()
        if (rightId != null) {
            if (focusRightById(rightId)) return true
        }

        val leftIndex = state.pendingRestoreLeftIndex ?: state.lastFocusedLeftIndex
        if (focusLeftAt(leftIndex)) {
            return true
        }

        binding.btnBack.requestFocus()
        return true
    }

    fun focusActiveSectionTab(): Boolean {
        val count = leftAdapter.itemCount
        if (count <= 0) return false
        val safeIndex =
            state.currentSectionIndex.takeIf { it in 0 until count }
                ?: state.lastFocusedLeftIndex.takeIf { it in 0 until count }
                ?: 0
        return focusLeftAt(safeIndex)
    }

    fun focusLastSectionTab(): Boolean {
        val count = leftAdapter.itemCount
        if (count <= 0) return false
        val safeIndex =
            state.lastFocusedLeftIndex.takeIf { it in 0 until count }
                ?: state.currentSectionIndex.takeIf { it in 0 until count }
                ?: 0
        return focusLeftAt(safeIndex)
    }

    fun focusActiveSectionContent(): Boolean {
        if (state.currentSectionIndex !in 0 until leftAdapter.itemCount) return false
        if (rightAdapter.itemCount <= 0) return false

        val rememberedId = state.lastFocusedRightIdForCurrentSection()
        val targetPosition =
            rememberedId
                ?.let(rightAdapter::indexOfId)
                ?.takeIf { it != RecyclerView.NO_POSITION }
                ?: 0
        val targetId = rightAdapter.idAt(targetPosition) ?: return false
        state.pendingRestoreRightId = targetId
        return focusRightById(targetId)
    }

    fun isNavKey(keyCode: Int): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_TAB,
            -> true

            else -> false
        }
    }

    private fun buildEntriesForSection(sectionName: String?): List<SettingEntry> {
        val prefs = BiliClient.prefs
        return when (sectionName) {
            "通用设置" ->
                listOf(
                    SettingEntry(SettingId.ImageQuality, "图片质量", prefs.imageQuality, null),
                    SettingEntry(SettingId.ThemePreset, "主题", SettingsText.themePresetText(prefs.themePreset), null),
                    SettingEntry(SettingId.ApiSource, "接口类别", SettingsText.apiSourceText(prefs.apiSource), null),
                    SettingEntry(SettingId.UserAgent, "User-Agent", prefs.userAgent.take(60), null),
                    SettingEntry(SettingId.Ipv4OnlyEnabled, "仅使用 IPv4", if (prefs.ipv4OnlyEnabled) "开" else "关", null),
                    SettingEntry(SettingId.NetworkDiagnostics, "网络诊断", "开始检查", "仅访问平台、直播、空降助手和 GitHub 的公开接口，不携带登录信息，可取消"),
                    SettingEntry(SettingId.GaiaVgate, "风控验证", gaiaVgateStatusText(), "播放被拦截后可在此手动完成人机验证"),
                    SettingEntry(SettingId.ClearCache, "清理缓存", cacheSizeText(), null),
                    SettingEntry(SettingId.ConfigTransfer, "导入/导出配置", "打开", null),
                    SettingEntry(SettingId.ClearLogin, "清除登录", loginStatusText(), null),
                )

            "页面设置" ->
                listOf(
                    SettingEntry(SettingId.StartupPage, "启动页面", SettingsText.startupPageText(activity, prefs.startupPage), null),
                    SettingEntry(SettingId.GridSpanCount, "每行卡片数量", SettingsText.gridSpanText(prefs.gridSpanCount), null),
                    SettingEntry(
                        SettingId.DynamicGridSpanCount,
                        "动态页每行卡片数量",
                        SettingsText.gridSpanText(prefs.dynamicGridSpanCount),
                        null,
                    ),
                    SettingEntry(SettingId.PgcGridSpanCount, "番剧/电视剧每行卡片数量", SettingsText.gridSpanText(prefs.pgcGridSpanCount), null),
                    SettingEntry(SettingId.UiScaleFactor, "界面大小", SettingsText.uiScaleFactorText(prefs.uiScaleFactor), null),
                    SettingEntry(SettingId.FullscreenEnabled, "全屏显示", if (prefs.fullscreenEnabled) "开" else "关", null),
                    SettingEntry(SettingId.AvoidDisplayCutout, "避开挖孔/圆角区域", if (prefs.avoidDisplayCutout) "开" else "关", null),
                    SettingEntry(SettingId.TabSwitchFollowsFocus, "标签页随焦点切换", if (prefs.tabSwitchFollowsFocus) "开" else "关", null),
                    SettingEntry(
                        SettingId.MainAutoHideSidebarOnEnterContent,
                        "进入内容区后关闭侧边栏",
                        if (prefs.mainAutoHideSidebarOnEnterContent) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainBackFocusScheme,
                        "返回键焦点策略",
                        SettingsText.mainBackFocusSchemeText(prefs.mainBackFocusScheme),
                        null,
                    ),
                    SettingEntry(
                        SettingId.VideoCardLongPressAction,
                        "长按视频卡片",
                        SettingsText.videoCardLongPressActionText(prefs.videoCardLongPressAction),
                        null,
                    ),
                    SettingEntry(SettingId.CustomPageEnabled, "自定义页", if (prefs.customPageConfig.enabled) "开" else "关", null),
                    SettingEntry(
                        SettingId.CustomPageContent,
                        "自定义页内容",
                        SettingsText.customPageContentText(prefs.customPageConfig),
                        null,
                    ),
                    SettingEntry(
                        SettingId.DynamicFollowingRecentUpdateDotEnabled,
                        "动态页小红点",
                        if (prefs.dynamicFollowingRecentUpdateDotEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.FollowingListOrder,
                        "关注列表排序",
                        SettingsText.followingListOrderText(prefs.followingListOrder),
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainHomeVisibleTabs,
                        "主页显示页面",
                        SettingsText.mainHomeVisibleTabsText(activity, prefs.mainHomeVisibleTabs),
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainCategoryVisibleTabs,
                        "分类页显示页面",
                        SettingsText.mainCategoryVisibleTabsText(prefs.mainCategoryVisibleTabs),
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainLiveVisibleTabs,
                        "直播页显示页面",
                        SettingsText.mainLiveVisibleTabsText(prefs.mainLiveVisibleTabs),
                        null,
                    ),
                    SettingEntry(
                        SettingId.MainMyVisibleTabs,
                        "我的页显示页面",
                        SettingsText.mainMyVisibleTabsText(activity, prefs.mainMyVisibleTabs),
                        null,
                    ),
                )

            "播放设置" ->
                listOf(
                    SettingEntry(SettingId.PlayerPreferredQn, "默认画质", SettingsText.qnText(prefs.playerPreferredQn), null),
                    SettingEntry(
                        SettingId.PlayerPreferredQnPortrait,
                        "默认画质（竖屏）",
                        SettingsText.qnText(prefs.playerPreferredQnPortrait),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerPreferredQnPgc,
                        "番剧/影视默认画质",
                        SettingsText.qnText(prefs.playerPreferredQnPgc),
                        null,
                    ),
                    SettingEntry(SettingId.PlayerPreferredAudioId, "默认音质", SettingsText.audioText(prefs.playerPreferredAudioId), null),
                    SettingEntry(
                        SettingId.PlayerSeamlessQualitySwitchEnabled,
                        "无缝切换画质",
                        if (prefs.playerSeamlessQualitySwitchEnabled) "开" else "关",
                        "ExoPlayer 点播切换异常时可关闭，重新打开视频后按所选画质单独加载。",
                    ),
                    SettingEntry(SettingId.PlayerSpeed, "默认播放速度", String.format(java.util.Locale.US, "%.2fx", prefs.playerSpeed), null),
                    SettingEntry(
                        SettingId.PlayerShortSeekStepSeconds,
                        "点按快进秒数",
                        SettingsText.seekStepSecondsText(prefs.playerShortSeekStepSeconds),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerHoldSeekSpeed,
                        "长按快进倍率",
                        String.format(java.util.Locale.US, "%.2fx", prefs.playerHoldSeekSpeed),
                        null,
                    ),
                    SettingEntry(SettingId.PlayerHoldSeekMode, "长按快进模式", SettingsText.holdSeekModeText(prefs.playerHoldSeekMode), null),
                    SettingEntry(
                        SettingId.PlayerHoldScrubTraverseSeconds,
                        "拖完整个视频所需时间",
                        SettingsText.seekStepSecondsText(prefs.playerHoldScrubTraverseSeconds),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerHoldScrubFixedStepSeconds,
                        "固定时间拖动进度条间隔",
                        SettingsText.seekStepSecondsText(prefs.playerHoldScrubFixedStepSeconds),
                        null,
                    ),
                    SettingEntry(SettingId.PlayerAutoResumeEnabled, "自动跳到上次播放位置", if (prefs.playerAutoResumeEnabled) "开" else "关", null),
                    SettingEntry(
                        SettingId.PlayerAutoSkipSegmentsEnabled,
                        "空降助手（社区标记）",
                        if (prefs.playerAutoSkipSegmentsEnabled) "开" else "关",
                        "开启后向空降助手查询视频编号和分 P 对应的社区标记",
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipSegmentCategories,
                        "社区片段跳过方式",
                        SettingsText.playerAutoSkipModesText(prefs.playerAutoSkipModes),
                        "仅一次：每个片段只自动跳过一次；手动：按确认键或点提示跳过",
                    ),
                    SettingEntry(
                        SettingId.PlayerAutoSkipServerBaseUrl,
                        "空降助手服务器地址",
                        prefs.playerAutoSkipServerBaseUrl,
                        null,
                    ),
                    SettingEntry(SettingId.PlayerSkipPgcIntro, "跳过番剧片头（官方）", if (prefs.playerSkipPgcIntro) "开" else "关", "使用官方片头标记，无需开启空降助手"),
                    SettingEntry(SettingId.PlayerSkipPgcOutro, "跳过番剧片尾（官方）", if (prefs.playerSkipPgcOutro) "开" else "关", "使用官方片尾标记，无需开启空降助手"),
                    SettingEntry(SettingId.PlayerOpenDetailBeforePlay, "播放前打开详情页", if (prefs.playerOpenDetailBeforePlay) "开" else "关", null),
                    SettingEntry(SettingId.PlayerPlaybackMode, "播放模式", SettingsText.playbackModeText(prefs.playerPlaybackMode), null),
                    SettingEntry(
                        SettingId.PlayerSettingsApplyToGlobal,
                        "播放器设置应用到全局",
                        if (prefs.playerSettingsApplyToGlobal) "开" else "关",
                        null,
                    ),
                    SettingEntry(SettingId.SubtitlePreferredLang, "字幕语言", SettingsText.subtitleLangText(prefs.subtitlePreferredLang), null),
                    SettingEntry(SettingId.SubtitleTextSizeSp, "字幕字体大小", prefs.subtitleTextSizeSp.toInt().toString(), null),
                    SettingEntry(
                        SettingId.SubtitleBottomPaddingFraction,
                        "字幕底部间距",
                        SettingsText.subtitleBottomPaddingText(prefs.subtitleBottomPaddingFraction),
                        null,
                    ),
                    SettingEntry(
                        SettingId.SubtitleBackgroundOpacity,
                        "字幕背景不透明度",
                        SettingsText.subtitleBackgroundOpacityText(prefs.subtitleBackgroundOpacity),
                        null,
                    ),
                    SettingEntry(SettingId.SubtitleEnabledDefault, "默认开启字幕", if (prefs.subtitleEnabledDefault) "开" else "关", null),
                    SettingEntry(SettingId.PlayerPreferredCodec, "偏好编码", prefs.playerPreferredCodec, "片源未提供该编码时使用其他可用编码"),
                    SettingEntry(SettingId.PlayerOsdButtons, "控制栏按钮", SettingsText.playerOsdButtonsText(prefs.playerOsdButtons), null),
                    SettingEntry(SettingId.PlayerUpQuickCardEnabled, "UP关注卡片", if (prefs.playerUpQuickCardEnabled) "开" else "关", null),
                    SettingEntry(SettingId.PlayerDoubleBackToExit, "连按两次返回键退出播放器", if (prefs.playerDoubleBackToExit) "开" else "关", null),
                    SettingEntry(
                        SettingId.PlayerDownKeyOsdFocusTarget,
                        "按 ↓ 打开控制栏时的焦点",
                        SettingsText.downKeyOsdFocusTargetText(prefs.playerDownKeyOsdFocusTarget),
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerTogglePlayStateShowOsd,
                        "全屏播放或暂停时显示控制栏",
                        if (prefs.playerTogglePlayStateShowOsd) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerPersistentBottomProgressEnabled,
                        "底部常驻进度条",
                        if (prefs.playerPersistentBottomProgressEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerHighEnergyProgressEnabled,
                        "高能进度条",
                        if (prefs.playerHighEnergyProgressEnabled) "开" else "关",
                        "在播放控制栏和底部常驻进度条上方显示弹幕热度曲线",
                    ),
                    SettingEntry(
                        SettingId.PlayerPersistentClockEnabled,
                        "常驻时间显示",
                        if (prefs.playerPersistentClockEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerTouchGesturesEnabled,
                        "触摸手势",
                        if (prefs.playerTouchGesturesEnabled) "开" else "关",
                        null,
                    ),
                    SettingEntry(
                        SettingId.PlayerVideoShotPreviewSize,
                        "缩略图显示",
                        SettingsText.videoShotPreviewSizeText(prefs.playerVideoShotPreviewSize),
                        null,
                    ),
                )

            "其他设置" ->
                listOf(
                    SettingEntry(SettingId.PlayerRenderView, "渲染视图", SettingsText.renderViewText(prefs.playerRenderViewType), null),
                    SettingEntry(SettingId.PlayerEngineKind, "播放器内核", SettingsText.playerEngineText(prefs.playerEngineKind), null),
                    SettingEntry(
                        SettingId.PlayerAudioOutputMode,
                        "系统音频输出",
                        AudioOutputMode.fromPrefValue(prefs.playerAudioOutputMode).label,
                        "ExoPlayer 按设备能力直通，不支持时尝试解码。自动模式优先音量均衡；IjkPlayer 仅解码。",
                    ),
                    SettingEntry(
                        SettingId.PlayerCustomShortcuts,
                        "自定义播放快捷键",
                        prefs.playerCustomShortcuts.let { if (it.isEmpty()) "未设置" else "已设置 ${it.size} 个" },
                        "播放时按指定按键执行动作或切换播放设置（再按一次切回上次值）",
                    ),
                    SettingEntry(
                        SettingId.PlayerAudioBalance,
                        "音量均衡",
                        AudioBalanceLevel.fromPrefValue(prefs.playerAudioBalanceLevel).label,
                        null,
                    ),
                    SettingEntry(SettingId.PlayerCdnPreference, "CDN 手动偏好", SettingsText.cdnText(prefs.playerCdnPreference), "手动选择将关闭自动择优"),
                    SettingEntry(SettingId.PlayerCdnAutoEnabled, "CDN 自动择优", if (prefs.playerCdnAutoEnabled) "开" else "关",
                        "优先采用本次运行近 30 分钟的测速推荐，否则使用手动偏好。Exo 点播持续低速时可尝试一次备线"),
                    SettingEntry(SettingId.PlayerCdnSpeedTest, "CDN 线路测速", "开始测速", "用最近点播或热门视频依次测试，最多读取 4 MiB 视频数据，可取消"),
                    SettingEntry(
                        SettingId.LiveHighBitrateEnabled,
                        "提高直播码率",
                        if (prefs.liveHighBitrateEnabled) "开" else "关",
                        "直播异常时可关闭此项",
                    ),
                    SettingEntry(SettingId.PlayerDebugEnabled, "显示视频调试信息", if (prefs.playerDebugEnabled) "开" else "关", "显示亮度与 RGB 直方图、色彩和音轨信息；采样值不代表屏幕实测亮度"),
                    SettingEntry(
                        SettingId.AppDebugOverlayEnabled,
                        "调试模式",
                        if (prefs.appDebugOverlayEnabled) "开" else "关",
                        "在屏幕左下角固定显示帧率、耗时、内存与图片缓存",
                    ),
                    SettingEntry(
                        SettingId.WatchLaterRelayEnabled,
                        "稍后再看接力播放",
                        if (prefs.watchLaterRelayEnabled) "开" else "关",
                        "「稍后再看」新增视频时提示播放，退出接力播放后自动移除该视频",
                    ),
                )

            "弹幕设置" ->
                listOf(
                    SettingEntry(SettingId.DanmakuEnabled, "弹幕开关", if (prefs.danmakuEnabled) "开" else "关", null),
                    SettingEntry(
                        SettingId.DanmakuOpacity,
                        "弹幕不透明度",
                        SettingsText.opacityText(prefs.danmakuOpacity),
                        null,
                    ),
                    SettingEntry(SettingId.DanmakuTextSizeSp, "弹幕字体大小", prefs.danmakuTextSizeSp.toInt().toString(), null),
                    SettingEntry(SettingId.DanmakuFontWeight, "字体粗细", SettingsText.danmakuFontWeightText(prefs.danmakuFontWeight), null),
                    SettingEntry(SettingId.DanmakuStrokeWidthPx, "弹幕文字描边粗细", prefs.danmakuStrokeWidthPx.toString(), null),
                    SettingEntry(SettingId.DanmakuArea, "弹幕占屏比", SettingsText.areaText(prefs.danmakuArea), null),
                    SettingEntry(SettingId.DanmakuLaneDensity, "轨道密度", SettingsText.danmakuLaneDensityText(prefs.danmakuLaneDensity), null),
                    SettingEntry(SettingId.DanmakuSpeed, "弹幕速度", prefs.danmakuSpeed.toString(), null),
                    SettingEntry(SettingId.DanmakuFollowBiliShield, "同步账号弹幕屏蔽设置", if (prefs.danmakuFollowBiliShield) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuShowHighLikeIcon, "显示高赞弹幕图标", if (prefs.danmakuShowHighLikeIcon) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAiShieldEnabled, "智能云屏蔽", if (prefs.danmakuAiShieldEnabled) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAiShieldLevel, "智能云屏蔽等级", SettingsText.aiLevelText(prefs.danmakuAiShieldLevel), null),
                    SettingEntry(SettingId.DanmakuAllowScroll, "允许滚动弹幕", if (prefs.danmakuAllowScroll) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAllowTop, "允许顶部悬停弹幕", if (prefs.danmakuAllowTop) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAllowBottom, "允许底部悬停弹幕", if (prefs.danmakuAllowBottom) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAllowColor, "允许彩色弹幕", if (prefs.danmakuAllowColor) "开" else "关", null),
                    SettingEntry(SettingId.DanmakuAllowSpecial, "允许特殊弹幕", if (prefs.danmakuAllowSpecial) "开" else "关", null),
                )

            "关于应用" ->
                listOf(
                    SettingEntry(
                        SettingId.AppVersion,
                        activity.getString(R.string.app_name),
                        "v${BuildConfig.VERSION_NAME.removePrefix("v")}",
                        "面向大屏的第三方 Android 视频客户端，由 UTwelve 独立维护。",
                    ),
                    SettingEntry(SettingId.ProjectUrl, "项目主页", "UTwelve/NewBiL", "在 GitHub 查看项目和发布记录"),
                    SettingEntry(SettingId.Feedback, "问题反馈", "GitHub Issues", "提交问题或功能建议，请勿公开个人信息"),
                    aboutUpdateEntry(),
                    SettingEntry(
                        SettingId.AutoUpdateCheckEnabled,
                        "自动检查更新",
                        if (prefs.autoUpdateCheckEnabled) "开" else "关",
                        "启动或进入「关于应用」时检查 GitHub 上的新版本",
                    ),
                    SettingEntry(
                        SettingId.UpdateChannel,
                        "更新渠道",
                        SettingsConstants.updateChannels[if (prefs.includePrereleases) 1 else 0],
                        "测试版可能不稳定。切回仅正式版后不会降级，需等待版本号更高的正式版。",
                    ),
                    SettingEntry(
                        SettingId.UpdateDestination,
                        "更新包保存位置",
                        prefs.updateDestination.label,
                        "默认使用应用缓存。选择公共目录后，校验通过的 APK 将保留在该目录，需手动删除。",
                    ),
                    SettingEntry(
                        SettingId.UpdateMirror,
                        "GitHub 更新镜像",
                        if (prefs.autoUpdateMirror) "自动择优" else prefs.updateMirror.ifEmpty { "仅直连" },
                        "默认仅直连。单个镜像只在直连失败后使用。自动择优和手动测速会访问预设及当前自定义镜像，镜像可看到 IP 和下载版本。",
                    ),
                    playerKernelEntry(),
                    SettingEntry(SettingId.ExportLogs, "导出诊断日志", "保存文件", "分享前请检查内容，勿公开完整日志或个人信息"),
                    SettingEntry(SettingId.LogTag, "日志标签", AppLog.PREFIX, "用于 Logcat 过滤"),
                    SettingEntry(SettingId.UsageGuide, "使用说明", "查看", null),
                    SettingEntry(SettingId.Credits, "项目致谢", "查看", null),
                )

            "设备信息" -> deviceEntries(SettingsText.screenText(activity.resources))

            else -> emptyList()
        }
    }

    fun refreshDeviceInfo() {
        if (sections.getOrNull(state.currentSectionIndex) != "设备信息" || deviceInfoJob?.isActive == true) return
        val display = binding.root.display
        val screen = SettingsText.screenText(activity.resources)
        val context = activity.applicationContext
        deviceInfoJob = activity.lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) {
                deviceEntries(
                    screen = screen,
                    ram = runCatching { SettingsText.ramText(context) }.getOrDefault("未知"),
                    modes = queryDeviceDisplay(display),
                    decoders = deviceDecoders,
                    audio = runCatching { queryDeviceAudio(context) }.getOrDefault(DeviceAudio("未知", "未知", "未知")),
                )
            }
            if (sections.getOrNull(state.currentSectionIndex) == "设备信息" && !activity.isFinishing) {
                rightAdapter.submit(entries)
            }
        }
    }

    private fun deviceEntries(
        screen: String,
        ram: String = "检测中…",
        modes: DeviceDisplay? = null,
        decoders: DeviceDecoders? = null,
        audio: DeviceAudio? = null,
    ): List<SettingEntry> {
        val pending = "检测中…"
        val hw = if (Build.VERSION.SDK_INT >= 29) "硬解" else "硬解（推测）"
        return listOf(
            SettingEntry(SettingId.DeviceCpu, "CPU 架构", Build.SUPPORTED_ABIS.firstOrNull() ?: "未知", null),
            SettingEntry(SettingId.DeviceModel, "设备", "${Build.MANUFACTURER} ${Build.MODEL}", null),
            SettingEntry(SettingId.DeviceSystem, "系统", "Android ${Build.VERSION.RELEASE} API${Build.VERSION.SDK_INT}", null),
            SettingEntry(SettingId.DeviceRam, "RAM", ram, null),
            SettingEntry(SettingId.DeviceScreen, "应用 UI", screen, "界面尺寸不代表视频分辨率或面板物理分辨率。"),
            SettingEntry(SettingId.DeviceMode, "当前显示模式", modes?.current ?: pending, null),
            SettingEntry(SettingId.DeviceMaxMode, "系统上报最高模式", modes?.highest ?: pending, "按像素数排序，同分辨率取最高刷新率。"),
            SettingEntry(SettingId.DeviceRefreshRates, "支持刷新率（各模式汇总）", "", modes?.rates ?: pending),
            SettingEntry(SettingId.DeviceHdr, "HDR 显示能力（系统上报）", "", modes?.hdr ?: pending),
            SettingEntry(SettingId.DeviceDecoder, "H.264 $hw", decoders?.h264 ?: pending, "4K 指 3840×2160，4K60 指该尺寸下 60 帧/秒。系统未上报不代表不支持。"),
            SettingEntry(SettingId.DeviceHevc, "HEVC (H.265) $hw", decoders?.hevc ?: pending, null),
            SettingEntry(SettingId.DeviceAv1, "AV1 $hw", decoders?.av1 ?: pending, null),
            SettingEntry(SettingId.DeviceDolbyVision, "Dolby Vision $hw", decoders?.dolbyVision ?: pending, "解码器能力不等同于显示能力，也不保证实际播放流畅。"),
            SettingEntry(SettingId.DeviceAudioDecoders, "系统音频解码器", decoders?.audioText ?: pending, "检查 AC-3、E-AC-3、E-AC-3 JOC，含软件解码。检测到 JOC 不代表已输出全景声。"),
            SettingEntry(SettingId.DeviceAudioDirect, "系统直接播放能力", audio?.direct ?: pending, "按 48 kHz、5.1 声道查询，不代表正在透传。"),
            SettingEntry(SettingId.DeviceAudioRoute, "媒体输出路径（系统预选，非播放实测）", "", audio?.route ?: pending),
            SettingEntry(SettingId.DeviceAudioOutputs, "可用输出设备及上报的杜比格式", "", audio?.outputs ?: pending),
        )
    }

    private fun playerKernelEntry(): SettingEntry {
        return when (IjkPlayerPlugin.status(activity)) {
            IjkPlayerPlugin.InstallStatus.Unsupported ->
                SettingEntry(SettingId.PlayerKernelCheck, "播放器内核", "ExoPlayer", "当前设备不支持 IjkPlayer")

            IjkPlayerPlugin.InstallStatus.Installed ->
                SettingEntry(SettingId.PlayerKernelCheck, "播放器内核", "ExoPlayer / IjkPlayer", "可在「其他设置」中切换内核")
        }
    }

    private fun gaiaVgateStatusText(): String {
        val now = System.currentTimeMillis()
        val tokenCookie = BiliClient.cookies.getCookie("x-bili-gaia-vtoken")
        val tokenOk = tokenCookie != null && tokenCookie.expiresAt > now
        val voucherOk = !BiliClient.prefs.gaiaVgateVVoucher.isNullOrBlank()
        return when {
            tokenOk -> "已通过"
            voucherOk -> "待验证"
            else -> "无"
        }
    }

    private fun loginStatusText(): String {
        if (BiliClient.accounts.isGuest) return "游客（未登录）"
        val count = BiliClient.accounts.accounts().size
        return when {
            count > 1 -> "已登录 ${count} 个帐号"
            BiliClient.cookies.hasSessData() -> "已登录"
            else -> "未登录"
        }
    }

    private fun cacheSizeText(): String {
        val size = state.cacheSizeBytes ?: return "-"
        return SettingsText.formatBytes(size)
    }

    private fun aboutUpdateEntry(): SettingEntry {
        val currentVersion = BuildConfig.VERSION_NAME
        val title = "检查更新"
        val defaultDesc = "检查新版本并下载安装"
        return when (val checkState = state.testUpdateCheckState) {
            TestUpdateCheckState.Idle -> SettingEntry(SettingId.CheckUpdate, title, "立即检查", defaultDesc)
            TestUpdateCheckState.Checking -> SettingEntry(SettingId.CheckUpdate, title, "检查中…", "正在获取更新日志…")
            TestUpdateCheckState.NoRelease ->
                SettingEntry(SettingId.CheckUpdate, title, "暂无适用版本", "当前渠道尚无可下载的 NewBiL 版本")

            is TestUpdateCheckState.Latest ->
                SettingEntry(
                    SettingId.CheckUpdate,
                    title,
                    "暂无更新",
                    "当前版本：$currentVersion / 渠道最新：${checkState.latestVersion}",
                )

            is TestUpdateCheckState.UpdateAvailable ->
                SettingEntry(SettingId.CheckUpdate, title, "新版本 ${checkState.latestVersion}", "当前版本：$currentVersion，选择查看更新内容")

            is TestUpdateCheckState.Error -> {
                val msg = checkState.message.trim().take(80)
                val desc = if (msg.isBlank()) "请重试" else "$msg，请重试"
                SettingEntry(SettingId.CheckUpdate, title, "检查失败", desc)
            }
        }
    }

    private fun focusRightById(id: SettingId): Boolean {
        val pos = rightAdapter.indexOfId(id)
        if (pos == RecyclerView.NO_POSITION) return false
        return focusRightAt(pos, id)
    }

    private fun focusRightAt(position: Int, expectedId: SettingId): Boolean {
        if (position < 0 || position >= rightAdapter.itemCount) return false
        return focusRecyclerItemAt(
            recyclerView = binding.recyclerRight,
            position = position,
            onFocused = {
                if (rightAdapter.idAt(position) == expectedId) {
                    state.rememberFocusedRightId(expectedId)
                    state.pendingRestoreRightId = null
                }
            },
        )
    }

    private fun focusLeftAt(position: Int): Boolean {
        if (position < 0 || position >= leftAdapter.itemCount) return false
        return focusRecyclerItemAt(
            recyclerView = binding.recyclerLeft,
            position = position,
            onFocused = {},
        )
    }

    private fun focusRecyclerItemAt(
        recyclerView: RecyclerView,
        position: Int,
        onFocused: () -> Unit,
    ): Boolean {
        val token = ++state.focusRequestToken
        return recyclerView.requestFocusAdapterPositionReliable(
            position = position,
            smoothScroll = false,
            isAlive = {
                token == state.focusRequestToken &&
                    !activity.isFinishing &&
                    !activity.isDestroyed
            },
            onFocused = onFocused,
        )
    }
}

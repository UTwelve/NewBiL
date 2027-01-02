@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import blbl.cat3399.core.ui.popup.AppPopup
import blbl.cat3399.core.ui.popup.PopupAction
import blbl.cat3399.core.ui.popup.PopupActionRole
import blbl.cat3399.feature.player.engine.BlblPlayerEngine
import blbl.cat3399.feature.player.engine.DashMpdGenerator
import blbl.cat3399.feature.player.engine.ExoPlayerEngine
import blbl.cat3399.feature.player.engine.IjkPlayerEngine
import com.google.android.material.color.MaterialColors
import tv.danmaku.ijk.media.player.IjkMediaPlayer
import java.util.Locale

internal class PlayerDebugMetrics {
    var lastQualityFailure: String? = null
    var cdnHost: String? = null
    var videoTransferHost: String? = null
    var audioTransferHost: String? = null
    var videoDecoderName: String? = null
    var videoInputWidth: Int? = null
    var videoInputHeight: Int? = null
    var videoInputFps: Float? = null
    var droppedFramesTotal: Long = 0L
    var rebufferCount: Int = 0
    var lastPlaybackState: Int = Player.STATE_IDLE
    var renderFps: Float? = null
    var renderFpsLastAtMs: Long? = null
    var renderedFramesLastCount: Int? = null
    var renderedFramesLastAtMs: Long? = null

    fun resetFrameSamples() {
        renderFps = null
        renderFpsLastAtMs = null
        renderedFramesLastCount = null
        renderedFramesLastAtMs = null
    }

    fun reset() {
        lastQualityFailure = null
        cdnHost = null
        videoTransferHost = null
        audioTransferHost = null
        videoDecoderName = null
        videoInputWidth = null
        videoInputHeight = null
        videoInputFps = null
        droppedFramesTotal = 0L
        rebufferCount = 0
        lastPlaybackState = Player.STATE_IDLE
        resetFrameSamples()
    }
}

internal fun PlayerActivity.updateDebugOverlay() {
    debugJob?.cancel()
    debug.resetFrameSamples()
    debugJob = binding.startPlaybackDebug(this, player, session.debugEnabled) { engine ->
        if (engine is ExoPlayerEngine) updateDebugVideoStatsFromCounters(engine.exoPlayer)
        buildDebugText(engine, detailed = false)
    }
}

internal fun PlayerActivity.showPlaybackDebugDetails() {
    if (!session.debugEnabled) return
    val engine = player ?: return
    // Take a snapshot on demand: live updates must not move the scroll position or sample twice.
    val snapshot = buildDebugText(engine, detailed = true)
    AppPopup.custom(
        context = this,
        title = "调试详情 · 当前快照",
        actions = listOf(PopupAction(PopupActionRole.POSITIVE, "关闭")),
        autoFocus = false,
    ) { context ->
        ScrollView(context).apply {
            isFocusable = true
            addView(TextView(context).apply {
                setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
                textSize = 14f
                setLineSpacing(0f, 1.15f)
                text = snapshot
            })
            post { requestFocus() }
        }
    }
}

private fun PlayerActivity.buildDebugText(engine: BlblPlayerEngine, detailed: Boolean): CharSequence {
    val exo = (engine as? ExoPlayerEngine)?.exoPlayer
    val ijk = engine as? IjkPlayerEngine
    val snap = ijk?.debugSnapshot()
    val format = exo?.videoFormat ?: exo?.let(::singleSelectedVideoFormat)
    val videoSize = exo?.videoSize
    val width = snap?.videoWidth ?: videoSize?.width?.takeIf { it > 0 } ?: debug.videoInputWidth ?: format?.width
    val height = snap?.videoHeight ?: videoSize?.height?.takeIf { it > 0 } ?: debug.videoInputHeight ?: format?.height
    val rate = if (snap != null) {
        debugFrameRate(snap.fpsOutput, snap.fpsDecode, "解码")
    } else {
        debugFrameRate(debug.renderFps, debug.videoInputFps ?: format?.frameRate, "片源")
    }
    val quality = DebugQuality(
        target = session.targetQn.takeIf { it > 0 } ?: session.preferredQn,
        actual = DashMpdGenerator.parseVideoRepresentationId(exo?.videoFormat?.id)?.first ?: session.actualQn,
    )
    val codec = debugVideoCodec(ijk?.videoDebugCodec() ?: format?.sampleMimeType)
    val preferred = session.preferCodec.ifBlank { "未知" }
    val kernel = if (ijk != null) "Ijk" else "Exo"
    val host = debug.videoTransferHost?.trim()?.takeIf { it.isNotBlank() } ?: debug.cdnHost?.trim()?.takeIf { it.isNotBlank() }
    val audio = session.actualAudioId.takeIf { it > 0 }?.let(::audioLabel) ?: "未知"
    val text = SpannableStringBuilder()
    fun row(label: String, value: String, warning: Boolean = false) {
        if (text.isNotEmpty()) text.append('\n')
        val start = text.length
        text.append(label)
        text.setSpan(StyleSpan(Typeface.BOLD), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (warning) text.setSpan(ForegroundColorSpan(0xffffbc70.toInt()), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (value.isNotBlank()) text.append('　').append(value)
    }
    row(quality.heading(debugSize(width, height), rate, compact = !detailed), "", warning = quality.differs)
    if (detailed) {
        debug.lastQualityFailure?.let { row("最近切换失败", it, warning = true) }
        if (engine is ExoPlayerEngine) {
            row("播放方式", engine.vodSourceLabel)
            val params = engine.exoPlayer.trackSelectionParameters
            val viewport = when {
                params.isViewportSizeLimitedByPhysicalDisplaySize -> "跟随系统"
                params.viewportWidth == Int.MAX_VALUE && params.viewportHeight == Int.MAX_VALUE -> "不按屏幕尺寸过滤"
                else -> debugSize(params.viewportWidth, params.viewportHeight)
            }
            row("选轨视口", viewport)
            if (engine.isSeamlessQualitySource && quality.target > 0) {
                val support = engine.qualitySupport(quality.target)
                val detail = if (quality.target in lastAvailableQns) support.report() else "片源未提供"
                row("目标轨道", "${qnLabel(quality.target)} · $detail", warning = support.unsupported)
            }
            row("缓冲策略", engine.compactBufferBytes?.let { "低内存 · 目标 ${it / 1048576} MiB · 不保留回看缓冲" } ?: "标准")
        }
    }
    row("视频", "$kernel · 实际编码 $codec · 偏好编码 $preferred")
    if (!detailed) {
        format?.colorInfo?.let { row("色彩", colorLabel(it.colorSpace, it.colorTransfer, it.colorRange, it.lumaBitdepth)) }
        row("显示", "界面 ${debugSize(binding.root.width, binding.root.height)} · 系统当前 ${currentDisplayMode()}")
        val info = playbackAudioDebug(engine)
        row("音频", "选流 $audio · ${info.input}")
        row("输出", if (ijk == null) "最近配置 ${info.output}" else info.output)
        val buffered = when {
            snap?.nativeStatsAvailable == true -> snap.bufferedPositionMs - snap.positionMs
            exo != null && !exo.currentTimeline.isEmpty -> exo.totalBufferedDuration
            else -> null
        }
        val buffer = buffered?.takeIf { it >= 0 }?.let { String.format(Locale.US, "%.1f s", it / 1000.0) } ?: "未知"
        val shortHost = if (host != null && host.length > 32) host.take(31) + "…" else host ?: "未知"
        row("网络", "缓冲 $buffer · CDN $shortHost")
        if (binding.debugOverlay.isLaidOut && !binding.videoHistogram.canSample) {
            row("图表", "空间不足，已折叠")
        }
        return text
    }

    val decoder = if (snap == null) debug.videoDecoderName else when (snap.videoDecoder) {
        IjkMediaPlayer.FFP_PROPV_DECODER_MEDIACODEC -> "MediaCodec"
        IjkMediaPlayer.FFP_PROPV_DECODER_AVCODEC -> "avcodec"
        else -> null
    }
    val bitrate = snap?.bitRate ?: format?.let { f ->
        (f.averageBitrate.takeIf { it > 0 } ?: f.bitrate.takeIf { it > 0 } ?: f.peakBitrate).toLong()
    }
    val br = bitrate?.takeIf { it > 0 }?.let { if (it < 1000) "$it bps" else "${it / 1000} kbps" } ?: "未知"
    row("解码", "${decoder ?: "未知"} · 码率 $br")
    row("显示", "系统当前 ${currentDisplayMode()}")
    row("图表", binding.videoHistogram.samplingSummary)
    text.append('\n').append(binding.playbackDisplayDetails(this, engine, audio))
    if (engine is ExoPlayerEngine && engine.audioMeterRoute == MeterRoute.PASSTHROUGH) {
        text.append("\n系统直通不代表接收端已渲染 Atmos。")
    }
    row("网络", "视频 CDN ${host ?: "未知"}")
    debug.audioTransferHost?.takeIf { it.isNotBlank() && it != host }?.let { row("音频", "CDN $it") }
    if (snap != null) {
        val network = if (snap.nativeStatsAvailable) {
            val mbps = String.format(Locale.US, "%.2f", snap.tcpSpeed * 8.0 / 1_000_000.0)
            "TCP $mbps Mbps · 视频 ${snap.videoCachedDurationMs} ms · 音频 ${snap.audioCachedDurationMs} ms"
        } else "未采样"
        row("缓存", network)
    } else {
        row("统计", "丢帧 ${debug.droppedFramesTotal} · 再缓冲 ${debug.rebufferCount}")
    }
    val state = when (engine.playbackState) {
        Player.STATE_IDLE -> "IDLE"
        Player.STATE_BUFFERING -> "BUFFERING"
        Player.STATE_READY -> "READY"
        Player.STATE_ENDED -> "ENDED"
        else -> "未知"
    }
    row("播放", "$state · playing=${engine.isPlaying} · pwr=${engine.playWhenReady} · ${engine.playbackSpeed}×")
    fun time(ms: Long) = if (ms >= 0) "$ms ms" else "未知"
    val duration = (snap?.durationMs ?: engine.duration).takeIf { it > 0 }?.let(::time) ?: "未知"
    row("进度", "${time(snap?.positionMs ?: engine.currentPosition)} / $duration · 缓冲至 ${time(snap?.bufferedPositionMs ?: engine.bufferedPosition)}")
    val dm = runCatching { binding.danmakuView.getDebugStats() }.getOrNull()
    if (dm == null) {
        row("弹幕", "未采样")
    } else {
        val invalidation = if (dm.invalidateFull) "full" else "${dm.invalidateTopPx}-${dm.invalidateBottomPx}"
        val status = if (dm.configEnabled) String.format(Locale.US, "%.1f fps", dm.drawFps) else "已关闭"
        row("弹幕", "$status · act=${dm.lastFrameActive} pend=${dm.lastFramePending} hit=${dm.lastFrameCachedDrawn} fb=${dm.lastFrameFallbackDrawn} q=${dm.queueDepth} inv=$invalidation")
        val pool = String.format(Locale.US, "%.1f/%.1f MB", dm.poolBytes / 1048576.0, dm.poolMaxBytes / 1048576.0)
        row("位图", "cache=${dm.cacheItems} rendering=${dm.renderingItems} pool=${dm.poolItems} ($pool)\nnew=${dm.bitmapCreated} reuse=${dm.bitmapReused} put=${dm.bitmapPutToPool} rec=${dm.bitmapRecycled}")
        val timings = String.format(Locale.US, "更新 %.2f/%.2f ms · 绘制 %.2f/%.2f ms", dm.updateAvgMs, dm.updateMaxMs, dm.drawAvgMs, dm.drawMaxMs)
        row("耗时", "$timings · req=${dm.lastFrameRequestsActive}+${dm.lastFrameRequestsPrefetch}")
    }
    return text
}

private fun PlayerActivity.currentDisplayMode(): String {
    val display = binding.root.display ?: return "未知"
    var size = "未知"
    var refreshRate = display.refreshRate
    if (Build.VERSION.SDK_INT >= 23) {
        val mode = display.mode
        size = debugSize(mode.physicalWidth, mode.physicalHeight)
        refreshRate = mode.refreshRate.takeIf { it > 0f } ?: refreshRate
    }
    val hz = refreshRate.takeIf { it.isFinite() && it > 0f }
        ?.let { String.format(Locale.US, "%.2f", it).trimEnd('0').trimEnd('.') + " Hz" }
    return if (hz == null) size else "$size @ $hz"
}

private fun PlayerActivity.updateDebugVideoStatsFromCounters(exo: ExoPlayer) {
    val nowMs = SystemClock.elapsedRealtime()
    val counters = exo.videoDecoderCounters ?: return debug.resetFrameSamples()
    counters.ensureUpdated()
    debug.droppedFramesTotal = maxOf(debug.droppedFramesTotal, counters.droppedBufferCount.toLong())
    val count = counters.renderedOutputBufferCount
    val lastCount = debug.renderedFramesLastCount
    val lastAt = debug.renderedFramesLastAtMs
    debug.renderedFramesLastCount = count
    debug.renderedFramesLastAtMs = nowMs
    // No baseline is different from a measured interval with no frames (including pause).
    debug.renderFps = if (lastCount != null && count >= lastCount && lastAt != null && nowMs - lastAt in 1L..2500L) {
        (count - lastCount) * 1000f / (nowMs - lastAt)
    } else null
}

private fun singleSelectedVideoFormat(exo: ExoPlayer): Format? {
    // Adaptive selections can mark several tracks selected. Don't report the first as actual.
    var selected: Format? = null
    for (group in exo.currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_VIDEO || !group.isSelected) continue
        for (i in 0 until group.length) {
            if (!group.isTrackSelected(i)) continue
            if (selected != null) return null
            selected = group.getTrackFormat(i)
        }
    }
    return selected
}

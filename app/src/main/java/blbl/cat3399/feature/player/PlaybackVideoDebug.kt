@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import android.os.Build
import android.text.TextUtils
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import blbl.cat3399.core.ui.popup.PopupHost
import blbl.cat3399.databinding.ActivityPlayerBinding
import blbl.cat3399.feature.player.engine.BlblPlayerEngine
import blbl.cat3399.feature.player.engine.ExoPlayerEngine
import blbl.cat3399.feature.player.engine.IjkPlayerEngine
import blbl.cat3399.feature.settings.DeviceMode
import blbl.cat3399.feature.settings.querySizeNote
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Android HDR_STATIC_INFO is a little-endian CTA-861.3 Type 1 descriptor, not panel telemetry.
internal fun hdrLightLevels(info: ByteArray?): String? {
    if (info == null || info.size != 25 || info[0].toInt() != 0) return null
    fun level(offset: Int) = (info[offset].toInt() and 255) or ((info[offset + 1].toInt() and 255) shl 8)
    val cll = level(21)
    val fall = level(23)
    if (cll == 0 && fall == 0) return null
    return "片源 MaxCLL/MaxFALL ${cll.takeIf { it > 0 } ?: "-"}/${fall.takeIf { it > 0 } ?: "-"} nit"
}

internal fun colorLabel(space: Int, transfer: Int, range: Int, depth: Int): String {
    val gamut = when (space) {
        C.COLOR_SPACE_BT601 -> "BT.601"
        C.COLOR_SPACE_BT709 -> "BT.709"
        C.COLOR_SPACE_BT2020 -> "BT.2020"
        else -> "色域未知"
    }
    val gamma = when (transfer) {
        C.COLOR_TRANSFER_ST2084 -> "HDR/PQ"
        C.COLOR_TRANSFER_HLG -> "HDR/HLG"
        C.COLOR_TRANSFER_SDR -> "SDR"
        C.COLOR_TRANSFER_SRGB -> "sRGB"
        C.COLOR_TRANSFER_LINEAR -> "Linear"
        C.COLOR_TRANSFER_GAMMA_2_2 -> "Gamma 2.2"
        else -> "传递未知"
    }
    val levels = when (range) {
        C.COLOR_RANGE_FULL -> "全范围"
        C.COLOR_RANGE_LIMITED -> "有限范围"
        else -> "范围未知"
    }
    return "$gamut $gamma $levels" + if (depth > 0) " ${depth}bit" else ""
}

private fun videoLabel(engine: BlblPlayerEngine): String {
    if (engine is IjkPlayerEngine) return "Ijk · ${engine.videoDebugLabel() ?: "编码未知"} · 色域/HDR 未上报"
    val format = (engine as? ExoPlayerEngine)?.exoPlayer?.videoFormat ?: return "Exo · 等待视频轨道"
    val codec = format.sampleMimeType?.removePrefix("video/") ?: "未知"
    val color = format.colorInfo ?: return "Exo · $codec · 色域/HDR 未上报"
    val label = colorLabel(color.colorSpace, color.colorTransfer, color.colorRange, color.lumaBitdepth)
    return "Exo · $codec · $label" + (hdrLightLevels(color.hdrStaticInfo)?.let { "\n$it" } ?: "")
}

private fun ActivityPlayerBinding.videoLayer(engine: BlblPlayerEngine): View? =
    if (engine is IjkPlayerEngine) ijkContainer.getChildAt(0) else playerView.videoSurfaceView

internal fun ActivityPlayerBinding.playbackDisplayDetails(
    activity: ComponentActivity,
    engine: BlblPlayerEngine,
    audioSelection: String? = null,
): String {
    val view = when (videoLayer(engine)) {
        is SurfaceView -> "SurfaceView"
        is TextureView -> "TextureView"
        else -> "视图未知"
    }
    val brightness = activity.window.attributes.screenBrightness
    val setting = if (brightness in 0f..1f) "${(brightness * 100).roundToInt()}%" else "跟随系统"
    val display = root.display
    val maxMode = if (Build.VERSION.SDK_INT >= 23) runCatching {
        display?.supportedModes?.maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight }
            ?.let { DeviceMode(it.physicalWidth, it.physicalHeight, it.refreshRate) }
    }.getOrNull() else null
    return buildString {
        append(view).append(" · 界面 ").append(debugSize(root.width, root.height))
        append(" · 系统上报最高 ").append(debugSize(maxMode?.width, maxMode?.height)).append(" · 窗口亮度 ").append(setting)
        // Probe only on a user-requested VOD snapshot, not in the live per-second overlay.
        if (audioSelection != null) {
            append('\n').append(querySizeNote(activity, display, listOfNotNull(maxMode)))
            append("\n图表  ").append(videoHistogram.samplingSummary)
        }
        append('\n').append(videoLabel(engine))
        append('\n')
        if (audioSelection != null) append("音质选流 ").append(audioSelection).append(" · ")
        append(playbackAudioDebug(engine).details)
        if (audioSelection != null && engine is ExoPlayerEngine && engine.audioMeterRoute == MeterRoute.PASSTHROUGH) {
            append("\n直通表示系统接收压缩音频，不代表接收端已渲染 Atmos。")
        }
    }
}

// Both player activities own and cancel the returned job. Do not arm the audio processor
// when the graph was collapsed, even if the text overlay is still updating.
internal fun ActivityPlayerBinding.startPlaybackDebug(
    activity: ComponentActivity,
    engine: BlblPlayerEngine?,
    enabled: Boolean,
    render: (BlblPlayerEngine) -> CharSequence,
): Job? {
    val exo = engine as? ExoPlayerEngine
    fun stopSampling() {
        exo?.stopPcmPeak()
        videoHistogram.reset()
    }
    stopSampling()
    val show = enabled && engine != null
    debugOverlay.visibility = if (show) View.VISIBLE else View.GONE
    danmakuView.setDebugEnabled(show)
    if (!enabled || engine == null) {
        tvDebug.text = null
        return null
    }
    return activity.lifecycleScope.launch {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var sampling = false
            try {
                while (isActive) {
                    val visible = root.hasWindowFocus() && PopupHost.peek(activity)?.hasModalView() != true
                    if (visible) {
                        val text = render(engine)
                        if (!TextUtils.equals(tvDebug.text, text)) tvDebug.text = text
                    }
                    if (visible && videoHistogram.canSample && engine.playbackState == Player.STATE_READY) {
                        val route = exo?.audioMeterRoute ?: MeterRoute.IJK
                        val peak = if (engine.isPlaying && route.unavailable == null) exo?.pollPcmPeak() else {
                            exo?.stopPcmPeak()
                            null
                        }
                        videoHistogram.setAudioPeak(route, engine.isPlaying, peak)
                        videoHistogram.sample(videoLayer(engine))
                        sampling = true
                    } else if (sampling) {
                        stopSampling()
                        sampling = false
                    }
                    delay(1_000)
                }
            } finally {
                stopSampling()
            }
        }
    }
}

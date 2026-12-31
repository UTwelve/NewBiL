package blbl.cat3399.feature.settings

import android.content.Context
import android.os.Build
import android.view.Display
import androidx.core.view.DisplayCompat
import java.util.Locale

internal data class DeviceMode(val width: Int, val height: Int, val hz: Float) {
    fun text(): String {
        val size = if (width > 0 && height > 0) "${width}×${height}" else "分辨率未知"
        return "$size · ${rateText(hz)?.let { "$it Hz" } ?: "刷新率未知"}"
    }
}

private fun rateText(hz: Float): String? = hz.takeIf { it.isFinite() && it > 0f }?.let {
    String.format(Locale.US, "%.3f", it).trimEnd('0').trimEnd('.')
}

internal fun highestMode(modes: List<DeviceMode>): DeviceMode? = modes
    .filter { it.width > 0 && it.height > 0 }
    .maxWithOrNull(compareBy<DeviceMode> { it.width.toLong() * it.height }.thenBy { if (it.hz.isFinite()) it.hz else 0f })

internal fun refreshRatesText(rates: List<Float>): String {
    val values = rates.sorted().mapNotNull(::rateText).distinct()
    return if (values.isEmpty()) "未知" else values.joinToString(" / ", postfix = " Hz")
}

internal fun hdrText(types: IntArray?): String {
    if (types == null) return "未知"
    val names = mapOf(
        Display.HdrCapabilities.HDR_TYPE_HDR10 to "HDR10",
        Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS to "HDR10+",
        Display.HdrCapabilities.HDR_TYPE_HLG to "HLG",
        Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION to "Dolby Vision (DV)",
    )
    val reported = types.distinct().map { names[it] ?: "HDR #$it" }
    val missing = names.filterKeys { it !in types }.values
    return buildList {
        if (reported.isNotEmpty()) add("已上报：${reported.joinToString(" / ")}")
        if (missing.isNotEmpty()) add("未上报：${missing.joinToString(" / ")}")
    }.joinToString("\n")
}

internal data class DeviceDisplay(val current: String, val highest: String, val rates: String, val hdr: String, val sizeNote: String)

// DisplayCompat can correct an underreported Android TV mode. It cannot observe the
// final composition or HDMI signal, and must never replace the raw Android readings.
internal fun displaySizeNote(nativeModes: List<DeviceMode>, compatWidth: Int?, compatHeight: Int?): String {
    val raw = highestMode(nativeModes)
    val estimate = if (compatWidth != null && compatHeight != null && compatWidth > 0 && compatHeight > 0 &&
        (raw == null || compatWidth.toLong() * compatHeight > raw.width.toLong() * raw.height)) {
        "兼容检测：${compatWidth}×${compatHeight}（估计）。"
    } else ""
    return estimate + "系统模式不代表面板规格或最终输出。"
}

internal fun querySizeNote(context: Context, display: Display?, nativeModes: List<DeviceMode>): String {
    val mode = display?.let { runCatching { DisplayCompat.getMode(context, it) }.getOrNull() }
    return displaySizeNote(nativeModes, mode?.physicalWidth, mode?.physicalHeight)
}

@Suppress("DEPRECATION")
internal fun queryDeviceDisplay(context: Context, display: Display?): DeviceDisplay {
    val current = if (Build.VERSION.SDK_INT >= 23) runCatching {
        display?.mode?.let { DeviceMode(it.physicalWidth, it.physicalHeight, it.refreshRate) }
    }.getOrNull() else null
    val modes = if (Build.VERSION.SDK_INT >= 23) runCatching {
        display?.supportedModes?.map { DeviceMode(it.physicalWidth, it.physicalHeight, it.refreshRate) }
    }.getOrNull() else null
    val rates = modes.orEmpty().map { it.hz }.ifEmpty {
        runCatching { display?.supportedRefreshRates?.toList() }.getOrNull().orEmpty()
    }
    // Android 5 exposes a refresh rate, but no mode dimensions. UI pixels are not a substitute.
    val active = current ?: runCatching { display?.refreshRate?.let { DeviceMode(0, 0, it) } }.getOrNull()
    val hdr = if (Build.VERSION.SDK_INT >= 24) runCatching {
        display?.hdrCapabilities?.supportedHdrTypes
    }.getOrNull() else null
    return DeviceDisplay(
        current = active?.text() ?: "未知",
        highest = highestMode(modes.orEmpty())?.text() ?: "未知",
        rates = refreshRatesText(rates),
        hdr = hdrText(hdr),
        sizeNote = querySizeNote(context, display, modes.orEmpty()),
    )
}

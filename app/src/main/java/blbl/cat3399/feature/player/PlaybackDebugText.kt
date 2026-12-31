package blbl.cat3399.feature.player

import java.util.Locale

internal fun debugSize(width: Int?, height: Int?): String =
    if (width != null && height != null && width > 0 && height > 0) "$width×$height" else "未知"

internal fun debugVideoCodec(codec: String?): String = when (codec?.lowercase()?.removePrefix("video/")) {
    "h264", "avc", "avc1" -> "AVC"
    "h265", "hevc", "hev1", "hvc1" -> "HEVC"
    "av1", "av01", "av01.0" -> "AV1"
    "dolby-vision" -> "Dolby Vision"
    else -> codec?.removePrefix("video/")?.takeIf { it.isNotBlank() } ?: "未知"
}

internal fun debugFrameRate(measured: Float?, fallback: Float?, fallbackSource: String): String {
    val fps = measured?.takeIf { it.isFinite() && it >= 0f }
    val value = fps ?: fallback?.takeIf { it.isFinite() && it > 0f } ?: return "帧率未采样"
    val rate = String.format(Locale.US, "%.1f", value).removeSuffix(".0")
    return if (fps != null) "$rate fps" else "$fallbackSource $rate fps"
}

internal data class DebugQuality(val target: Int, val actual: Int) {
    val differs: Boolean get() = target > 0 && actual > 0 && target != actual

    private fun name(qn: Int, compact: Boolean): String {
        if (qn <= 0) return "未知"
        val label = qnLabel(qn)
        // HDR Vivid and HDR are different quality tiers, even in the compact display.
        return if (compact && qn != 129) label.substringBefore(' ') else label
    }

    fun heading(size: String, frameRate: String, compact: Boolean = true): String = buildString {
        if (differs) append("! ")
        append("目标 ").append(name(target, compact)).append(" → 选流 ").append(name(actual, compact))
        append("  ·  ").append(size).append("  ").append(frameRate)
    }
}

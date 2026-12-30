package blbl.cat3399.feature.settings

import android.media.MediaCodecList
import android.os.Build

internal data class VideoDecoder(val mime: String, val uhd: Boolean?, val uhd60: Boolean?)

internal class DeviceDecoders(
    private val hardware: List<VideoDecoder>?,
    audio: Set<String>?,
) {
    val h264 = videoText("video/avc")
    val hevc = videoText("video/hevc")
    val av1 = videoText("video/av01", "video/av1")
    val dolbyVision = videoText("video/dolby-vision")
    val audioText = audio?.let { dolbyFormats("audio/ac3" in it, "audio/eac3" in it, "audio/eac3-joc" in it) } ?: "未知"

    private fun videoText(vararg types: String): String {
        val decoders = hardware?.filter { it.mime in types } ?: return "未知"
        if (decoders.isEmpty()) return "未检测到硬解"
        fun result(check: (VideoDecoder) -> Boolean?): String = when {
            decoders.any { check(it) == true } -> "支持"
            decoders.any { check(it) == null } -> "未知"
            else -> "未上报"
        }
        return "4K ${result { it.uhd }} · 4K60 ${result { it.uhd60 }}"
    }

    fun summary(): String {
        val source = if (Build.VERSION.SDK_INT >= 29) "系统上报" else "按名称推测"
        return "$source：H264 $h264 / HEVC $hevc / AV1 $av1 / DV $dolbyVision"
    }
}

internal fun dolbyFormats(ac3: Boolean, eac3: Boolean, joc: Boolean): String =
    buildList {
        if (ac3) add("AC-3")
        if (eac3) add("E-AC-3")
        if (joc) add("E-AC-3 JOC")
    }.joinToString(" / ").ifEmpty { "未检测到" }

// Before API 29 Android exposes no hardware flag. The UI labels this as an estimate.
internal fun likelyHardwareDecoder(codecName: String): Boolean {
    val name = codecName.lowercase()
    return (name.startsWith("omx.") || name.startsWith("c2.")) &&
        !name.startsWith("omx.google.") && !name.startsWith("c2.android.") && !name.startsWith("c2.google.") &&
        !name.contains(".sw.") && !name.contains("swvdec") && !name.contains("software") && !name.contains("ffmpeg")
}

internal fun queryDeviceDecoders(): DeviceDecoders {
    // Exclude secure-only and tunneled-only codecs from ordinary playback capabilities.
    val codecs = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }.getOrNull()
        ?: return DeviceDecoders(null, null)
    val hardware = mutableListOf<VideoDecoder>()
    val audio = mutableSetOf<String>()
    for (codec in codecs) {
        if (runCatching { codec.isEncoder }.getOrNull() != false) continue
        for (type in runCatching { codec.supportedTypes }.getOrNull() ?: continue) {
            val mime = type.lowercase()
            when (mime) {
                "audio/ac3", "audio/eac3", "audio/eac3-joc" -> audio.add(mime)
                "video/avc", "video/hevc", "video/av01", "video/av1", "video/dolby-vision" -> {
                    val accelerated = runCatching {
                        if (Build.VERSION.SDK_INT >= 29) codec.isHardwareAccelerated else likelyHardwareDecoder(codec.name)
                    }.getOrNull()
                    if (accelerated != true) continue
                    val caps = runCatching { codec.getCapabilitiesForType(type).videoCapabilities }.getOrNull()
                    val size = runCatching { caps?.isSizeSupported(3840, 2160) }.getOrNull()
                    val rate = runCatching { caps?.areSizeAndRateSupported(3840, 2160, 60.0) }.getOrNull()
                    hardware.add(VideoDecoder(mime, if (rate == true) true else size, rate))
                }
            }
        }
    }
    return DeviceDecoders(hardware, audio)
}

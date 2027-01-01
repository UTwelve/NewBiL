@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import androidx.media3.common.C
import blbl.cat3399.feature.player.engine.DashMpdGenerator
import blbl.cat3399.feature.player.engine.ExoPlayerEngine

internal fun videoSupportLabel(support: Int): String = when (support) {
    C.FORMAT_HANDLED -> "支持"
    C.FORMAT_EXCEEDS_CAPABILITIES -> "超出设备上报能力"
    C.FORMAT_UNSUPPORTED_DRM -> "不支持该内容保护格式"
    C.FORMAT_UNSUPPORTED_SUBTYPE -> "不支持该编码规格"
    C.FORMAT_UNSUPPORTED_TYPE -> "不支持该媒体类型"
    else -> "未确认"
}

internal data class VideoTrackSupport(val codec: Int, val support: Int, val selected: Boolean) {
    val handled: Boolean get() = support == C.FORMAT_HANDLED

    fun label(): String {
        val name = when (codec) { 7 -> "AVC"; 12 -> "HEVC"; 13 -> "AV1"; else -> "编码 $codec" }
        val selection = if (!handled) "" else if (selected) " · 已入选" else " · 未入选"
        return "$name ${videoSupportLabel(support)}$selection"
    }
}

internal class LegacyQualityFallback(val qn: Int, private val tracks: List<VideoTrackSupport>) {
    // Missing SegmentBase is not a negative decoder verdict. Never force an over-limit track.
    val unsupported: Boolean get() = tracks.isNotEmpty() && tracks.none { it.handled }
    val inActiveSelection: Boolean get() = tracks.any { it.handled && it.selected }

    fun accepts(quality: Int, codecid: Int): Boolean =
        quality == qn && (tracks.isEmpty() || tracks.any { it.codec == codecid && it.handled })

    fun rejection(sourceHasQuality: Boolean): String? = when {
        !sourceHasQuality -> "当前片源未提供该画质"
        !unsupported -> null
        tracks.any { it.support == C.FORMAT_EXCEEDS_CAPABILITIES } -> "超出设备上报的解码能力，已保留当前画质"
        else -> "当前内核不支持该画质，请尝试其他编码或内核"
    }

    fun report(): String = tracks.map { it.label() }.distinct().joinToString(" / ").ifEmpty { "无匹配的无缝轨道" }
}

internal fun ExoPlayerEngine.qualitySupport(qn: Int): LegacyQualityFallback {
    val tracks = buildList {
        for (group in exoPlayer.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (index in 0 until group.length) {
                val (quality, codec) = DashMpdGenerator.parseVideoRepresentationId(group.getTrackFormat(index).id) ?: continue
                if (quality == qn) add(VideoTrackSupport(codec, group.getTrackSupport(index), group.isTrackSelected(index)))
            }
        }
    }
    return LegacyQualityFallback(qn, tracks)
}

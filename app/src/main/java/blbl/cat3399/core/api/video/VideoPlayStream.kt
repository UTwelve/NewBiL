package blbl.cat3399.core.api.video

import blbl.cat3399.core.api.BiliApiSource
import kotlin.math.roundToLong

data class VideoPlayStream(
    val source: BiliApiSource,
    val request: VideoPlayRequest,
    val durationMs: Long?,
    val dash: VideoDashStream?,
    val progressive: List<VideoProgressiveStream>,
    val supportFormats: List<VideoSupportFormat>,
    val clipSegments: List<VideoPlayClipSegment>,
    val resume: VideoPlayResume?,
    val vVoucher: String?,
    val riskControl: VideoPlayRiskControl? = null,
) {
    fun hasPlayableStream(): Boolean {
        if (dash?.videos?.any { it.urls.isNotEmpty() } == true) return true
        if (dash?.audios?.any { it.urls.isNotEmpty() } == true) return true
        return progressive.any { it.urls.isNotEmpty() }
    }

    fun availableVideoQns(): List<Int> {
        val out = LinkedHashSet<Int>()
        dash?.videos.orEmpty().forEach { track ->
            if (track.qn > 0 && track.urls.isNotEmpty()) out.add(track.qn)
        }
        supportFormats.forEach { format ->
            if (format.quality > 0) out.add(format.quality)
        }
        return out.toList()
    }

    fun availableAudioIds(): List<Int> =
        dash
            ?.audios
            .orEmpty()
            .filter { it.urls.isNotEmpty() && it.id > 0 }
            .map { it.id }
            .distinct()

    fun withRiskControl(
        code: Int,
        message: String,
    ): VideoPlayStream =
        copy(
            riskControl =
                VideoPlayRiskControl(
                    bypassed = true,
                    code = code,
                    message = message,
                ),
        )
}

data class VideoDashStream(
    val durationMs: Long?,
    val videos: List<VideoTrack>,
    val audios: List<AudioTrack>,
)

enum class VideoMediaRequestProfile {
    WEB,
    APP,
}

data class VideoTrack(
    val qn: Int,
    val codecid: Int,
    val urls: List<String>,
    val info: VideoTrackInfo,
    val isDolbyVision: Boolean,
    val mediaRequestProfile: VideoMediaRequestProfile = VideoMediaRequestProfile.WEB,
)

data class AudioTrack(
    val id: Int,
    val kind: VideoAudioKind,
    val urls: List<String>,
    val info: VideoTrackInfo,
    val mediaRequestProfile: VideoMediaRequestProfile = VideoMediaRequestProfile.WEB,
)

enum class VideoAudioKind {
    NORMAL,
    DOLBY,
    FLAC,
}

data class VideoProgressiveStream(
    val urls: List<String>,
    val lengthMs: Long?,
    val mediaRequestProfile: VideoMediaRequestProfile = VideoMediaRequestProfile.WEB,
)

data class VideoTrackInfo(
    val mimeType: String?,
    val codecs: String?,
    val bandwidth: Long?,
    val width: Int?,
    val height: Int?,
    val frameRate: String?,
    val segmentBase: VideoSegmentBase?,
)

data class VideoSegmentBase(
    val initialization: String,
    val indexRange: String,
)

data class VideoSupportFormat(
    val quality: Int,
    val label: String?,
)

data class VideoPlayClipSegment(
    val category: String,
    val startMs: Long,
    val endMs: Long,
)

internal fun pgcClipSegment(
    clipType: String,
    start: Double,
    end: Double,
    durationMs: Long?,
): VideoPlayClipSegment? {
    val category = when (clipType) {
        "CLIP_TYPE_OP", "1" -> "intro"
        "CLIP_TYPE_ED", "2" -> "outro"
        else -> return null
    }
    if (!start.isFinite() || !end.isFinite() || start < 0 || end <= start) return null
    // Official times are seconds. Only accept legacy millisecond pairs when seconds cannot fit the video.
    val millis = durationMs != null && end >= 10_000 && end * 1_000 > durationMs
    val scale = if (millis) 1.0 else 1_000.0
    if (end * scale >= Long.MAX_VALUE.toDouble()) return null
    val startMs = (start * scale).roundToLong()
    val endMs = (end * scale).roundToLong()
    if (endMs <= startMs || (durationMs != null && endMs > durationMs)) return null
    return VideoPlayClipSegment(category, startMs, endMs)
}

data class VideoPlayResume(
    val rawTime: Long,
    val timeUnit: VideoResumeTimeUnit,
    val lastCid: Long?,
)

enum class VideoResumeTimeUnit {
    SECONDS,
    MILLIS,
}

data class VideoPlayRiskControl(
    val bypassed: Boolean,
    val code: Int,
    val message: String,
)

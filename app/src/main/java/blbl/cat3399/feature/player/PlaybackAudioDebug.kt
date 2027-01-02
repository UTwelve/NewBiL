@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import androidx.media3.common.C
import blbl.cat3399.feature.player.engine.BlblPlayerEngine
import blbl.cat3399.feature.player.engine.ExoPlayerEngine
import blbl.cat3399.feature.player.engine.IjkPlayerEngine

internal data class PlaybackAudioDebug(val details: String, val output: String) {
    // Both engines use formatPlaybackAudio: the first line describes the input only.
    val input: String get() = details.substringBefore('\n').removePrefix("音轨 ")
}

internal fun playbackAudioDebug(engine: BlblPlayerEngine): PlaybackAudioDebug =
    when (engine) {
        is ExoPlayerEngine -> engine.audioDebugInfo()
        is IjkPlayerEngine -> ijkAudioDebug(engine.audioDebugText())
        else -> PlaybackAudioDebug("音轨 未知", "未知")
    }

internal fun ijkAudioDebug(text: String): PlaybackAudioDebug {
    // Before preparation Ijk only has an input line. Keep the capability note off that line.
    val separator = if ('\n' in text) " · " else "\n"
    return PlaybackAudioDebug("$text${separator}Ijk 仅解码，不支持直通", "Ijk 仅解码 · 不支持直通")
}

private fun ExoPlayerEngine.audioDebugInfo(): PlaybackAudioDebug {
    val tracks = exoPlayer.currentTracks
    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val selected = audio.firstOrNull { it.isSelected }
    val unsupported = audio.isNotEmpty() && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)
    val format =
        when {
            selected != null ->
                exoPlayer.audioFormat ?: (0 until selected.length).firstOrNull { selected.isTrackSelected(it) }?.let { selected.getTrackFormat(it) }
            unsupported -> audio.first().getTrackFormat(0)
            else -> null
        }
    val label =
        when {
            selected != null -> "音轨"
            unsupported -> "音轨不支持(候选)"
            audio.isNotEmpty() -> "音轨未选中"
            tracks.groups.isNotEmpty() -> "未发现音轨"
            else -> "音轨"
        }
    val output = when {
        unsupported -> "无可用音频路径（${audioPolicy.mode.label}）"
        selected == null -> null
        else -> lastAudioOutput
    }
    val details = formatPlaybackAudio(
        codec = format?.sampleMimeType ?: format?.codecs,
        channels = format?.channelCount,
        sampleRate = format?.sampleRate,
        bitrate = format?.let { it.averageBitrate.takeIf { rate -> rate > 0 } ?: it.bitrate }?.toLong(),
        decoder = audioDecoderName,
        output = output,
        error = lastAudioError,
        label = label,
    )
    return PlaybackAudioDebug(details, compactAudioOutput(output))
}

// Omit the reason in the overlay, but keep the AudioTrack format following it.
private val outputNote = Regex("（[^）]*）")

internal fun compactAudioOutput(output: String?): String = output?.replace(outputNote, "") ?: "未知"

// Only display short codec identifiers, never arbitrary stream metadata or exception text.
private val audioIdentifier = Regex("[A-Za-z0-9._+-]+(?:/[A-Za-z0-9._+-]+)?")

private fun String?.audioName(limit: Int): String? =
    this?.trim()?.takeIf { it.matches(audioIdentifier) }?.let { if (it.length > limit) it.take(limit - 1) + "…" else it }

internal fun formatPlaybackAudio(
    codec: String?,
    channels: Int?,
    sampleRate: Int?,
    bitrate: Long?,
    decoder: String?,
    output: String? = null,
    error: String? = null,
    label: String = "音轨",
): String = buildString {
    val name = codec?.removePrefix("audio/").audioName(16)
    val encoding =
        when (name?.lowercase()) {
            "eac3-joc" -> "E-AC-3 JOC"
            "eac3", "ec-3" -> "E-AC-3"
            "ac3", "ac-3" -> "AC-3"
            "mp4a-latm", "aac" -> "AAC"
            else -> name
        }
    append(label)
    if (encoding != null || label == "音轨") append(' ').append(encoding ?: "未知")
    appendAudioParams(channels, sampleRate)
    if (bitrate != null && bitrate > 0) append(if (bitrate < 1000) " ${bitrate}bps" else " ${bitrate / 1000}kbps")
    if (error != null) append(" 最近错误:$error")
    append("\n解码 ").append(decoder.audioName(28) ?: "未知")
    append(" | 最近输出配置 ").append(output ?: "未知")
}

private fun StringBuilder.appendAudioParams(channels: Int?, sampleRate: Int?) {
    if (channels != null && channels > 0) append(" ${channels}声道")
    if (sampleRate != null && sampleRate > 0) append(" ${sampleRate}Hz")
}

internal fun isPassthroughEncoding(encoding: Int): Boolean = when (encoding) {
    C.ENCODING_AC3, C.ENCODING_E_AC3, C.ENCODING_E_AC3_JOC, C.ENCODING_AC4, C.ENCODING_DOLBY_TRUEHD,
    C.ENCODING_DTS, C.ENCODING_DTS_HD, C.ENCODING_DTS_UHD_P2 -> true
    else -> false
}

internal fun meterRoute(encoding: Int, offload: Boolean): MeterRoute = when {
    offload -> MeterRoute.OFFLOAD
    isPassthroughEncoding(encoding) -> MeterRoute.PASSTHROUGH
    encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT -> MeterRoute.PCM
    encoding == C.ENCODING_INVALID -> MeterRoute.UNKNOWN
    else -> MeterRoute.OTHER
}

internal fun audioOutputRoute(encoding: Int, offload: Boolean, pcmReason: String?): String = when {
    offload -> "硬件卸载"
    isPassthroughEncoding(encoding) -> "系统直通"
    encoding == C.ENCODING_PCM_8BIT || encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_24BIT ||
        encoding == C.ENCODING_PCM_32BIT || encoding == C.ENCODING_PCM_FLOAT -> "PCM 解码（${pcmReason ?: "当前音轨或设备未提供直通路径"}）"
    else -> "路径未知"
}

internal fun audioTrackOutput(encoding: Int, channelMask: Int, sampleRate: Int): String = buildString {
    append(
        when (encoding) {
            C.ENCODING_PCM_8BIT -> "PCM8"
            C.ENCODING_PCM_16BIT -> "PCM16"
            C.ENCODING_PCM_24BIT -> "PCM24"
            C.ENCODING_PCM_32BIT -> "PCM32"
            C.ENCODING_PCM_FLOAT -> "PCM浮点"
            C.ENCODING_AC3 -> "AC-3"
            C.ENCODING_E_AC3 -> "E-AC-3"
            C.ENCODING_E_AC3_JOC -> "E-AC-3 JOC"
            C.ENCODING_AC4 -> "AC-4"
            C.ENCODING_DOLBY_TRUEHD -> "TrueHD"
            C.ENCODING_INVALID -> "未知"
            else -> "编码#$encoding"
        },
    )
    // Android's CHANNEL_OUT_DEFAULT (1) does not specify a channel count.
    appendAudioParams(channelMask.takeIf { it > 1 }?.countOneBits(), sampleRate)
}

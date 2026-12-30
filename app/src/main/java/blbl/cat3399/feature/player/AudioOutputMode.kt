package blbl.cat3399.feature.player

import androidx.media3.common.MimeTypes

internal enum class AudioOutputMode(val prefValue: String, val label: String) {
    Auto("auto", "自动"),
    Passthrough("passthrough", "优先直通"),
    Pcm("pcm", "兼容 PCM"),
    ;

    companion object {
        fun fromPrefValue(value: String): AudioOutputMode = entries.firstOrNull { it.prefValue == value.trim() } ?: Auto
    }
}

// The renderer queries this on the playback thread; preferences and retries come from the player thread.
internal class AudioOutputPolicy(val mode: AudioOutputMode, @Volatile var balanceEnabled: Boolean) {
    @Volatile var normalSpeed = true
    @Volatile private var encodedOutputFailed = false

    val pcmReason: String?
        get() = when {
            encodedOutputFailed -> "压缩音频输出失败"
            mode == AudioOutputMode.Pcm -> "兼容模式"
            !normalSpeed -> "倍速播放"
            mode == AudioOutputMode.Auto && balanceEnabled -> "音量均衡"
            else -> null
        }

    fun allowsSinkFormat(mime: String?): Boolean = mime == MimeTypes.AUDIO_RAW || pcmReason == null

    fun retryAsPcm(mime: String?): Boolean {
        if (mime == null || mime == MimeTypes.AUDIO_RAW || pcmReason != null) return false
        encodedOutputFailed = true
        return true
    }

    fun resetForSource() {
        encodedOutputFailed = false
    }
}

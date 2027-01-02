package blbl.cat3399.feature.player

import android.view.PixelCopy

/** All calls run on the UI thread. A late PixelCopy must never complete a newer request. */
internal class FrameRequestGate(private val timeoutMs: Long = 3_000L) {
    private var serial = 0L
    private var started: Long? = null
    var samples = 0L
        private set

    fun start(now: Long): Long? {
        if (started != null) return null
        started = now
        return ++serial
    }

    fun expire(now: Long): Boolean {
        val pending = started ?: return false
        if (now - pending < timeoutMs) return false
        started = null
        return true
    }

    fun complete(token: Long): Boolean {
        if (token != serial || started == null) return false
        started = null
        return true
    }

    fun recordFrame() { samples++ }

    fun reset() {
        started = null
        samples = 0
    }
}

internal fun frameCopyError(result: Int): String? = when (result) {
    PixelCopy.SUCCESS -> null
    PixelCopy.ERROR_SOURCE_NO_DATA -> "视频层暂无帧"
    PixelCopy.ERROR_TIMEOUT -> "采样超时，重试中"
    PixelCopy.ERROR_SOURCE_INVALID -> "视频层不可读取"
    PixelCopy.ERROR_DESTINATION_INVALID -> "采样缓冲区不可用"
    else -> "画面采样失败 ($result)"
}

internal enum class MeterRoute(val unavailable: String?) {
    IJK("Ijk 不提供电平数据"),
    PASSTHROUGH("音频直通 · 无 PCM 电平"),
    OFFLOAD("硬件卸载 · 无 PCM 电平"),
    OTHER("此格式不支持电平采样"),
    PCM(null),
    UNKNOWN("等待音频输出"),
}

internal fun meterStatus(route: MeterRoute, playing: Boolean, peakDb: Float?): String =
    route.unavailable ?: when {
        !playing -> "电平采样已暂停"
        peakDb == null || peakDb.isNaN() -> "等待 PCM 样本"
        peakDb == Float.NEGATIVE_INFINITY -> "PCM 峰值：0"
        else -> "PCM ${Math.round(peakDb)} dBFS"
    }

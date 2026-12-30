package blbl.cat3399.feature.settings

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import androidx.annotation.RequiresApi

internal data class DeviceAudio(val route: String, val outputs: String, val direct: String)

internal fun queryDeviceAudio(context: Context): DeviceAudio {
    val unknown = DeviceAudio("未知", "未知", "未知")
    if (Build.VERSION.SDK_INT < 23) return unknown
    val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return unknown
    val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
        .build()
    val route = if (Build.VERSION.SDK_INT >= 33) runCatching {
        manager.getAudioDevicesForAttributes(attributes).joinToString(" / ") { outputName(it) }.ifBlank { "未知" }
    }.getOrNull() else null
    val outputs = runCatching {
        manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).joinToString("\n") { device ->
            val formats = runCatching {
                val encodings = device.encodings
                dolbyFormats(
                    AudioFormat.ENCODING_AC3 in encodings,
                    AudioFormat.ENCODING_E_AC3 in encodings,
                    AudioFormat.ENCODING_E_AC3_JOC in encodings,
                )
            }.getOrNull() ?: "未知"
            "${outputName(device)}：$formats"
        }.ifBlank { "未检测到" }
    }.getOrNull()
    val direct = if (Build.VERSION.SDK_INT >= 29) runCatching {
        dolbyFormats(
            supportsDirect(AudioFormat.ENCODING_AC3, attributes),
            supportsDirect(AudioFormat.ENCODING_E_AC3, attributes),
            supportsDirect(AudioFormat.ENCODING_E_AC3_JOC, attributes),
        )
    }.getOrNull() else null
    return DeviceAudio(route ?: "未知", outputs ?: "未知", direct ?: "未知")
}

@RequiresApi(29)
@Suppress("DEPRECATION")
private fun supportsDirect(encoding: Int, attributes: AudioAttributes): Boolean {
    val format = AudioFormat.Builder()
        .setEncoding(encoding)
        .setSampleRate(48000)
        .setChannelMask(AudioFormat.CHANNEL_OUT_5POINT1)
        .build()
    return AudioTrack.isDirectPlaybackSupported(format, attributes)
}

@RequiresApi(23)
private fun outputName(device: AudioDeviceInfo): String {
    val type = when (device.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> "内置扬声器"
        AudioDeviceInfo.TYPE_HDMI -> "HDMI"
        AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
        AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI eARC"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "数字音频"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> "蓝牙"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "有线耳机"
        else -> "输出 #${device.type}"
    }
    val name = device.productName?.toString()?.trim()?.take(40).orEmpty()
    return if (name.isBlank() || name == type) type else "$type ($name)"
}

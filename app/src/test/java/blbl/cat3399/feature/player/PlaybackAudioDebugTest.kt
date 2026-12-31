package blbl.cat3399.feature.player

import androidx.media3.common.C
import blbl.cat3399.feature.player.engine.formatIjkVideoLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackAudioDebugTest {
    @Test
    fun ijk_eac3_decoder_does_not_confirm_an_output_configuration() {
        val audio = ijkAudioDebug(formatPlaybackAudio("eac3", 6, 48000, 768000L, "avcodec/eac3"))
        assertEquals("E-AC-3 6声道 48000Hz 768kbps", audio.input)
        assertEquals("Ijk 仅解码 · 不支持直通", audio.output)
        assertEquals("解码 avcodec/eac3 | 最近输出配置 未知 · Ijk 仅解码，不支持直通", audio.details.substringAfter('\n'))
        assertEquals("未知", ijkAudioDebug("音轨 未知").input)
    }

    @Test
    fun joc_input_and_system_output_keep_their_own_channel_counts() {
        val route = audioOutputRoute(C.ENCODING_E_AC3_JOC, offload = false, pcmReason = null)
        val output = "自动 · $route · ${audioTrackOutput(C.ENCODING_E_AC3_JOC, 0x18FC, 48000)}"
        val details = formatPlaybackAudio("audio/eac3-joc", 6, 48000, 768000L, null, output)
        assertEquals("音轨 E-AC-3 JOC 6声道 48000Hz 768kbps", details.substringBefore('\n'))
        assertEquals("自动 · 系统直通 · E-AC-3 JOC 8声道 48000Hz", compactAudioOutput(output))
    }

    @Test
    fun pcm_fallback_keeps_output_format_in_overlay_and_cause_in_details() {
        val route = audioOutputRoute(C.ENCODING_PCM_16BIT, offload = false, pcmReason = "压缩音频输出失败")
        val output = "优先直通 · $route · ${audioTrackOutput(C.ENCODING_PCM_16BIT, 0xC, 48000)}"
        val details = formatPlaybackAudio("audio/eac3-joc", 6, 48000, 768000L, null, output)
        assertEquals("优先直通 · PCM 解码 · PCM16 2声道 48000Hz", compactAudioOutput(output))
        assertEquals("优先直通 · PCM 解码（压缩音频输出失败） · PCM16 2声道 48000Hz", details.substringAfter("最近输出配置 "))
        assertEquals("未知", compactAudioOutput(null))
    }

    @Test
    fun joc_input_does_not_imply_encoded_output() {
        val output = audioTrackOutput(C.ENCODING_PCM_16BIT, 0xC, 48000)
        assertEquals(
            "音轨 E-AC-3 JOC 6声道 48000Hz 640kbps\n解码 c2.sec.eac3.decoder | 最近输出配置 PCM16 2声道 48000Hz",
            formatPlaybackAudio("audio/eac3-joc", 6, 48000, 640000L, "c2.sec.eac3.decoder", output),
        )
    }

    @Test
    fun encoded_output_uses_track_mask_not_input_channels() {
        assertEquals("E-AC-3 6声道 48000Hz", audioTrackOutput(C.ENCODING_E_AC3, 0xFC, 48000))
        assertEquals("未知", audioTrackOutput(C.ENCODING_INVALID, 1, -1))
    }

    @Test
    fun ijk_stream_does_not_invent_output_or_missing_fields() {
        assertEquals(
            "音轨 AAC 44100Hz\n解码 avcodec/aac | 最近输出配置 未知",
            formatPlaybackAudio("aac", null, 44100, 0L, "avcodec/aac"),
        )
    }

    @Test
    fun ijk_video_keeps_reported_profile_and_pixel_format_only() {
        assertEquals("hevc Main 10 yuv420p10le", formatIjkVideoLabel("hevc", " Main 10 ", "yuv420p10le"))
        assertEquals("h264", formatIjkVideoLabel("h264", null, ""))
        assertNull(formatIjkVideoLabel(null, "unknown", "  "))
    }

    @Test
    fun missing_format_preserves_error_without_leaking_free_text() {
        assertEquals(
            "音轨 未知 最近错误:输出写入(-6)\n解码 未知 | 最近输出配置 未知",
            formatPlaybackAudio("https://invalid/?id=42", -1, -1, -1L, "bad\nname", error = "输出写入(-6)"),
        )
    }
}

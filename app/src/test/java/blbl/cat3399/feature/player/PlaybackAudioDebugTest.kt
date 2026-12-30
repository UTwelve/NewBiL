package blbl.cat3399.feature.player

import androidx.media3.common.C
import blbl.cat3399.feature.player.engine.formatIjkVideoLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackAudioDebugTest {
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

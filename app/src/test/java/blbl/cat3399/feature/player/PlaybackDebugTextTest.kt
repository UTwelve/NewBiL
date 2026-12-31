package blbl.cat3399.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackDebugTextTest {
    @Test fun exoFallbackHighlightsActualSelectionAndVideoSize() {
        val quality = DebugQuality(120, 112)
        assertTrue(quality.differs)
        assertEquals(
            "! 目标 4K → 选流 1080P+  ·  1920×1080  29.9 fps",
            quality.heading(debugSize(1920, 1080), debugFrameRate(29.9f, 60f, "片源")),
        )
        assertTrue(quality.heading("1920×1080", "29.9 fps", compact = false).contains("1080P+ 高码率"))
        assertEquals("HEVC", debugVideoCodec("video/hevc"))
    }

    @Test fun ijkQualityAndCodecAreIndependent() {
        assertFalse(DebugQuality(125, 125).differs)
        assertTrue(DebugQuality(125, 120).differs)
        assertTrue(DebugQuality(125, 129).heading("3840×2160", "60 fps").contains("HDR → 选流 HDR Vivid"))
        assertEquals("AVC", debugVideoCodec("h264"))
        assertEquals("HEVC", debugVideoCodec("hevc"))
        assertEquals("未知", debugVideoCodec(null))
    }

    @Test fun unknownSelectionDoesNotWarnAndNoSampleIsNotZero() {
        val quality = DebugQuality(120, 0)
        assertFalse(quality.differs)
        assertTrue(quality.heading("未知", "帧率未采样").contains("选流 未知"))
        assertFalse(DebugQuality(0, 120).differs)
        assertEquals("未知", debugSize(0, 2160))
        assertEquals("帧率未采样", debugFrameRate(null, -1f, "片源"))
        assertEquals("片源 30 fps", debugFrameRate(null, 30f, "片源"))
        assertEquals("解码 60 fps", debugFrameRate(Float.NaN, 60f, "解码"))
        assertEquals("0 fps", debugFrameRate(0f, 30f, "片源"))
    }

    @Test fun switchingOverlayDoesNotEraseFailureButChangingVideoDoes() {
        val metrics = PlayerDebugMetrics()
        metrics.lastQualityFailure = "4K：未找到匹配的画质"
        metrics.renderFps = 60f
        metrics.resetFrameSamples()
        assertNull(metrics.renderFps)
        assertEquals("4K：未找到匹配的画质", metrics.lastQualityFailure)
        metrics.reset()
        assertNull(metrics.lastQualityFailure)
    }
}

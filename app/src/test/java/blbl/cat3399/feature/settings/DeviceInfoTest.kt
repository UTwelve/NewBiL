package blbl.cat3399.feature.settings

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceInfoTest {
    @Test
    fun highestModeDoesNotBorrowRefreshRateFromLowerResolution() {
        val modes = listOf(
            DeviceMode(1920, 1080, 120f),
            DeviceMode(3840, 2160, 30f),
            DeviceMode(3840, 2160, 59.94f),
        )
        assertEquals("3840×2160 · 59.94 Hz", highestMode(modes)?.text())
        assertEquals("30 / 59.94 / 120 Hz", refreshRatesText(modes.map { it.hz }))
    }

    @Test
    fun missingModeNeverUsesUiSizeAndInvalidRatesAreIgnored() {
        assertNull(highestMode(emptyList()))
        assertEquals("分辨率未知 · 60 Hz", DeviceMode(0, 0, 60f).text())
        assertEquals("未知", refreshRatesText(listOf(0f, Float.NaN, Float.POSITIVE_INFINITY)))
        assertEquals("23.976 / 24 / 60 Hz", refreshRatesText(listOf(60f, 23.976f, 60f, 24f)))
    }

    @Test
    fun hdrIsBasedOnDisplayTypesNotVideoDecoders() {
        assertEquals("未知", hdrText(null))
        assertEquals("未上报：HDR10 / HDR10+ / HLG / Dolby Vision (DV)", hdrText(intArrayOf()))
        val types = intArrayOf(
            Display.HdrCapabilities.HDR_TYPE_HDR10,
            Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS,
            Display.HdrCapabilities.HDR_TYPE_HLG,
            Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION,
        )
        assertEquals("已上报：HDR10 / HDR10+ / HLG / Dolby Vision (DV)", hdrText(types))
        assertEquals("已上报：HDR10 / HDR10+ / HLG\n未上报：Dolby Vision (DV)", hdrText(types.copyOf(3)))
    }

    @Test
    fun distinguishesUhdFromUhd60AndUnreportedFromUnknown() {
        val result = DeviceDecoders(
            listOf(
                VideoDecoder("video/avc", true, false),
                VideoDecoder("video/hevc", null, null),
                VideoDecoder("video/av01", false, false),
                VideoDecoder("video/av1", true, true),
            ),
            emptySet(),
        )
        assertEquals("4K 支持 · 4K60 未上报", result.h264)
        assertEquals("4K 未知 · 4K60 未知", result.hevc)
        assertEquals("4K 支持 · 4K60 支持", result.av1)
        assertEquals("未检测到硬解", result.dolbyVision)
        assertEquals("未知", DeviceDecoders(null, null).h264)
    }

    @Test
    fun legacyEstimateFiltersSoftwareDecoders() {
        assertEquals(false, likelyHardwareDecoder("OMX.google.h264.decoder"))
        assertEquals(false, likelyHardwareDecoder("OMX.SEC.hevc.sw.dec"))
        assertEquals(false, likelyHardwareDecoder("c2.android.av1.decoder"))
        assertEquals(true, likelyHardwareDecoder("OMX.Exynos.HEVC.Decoder"))
    }

    @Test
    fun audioFormatsAreIndependentAndOtherDolbyTypesDoNotImplyJoc() {
        val audio = setOf("audio/ac3", "audio/eac3", "audio/ac4", "audio/vnd.dolby.mat", "audio/vnd.dolby.mlp")
        assertEquals("AC-3 / E-AC-3", DeviceDecoders(emptyList(), audio).audioText)
        assertEquals("E-AC-3 JOC", DeviceDecoders(emptyList(), setOf("audio/eac3-joc")).audioText)
        assertEquals("未检测到", DeviceDecoders(emptyList(), emptySet()).audioText)
        assertEquals("未知", DeviceDecoders(null, null).audioText)
    }
}

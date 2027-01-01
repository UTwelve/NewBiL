@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTrackChoiceTest {
    @Test
    fun videoMenuOnlyShowsDistinctSourceQualitiesInMenuOrder() {
        val options = PlaybackSettingChoices.videoMenu(listOf(120, 80, 120, 6, 0))
        assertEquals(listOf("240P 极速", "1080P 高清", "4K 超清"), options.map(::qnLabel))
        assertEquals(2, options.indexOf(120))
        assertEquals(listOf(80), PlaybackSettingChoices.videoMenu(listOf(80)))
    }

    @Test
    fun audioMenuUsesPlainLabelsWithoutUnavailableTracksOrAdvice() {
        val options = PlaybackSettingChoices.audioMenu(listOf(30280, 30250, 30280))
        assertEquals(listOf("杜比全景声", "192K"), options.map(::audioLabel))
        assertEquals(1, options.indexOf(30280))
        assertEquals(listOf("Hi-Res 无损"), PlaybackSettingChoices.audioMenu(listOf(30251)).map(::audioLabel))
    }

    @Test
    fun emptySourceDoesNotFallBackToTheGlobalMenu() {
        assertTrue(PlaybackSettingChoices.videoMenu(emptyList()).isEmpty())
        assertTrue(PlaybackSettingChoices.audioMenu(emptyList()).isEmpty())
        assertTrue(PlaybackSettingChoices.audioMenu(listOf(-1, 0)).isEmpty())
        assertTrue(120 in PlaybackSettingChoices.resolutionQns)
        assertTrue(30250 in PlaybackSettingChoices.audioTrackIds)
    }

    @Test
    fun missingSeamlessRepresentationAllowsNormalReloadOnlyAtRequestedQuality() {
        val fallback = LegacyQualityFallback(120, emptyList())
        assertFalse(fallback.unsupported)
        assertFalse(fallback.inActiveSelection)
        assertNull(fallback.rejection(true))
        assertEquals("当前片源未提供该画质", fallback.rejection(false))
        assertTrue(fallback.accepts(120, 12))
        assertFalse(fallback.accepts(80, 12))
    }

    @Test
    fun allDecodersUnsupportedKeepsCurrentTrack() {
        val fallback = LegacyQualityFallback(120, listOf(
            VideoTrackSupport(12, C.FORMAT_UNSUPPORTED_SUBTYPE, false),
            VideoTrackSupport(13, C.FORMAT_UNSUPPORTED_TYPE, false),
        ))
        assertTrue(fallback.unsupported)
        assertTrue(fallback.rejection(true)!!.contains("当前内核不支持"))
        assertFalse(fallback.accepts(120, 12))
    }

    @Test
    fun mixedSupportAllowsOnlyConfirmedAlternativeCodec() {
        val fallback = LegacyQualityFallback(120, listOf(
            VideoTrackSupport(12, C.FORMAT_EXCEEDS_CAPABILITIES, false),
            VideoTrackSupport(13, C.FORMAT_HANDLED, true),
        ))
        assertFalse(fallback.unsupported)
        assertTrue(fallback.inActiveSelection)
        assertNull(fallback.rejection(true))
        assertFalse(fallback.accepts(120, 12))
        assertFalse(fallback.accepts(120, 7))
        assertTrue(fallback.accepts(120, 13))
    }

    @Test fun aboveAdvertisedLimitIsNotAForcedDecoderAttempt() {
        val fallback = LegacyQualityFallback(120, listOf(VideoTrackSupport(12, C.FORMAT_EXCEEDS_CAPABILITIES, true)))
        assertFalse(fallback.inActiveSelection)
        assertFalse(fallback.accepts(120, 12))
        assertTrue(fallback.rejection(true)!!.contains("超出设备上报"))
        assertEquals("HEVC 超出设备上报能力", fallback.report())
        assertEquals("当前片源未提供该画质", fallback.rejection(false))
    }

    @Test fun supportedButNotInAdaptiveSelectionCanUseOrdinarySource() {
        val fallback = LegacyQualityFallback(120, listOf(VideoTrackSupport(7, C.FORMAT_HANDLED, false)))
        assertNull(fallback.rejection(true))
        assertTrue(fallback.accepts(120, 7))
        assertFalse(fallback.inActiveSelection)
        assertEquals("AVC 支持 · 未入选", fallback.report())
    }

    @Test fun duplicateCodecCanUseItsSupportedRepresentationOnly() {
        val fallback = LegacyQualityFallback(120, listOf(
            VideoTrackSupport(12, C.FORMAT_UNSUPPORTED_DRM, false),
            VideoTrackSupport(12, C.FORMAT_HANDLED, true),
        ))
        assertTrue(fallback.inActiveSelection)
        assertTrue(fallback.accepts(120, 12))
        assertFalse(fallback.accepts(112, 12))
        assertTrue(fallback.report().contains("内容保护"))
        assertEquals("未确认", videoSupportLabel(-1))
    }
}

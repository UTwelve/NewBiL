package blbl.cat3399.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val fallback = LegacyQualityFallback(120, emptyMap())
        assertFalse(fallback.unsupported)
        assertTrue(fallback.accepts(120, 12))
        assertFalse(fallback.accepts(80, 12))
    }

    @Test
    fun allDecodersUnsupportedKeepsCurrentTrack() {
        val fallback = LegacyQualityFallback(120, mapOf(12 to false, 13 to false))
        assertTrue(fallback.unsupported)
        assertFalse(fallback.accepts(120, 12))
    }

    @Test
    fun mixedSupportAllowsOnlyConfirmedAlternativeCodec() {
        val fallback = LegacyQualityFallback(120, mapOf(12 to false, 13 to true))
        assertFalse(fallback.unsupported)
        assertFalse(fallback.accepts(120, 12))
        assertFalse(fallback.accepts(120, 7))
        assertTrue(fallback.accepts(120, 13))
    }
}

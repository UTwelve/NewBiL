package blbl.cat3399.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTrackChoiceTest {
    @Test
    fun menuMarksSourcePresenceNotDecoderSupport() {
        assertEquals("4K 超清（片源提供）", resolutionChoiceLabel(120, setOf(80, 120)))
        assertEquals("4K 超清", resolutionChoiceLabel(120, setOf(80)))
        assertEquals("192K（片源提供）", audioChoiceLabel(30280, setOf(30280)))
        assertEquals("杜比全景声", audioChoiceLabel(30250, setOf(30280)))
    }

    @Test
    fun dolbyHintOnlySuggestsAnExistingNormalTrack() {
        assertEquals("杜比全景声（片源提供，无声请试 192K）", audioChoiceLabel(30250, setOf(30250, 30280, 30232)))
        assertEquals("杜比全景声（片源提供，无声请试 132K）", audioChoiceLabel(30250, setOf(30250, 30232, 30216)))
        assertEquals("杜比全景声（片源提供，需设备支持杜比）", audioChoiceLabel(30250, setOf(30250, 30251)))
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

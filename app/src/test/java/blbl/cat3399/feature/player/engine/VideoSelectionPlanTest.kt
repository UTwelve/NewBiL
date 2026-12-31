package blbl.cat3399.feature.player.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoSelectionPlanTest {
    private val hd = VideoOption(112, 12, selected = true, supported = true, exceeds = false)
    private val uhd = VideoOption(120, 12, selected = false, supported = true, exceeds = false)
    private val exceeds = uhd.copy(supported = false, exceeds = true)
    private val from = 112 to 12

    @Test fun sameCodecButOutsideAdaptiveSetNeedsTheExactTrack() {
        val options = listOf(hd, uhd)
        assertEquals(VideoSelectionPlan(1), planVideoSelection(options, 120, 12, from))
        assertNull(planVideoSelection(options, 125, 12, from))
    }

    @Test fun supportedAlternativeBeatsExceedingPreferredCodec() {
        val options = listOf(hd, exceeds, uhd.copy(codec = 7))
        assertEquals(VideoSelectionPlan(2), planVideoSelection(options, 120, 12, from))
        assertEquals(VideoSelectionPlan(2), planVideoSelection(options, 120, 12))
    }

    @Test fun sameQualityHonorsPreferredCodecAndThenActiveSelection() {
        val options = listOf(uhd, uhd.copy(selected = true), uhd.copy(codec = 7))
        assertEquals(VideoSelectionPlan(1), planVideoSelection(options, 120, 12))
        assertEquals(VideoSelectionPlan(2), planVideoSelection(options, 120, 7))
    }

    @Test fun exceedingLimitRequiresManualRequestAndSelectedWorkingRollback() {
        val options = listOf(hd, exceeds)
        assertNull(planVideoSelection(options, 120, 12))
        assertNull(planVideoSelection(options, 120, 12, 112 to 7))
        assertNull(planVideoSelection(listOf(hd.copy(selected = false), exceeds), 120, 12, from))
        assertNull(planVideoSelection(listOf(hd.copy(supported = false), exceeds), 120, 12, from))
        assertEquals(VideoSelectionPlan(1, 0), planVideoSelection(options, 120, 12, from))
    }

    @Test fun explicitlyUnsupportedIsNeverForced() {
        val unsupported = uhd.copy(supported = false)
        assertNull(planVideoSelection(listOf(hd, unsupported), 120, 12, from))
        assertNull(planVideoSelection(emptyList(), 120, 12, from))
    }
}

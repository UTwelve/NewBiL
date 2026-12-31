package blbl.cat3399.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplaySizeNoteTest {
    private val hd = DeviceMode(1920, 1080, 60f)
    private val uhd = DeviceMode(3840, 2160, 30f)

    @Test fun largerCompatReadingIsSeparateFromRawHighest() {
        val raw = listOf(hd)
        assertTrue(displaySizeNote(raw, 3840, 2160).contains("3840×2160（估计）"))
        assertEquals(hd, highestMode(raw))
    }

    @Test fun alreadyReportedAndRotatedModesAreNotCorrections() {
        assertFalse(displaySizeNote(listOf(hd, uhd), 3840, 2160).contains("估计"))
        assertFalse(displaySizeNote(listOf(hd), 1080, 1920).contains("估计"))
        assertFalse(displaySizeNote(listOf(uhd), 1920, 1080).contains("估计"))
    }

    @Test fun absentModeListDoesNotInventPanelResolution() {
        assertFalse(displaySizeNote(emptyList(), null, null).contains("×"))
        assertFalse(displaySizeNote(emptyList(), 0, 2160).contains("×"))
        assertTrue(displaySizeNote(emptyList(), 1920, 1080).contains("估计"))
    }
}

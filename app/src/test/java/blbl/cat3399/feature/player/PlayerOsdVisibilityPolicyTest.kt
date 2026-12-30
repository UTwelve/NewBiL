package blbl.cat3399.feature.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerOsdVisibilityPolicyTest {
    @Test
    fun persistentCurveRequiresBothTheVisibleBarAndTheHighEnergySwitch() {
        val values = floatArrayOf(0.2f, 0.9f)
        assertTrue(shouldShowPersistentCurve(true, true, values))
        assertFalse(shouldShowPersistentCurve(true, false, values))
        assertFalse(shouldShowPersistentCurve(false, true, values))
        assertFalse(shouldShowPersistentCurve(false, false, values))
    }

    @Test
    fun persistentCurveHidesUntilNewMediaHasEnoughData() {
        assertFalse(shouldShowPersistentCurve(true, true, null))
        assertFalse(shouldShowPersistentCurve(true, true, floatArrayOf()))
        assertFalse(shouldShowPersistentCurve(true, true, floatArrayOf(0.5f)))
        assertTrue(shouldShowPersistentCurve(true, true, floatArrayOf(0.2f, 0.7f)))
    }

    @Test
    fun requestedOsdShowsWithoutOverlayOrTouchLock() {
        assertTrue(
            shouldShowPlayerOsd(
                requestedVisible = true,
                hasOverlayPanel = false,
                touchLocked = false,
            ),
        )
    }

    @Test
    fun overlayPanelSuppressesRequestedOsd() {
        assertFalse(
            shouldShowPlayerOsd(
                requestedVisible = true,
                hasOverlayPanel = true,
                touchLocked = false,
            ),
        )
    }

    @Test
    fun hiddenRequestAndTouchLockKeepOsdHidden() {
        assertFalse(
            shouldShowPlayerOsd(
                requestedVisible = false,
                hasOverlayPanel = false,
                touchLocked = false,
            ),
        )
        assertFalse(
            shouldShowPlayerOsd(
                requestedVisible = true,
                hasOverlayPanel = false,
                touchLocked = true,
            ),
        )
    }
}

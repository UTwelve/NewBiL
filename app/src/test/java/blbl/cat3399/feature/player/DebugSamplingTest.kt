@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import android.view.PixelCopy
import androidx.media3.common.C
import blbl.cat3399.feature.player.engine.TrialTarget
import org.junit.Assert.*
import org.junit.Test

class DebugSamplingTest {
    @Test fun lostCallbackDoesNotFreezeGraphOrFinishNextRequest() {
        val gate = FrameRequestGate()
        val old = gate.start(0)!!
        assertNull(gate.start(1000))
        assertFalse(gate.expire(2999))
        assertTrue(gate.expire(3000))
        val fresh = gate.start(4000)!!
        assertFalse(gate.complete(old))
        assertNull(gate.start(4100))
        assertTrue(gate.complete(fresh))
        assertFalse(gate.complete(fresh))
    }

    @Test fun changingVideosCancelsPendingSampleAndClearsCounter() {
        val gate = FrameRequestGate()
        gate.recordFrame()
        assertEquals(1L, gate.samples)
        val old = gate.start(200)!!
        gate.reset()
        assertEquals(0L, gate.samples)
        val fresh = gate.start(201)!!
        assertFalse(gate.complete(old))
        assertTrue(gate.complete(fresh))
    }

    @Test fun errorsAreNotReportedAsBlackFrames() {
        assertNull(frameCopyError(PixelCopy.SUCCESS))
        val errors = listOf(PixelCopy.ERROR_TIMEOUT, PixelCopy.ERROR_SOURCE_NO_DATA,
            PixelCopy.ERROR_SOURCE_INVALID, PixelCopy.ERROR_DESTINATION_INVALID, PixelCopy.ERROR_UNKNOWN)
        assertEquals(errors.size, errors.mapNotNull(::frameCopyError).distinct().size)
    }

    @Test fun encodedOutputNeverShowsOldPcmMeter() {
        assertEquals(MeterRoute.PASSTHROUGH, meterRoute(C.ENCODING_E_AC3_JOC, false))
        assertEquals(MeterRoute.OFFLOAD, meterRoute(C.ENCODING_E_AC3_JOC, true))
        assertEquals(MeterRoute.PCM, meterRoute(C.ENCODING_PCM_16BIT, false))
        assertEquals(MeterRoute.PCM, meterRoute(C.ENCODING_PCM_FLOAT, false))
        assertEquals(MeterRoute.OTHER, meterRoute(C.ENCODING_PCM_24BIT, false))
        for (route in listOf(MeterRoute.IJK, MeterRoute.OFFLOAD, MeterRoute.PASSTHROUGH, MeterRoute.OTHER)) {
            assertFalse(meterStatus(route, true, -14f).contains("dBFS"))
        }
    }

    @Test fun pausedSilentAndMissingStatesAreDistinct() {
        assertEquals("电平采样已暂停", meterStatus(MeterRoute.PCM, false, -20f))
        assertEquals("等待 PCM 样本", meterStatus(MeterRoute.PCM, true, null))
        assertEquals("PCM 峰值：0", meterStatus(MeterRoute.PCM, true, Float.NEGATIVE_INFINITY))
        assertEquals("PCM -24 dBFS", meterStatus(MeterRoute.PCM, true, -24f))
    }

    @Test fun trialNeedsMatchingInputAndOutputNotJustOldOrSameQualityFrames() {
        val trial = TrialTarget(120, 12)
        assertFalse(trial.confirms(120 to 12))
        trial.onInput(112 to 12)
        assertFalse(trial.confirms(120 to 12))
        trial.onInput(120 to 12)
        assertFalse(trial.confirms(120 to 7))
        assertFalse(trial.confirms(null))
        assertTrue(trial.confirms(120 to 12))
        trial.onInput(null)
        assertFalse(trial.confirms(120 to 12))
    }
}

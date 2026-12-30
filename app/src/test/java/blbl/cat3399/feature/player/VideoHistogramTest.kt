@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import androidx.media3.common.C
import blbl.cat3399.feature.player.engine.pcmPeak
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoHistogramTest {
    @Test fun pcmMeterDoesNotConsumeAudioOrEquateMissingDataWithSilence() {
        val data = ByteBuffer.allocate(6).putShort(1).putShort(Short.MIN_VALUE).putShort(0)
        data.flip()
        data.position(2)
        assertEquals(32768, pcmPeak(data, false))
        assertEquals(2, data.position())
        data.position(4)
        assertEquals(0, pcmPeak(data, false))
        data.position(6)
        assertEquals(-1, pcmPeak(data, false))
        val floatData = ByteBuffer.allocate(8).putFloat(-0.5f).putFloat(0.25f)
        floatData.flip()
        assertEquals(16384, pcmPeak(floatData, true))
        assertEquals(0, floatData.position())
    }

    @Test fun blackAndWhiteExtremesStayInRange() {
        val frame = FrameHistogram()
        frame.update(intArrayOf(0xff000000.toInt(), 0xffffffff.toInt()))
        assertEquals(1, frame.luma.first())
        assertEquals(1, frame.luma.last())
        assertEquals(50, frame.darkPercent)
        assertEquals(50, frame.brightPercent)
        assertEquals(127, frame.mean)
    }

    @Test fun rgbUsesSeparateBinsAndNoSamplesCarryOver() {
        val frame = FrameHistogram()
        frame.update(intArrayOf(0xffffffff.toInt(), 0xff00ff00.toInt()))
        frame.update(intArrayOf(0xffff0000.toInt()))
        assertEquals(1, frame.red.last())
        assertEquals(1, frame.green.first())
        assertEquals(1, frame.blue.first())
        assertEquals(54, frame.mean)
        assertEquals(1, frame.luma[13])
        assertEquals(1, frame.luma.sum())
        assertEquals(0, frame.brightPercent)
    }

    @Test fun sourceMetadataIsLittleEndianAndNotInventedWhenMissing() {
        val info = ByteArray(25)
        assertNull(hdrLightLevels(null))
        assertNull(hdrLightLevels(ByteArray(24)))
        assertNull(hdrLightLevels(info))
        info[21] = 0xe8.toByte()
        info[22] = 3
        info[23] = 0x90.toByte()
        info[24] = 1
        assertEquals("片源 MaxCLL/MaxFALL 1000/400 nit", hdrLightLevels(info))
        info[0] = 1
        assertNull(hdrLightLevels(info))
    }

    @Test fun colorInfoSeparatesTransferFromGamutAndBitDepth() {
        assertEquals("BT.2020 HDR/PQ 有限范围 10bit", colorLabel(C.COLOR_SPACE_BT2020, C.COLOR_TRANSFER_ST2084, C.COLOR_RANGE_LIMITED, 10))
        assertEquals("BT.709 SDR 全范围 8bit", colorLabel(C.COLOR_SPACE_BT709, C.COLOR_TRANSFER_SDR, C.COLOR_RANGE_FULL, 8))
        assertEquals("色域未知 传递未知 范围未知", colorLabel(-1, -1, -1, -1))
    }
}

package blbl.cat3399.feature.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioOutputPolicyTest {
    @Test
    fun preferencesRoundTripAndUnknownValuesUseAuto() {
        AudioOutputMode.entries.forEach { assertEquals(it, AudioOutputMode.fromPrefValue(it.prefValue)) }
        assertEquals(AudioOutputMode.Auto, AudioOutputMode.fromPrefValue("unknown"))
    }

    @Test
    fun pcmOnlyBlocksCompressedSinkInputNotDecodedPcm() {
        val policy = AudioOutputPolicy(AudioOutputMode.Pcm, balanceEnabled = false)
        assertFalse(policy.allowsSinkFormat("audio/eac3-joc"))
        assertFalse(policy.allowsSinkFormat("audio/ac3"))
        assertTrue(policy.allowsSinkFormat("audio/raw"))
        assertFalse(policy.retryAsPcm("audio/ac3"))
    }

    @Test
    fun autoHonorsBalanceButPassthroughPrioritizesTheDeviceAtNormalSpeed() {
        val auto = AudioOutputPolicy(AudioOutputMode.Auto, balanceEnabled = false)
        assertTrue(auto.allowsSinkFormat("audio/eac3"))
        auto.balanceEnabled = true
        assertFalse(auto.allowsSinkFormat("audio/eac3"))
        val direct = AudioOutputPolicy(AudioOutputMode.Passthrough, balanceEnabled = true)
        assertTrue(direct.allowsSinkFormat("audio/eac3"))
        direct.normalSpeed = false
        assertFalse(direct.allowsSinkFormat("audio/eac3"))
        assertTrue(direct.allowsSinkFormat("audio/raw"))
        direct.normalSpeed = true
        assertTrue(direct.allowsSinkFormat("audio/eac3"))
    }

    @Test
    fun retriesOnlyAnEncodedOutputFailureAndOnlyOncePerSource() {
        val policy = AudioOutputPolicy(AudioOutputMode.Passthrough, balanceEnabled = false)
        assertFalse(policy.retryAsPcm(null))
        assertFalse(policy.retryAsPcm("audio/raw"))
        assertTrue(policy.retryAsPcm("audio/ac3"))
        assertFalse(policy.retryAsPcm("audio/ac3"))
        assertFalse(policy.allowsSinkFormat("audio/ac3"))
        assertTrue(policy.allowsSinkFormat("audio/raw"))
        policy.resetForSource()
        assertTrue(policy.allowsSinkFormat("audio/ac3"))
    }

    @Test
    fun jocFailureStaysOnPcmAcrossSpeedAndBalanceChangesUntilSourceReset() {
        val policy = AudioOutputPolicy(AudioOutputMode.Auto, balanceEnabled = false)
        assertTrue(policy.retryAsPcm("audio/eac3-joc"))
        policy.normalSpeed = false
        policy.balanceEnabled = true
        assertEquals("压缩音频输出失败", policy.pcmReason)
        policy.normalSpeed = true
        policy.balanceEnabled = false
        assertFalse(policy.allowsSinkFormat("audio/eac3-joc"))
        assertFalse(policy.retryAsPcm("audio/eac3"))
        assertTrue(policy.allowsSinkFormat("audio/raw"))
        policy.resetForSource()
        assertTrue(policy.allowsSinkFormat("audio/eac3-joc"))
    }

    @Test
    fun sourceResetDoesNotOverrideSpeedOrBalanceOrConsumeRetry() {
        val policy = AudioOutputPolicy(AudioOutputMode.Auto, balanceEnabled = true)
        policy.normalSpeed = false
        policy.resetForSource()
        assertEquals("倍速播放", policy.pcmReason)
        assertFalse(policy.retryAsPcm("audio/eac3-joc"))
        policy.normalSpeed = true
        assertEquals("音量均衡", policy.pcmReason)
        assertFalse(policy.allowsSinkFormat("audio/eac3-joc"))
        assertTrue(policy.allowsSinkFormat("audio/raw"))
        policy.balanceEnabled = false
        assertTrue(policy.retryAsPcm("audio/eac3-joc"))
    }

    @Test
    fun onlyConfirmedEncodedNonOffloadedTracksAreReportedAsPassthrough() {
        assertEquals("系统直通", audioOutputRoute(C.ENCODING_E_AC3_JOC, false, null))
        assertEquals("硬件卸载", audioOutputRoute(C.ENCODING_E_AC3, true, null))
        assertEquals("PCM 解码（音量均衡）", audioOutputRoute(C.ENCODING_PCM_16BIT, false, "音量均衡"))
        assertTrue(audioOutputRoute(C.ENCODING_PCM_FLOAT, false, null).contains("未提供直通路径"))
        assertEquals("路径未知", audioOutputRoute(C.ENCODING_INVALID, false, null))
    }
}

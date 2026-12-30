package blbl.cat3399.core.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ApkMirrorTest {
    @get:Rule val temp = TemporaryFolder()
    private val apk = "https://github.com/UTwelve/NewBiL/releases/download/v0.1.36/NewBiL-v0.1.36.apk"
    private val proxy = "https://gh-proxy.com/"
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val manifest = """{"version":"0.1.36","versionCode":136,"sha256":"$hash"}"""
    private val update = ApkUpdater.parseManifest(manifest, mirrored = false).versions.single()

    @Test
    fun automaticRequiresOptInAndDeduplicatesCurrentMirror() {
        val presetUrls = listOf(apk, "https://ghproxy.net/$apk", proxy + apk)
        val custom = "https://mirror.example/"
        assertEquals(listOf(apk), ApkUpdater.sources("", "0.1.36", false))
        assertEquals(listOf(apk, proxy + apk), ApkUpdater.sources(proxy, "0.1.36", false))
        assertEquals(presetUrls, ApkUpdater.sources(proxy, "0.1.36", false, automatic = true))
        assertEquals(presetUrls + (custom + apk), ApkUpdater.sources(custom, "0.1.36", false, automatic = true))
        assertEquals(1, ApkUpdater.sources(proxy, debug = true, automatic = true).size)
        assertNull(ApkUpdater.mirrorPrefix("auto"))
    }

    @Test
    fun wrappedAssetsMustStayOnChosenMirrorWithExactHttpsAssetHost() {
        val origin = (proxy + apk).toHttpUrl()
        val asset = "https://release-assets.githubusercontent.com/a?sig=x"
        assertTrue(ApkUpdater.allowedRedirect(origin, (proxy + asset).toHttpUrl()))
        assertFalse(ApkUpdater.allowedRedirect(apk.toHttpUrl(), (proxy + asset).toHttpUrl()))
        for (url in listOf(
            "https://ghproxy.net/$asset", "${proxy}http://release-assets.githubusercontent.com/a",
            "${proxy}https://release-assets.githubusercontent.com.example/a", "${proxy}https://release-assets.githubusercontent.com@other.example/a",
            "${proxy}https://release-assets.githubusercontent.com:443/a", "${proxy}https://raw.githubusercontent.com/a",
            "https://user@gh-proxy.com/$asset", "https://gh-proxy.com:8443/$asset",
        )) assertFalse(url, ApkUpdater.allowedRedirect(origin, url.toHttpUrl()))
    }

    @Test
    fun probesAreBoundedAndTimeoutOrFailureDoesNotWin() = runTest {
        var active = 0
        var peak = 0
        val results = ApkUpdater.probeSources(listOf("slow", "bad", "good", "timeout", "good")) {
            peak = maxOf(peak, ++active)
            try {
                delay(10)
                if (it == "bad") throw IOException()
                if (it == "timeout") delay(10_000)
                it
            } finally {
                active--
            }
        }
        assertEquals(3, peak)
        assertEquals(0, active)
        assertEquals(4, results.size)
        assertEquals(setOf("good", "slow"), results.take(2).map { it.value }.toSet())
        assertTrue(results.takeLast(2).all { it.millis == null })
    }

    @Test
    fun cancelledProbeIsNotReportedAsNetworkFailure() {
        assertThrows(CancellationException::class.java) {
            runBlocking { ApkUpdater.probeSources<Unit>(listOf(apk)) { throw CancellationException() } }
        }
    }

    private fun response(code: Int, bytes: ByteArray, length: Long = bytes.size.toLong(), range: String? = null): Response =
        Response.Builder().request(Request.Builder().url(apk).build()).protocol(Protocol.HTTP_1_1)
            .code(code).message("test").header("Content-Length", length.toString())
            .apply { if (range != null) header("Content-Range", range) }
            .body(Buffer().write(bytes).asResponseBody(contentLength = length)).build()

    @Test
    fun onlyBoundedApkSamplesCountAsWorking() {
        val sample = ByteArray(ApkTransfer.SAMPLE.toInt())
        assertThrows(IllegalStateException::class.java) { ApkTransfer.checkSample(response(200, sample)) }
        byteArrayOf(0x50, 0x4b, 3, 4).copyInto(sample)
        ApkTransfer.checkSample(response(206, sample, range = "bytes 0-65535/99999"))
        ApkTransfer.checkSample(response(200, sample, 99999))
        assertThrows(IllegalStateException::class.java) { ApkTransfer.checkSample(response(206, sample, range = "bytes 1-65536/99999")) }
        assertThrows(IOException::class.java) { ApkTransfer.checkSample(response(200, sample.copyOf(5), 99999)) }
    }

    private fun interrupted(dir: File, selected: ApkUpdater.RemoteUpdate = update): ApkTransfer {
        assertThrows(IllegalStateException::class.java) {
            runBlocking { ApkTransfer(dir, selected).receive(response(200, "a".toByteArray(), 3)) {} }
        }
        return ApkTransfer(dir, selected)
    }

    @Test
    fun exactRangeResumesAndRechecksFullDigest() = runBlocking {
        val transfer = interrupted(temp.newFolder())
        assertEquals("bytes=1-", transfer.range)
        val file = checkNotNull(transfer.receive(response(206, "bc".toByteArray(), range = "bytes 1-2/3")) {})
        assertEquals("abc", file.readText())
        ApkInstaller.checkDigest(file, hash)
    }

    @Test
    fun untrustedMissingOrChangedDigestCannotResume() {
        val mirrored = ApkUpdater.parseManifest(manifest, mirrored = true).versions.single()
        for (selected in listOf(mirrored, update.copy(sha256 = null), update.copy(sha256 = "bad"))) {
            val dir = temp.newFolder()
            assertNull(interrupted(dir, selected).range)
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        }
        val dir = temp.newFolder()
        interrupted(dir)
        assertNull(ApkTransfer(dir, update.copy(sha256 = "1".repeat(64))).range)
    }

    @Test
    fun invalidRangesNeverAppendAndIgnoredRangeRestarts() = runBlocking {
        val bytes = "bc".toByteArray()
        val valid = response(206, bytes, range = "bytes 1-2/3")
        for (bad in listOf(
            response(416, byteArrayOf()), response(206, bytes), response(206, bytes, range = "bytes 0-1/3"),
            response(206, bytes, range = "bytes 1-2/4"), response(206, bytes, range = "bytes 1-2/*"),
            response(206, bytes, range = "bytes 1-3/3"), response(206, bytes, 3, "bytes 1-2/3"),
            valid.newBuilder().addHeader("Content-Range", "bytes 1-2/3").build(),
            valid.newBuilder().addHeader("Content-Encoding", "gzip").build(),
            valid.newBuilder().addHeader("Transfer-Encoding", "chunked").build(),
        )) {
            val dir = temp.newFolder()
            assertNull(interrupted(dir).receive(bad) {})
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        }
        val full = interrupted(temp.newFolder()).receive(response(200, "abc".toByteArray())) {}
        assertEquals("abc", full?.readText())
    }
}

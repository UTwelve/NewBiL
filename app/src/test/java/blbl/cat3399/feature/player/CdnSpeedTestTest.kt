package blbl.cat3399.feature.player

import blbl.cat3399.core.api.BiliApiSource
import blbl.cat3399.core.api.video.VideoMediaRequestProfile
import blbl.cat3399.core.api.video.VideoPlayKind
import blbl.cat3399.core.api.video.VideoPlayRequest
import blbl.cat3399.core.api.video.VideoPlayStream
import blbl.cat3399.core.api.video.VideoProgressiveStream
import blbl.cat3399.core.prefs.AppPrefs
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CdnSpeedTestTest {
    private val standard = "https://upos.example.bilivideo.com/track"
    private val mcdn = "https://a.mcdn.bilivideo.cn:4483/track"

    @Test fun targetsOnlyIncludeTheFirstTrustedHostForEachFamily() {
        val sample = CdnSpeedTest.sampleFor(VideoMediaRequestProfile.APP, listOf(
            "https://mcdn.bilivideo.com.invalid/track", "https://unrelated.test/?bilivideo.com",
            "http://a.bilivideo.com/track", "https://name@a.bilivideo.cn/track", standard, "$standard/2", mcdn,
        ))
        assertEquals(mapOf(AppPrefs.PLAYER_CDN_BILIVIDEO to standard, AppPrefs.PLAYER_CDN_MCDN to mcdn), sample.urls)
        assertEquals(VideoMediaRequestProfile.APP, sample.profile)
    }

    @Test fun neverCombinesUrlsFromDifferentTracks() {
        val stream = VideoPlayStream(
            BiliApiSource.WEB, VideoPlayRequest(VideoPlayKind.UGC), null, null,
            listOf(VideoProgressiveStream(listOf(standard), null), VideoProgressiveStream(listOf(mcdn), null)),
            emptyList(), emptyList(), null, null,
        )
        assertEquals(1, CdnSpeedTest.selectSample(stream)?.urls?.size)
        val both = VideoProgressiveStream(listOf(standard, mcdn), null)
        assertEquals(2, CdnSpeedTest.selectSample(stream.copy(progressive = stream.progressive + both))?.urls?.size)
    }

    @Test fun convertsBytesAndNanosecondsToDecimalMegabits() {
        val result = CdnSpeedTest.Result(45L, 1_500_000, 1_000_000_000L)
        assertEquals(12.0, result.mbps, 0.000001)
        assertTrue(result.label().contains("45 ms"))
    }

    @Test fun requiresComparableValidSamplesAndAMeaningfulLead() {
        val slow = CdnSpeedTest.Result(10, 256 * 1024, 2_000_000_000L)
        val fast = slow.copy(elapsedNanos = 1_000_000_000L)
        fun pick(a: CdnSpeedTest.Result, b: CdnSpeedTest.Result) =
            CdnSpeedTest.recommend(mapOf("bilivideo" to a, "mcdn" to b))
        assertEquals("mcdn", pick(slow, fast))
        assertEquals("bilivideo", pick(fast, slow))
        assertEquals(null, CdnSpeedTest.recommend(mapOf("mcdn" to fast)))
        assertEquals(null, pick(slow, fast.copy(bytes = 200_000)))
        assertEquals(null, pick(slow, fast.copy(elapsedNanos = 0)))
        assertEquals(null, pick(fast, fast.copy(elapsedNanos = 1_020_000_000L)))
        assertEquals(null, pick(slow.copy(bytes = 1024), fast.copy(bytes = 1024)))
    }

    @Test fun expiredOrAbsentAutomaticLineFallsBackWithoutDroppingCandidates() {
        val hint = CdnSpeedTest.Recommendation("mcdn", 10L)
        val hosts = listOf("other", "a.bilivideo.com", "mcdn.bilivideo.cn", "b.bilivideo.com")
        fun ordered(candidates: List<String>, now: Long) = CdnSpeedTest.order(candidates, "bilivideo", hint.current(now)) { it }
        assertEquals(listOf(hosts[2], hosts[0], hosts[1], hosts[3]), ordered(hosts, 20L))
        assertEquals(listOf(hosts[1], hosts[3], hosts[0], hosts[2]), ordered(hosts, 1_800_000_000_010L))
        assertEquals(listOf(hosts[1], hosts[0]), ordered(hosts.take(2), 20L))
    }

    private fun mock(code: Int, type: String, count: Int, start: Int = 0) = OkHttpClient.Builder()
        .addInterceptor { chain ->
            assertEquals("bytes=0-2097151", chain.request().header("Range"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("sample")
                .header("Content-Range", "bytes $start-${count + start - 1}/8000000")
                .body(ByteArray(count).toResponseBody(type.toMediaType())).build()
        }.build()

    @Test fun boundedReadHandlesPartialAndFullResponses() = runBlocking {
        val partial = CdnSpeedTest.measure(mock(206, "video/mp4", 256 * 1024), standard)
        assertEquals(256 * 1024, partial.bytes)
        val full = CdnSpeedTest.measure(mock(200, "application/octet-stream", 3 * 1024 * 1024), standard)
        assertEquals(CdnSpeedTest.SAMPLE_BYTES, full.bytes)
    }

    @Test fun errorsAndNonMediaCannotLookLikeFastLines() = runBlocking {
        for (client in listOf(mock(403, "video/mp4", 140000), mock(200, "text/html", 140000),
            mock(206, "video/mp4", 2048), mock(206, "video/mp4", 140000, 100))) {
            val error = runCatching { CdnSpeedTest.measure(client, standard) }.exceptionOrNull()
            assertTrue(error is IOException)
        }
    }
}

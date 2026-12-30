package blbl.cat3399.feature.player

import blbl.cat3399.core.account.AccountSessionStore
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.api.video.VideoMediaRequestProfile
import blbl.cat3399.core.api.video.VideoPlayKind
import blbl.cat3399.core.api.video.VideoPlayRequest
import blbl.cat3399.core.api.video.VideoPlayStream
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.prefs.AppPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal fun playbackCdn(host: String): String? = when {
    !host.contains("bilivideo") -> null
    host.contains("mcdn") -> AppPrefs.PLAYER_CDN_MCDN
    else -> AppPrefs.PLAYER_CDN_BILIVIDEO
}

internal object CdnSpeedTest {
    const val SAMPLE_BYTES = 2 * 1024 * 1024
    private const val MIN_BYTES = 128 * 1024
    private val lines = listOf(AppPrefs.PLAYER_CDN_BILIVIDEO, AppPrefs.PLAYER_CDN_MCDN)

    // Re-request a recent public video, never persist its signed playback URLs.
    private class Recent(val owner: AccountSessionStore.Session, val request: VideoPlayRequest)
    @Volatile private var recent: Recent? = null

    fun remember(owner: AccountSessionStore.Session, stream: VideoPlayStream) {
        val request = stream.request
        if (request.kind == VideoPlayKind.UGC && !request.tryLook && stream.hasPlayableStream() && owner === BiliClient.accounts.session) {
            recent = Recent(owner, request)
        }
    }

    internal class Sample(val profile: VideoMediaRequestProfile, val urls: Map<String, String>)

    internal fun sampleFor(profile: VideoMediaRequestProfile, urls: List<String>): Sample {
        val selected = mutableMapOf<String, String>()
        for (url in urls) {
            val parsed = url.trim().toHttpUrlOrNull() ?: continue
            if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) continue
            if (!parsed.host.endsWith(".bilivideo.com") && !parsed.host.endsWith(".bilivideo.cn")) continue
            val line = playbackCdn(parsed.host) ?: continue
            if (line !in selected) selected[line] = parsed.toString()
        }
        return Sample(profile, selected)
    }

    internal fun selectSample(stream: VideoPlayStream): Sample? {
        // Compare the same bytes from a single representation, never mix codecs or qualities.
        val samples = stream.dash?.videos.orEmpty().map { sampleFor(it.mediaRequestProfile, it.urls) } +
            stream.progressive.map { sampleFor(it.mediaRequestProfile, it.urls) }
        return samples.maxByOrNull { it.urls.size }?.takeIf { it.urls.isNotEmpty() }
    }

    private suspend fun resolveSample(owner: AccountSessionStore.Session): Sample? {
        val last = recent?.takeIf { it.owner === owner }?.request
        if (last != null) {
            try {
                selectSample(BiliApi.playUrl(last))?.let { return it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The previous video may no longer be available.
            }
        }
        val card = BiliApi.popular(ps = 10).firstOrNull {
            !it.isChargingArc && it.epId == null && it.bvid.isNotBlank() && (it.aid ?: 0) > 0 && (it.cid ?: 0) > 0
        } ?: return null
        return selectSample(BiliApi.playUrl(VideoPlayRequest(VideoPlayKind.UGC, card.bvid, card.aid, card.cid)))
    }

    internal data class Result(val firstByteMs: Long, val bytes: Int, val elapsedNanos: Long) {
        val mbps: Double get() = bytes * 8000.0 / elapsedNanos.coerceAtLeast(1L)
        fun label(): String = String.format(Locale.US, "%.1f Mbps · 首包 %d ms", mbps, firstByteMs)
    }

    data class Report(val message: String, val faster: String? = null)

    internal fun recommend(results: Map<String, Result>): String? {
        val standard = results[AppPrefs.PLAYER_CDN_BILIVIDEO] ?: return null
        val mcdn = results[AppPrefs.PLAYER_CDN_MCDN] ?: return null
        if (standard.bytes != mcdn.bytes || standard.bytes !in MIN_BYTES..SAMPLE_BYTES ||
            standard.elapsedNanos <= 0 || mcdn.elapsedNanos <= 0) return null
        return when {
            standard.mbps > mcdn.mbps * 1.05 -> AppPrefs.PLAYER_CDN_BILIVIDEO
            mcdn.mbps > standard.mbps * 1.05 -> AppPrefs.PLAYER_CDN_MCDN
            else -> null
        }
    }

    // A short-lived hint, never a persisted override of the user's preference.
    internal class Recommendation(val line: String, private val measuredAt: Long) {
        fun current(now: Long): String? = line.takeIf { now - measuredAt in 0L until TimeUnit.MINUTES.toNanos(30) }
    }

    @Volatile private var latest: Recommendation? = null

    fun clearRecommendation() { latest = null }

    fun automaticLine(): String? = latest?.current(System.nanoTime())

    fun order(candidates: List<String>, manual: String, automatic: String?, hostOf: (String) -> String): List<String> {
        val families = candidates.associateWith { playbackCdn(hostOf(it)) }
        val preferred = automatic?.takeIf { it in families.values } ?: manual
        val (first, rest) = candidates.partition { families[it] == preferred }
        return first + rest
    }

    internal suspend fun measure(client: OkHttpClient, url: String): Result = coroutineScope {
        val request = Request.Builder().url(url)
            .header("Range", "bytes=0-${SAMPLE_BYTES - 1}")
            .header("Accept-Encoding", "identity")
            .header("Cache-Control", "no-cache")
            .build()
        val call = client.newCall(request)
        call.timeout().timeout(9, TimeUnit.SECONDS)
        val canceller = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            val start = System.nanoTime()
            call.execute().use { response ->
                if (response.code != 206 && response.code != 200) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Empty response")
                val type = body.contentType()
                if (type?.type != "video" && type?.subtype !in setOf("octet-stream", "mp4")) throw IOException("Not media")
                if (response.code == 206 && response.header("Content-Range")?.startsWith("bytes 0-") != true) {
                    throw IOException("Invalid byte range")
                }
                val input = body.byteStream()
                val buffer = ByteArray(16 * 1024)
                var bytes = 0
                var first = 0L
                while (bytes < SAMPLE_BYTES) {
                    ensureActive()
                    val n = input.read(buffer, 0, minOf(buffer.size, SAMPLE_BYTES - bytes))
                    if (n <= 0) break
                    if (bytes == 0) first = System.nanoTime() - start
                    bytes += n
                }
                val elapsed = System.nanoTime() - start
                if (bytes < MIN_BYTES || (bytes < SAMPLE_BYTES && body.contentLength() > bytes)) throw IOException("Short sample")
                Result(first / 1_000_000, bytes, elapsed)
            }
        } finally {
            canceller.cancel()
        }
    }

    suspend fun run(onLine: (String) -> Unit): Report {
        clearRecommendation()
        val owner = BiliClient.accounts.session
        val report = withContext(Dispatchers.IO + owner) {
            val sample = withTimeoutOrNull(15_000L) { resolveSample(owner) }
                ?: return@withContext Report("没有取得可测速的视频线路，请先播放一条普通视频后重试。")
            val upstream = when (sample.profile) {
                VideoMediaRequestProfile.WEB -> BiliClient.cdnOkHttp
                VideoMediaRequestProfile.APP -> BiliClient.appCdnOkHttp
            }
            val client = upstream.newBuilder().cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).retryOnConnectionFailure(false).cache(null).build()
            val results = mutableListOf<String>()
            val measured = mutableMapOf<String, Result>()
            for (line in lines) {
                ensureActive()
                if (owner !== BiliClient.accounts.session) throw CancellationException()
                val url = sample.urls[line]
                if (url == null) {
                    results += "$line：本次未提供"
                    continue
                }
                onLine(line)
                val text = try {
                    measure(client, url).also { measured[line] = it }.label()
                } catch (_: IOException) {
                    ensureActive()
                    "超时或样本不可用"
                }
                results += "$line：$text"
            }
            val faster = recommend(measured)
            val advice = when {
                faster != null -> "推荐 $faster（同轨实测更快）。"
                measured.size < 2 || measured.values.map { it.bytes }.distinct().size != 1 -> "同轨有效样本不足，暂不推荐。"
                else -> "两条线路速度接近，暂不推荐。"
            }
            Report(results.joinToString("\n") + "\n\n$advice 速度含连接耗时，仅代表本次点播样本。", faster)
        }
        currentCoroutineContext().ensureActive()
        if (owner !== BiliClient.accounts.session) throw CancellationException()
        latest = report.faster?.let { Recommendation(it, System.nanoTime()) }
        return report
    }
}

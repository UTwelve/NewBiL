package blbl.cat3399.core.update

import android.content.Context
import blbl.cat3399.BuildConfig
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.net.ipv4OnlyDns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

object ApkUpdater {
    private const val REPOSITORY = "UTwelve/NewBiL"
    private const val RELEASES_URL = "https://api.github.com/repos/$REPOSITORY/releases"
    private const val RELEASES = "https://github.com/$REPOSITORY/releases"
    private const val MANIFEST = "$RELEASES/latest/download/NewBiL-update.json"
    private const val MAX_METADATA = 1024L * 1024
    internal val mirrorPresets = listOf("https://ghproxy.net/", "https://gh-proxy.com/")
    private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")
    private val probeSlots = Semaphore(3)
    private val releaseVersion = Regex("""(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}""")
    private val digest = Regex("[A-Fa-f0-9]{64}")
    private const val COOLDOWN_MS = 5_000L

    @Volatile
    private var lastStartedAtMs: Long = 0L

    // Separate from BiliClient: no account cookies, authorization, device IDs or referer.
    private val okHttpLazy = lazy {
        OkHttpClient.Builder()
            .dns(ipv4OnlyDns { BiliClient.prefs.ipv4OnlyEnabled })
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun evictConnections() {
        if (okHttpLazy.isInitialized()) okHttpLazy.value.connectionPool.evictAll()
    }

    sealed class Progress {
        data object Testing : Progress()
        data class Connecting(val host: String, val retry: Boolean) : Progress()
        data object Verifying : Progress()

        data class Downloading(
            val downloadedBytes: Long,
            val totalBytes: Long?,
            val bytesPerSecond: Long,
        ) : Progress() {
            val percent: Int? =
                totalBytes?.takeIf { it > 0 }?.let { total ->
                    ((downloadedBytes.toDouble() / total.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
                }

            val hint: String =
                buildString {
                    if (totalBytes != null && totalBytes > 0) {
                        append("${formatBytes(downloadedBytes)} / ${formatBytes(totalBytes)}")
                    } else {
                        append(formatBytes(downloadedBytes))
                    }
                    if (bytesPerSecond > 0) append("（${formatBytes(bytesPerSecond)}/s）")
                }
        }
    }

    data class RemoteUpdate(
        val versionName: String,
        val changelog: String,
        val versions: List<RemoteUpdate> = emptyList(),
        val sha256: String? = null,
        val versionCode: Long? = null,
        val officialDigest: Boolean = false,
    ) {
        val displayChangelog: String
            get() = changelog.ifBlank { "暂无更新日志" }
    }

    fun markStarted(nowMs: Long = System.currentTimeMillis()) {
        lastStartedAtMs = nowMs
    }

    fun cooldownLeftMs(nowMs: Long = System.currentTimeMillis()): Long {
        return (lastStartedAtMs + COOLDOWN_MS - nowMs).coerceAtLeast(0)
    }

    internal fun mirrorPrefix(raw: String): String? {
        val value = raw.trim()
        if (value.length > 262 || !value.matches(Regex("""https://(?:[A-Za-z0-9-]{1,63}\.)+[A-Za-z]{2,63}/?"""))) return null
        return value.toHttpUrlOrNull()?.toString()
    }

    private fun validVersion(version: String) = releaseVersion.matches(version) && version != "0.1.29"

    private fun apkUrlFor(version: String, debug: Boolean): String {
        require(validVersion(version)) { "无效的更新版本" }
        val suffix = if (debug) "-debug" else ""
        return "$RELEASES/download/v$version/NewBiL-v$version$suffix.apk"
    }

    internal fun sources(mirror: String, version: String? = null, debug: Boolean = BuildConfig.DEBUG, automatic: Boolean = false): List<String> {
        if (version == null && debug) return listOf(RELEASES_URL)
        val direct = if (version == null) MANIFEST else apkUrlFor(version, debug)
        return buildList {
            if (version == null) add(RELEASES_URL)
            add(direct)
            if (automatic) mirrorPresets.forEach { add(it + direct) }
            mirrorPrefix(mirror)?.let { add(it + direct) }
        }.distinct()
    }

    internal fun allowedRedirect(origin: HttpUrl, next: HttpUrl): Boolean {
        if (!next.isHttps || next.port != 443 || next.username.isNotEmpty() || next.password.isNotEmpty()) return false
        if (origin.host == "api.github.com") return false
        // GitHub's signed asset URLs are opaque. All other hops must keep the chosen asset.
        if (next.host in assetHosts) return true
        if (origin.host == next.host && origin.encodedPath.startsWith("/https://github.com/") &&
            assetHosts.any { next.encodedPath.startsWith("/https://$it/") }) return true
        fun githubPath(url: HttpUrl): String? = when {
            url.host == "github.com" -> url.encodedPath
            url.host == origin.host && url.encodedPath.startsWith("/https://github.com/") -> url.encodedPath.removePrefix("/https://github.com")
            else -> null
        }
        val source = githubPath(origin) ?: return false
        val target = githubPath(next) ?: return false
        if (target == source) return true
        val prefix = "/$REPOSITORY/releases/download/v"
        val suffix = "/NewBiL-update.json"
        return source == MANIFEST.toHttpUrl().encodedPath && target.startsWith(prefix) && target.endsWith(suffix) &&
            validVersion(target.removePrefix(prefix).removeSuffix(suffix))
    }

    // Cancellation also interrupts an in-flight body read, not just the connection handshake.
    private suspend fun <T> read(url: String, metadata: Boolean, range: String? = null, consume: suspend (Response) -> T): T = coroutineScope {
        val origin = url.toHttpUrl()
        var next = origin
        repeat(5) {
            ensureActive()
            val request = Request.Builder().url(next).header("Cache-Control", "no-cache").apply {
                if (!metadata) header("Accept-Encoding", "identity")
                if (range != null) header("Range", range)
            }.get().build()
            val call = okHttpLazy.value.newCall(request)
            call.timeout().timeout(if (metadata) 12L else 600L, TimeUnit.SECONDS)
            val canceller = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                call.execute().use { response ->
                    if (response.isRedirect) {
                        next = response.header("Location")?.let { next.resolve(it) }
                            ?.takeIf { allowedRedirect(origin, it) } ?: throw IOException("更新地址异常")
                    } else {
                        if (response.code != 200 && !(range != null && (response.code == 206 || response.code == 416))) {
                            throw IOException("HTTP ${response.code}")
                        }
                        return@coroutineScope consume(response)
                    }
                }
            } finally {
                canceller.cancel()
            }
        }
        throw IOException("更新地址跳转过多")
    }

    internal suspend fun <T> firstAvailable(urls: List<String>, attempt: suspend (String) -> T): T {
        var failure: Exception? = null
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            try {
                return attempt(url)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                failure = e
            }
        }
        throw failure ?: IOException("没有可用的更新源")
    }

    private suspend fun readMetadata(url: String): RemoteUpdate = read(url, metadata = true) { response ->
        val body = response.body ?: throw IOException("更新内容为空")
        check(body.contentLength() <= MAX_METADATA && !body.source().request(MAX_METADATA + 1))
        val raw = body.string()
        if (url == RELEASES_URL) parseReleases(raw) else parseManifest(raw, mirrored = url != MANIFEST)
    }

    suspend fun fetchLatestUpdate(): RemoteUpdate = withContext(Dispatchers.IO) {
        try {
            val prefs = BiliClient.prefs
            val automatic = prefs.autoUpdateMirror
            val urls = sources(prefs.updateMirror, automatic = automatic)
            if (!automatic || urls.size == 1) return@withContext firstAvailable(urls, ::readMetadata)
            firstAvailable(urls.take(2)) { url ->
                if (url == RELEASES_URL) return@firstAvailable readMetadata(url)
                val manifests = probeSources(urls.drop(1), ::readMetadata)
                // A faster third party cannot override an available official digest.
                manifests.firstOrNull { it.url == MANIFEST }?.value ?: manifests.firstNotNullOf { it.value }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            throw IOException("无法获取更新，请检查网络或设置 GitHub 更新镜像")
        }
    }

    internal fun parseManifest(raw: String, mirrored: Boolean): RemoteUpdate {
        val manifest = JSONObject(raw)
        val version = manifest.getString("version")
        val code = manifest.get("versionCode")
        val hash = manifest.getString("sha256")
        require(validVersion(version) && code is Int && code > 0 && digest.matches(hash))
        val notes = if (mirrored) "版本信息来自镜像，安装前将核对应用签名、版本和文件摘要。" else manifest.optString("changelog").trim()
        val update = RemoteUpdate(version, notes, sha256 = hash.lowercase(), versionCode = code.toLong(), officialDigest = !mirrored)
        return update.copy(versions = listOf(update))
    }

    internal fun parseReleases(raw: String, debug: Boolean = BuildConfig.DEBUG): RemoteUpdate {
        val releases = JSONArray(raw)
        val versions = (0 until releases.length()).mapNotNull { i ->
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) return@mapNotNull null
            val tag = release.optString("tag_name")
            val version = tag.removePrefix("v")
            if (!tag.startsWith("v") || !validVersion(version)) return@mapNotNull null
            val assets = release.optJSONArray("assets") ?: return@mapNotNull null
            val expected = apkUrlFor(version, debug)
            val asset = (0 until assets.length()).asSequence().map { assets.getJSONObject(it) }.firstOrNull {
                it.optString("state") == "uploaded" && it.optString("browser_download_url") == expected
            } ?: return@mapNotNull null
            val hash = if (asset.isNull("digest")) null else {
                val value = asset.getString("digest")
                require(value.startsWith("sha256:") && digest.matches(value.substringAfter(':')))
                value.substringAfter(':').lowercase()
            }
            val notes = if (release.isNull("body")) "" else release.optString("body").trim()
            // A release may include the complete Markdown changelog rather than just its own notes.
            val section = if (notes.startsWith("#")) runCatching { parseChangelog(notes) }.getOrNull() else null
            RemoteUpdate(version, section?.versions?.firstOrNull { it.versionName == version }?.changelog ?: notes, sha256 = hash, officialDigest = hash != null)
        }.sortedWith { a, b -> compareVersion(parseVersion(b.versionName).orEmpty(), parseVersion(a.versionName).orEmpty()) }
        return versions.firstOrNull()?.copy(versions = versions) ?: RemoteUpdate(BuildConfig.VERSION_NAME, "")
    }

    internal fun parseChangelog(raw: String): RemoteUpdate {
        val versions = parseChangelogVersions(raw)
        return versions.first().copy(versions = versions)
    }

    internal fun parseChangelogVersions(raw: String): List<RemoteUpdate> {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
        check(normalized.isNotBlank()) { "更新日志为空" }

        val lines = normalized.lines()
        val allHeadings =
            lines.withIndex()
                .mapNotNull { (index, line) ->
                    parseVersionHeading(line)?.let { heading -> index to heading }
                }
        check(allHeadings.isNotEmpty()) { "未找到版本标题" }

        val versionLevel = allHeadings.first().second.level
        val headings = allHeadings.filter { (_, heading) -> heading.level == versionLevel }
        return headings.mapIndexed { index, (headingIndex, heading) ->
            val nextHeadingIndex = headings.getOrNull(index + 1)?.first ?: lines.size
            val sectionLines =
                lines.subList(headingIndex + 1, nextHeadingIndex)
                    .dropLastWhile { it.isBlank() }
            val changelog =
                sectionLines
                    .joinToString("\n")
                    .trim()

            RemoteUpdate(
                versionName = heading.versionName,
                changelog = changelog,
            )
        }
    }

    private data class VersionHeading(
        val level: Int,
        val versionName: String,
    )

    private fun parseVersionHeading(line: String): VersionHeading? {
        val trimmed = line.trim()
        val match = Regex("""^(#{1,6})\s+\[?v?([0-9]+(?:\.[0-9]+)*(?:[-+][A-Za-z0-9_.-]+)?)\]?(?:\s+.*)?$""").matchEntire(trimmed)
            ?: return null
        val level = match.groupValues[1].length
        val versionName = match.groupValues[2].trim()
        if (parseVersion(versionName) == null) return null
        return VersionHeading(level = level, versionName = versionName)
    }

    fun isRemoteNewer(remoteVersionName: String, currentVersionName: String = BuildConfig.VERSION_NAME): Boolean {
        if (!validVersion(remoteVersionName)) return false
        val remote = parseVersion(remoteVersionName) ?: return false
        val current = parseVersion(currentVersionName) ?: return false
        return compareVersion(remote, current) > 0
    }

    internal data class Probe<T>(val url: String, val millis: Long?, val value: T?)

    internal suspend fun <T : Any> probeSources(urls: List<String>, test: suspend (String) -> T): List<Probe<T>> = coroutineScope {
        urls.distinct().map { url ->
            async {
                probeSlots.withPermit {
                    val start = System.nanoTime()
                    val value = try {
                        withTimeoutOrNull(8_000L) { test(url) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    val millis = value?.let { ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1) }
                    Probe(url, millis, value)
                }
            }
        }.awaitAll().sortedBy { it.millis ?: Long.MAX_VALUE }
    }

    private suspend fun sampleApk(url: String) = read(url, metadata = false, range = "bytes=0-${ApkTransfer.SAMPLE - 1}") {
        ApkTransfer.checkSample(it)
    }

    internal suspend fun testMirrors(mirror: String): String = withContext(Dispatchers.IO) {
        val urls = sources(mirror, debug = false, automatic = true).drop(1)
        val results = probeSources(urls) { url ->
            val version = readMetadata(url).versionName
            sampleApk(url.removeSuffix(MANIFEST) + apkUrlFor(version, debug = false))
        }
        results.joinToString("\n") { result ->
            val time = result.millis?.let { "$it ms" } ?: "不可用"
            "${result.url.toHttpUrl().host}：$time"
        } + "\n\n耗时含正式版清单与 64 KB 安装包样本，不会修改当前设置。"
    }

    internal suspend fun downloadApkToCache(
        context: Context,
        update: RemoteUpdate,
        onProgress: (Progress) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        require(isRemoteNewer(update.versionName)) { "禁止安装旧版本" }
        val dir = File(context.cacheDir, "newbil_updates").apply { mkdirs() }
        val target = File(dir, "update.apk")
        if (target.exists()) {
            onProgress(Progress.Verifying)
            try {
                ApkInstaller.verify(context, target, update)
                return@withContext target
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                check(target.delete()) { "无法替换缓存的更新包" }
            }
        }
        val prefs = BiliClient.prefs
        val automatic = prefs.autoUpdateMirror
        val urls = sources(prefs.updateMirror, update.versionName, automatic = automatic)
        val ordered = if (automatic) {
            onProgress(Progress.Testing)
            val valid = probeSources(urls, ::sampleApk).filter { it.millis != null }.map { it.url }
            // GitHub may ignore or reject a probe; never remove the official fallback.
            (valid + urls.first()).distinct()
        } else urls
        firstAvailable(ordered) { url ->
            onProgress(Progress.Connecting(url.toHttpUrl().host, retry = url != ordered.first()))
            val transfer = ApkTransfer(dir, update)
            suspend fun download(range: String?) = read(url, metadata = false, range = range) { response ->
                transfer.receive(response, onProgress)
            }
            suspend fun verifyAndSave(part: File): File {
                try {
                    ensureActive()
                    onProgress(Progress.Verifying)
                    ApkInstaller.verify(context, part, update)
                    ensureActive()
                    check(part.renameTo(target)) { "无法保存更新包" }
                    return target
                } finally {
                    part.delete()
                }
            }
            val part = download(transfer.range)
            if (part != null) {
                try {
                    return@firstAvailable verifyAndSave(part)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: IllegalStateException) {
                    // A stale prefix must not poison the only working source.
                    if (transfer.range == null) throw e
                }
            }
            verifyAndSave(checkNotNull(download(null)))
        }
    }

    private fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0)
        if (b < 1024) return "${b}B"
        val kb = b / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1fKB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1fMB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2fGB", gb)
    }

    private fun parseVersion(raw: String): List<Int>? {
        val cleaned = raw.trim().removePrefix("v")
        val digitsOnly =
            cleaned.takeWhile { ch ->
                ch.isDigit() || ch == '.'
            }
        if (digitsOnly.isBlank()) return null
        val parts = digitsOnly.split('.').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        return nums
    }

    private fun compareVersion(a: List<Int>, b: List<Int>): Int {
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            val ai = a.getOrElse(i) { 0 }
            val bi = b.getOrElse(i) { 0 }
            if (ai != bi) return ai.compareTo(bi)
        }
        return 0
    }
}

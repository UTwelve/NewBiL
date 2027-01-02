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

object ApkUpdater {
    private const val REPOSITORY = "UTwelve/NewBiL"
    private const val RELEASES_URL = "https://api.github.com/repos/$REPOSITORY/releases"
    private const val RELEASES = "https://github.com/$REPOSITORY/releases"
    private const val MANIFEST = "$RELEASES/latest/download/NewBiL-update.json"
    private const val MIRROR_NOTES = "版本信息来自镜像，安装前将核对应用签名、版本和文件摘要。"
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
        data object CheckingCache : Progress()
        data object Verifying : Progress()
        data object Restarting : Progress()

        data class Downloading(
            val downloadedBytes: Long,
            val totalBytes: Long?,
            val bytesPerSecond: Long,
        ) : Progress() {
            val percent: Int? =
                totalBytes?.takeIf { it > 0 }?.let { total ->
                    // Report completion only after EOF and a successful file close.
                    (downloadedBytes * 100L / total).coerceIn(0L, 99L).toInt()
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
        val prerelease: Boolean = false,
    ) {
        val displayVersion: String
            get() = if (prerelease) "$versionName（测试版）" else versionName

        val displayChangelog: String
            get() = changelog.ifBlank { "暂无更新日志" }

        internal fun availableVersions(includePrereleases: Boolean, current: String = BuildConfig.VERSION_NAME): List<RemoteUpdate> {
            if (prerelease && !includePrereleases) return emptyList()
            return versions.ifEmpty { listOf(this) }.filter {
                (includePrereleases || !it.prerelease) && isRemoteNewer(it.versionName, current)
            }
        }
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

    internal fun apkFileName(version: String, debug: Boolean = BuildConfig.DEBUG): String {
        require(validVersion(version)) { "无效的更新版本" }
        val suffix = if (debug) "-debug" else ""
        return "NewBiL-v$version$suffix.apk"
    }

    private fun apkUrlFor(version: String, debug: Boolean): String =
        "$RELEASES/download/v$version/${apkFileName(version, debug)}"

    internal fun sources(
        mirror: String,
        version: String? = null,
        debug: Boolean = BuildConfig.DEBUG,
        automatic: Boolean = false,
        includePrereleases: Boolean = false,
    ): List<String> {
        // GitHub's /latest manifest can never establish the latest prerelease.
        val direct = when {
            version != null -> apkUrlFor(version, debug)
            includePrereleases -> RELEASES_URL
            debug -> return listOf(RELEASES_URL)
            else -> MANIFEST
        }
        return buildList {
            if (direct == MANIFEST) add(RELEASES_URL)
            add(direct)
            if (automatic) mirrorPresets.forEach { add(it + direct) }
            mirrorPrefix(mirror)?.let { add(it + direct) }
        }.distinct()
    }

    internal fun allowedRedirect(origin: HttpUrl, next: HttpUrl): Boolean {
        if (!next.isHttps || next.port != 443 || next.username.isNotEmpty() || next.password.isNotEmpty()) return false
        if (origin.host == "api.github.com" || origin.encodedPath.startsWith("/https://api.github.com/")) return false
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

    internal suspend fun <T> firstAvailable(
        urls: List<String>,
        retryable: (Exception) -> Boolean = { true },
        attempt: suspend (String) -> T,
    ): T {
        var failure: Exception? = null
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            try {
                return attempt(url)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (!retryable(e)) throw e
                failure = e
            }
        }
        throw failure ?: IOException("没有可用的更新源")
    }

    private suspend fun readMetadata(url: String): String = read(url, metadata = true) { response ->
        val body = response.body ?: throw IOException("更新内容为空")
        check(body.contentLength() <= MAX_METADATA && !body.source().request(MAX_METADATA + 1))
        body.string()
    }

    suspend fun fetchLatestUpdate(): RemoteUpdate {
        val prefs = BiliClient.prefs
        val includePrereleases = prefs.includePrereleases
        return withContext(Dispatchers.IO) {
            try {
                fetchFromSources(prefs.updateMirror, prefs.autoUpdateMirror, includePrereleases, BuildConfig.DEBUG, ::readMetadata)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (includePrereleases) throw IOException("无法获取测试版列表，请检查网络或选择支持 GitHub API 的镜像")
                throw IOException("无法获取更新，请检查网络或设置 GitHub 更新镜像")
            }
        }
    }

    internal suspend fun fetchFromSources(
        mirror: String,
        automatic: Boolean,
        includePrereleases: Boolean,
        debug: Boolean,
        readRaw: suspend (String) -> String,
    ): RemoteUpdate {
        val urls = sources(mirror, debug = debug, automatic = automatic, includePrereleases = includePrereleases)
        suspend fun load(url: String) = parseMetadata(readRaw(url), url, includePrereleases, debug)
        if (!automatic || urls.size == 1) return firstAvailable(urls, attempt = ::load)
        return firstAvailable(urls.take(2)) { url ->
            if (url == RELEASES_URL) return@firstAvailable load(url)
            val results = probeSources(urls.drop(1), ::load)
            // A faster third party cannot override an available official digest.
            results.firstOrNull { it.url == MANIFEST }?.value ?: results.firstNotNullOf { it.value }
        }
    }

    private fun parseMetadata(raw: String, url: String, includePrereleases: Boolean, debug: Boolean): RemoteUpdate =
        if (url == RELEASES_URL || includePrereleases) {
            parseReleases(raw, debug, includePrereleases, mirrored = url != RELEASES_URL)
        } else {
            parseManifest(raw, mirrored = url != MANIFEST)
        }

    internal fun parseManifest(raw: String, mirrored: Boolean): RemoteUpdate {
        val manifest = JSONObject(raw)
        require(!manifest.has("draft") || manifest.opt("draft") == false)
        require(!manifest.has("prerelease") || manifest.opt("prerelease") == false)
        val version = manifest.getString("version")
        val code = manifest.get("versionCode")
        val hash = manifest.getString("sha256")
        require(validVersion(version) && code is Int && code > 0 && digest.matches(hash))
        val notes = if (mirrored) MIRROR_NOTES else manifest.optString("changelog").trim()
        val update = RemoteUpdate(version, notes, sha256 = hash.lowercase(), versionCode = code.toLong(), officialDigest = !mirrored)
        return update.copy(versions = listOf(update))
    }

    internal fun parseReleases(
        raw: String,
        debug: Boolean = BuildConfig.DEBUG,
        includePrereleases: Boolean = false,
        mirrored: Boolean = false,
    ): RemoteUpdate {
        val releases = JSONArray(raw)
        val versions = (0 until releases.length()).mapNotNull { i ->
            val release = releases.getJSONObject(i)
            if (release.has("draft") && release.opt("draft") != false) return@mapNotNull null
            if (release.has("prerelease") && release.opt("prerelease") !is Boolean) return@mapNotNull null
            val prerelease = release.optBoolean("prerelease")
            if (prerelease && !includePrereleases) return@mapNotNull null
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
            if (mirrored) {
                // A proxy must provide a digest but cannot authorize resume or supply release notes.
                if (hash == null || !release.has("draft") || !release.has("prerelease")) return@mapNotNull null
                return@mapNotNull RemoteUpdate(version, MIRROR_NOTES, sha256 = hash, prerelease = prerelease)
            }
            val notes = if (release.isNull("body")) "" else release.optString("body").trim()
            // A release may include the complete Markdown changelog rather than just its own notes.
            val section = if (notes.startsWith("#")) runCatching { parseChangelog(notes) }.getOrNull() else null
            RemoteUpdate(
                version, section?.versions?.firstOrNull { it.versionName == version }?.changelog ?: notes,
                sha256 = hash, officialDigest = hash != null, prerelease = prerelease,
            )
        }.sortedWith { a, b -> compareVersion(parseVersion(b.versionName).orEmpty(), parseVersion(a.versionName).orEmpty()) }
        if (mirrored) require(versions.isNotEmpty())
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
        val includePrereleases = BiliClient.prefs.includePrereleases
        val debug = includePrereleases && BuildConfig.DEBUG
        val sources = sources(mirror, debug = debug, automatic = true, includePrereleases = includePrereleases)
        val urls = if (includePrereleases) sources else sources.drop(1)
        val endpoint = if (includePrereleases) RELEASES_URL else MANIFEST
        val results = probeSources(urls) { url ->
            val latest = parseMetadata(readMetadata(url), url, includePrereleases, debug)
            check(latest.versions.isNotEmpty())
            sampleApk(url.removeSuffix(endpoint) + apkUrlFor(latest.versionName, debug))
            latest.displayVersion
        }
        val metadata = if (includePrereleases) "正式版和测试版列表（需支持 GitHub API）" else "正式版清单"
        results.joinToString("\n") { result ->
            val time = result.millis?.let { "$it ms · ${result.value}" } ?: "不可用"
            "${result.url.toHttpUrl().host}：$time"
        } + "\n\n耗时含$metadata 与 64 KB 安装包样本，不会修改当前设置。"
    }

    private fun cacheFile(context: Context, update: RemoteUpdate) =
        File(File(context.cacheDir, "newbil_updates"), apkFileName(update.versionName))

    // A hint for the UI only. Revalidate on every attempt, including after process death.
    internal fun hasCachedApk(context: Context, update: RemoteUpdate): Boolean = cacheFile(context, update).isFile

    internal suspend fun downloadApkToCache(
        context: Context,
        update: RemoteUpdate,
        onProgress: (Progress) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        require(isRemoteNewer(update.versionName)) { "禁止安装旧版本" }
        val target = cacheFile(context, update)
        val dir = checkNotNull(target.parentFile)
        check(dir.isDirectory || dir.mkdirs()) { "无法创建更新目录，请检查存储空间" }
        // Keep one verified private package across permission dialogs and cancelled installs.
        dir.listFiles().orEmpty().filter {
            it != target && (it.name == "update.apk" || (it.name.startsWith("NewBiL-v") && it.name.endsWith(".apk")))
        }.forEach { it.delete() }
        obtainVerifiedApk(target, onProgress, { ApkInstaller.verify(context, it, update) }) {
            downloadFromSources(dir, update, onProgress)
        }
    }

    internal suspend fun obtainVerifiedApk(
        target: File,
        onProgress: (Progress) -> Unit,
        verify: suspend (File) -> Unit,
        download: suspend () -> File,
    ): File {
        currentCoroutineContext().ensureActive()
        if (target.isFile) {
            onProgress(Progress.CheckingCache)
            try {
                verify(target)
                return target
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (invalid: IllegalStateException) {
                currentCoroutineContext().ensureActive()
                check(target.delete()) { "无法清理失效的安装包" }
                throw IllegalStateException("缓存校验失败，请重新下载：${invalid.message}", invalid)
            }
        }
        // Never feed verification, storage or installation errors back into mirror selection.
        val part = download()
        try {
            currentCoroutineContext().ensureActive()
            onProgress(Progress.Verifying)
            verify(part)
            currentCoroutineContext().ensureActive()
            check(part.renameTo(target)) { "无法保存更新包，请检查存储空间" }
            return target
        } finally {
            part.delete()
        }
    }

    private suspend fun downloadFromSources(
        dir: File,
        update: RemoteUpdate,
        onProgress: (Progress) -> Unit,
    ): File {
        val prefs = BiliClient.prefs
        val automatic = prefs.autoUpdateMirror
        val urls = sources(prefs.updateMirror, update.versionName, automatic = automatic)
        val ordered = if (automatic) {
            onProgress(Progress.Testing)
            val valid = probeSources(urls, ::sampleApk).filter { it.millis != null }.map { it.url }
            // GitHub may ignore or reject a probe; never remove the official fallback.
            (valid + urls.first()).distinct()
        } else urls
        return firstAvailable(ordered, retryable = { it is IOException }) { url ->
            onProgress(Progress.Connecting(url.toHttpUrl().host, retry = url != ordered.first()))
            val transfer = ApkTransfer(dir, update)
            suspend fun download(range: String?) = read(url, metadata = false, range = range) { response ->
                transfer.receive(response, onProgress)
            }
            download(transfer.range) ?: run {
                // Only an explicitly rejected partial range allows a fresh request here.
                check(transfer.range != null) { "安装包响应异常" }
                onProgress(Progress.Restarting)
                checkNotNull(download(null)) { "更新源不支持完整下载" }
            }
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

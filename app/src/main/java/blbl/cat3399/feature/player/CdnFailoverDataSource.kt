@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import blbl.cat3399.core.net.BiliClient
import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

internal enum class DebugStreamKind { VIDEO, AUDIO, MAIN }

internal class CdnFailoverState(
    val kind: DebugStreamKind,
    val candidates: List<Uri>,
) {
    @Volatile
    private var preferredIndex: Int = 0

    // Shared across reads, seeks and segment opens for this representation.
    @Volatile private var triedSlowSwitch = false

    fun watchSpeed(): Boolean = !triedSlowSwitch && candidates.size > 1 &&
        kind != DebugStreamKind.AUDIO && BiliClient.prefs.playerCdnAutoEnabled

    @Synchronized
    fun claimSlowSwitch(index: Int): Boolean {
        if (triedSlowSwitch || index != preferredIndex) return false
        triedSlowSwitch = true
        return true
    }

    @Synchronized
    fun getPreferredIndex(): Int {
        val last = candidates.lastIndex
        return preferredIndex.coerceIn(0, last.coerceAtLeast(0))
    }

    @Synchronized
    fun prefer(index: Int) {
        val last = candidates.lastIndex
        preferredIndex = index.coerceIn(0, last.coerceAtLeast(0))
    }
}

internal class CdnFailoverDataSourceFactory(
    private val upstreamFactory: DataSource.Factory,
    private val state: CdnFailoverState,
) : DataSource.Factory {
    override fun createDataSource(): DataSource = CdnFailoverDataSource(upstreamFactory, state)
}

internal class CdnFailoverDataSource(
    private val upstreamFactory: DataSource.Factory,
    private val state: CdnFailoverState,
) : DataSource {
    @Volatile private var upstream: DataSource? = null
    @Volatile private var request: DataSpec? = null
    private var session: CdnReadSession? = null
    private val transferListeners = ArrayList<TransferListener>(2)

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners.add(transferListener)
        upstream?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        close()
        val candidates = state.candidates
        if (candidates.isEmpty()) throw IOException("No CDN candidates (kind=${state.kind})")
        request = dataSpec
        // The same factory can also receive subtitles or other unrelated requests.
        if (dataSpec.uri !in candidates || dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET || dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) {
            return openUpstream(dataSpec, dataSpec)
        }

        val start = state.getPreferredIndex()
        var lastException: IOException? = null
        for (attempt in candidates.indices) {
            val idx = (start + attempt) % candidates.size
            try {
                val openedLength = openUpstream(dataSpec, dataSpec.withUri(candidates[idx]))
                state.prefer(idx)
                val length = if (dataSpec.length >= 0) dataSpec.length else openedLength
                fun resumeAt(next: Int, delivered: Long, remaining: Long): Long {
                    val spec = dataSpec.subrange(delivered, remaining).withUri(candidates[next])
                    return openUpstream(dataSpec, spec).also { state.prefer(next) }
                }
                val slowSwitch: ((Int, Long, Long) -> Long?)? = if (state.watchSpeed()) {
                    { next, delivered, remaining ->
                        if (state.claimSlowSwitch(idx)) resumeAt(next, delivered, remaining) else null
                    }
                } else null
                session = CdnReadSession(idx, candidates.size, length, slowSwitch) { next, delivered, remaining ->
                    closeUpstream()
                    resumeAt(next, delivered, remaining)
                }
                return openedLength
            } catch (e: IOException) {
                if (!e.canRetryCdn(initialOpen = true)) throw e
                lastException = e
            }
        }
        throw lastException ?: IOException("Failed to open any CDN candidate (kind=${state.kind})")
    }

    private fun openUpstream(original: DataSpec, spec: DataSpec): Long {
        if (request !== original || Thread.currentThread().isInterrupted) throw InterruptedIOException()
        val ds = upstreamFactory.createDataSource()
        try {
            transferListeners.forEach { ds.addTransferListener(it) }
            val length = ds.open(spec)
            // A speculative switch must not discard a working connection if the backup fails.
            val previous = upstream
            upstream = ds
            if (previous != null) runCatching { previous.close() }
            if (request !== original || Thread.currentThread().isInterrupted) throw InterruptedIOException()
            return length
        } catch (e: Throwable) {
            if (upstream === ds) upstream = null
            runCatching { ds.close() }
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val active = session ?: return checkNotNull(upstream).read(buffer, offset, length)
        return active.read(length) { limit ->
            val ds = upstream ?: throw InterruptedIOException()
            ds.read(buffer, offset, limit)
        }
    }

    override fun getUri(): Uri? = upstream?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream?.responseHeaders.orEmpty()

    override fun close() {
        request = null
        session = null
        closeUpstream()
    }

    private fun closeUpstream() {
        val ds = upstream
        upstream = null
        runCatching { ds?.close() }
    }
}

internal class CdnReadSession(
    private var index: Int,
    private val candidateCount: Int,
    private var remaining: Long,
    private val slowSwitch: ((Int, Long, Long) -> Long?)? = null,
    private val nanoTime: () -> Long = System::nanoTime,
    private val reopen: (index: Int, delivered: Long, remaining: Long) -> Long,
) {
    private var delivered = 0L
    // Shared by all reads and failed reopens until the next external open (including seeks).
    private var retriesLeft = 2
    private var monitor = slowSwitch != null && candidateCount > 1
    private var windowNs = 0L
    private var windowBytes = 0L
    private var slowWindows = 0

    inline fun read(length: Int, readUpstream: (Int) -> Int): Int {
        if (length == 0) return 0
        while (remaining != 0L) {
            if (monitor && slowWindows >= 2) {
                tryFasterLine()
                if (remaining == 0L) break
            }
            try {
                val limit = if (remaining < 0) length else minOf(length.toLong(), remaining).toInt()
                val start = if (monitor) nanoTime() else 0L
                val count = readUpstream(limit)
                if (count == 0) throw IOException("CDN read made no progress")
                if (count == C.RESULT_END_OF_INPUT && remaining > 0) throw EOFException("CDN stream ended early")
                if (count > 0) {
                    if (monitor) recordRead(count, nanoTime() - start)
                    delivered += count
                    if (remaining > 0) remaining -= count
                }
                return count
            } catch (e: IOException) {
                monitor = false
                reconnect(e)
            }
        }
        return C.RESULT_END_OF_INPUT
    }

    // Only time actual upstream reads, not pauses or player backpressure between them.
    private fun recordRead(count: Int, elapsedNs: Long) {
        windowNs += elapsedNs
        windowBytes += count
        if (windowNs < 3_000_000_000L) return
        slowWindows = if (windowBytes * 1e9 / windowNs < 96 * 1024) slowWindows + 1 else 0
        windowNs = 0L
        windowBytes = 0L
    }

    private fun tryFasterLine() {
        monitor = false
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
        if (remaining in 0L until 256L * 1024) return
        val next = (index + 1) % candidateCount
        try {
            val length = slowSwitch?.invoke(next, delivered, remaining) ?: return
            index = next
            if (remaining < 0) remaining = length
        } catch (e: IOException) {
            if (e.isCdnCancellation()) throw e
            // The original stream is still open at delivered; real failures keep both retries.
        }
    }

    private fun reconnect(error: IOException) {
        var failure = error
        while (retriesLeft > 0 && failure.canRetryCdn()) {
            retriesLeft--
            index = (index + 1) % candidateCount
            try {
                val length = reopen(index, delivered, remaining)
                if (remaining < 0) remaining = length
                return
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure
    }
}

private fun IOException.isCdnCancellation(): Boolean = Thread.currentThread().isInterrupted ||
    generateSequence<Throwable>(this) { it.cause }.take(16).any {
        it !is SocketTimeoutException && (it is InterruptedIOException || it is InterruptedException ||
            it is CancellationException || it.message.equals("Canceled", ignoreCase = true))
    }

private fun IOException.canRetryCdn(initialOpen: Boolean = false): Boolean {
    if (isCdnCancellation()) return false
    // Media3 wraps OkHttp errors, including cancellation and socket timeouts.
    for (cause in generateSequence<Throwable>(this) { it.cause }.take(16)) {
        when (cause) {
            is FileNotFoundException, is MalformedURLException, is SSLHandshakeException, is SSLPeerUnverifiedException -> return false
            is HttpDataSource.InvalidResponseCodeException -> {
                // Keep the existing initial fallback for host-specific errors (e.g. 403).
                if (cause.responseCode == 416 || (!initialOpen && cause.responseCode in 400..499 && cause.responseCode != 408)) return false
            }
            is DataSourceException -> when (cause.reason) {
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> Unit
                else -> return false
            }
        }
    }
    return true
}

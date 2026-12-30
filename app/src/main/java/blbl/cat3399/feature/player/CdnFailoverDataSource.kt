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
                session = CdnReadSession(idx, candidates.size, length) { next, delivered, remaining ->
                    closeUpstream()
                    val spec = dataSpec.subrange(delivered, remaining).withUri(candidates[next])
                    openUpstream(dataSpec, spec).also { state.prefer(next) }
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
            upstream = ds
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
    private val reopen: (index: Int, delivered: Long, remaining: Long) -> Long,
) {
    private var delivered = 0L
    // Shared by all reads and failed reopens until the next external open (including seeks).
    private var retriesLeft = 2

    inline fun read(length: Int, readUpstream: (Int) -> Int): Int {
        if (length == 0) return 0
        while (remaining != 0L) {
            try {
                val limit = if (remaining < 0) length else minOf(length.toLong(), remaining).toInt()
                val count = readUpstream(limit)
                if (count == 0) throw IOException("CDN read made no progress")
                if (count == C.RESULT_END_OF_INPUT && remaining > 0) throw EOFException("CDN stream ended early")
                if (count > 0) {
                    delivered += count
                    if (remaining > 0) remaining -= count
                }
                return count
            } catch (e: IOException) {
                reconnect(e)
            }
        }
        return C.RESULT_END_OF_INPUT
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

private fun IOException.canRetryCdn(initialOpen: Boolean = false): Boolean {
    if (Thread.currentThread().isInterrupted) return false
    // Media3 wraps OkHttp errors, including cancellation and socket timeouts.
    for (cause in generateSequence<Throwable>(this) { it.cause }.take(16)) {
        when (cause) {
            is SocketTimeoutException -> continue
            is InterruptedIOException, is InterruptedException, is CancellationException,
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
        if (cause.message.equals("Canceled", ignoreCase = true)) return false
    }
    return true
}

@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package blbl.cat3399.feature.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException

class CdnReadSessionTest {
    @Test
    fun deliversEachByteOnceAcrossTimeoutAndShortRead() {
        val source = "0123456789".toByteArray()
        val output = ByteArray(8)
        val ranges = mutableListOf<Triple<Int, Long, Long>>()
        val start = 3
        var cursor = start
        val session = CdnReadSession(1, 3, 6L) { next, delivered, remaining ->
            ranges += Triple(next, delivered, remaining)
            cursor = start + delivered.toInt()
            remaining
        }
        var offset = 1
        var calls = 0
        while (true) {
            val count = session.read(8) { limit ->
                when (++calls) {
                    2 -> {
                        // Fault after touching the buffer but before returning any bytes.
                        output[offset] = source[cursor++]
                        throw IOException(SocketTimeoutException())
                    }
                    4 -> -1
                    else -> {
                        val size = minOf(2, limit)
                        source.copyInto(output, offset, cursor, cursor + size)
                        cursor += size
                        size
                    }
                }
            }
            if (count == -1) break
            offset += count
        }
        assertArrayEquals("\u0000345678\u0000".toByteArray(), output)
        assertEquals(listOf(Triple(2, 2L, 4L), Triple(0, 4L, 2L)), ranges)
        assertEquals(5, calls)
    }

    @Test
    fun failedReopensConsumeTheSameBudgetEvenWithoutProgress() {
        val attempts = mutableListOf<Int>()
        val last = IOException("unavailable")
        val session = CdnReadSession(0, 3, 50L) { next, delivered, remaining ->
            attempts += next
            assertEquals(0L, delivered)
            assertEquals(50L, remaining)
            throw last
        }
        assertSame(last, assertThrows(IOException::class.java) { session.read(8) { throw EOFException() } })
        assertEquals(listOf(1, 2), attempts)
    }

    @Test
    fun singleHostBudgetDoesNotResetOnProgressAndOffsetsAreLong() {
        val offsets = mutableListOf<Long>()
        val session = CdnReadSession(0, 1, -1L) { next, delivered, remaining ->
            assertEquals(0, next)
            offsets += delivered
            assertEquals(-1L, remaining)
            -1L
        }
        repeat(2) { assertEquals(Int.MAX_VALUE, session.read(Int.MAX_VALUE) { it }) }
        repeat(2) {
            var failed = false
            assertEquals(1, session.read(1) {
                if (failed) 1 else {
                    failed = true
                    throw IOException("connection reset")
                }
            })
        }
        assertThrows(IOException::class.java) { session.read(1) { throw IOException() } }
        assertEquals(listOf(4_294_967_294L, 4_294_967_295L), offsets)
    }

    @Test
    fun unknownLengthEofAndZeroLengthReadsAreNotFailures() {
        val session = CdnReadSession(0, 1, -1L) { _, _, _ -> error("unexpected reopen") }
        assertEquals(0, session.read(0) { error("unexpected read") })
        assertEquals(-1, session.read(4) { -1 })
    }

    @Test
    fun repeatedEmptyReadsStopAfterTwoReopens() {
        var reads = 0
        val session = CdnReadSession(0, 1, -1L) { _, _, _ -> -1L }
        assertThrows(IOException::class.java) {
            session.read(8) {
                check(++reads <= 3)
                0
            }
        }
        assertEquals(3, reads)
    }

    @Test
    fun knownLengthAfterReconnectLimitsReadsAndRejectsPersistentTruncation() {
        var attempts = 0
        val session = CdnReadSession(0, 1, -1L) { _, _, _ ->
            attempts++
            3L
        }
        var calls = 0
        assertEquals(2, session.read(10) { limit ->
            if (++calls == 1) throw SocketTimeoutException()
            assertEquals(3, limit)
            2
        })
        assertThrows(EOFException::class.java) {
            session.read(10) { limit ->
                assertEquals(1, limit)
                -1
            }
        }
        assertEquals(2, attempts)
    }

    @Test
    fun terminalErrorsAndWrappedCancellationArePropagated() {
        val session = CdnReadSession(0, 2, -1L) { _, _, _ -> error("unexpected reopen") }
        for (error in listOf(
            IOException(InterruptedIOException()),
            IOException(CancellationException()),
            IOException("Canceled"),
            DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE),
        )) {
            assertSame(error, assertThrows(IOException::class.java) { session.read(8) { throw error } })
        }
        Thread.currentThread().interrupt()
        try {
            assertThrows(SocketTimeoutException::class.java) { session.read(8) { throw SocketTimeoutException() } }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun cancellationWhileReopeningStopsBeforeTheNextCandidate() {
        var attempts = 0
        val session = CdnReadSession(0, 3, 10L) { _, _, _ ->
            attempts++
            throw InterruptedIOException()
        }
        assertThrows(InterruptedIOException::class.java) { session.read(4) { throw IOException() } }
        assertEquals(1, attempts)
    }
}

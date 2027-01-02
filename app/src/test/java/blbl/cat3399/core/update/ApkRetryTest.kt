package blbl.cat3399.core.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ApkRetryTest {
    @get:Rule val temp = TemporaryFolder()
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun noRoundedCompletionWhileStillTransferring() {
        fun percent(done: Long, total: Long?) = ApkUpdater.Progress.Downloading(done, total, 0).percent
        assertNull(percent(12, null))
        assertEquals(0, percent(0, 1000))
        assertEquals(99, percent(999, 1000))
        assertEquals(99, percent(1000, 1000))
    }

    @Test fun retryAfterInstallPromptRechecksCacheWithoutRequest() = runBlocking {
        val target = File(temp.root, "v.apk")
        var requests = 0
        var checks = 0
        val phases = mutableListOf<ApkUpdater.Progress>()
        repeat(2) {
            val result = ApkUpdater.obtainVerifiedApk(target, { phases.add(it) }, {
                checks++
                ApkInstaller.checkDigest(it, hash)
            }) {
                requests++
                temp.newFile().apply { writeText("abc") }
            }
            assertEquals(target, result)
        }
        assertEquals(1, requests)
        assertEquals(2, checks)
        assertEquals(listOf(ApkUpdater.Progress.Verifying, ApkUpdater.Progress.CheckingCache), phases)
    }

    @Test fun corruptedCacheStopsInsteadOfSilentlyDownloading() {
        val target = temp.newFile().apply { writeText("bad") }
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                ApkUpdater.obtainVerifiedApk(target, {}, { ApkInstaller.checkDigest(it, hash) }) {
                    throw AssertionError("unexpected request")
                }
            }
        }
        assertFalse(target.exists())
    }

    @Test fun cancelledCacheCheckPreservesPackage() {
        val target = temp.newFile().apply { writeText("abc") }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                ApkUpdater.obtainVerifiedApk(target, {}, { throw CancellationException() }) {
                    throw AssertionError("unexpected request")
                }
            }
        }
        assertEquals("abc", target.readText())
    }

    @Test fun fullTransferVerificationErrorNeverFetchesAgain() {
        val target = File(temp.root, "v.apk")
        val part = temp.newFile().apply { writeText("bad") }
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                ApkUpdater.obtainVerifiedApk(target, {}, { ApkInstaller.checkDigest(it, hash) }) {
                    calls++
                    part
                }
            }
        }
        assertEquals(1, calls)
        assertFalse(part.exists())
        assertFalse(target.exists())
    }

    @Test fun onlyNetworkErrorsAttemptAnotherSource() {
        val calls = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                ApkUpdater.firstAvailable<Unit>(listOf("offline", "disk-full", "not-used"), { it is IOException }) {
                    calls.add(it)
                    if (it == "offline") throw IOException()
                    throw IllegalStateException("local write failure")
                }
            }
        }
        assertEquals(listOf("offline", "disk-full"), calls)
    }

    @Test fun identicalExportIsReusedButModifiedCopyIsNotTrusted() = runBlocking {
        val source = temp.newFile().apply { writeBytes(ByteArray(131073) { it.toByte() }) }
        val dir = temp.newFolder()
        suspend fun export() = ApkPublicCopy.saveLegacy(source, dir, "release.apk")
        val first = export()
        assertEquals(first, export())
        first.writeBytes(ByteArray(131073))
        val second = export()
        assertNotEquals(first, second)
        assertEquals(second, export())
        assertEquals(2, dir.listFiles()!!.size)
        assertArrayEquals(source.readBytes(), second.readBytes())
        assertFalse(ApkPublicCopy.sameContent(source, (source.readBytes() + 1.toByte()).inputStream()))
    }
}

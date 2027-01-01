package blbl.cat3399.core.update

import blbl.cat3399.core.prefs.UpdateDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.OutputStream

class ApkPublicCopyTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun cacheIsDefaultAndOnlyOldAndroidPromptsForPublicStorage() {
        assertEquals(UpdateDestination.CACHE, UpdateDestination.fromKey(null))
        assertEquals(UpdateDestination.CACHE, UpdateDestination.fromKey("../../unknown"))
        for (dest in UpdateDestination.entries) {
            assertEquals(dest, UpdateDestination.fromKey(dest.key))
            for (sdk in listOf(21, 22, 23, 28, 29, 30, 36)) {
                assertEquals(dest != UpdateDestination.CACHE && sdk in 23..28, dest.needsRuntimePermission(sdk))
            }
        }
    }

    @Test fun namesAreVersionedAndCannotEscapeTheSelectedDirectory() {
        assertEquals("NewBiL-v0.1.38.apk", ApkUpdater.apkFileName("0.1.38", false))
        assertEquals("NewBiL-v0.1.38-debug.apk", ApkUpdater.apkFileName("0.1.38", true))
        for (bad in listOf("0.1.29", "../0.1.38", "0.1.38/bad", "0.1.38.apk")) {
            assertThrows(IllegalArgumentException::class.java) { ApkUpdater.apkFileName(bad, false) }
        }
    }

    @Test fun legacyPublicCopyPreservesExistingFilesAndThePrivateSource() = runBlocking {
        val data = ByteArray(140_000) { it.toByte() }
        val source = temp.newFile().apply { writeBytes(data) }
        val folder = File(temp.root, "Documents")
        val name = ApkUpdater.apkFileName("0.1.38", false)
        val first = ApkPublicCopy.saveLegacy(source, folder, name)
        assertEquals(name, first.name)
        assertArrayEquals(data, first.readBytes())
        first.writeText("existing")
        val second = ApkPublicCopy.saveLegacy(source, folder, name)
        assertEquals("NewBiL-v0.1.38 (1).apk", second.name)
        assertEquals("existing", first.readText())
        assertArrayEquals(data, second.readBytes())
        assertArrayEquals(data, source.readBytes())
        assertEquals(2, folder.listFiles()!!.size)
    }

    @Test fun failedOrCancelledCopyLeavesNoPublicPartialFile() {
        val folder = temp.newFolder("Download")
        val source = temp.newFile()
        assertThrows(IOException::class.java) {
            runBlocking { ApkPublicCopy.saveLegacy(source, folder, "update.apk") }
        }
        source.writeText("cached")
        runBlocking {
            val job = launch {
                cancel(CancellationException("user cancelled"))
                ApkPublicCopy.saveLegacy(source, folder, "update.apk")
            }
            job.join()
            assertTrue(job.isCancelled)
        }
        assertTrue(folder.listFiles()!!.isEmpty())
        assertEquals("cached", source.readText())
    }

    @Test fun storageWriteFailureIsNotReportedAsSuccess() {
        val source = temp.newFile().apply { writeText("cached") }
        val noSpace = object : OutputStream() {
            override fun write(b: Int) { throw IOException("No space left") }
        }
        assertThrows(IOException::class.java) { runBlocking { ApkPublicCopy.copyComplete(source, noSpace) } }
        assertFalse(source.length() == 0L)
    }
}

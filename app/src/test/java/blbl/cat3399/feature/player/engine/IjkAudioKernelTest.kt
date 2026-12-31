package blbl.cat3399.feature.player.engine

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertTrue
import org.junit.Test

class IjkAudioKernelTest {
    @Test
    fun bundledIjkIncludesDolbyDecoderBuildFlagsOnEveryAbi() {
        // Check the actual app dependency, not just the separate kernel build workflow.
        // Build flags cannot establish audible output or A/V sync on a device.
        val aar = listOf(File("libs"), File("app/libs")).map { File(it, "ijkplayer-cmake-release.aar") }.first { it.isFile }
        ZipFile(aar).use { archive ->
            for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
                val path = "jni/$abi/libijkplayer.so"
                val entry = requireNotNull(archive.getEntry(path)) { "Missing $path" }
                val library = archive.getInputStream(entry).use { it.readBytes().toString(Charsets.ISO_8859_1) }
                for (codec in listOf("ac3", "eac3")) {
                    assertTrue("$path missing $codec decoder flag", Regex("--enable-decoder=$codec(?:\\s|\\x00)").containsMatchIn(library))
                }
            }
        }
    }
}

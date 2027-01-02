package blbl.cat3399.core.update

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

// One active download (ApkUpdateFlow). Only an official digest can bind bytes across requests.
internal class ApkTransfer(private val dir: File, update: ApkUpdater.RemoteUpdate) {
    private val key = update.sha256?.takeIf { update.officialDigest && it.matches(Regex("[0-9a-f]{64}")) }
    private val prefix = "download-$key-"
    private var partial: File? = null
    private var expected = 0L

    init {
        for (file in dir.listFiles().orEmpty()) {
            if (!file.name.startsWith("download-")) continue
            val size = file.name.removePrefix(prefix).removeSuffix(".apk").toLongOrNull()
            if (key != null && partial == null && size != null && size in 1..MAX_APK &&
                file.name == "$prefix$size.apk" && file.length() in 1 until size) {
                partial = file
                expected = size
            } else {
                file.delete()
            }
        }
    }

    val offset = partial?.length() ?: 0L
    val range = if (offset > 0) "bytes=$offset-" else null

    // A rejected range requires one fresh request, never an append or a blind 416 success.
    suspend fun receive(response: Response, onProgress: (ApkUpdater.Progress) -> Unit): File? {
        val append = response.code == 206
        if (response.code == 416 || (append && (offset == 0L || partial?.length() != offset ||
                !exactRange(response, offset, expected - 1, expected)))) {
            partial?.delete()
            return null
        }
        val body = response.body ?: throw IOException("更新内容为空")
        check(identity(response) && (append || (response.code == 200 && response.header("Content-Range") == null))) { "安装包响应异常" }
        val total = if (append) expected else body.contentLength().takeIf { it >= 0 }
        check(total == null || total in 1..MAX_APK) { "安装包大小异常" }
        if (!append) partial?.delete()
        val resumable = key != null && total != null
        val file = if (resumable) File(dir, "$prefix$total.apk") else localWrite { File.createTempFile("download-", ".apk", dir) }
        val startAt = if (append) offset else 0L
        var downloaded = startAt
        try {
            val output = localWrite { FileOutputStream(file, append) }
            try {
                val input = body.byteStream()
                val buf = ByteArray(32 * 1024)
                val start = System.nanoTime()
                var lastEmit = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buf)
                    if (count < 0) break
                    downloaded += count
                    check(downloaded <= (total ?: MAX_APK)) { "安装包过大" }
                    localWrite { output.write(buf, 0, count) }
                    val elapsed = (System.nanoTime() - start) / 1_000_000L
                    if (elapsed - lastEmit >= 200) {
                        lastEmit = elapsed
                        onProgress(ApkUpdater.Progress.Downloading(downloaded, total, (downloaded - startAt) * 1000 / elapsed))
                    }
                }
                check(downloaded > 0 && (total == null || total == downloaded)) { "安装包下载不完整" }
            } finally {
                localWrite { output.close() }
            }
            return file
        } catch (e: Exception) {
            if (!resumable || file.length() !in 1 until (total ?: 0L)) file.delete()
            throw e
        }
    }

    companion object {
        // Keep disk errors distinct from retryable response-body reads.
        private inline fun <T> localWrite(block: () -> T): T = try {
            block()
        } catch (e: IOException) {
            throw IllegalStateException("无法写入更新包，请检查存储空间", e)
        }

        const val SAMPLE = 64L * 1024
        private const val MAX_APK = 256L * 1024 * 1024

        private fun identity(response: Response): Boolean = response.headers("Content-Encoding").let {
            it.isEmpty() || (it.size == 1 && it.single().equals("identity", ignoreCase = true))
        }

        private fun exactRange(response: Response, first: Long, last: Long, total: Long): Boolean {
            val length = last - first + 1
            return total in (last + 1)..MAX_APK && identity(response) && response.header("Transfer-Encoding") == null &&
                response.headers("Content-Range") == listOf("bytes $first-$last/$total") &&
                response.headers("Content-Length") == listOf(length.toString()) && response.body?.contentLength() == length
        }

        fun checkSample(response: Response) {
            val body = response.body ?: throw IOException("测速内容为空")
            if (response.code == 206) {
                val total = checkNotNull(response.header("Content-Range")?.substringAfter('/')?.toLongOrNull())
                check(exactRange(response, 0, SAMPLE - 1, total))
            } else {
                check(response.code == 200 && identity(response) && response.header("Content-Range") == null)
                check(body.contentLength() == -1L || body.contentLength() in SAMPLE..MAX_APK)
            }
            // Limit even a 200 response. A sample filters HTML errors, not a substitute for verification.
            val source = body.source()
            check(source.readInt() == 0x504b0304)
            source.skip(SAMPLE - 4)
        }
    }
}

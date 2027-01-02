package blbl.cat3399.core.update

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import blbl.cat3399.core.prefs.UpdateDestination
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Export only a fully verified APK. Never hand a writable shared path to the installer. */
internal object ApkPublicCopy {
    private const val MIME = "application/vnd.android.package-archive"

    suspend fun save(context: Context, source: File, update: ApkUpdater.RemoteUpdate, destination: UpdateDestination) {
        val folder = when (destination) {
            UpdateDestination.CACHE -> return
            UpdateDestination.DOWNLOADS -> Environment.DIRECTORY_DOWNLOADS
            UpdateDestination.DOCUMENTS -> Environment.DIRECTORY_DOCUMENTS
        }
        currentCoroutineContext().ensureActive()
        val name = ApkUpdater.apkFileName(update.versionName)
        if (Build.VERSION.SDK_INT >= 29) {
            saveScoped(context, source, name, folder)
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(folder)
            val output = saveLegacy(source, dir, name)
            // Scanning only makes the file visible to older file managers; the write already succeeded.
            runCatching { MediaScannerConnection.scanFile(context, arrayOf(output.absolutePath), arrayOf(MIME), null) }
        }
    }

    @RequiresApi(29)
    private suspend fun saveScoped(context: Context, source: File, name: String, folder: String) {
        val resolver = context.contentResolver
        val collection = if (folder == Environment.DIRECTORY_DOWNLOADS) {
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            // The Downloads collection only allows Download/; Files also accepts Documents/.
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        // A public URI is only a deduplication hint. Installation always uses the private APK.
        val exports = context.getSharedPreferences("newbil_apk_exports", Context.MODE_PRIVATE)
        val saved = exports.getString(folder, null)?.let(Uri::parse)
        if (saved != null && saved.toString().startsWith("$collection/")) {
            val matches = try {
                val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
                val inPlace = resolver.query(saved, columns, null, null, null)?.use { cursor ->
                    cursor.moveToFirst() && cursor.getString(1) == "$folder/" &&
                        cursor.getString(0)?.let { it.startsWith(name.removeSuffix(".apk")) && it.endsWith(".apk") } == true
                } == true
                inPlace && resolver.openInputStream(saved)?.use { sameContent(source, it) } == true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (matches) return
        }
        val metadata = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, metadata) ?: throw IOException("Cannot create APK")
        var published = false
        try {
            val output = resolver.openOutputStream(uri, "w") ?: throw IOException("Cannot open APK")
            output.use { copyComplete(source, it) }
            currentCoroutineContext().ensureActive()
            val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, ready, null, null) != 1) throw IOException("Cannot publish APK")
            published = true
            exports.edit().putString(folder, uri.toString()).apply()
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
        }
    }

    internal suspend fun saveLegacy(source: File, dir: File, name: String): File {
        require(name == File(name).name && name.endsWith(".apk"))
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create directory")
        val original = File(dir, name)
        if (original.isFile && original.length() == source.length() && original.canRead() &&
            original.inputStream().use { sameContent(source, it) }) return original
        val temp = File.createTempFile(".newbil-", ".part", dir)
        try {
            temp.outputStream().use { copyComplete(source, it) }
            val stem = name.removeSuffix(".apk")
            for (i in 0..999) {
                currentCoroutineContext().ensureActive()
                val file = File(dir, if (i == 0) name else "$stem ($i).apk")
                if (!file.createNewFile()) {
                    if (i > 0 && file.isFile && file.length() == source.length() && file.canRead() &&
                        file.inputStream().use { sameContent(source, it) }) return file
                    continue
                }
                if (temp.renameTo(file)) return file
                file.delete()
                throw IOException("Cannot publish APK")
            }
            throw IOException("No unused APK name")
        } finally {
            temp.delete()
        }
    }

    internal suspend fun sameContent(source: File, existing: InputStream): Boolean {
        val bytes = ByteArray(64 * 1024)
        val other = ByteArray(bytes.size)
        source.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(bytes)
                if (n < 0) return existing.read() == -1
                var offset = 0
                while (offset < n) {
                    val count = existing.read(other, offset, n - offset)
                    if (count <= 0) return false
                    offset += count
                }
                for (i in 0 until n) if (bytes[i] != other[i]) return false
            }
        }
    }

    internal suspend fun copyComplete(source: File, output: OutputStream) {
        val size = source.length()
        if (size <= 0L) throw IOException("Missing APK")
        val buffer = ByteArray(64 * 1024)
        var bytes = 0L
        source.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                bytes += count
            }
        }
        if (bytes != size) throw IOException("Incomplete APK")
        output.flush()
    }
}

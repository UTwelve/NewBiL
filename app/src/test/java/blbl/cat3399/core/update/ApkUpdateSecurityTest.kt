package blbl.cat3399.core.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ApkUpdateSecurityTest {
    @get:Rule val temp = TemporaryFolder()
    private val mirror = "https://mirror.example/"
    private val root = "https://github.com/UTwelve/NewBiL/releases"
    private val apk = "$root/download/v0.1.32/NewBiL-v0.1.32.apk"
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test
    fun urlsAreFixedAndMirrorIsOptIn() {
        val manifest = "$root/latest/download/NewBiL-update.json"
        val api = "https://api.github.com/repos/UTwelve/NewBiL/releases"
        assertEquals(listOf(api, manifest), ApkUpdater.sources("", debug = false))
        assertEquals(listOf(api, manifest, mirror + manifest), ApkUpdater.sources(mirror.dropLast(1), debug = false))
        assertEquals(listOf(api), ApkUpdater.sources(mirror, debug = true))
        assertEquals(listOf(apk, mirror + apk), ApkUpdater.sources(mirror, "0.1.32", debug = false))
        assertEquals(listOf(apk.removeSuffix(".apk") + "-debug.apk"), ApkUpdater.sources("", "0.1.32", debug = true))
        for (invalid in listOf("http://mirror.example/", "https://a:b@mirror.example/", "${mirror}private", "${mirror}?token=x", "${mirror}#x", "https://127.0.0.1/", "https://localhost")) {
            assertNull(ApkUpdater.mirrorPrefix(invalid))
            assertEquals(listOf(apk), ApkUpdater.sources(invalid, "0.1.32", debug = false))
        }
        for (invalid in listOf("0.1.29", "0.01.29", "0.1.29.0", "0.1.32-beta", "../0.1.32", "0.1.32?x", "0.1.32/other")) {
            assertThrows(IllegalArgumentException::class.java) { ApkUpdater.sources(mirror, invalid, false) }
            assertFalse(ApkUpdater.isRemoteNewer(invalid, "0.1.28"))
        }
    }

    @Test
    fun redirectsCannotSwitchRepositoryOrDowngradeTls() {
        val url = apk.toHttpUrl()
        assertTrue(ApkUpdater.allowedRedirect(url, "https://release-assets.githubusercontent.com/a?sig=x".toHttpUrl()))
        val latest = (mirror + root + "/latest/download/NewBiL-update.json").toHttpUrl()
        val selected = "$root/download/v0.1.32/NewBiL-update.json"
        assertTrue(ApkUpdater.allowedRedirect(latest, selected.toHttpUrl()))
        assertTrue(ApkUpdater.allowedRedirect(latest, (mirror + selected).toHttpUrl()))
        assertFalse(ApkUpdater.allowedRedirect(latest, url))
        assertFalse(ApkUpdater.allowedRedirect(url, apk.replace("0.1.32", "0.1.29").toHttpUrl()))
        for (bad in listOf("http://release-assets.githubusercontent.com/a", "https://release-assets.githubusercontent.com.fake.example/a", "https://github.com/other/project/releases/download/file", "https://user@github.com/UTwelve/NewBiL/releases/download/x")) {
            assertFalse(ApkUpdater.allowedRedirect(url, bad.toHttpUrl()))
        }
    }

    @Test
    fun failureFallsBackButSuccessAndCancellationStop() {
        val sources = listOf("direct", "mirror")
        val attempts = mutableListOf<String>()
        fun fetch(failure: Exception?) = runBlocking {
            ApkUpdater.firstAvailable(sources) { url ->
                attempts += url
                if (url == "direct" && failure != null) throw failure
                url
            }
        }
        assertEquals("direct", fetch(null))
        assertEquals(listOf("direct"), attempts)
        attempts.clear()
        assertEquals("mirror", fetch(IOException()))
        assertEquals(sources, attempts)
        attempts.clear()
        assertThrows(CancellationException::class.java) { fetch(CancellationException()) }
        assertEquals(listOf("direct"), attempts)
    }

    @Test
    fun digestAndCodeStayWithSelectedVersionAndMirrorCannotSupplyLinksOrNotes() {
        val json = """{"version":"0.1.32","versionCode":127,"sha256":"$hash","changelog":"notes","url":"https://bad.example/"}"""
        val direct = ApkUpdater.parseManifest(json, mirrored = false)
        assertEquals("notes", direct.changelog)
        val selected = ApkUpdater.parseManifest(json, mirrored = true).versions.single()
        assertEquals(127L, selected.versionCode)
        assertEquals(hash, selected.sha256)
        assertFalse(selected.displayChangelog.contains("notes"))
        assertEquals(apk, ApkUpdater.sources(mirror, selected.versionName, false).first())
        for (invalid in listOf(json.replace(hash, "00"), json.replace("127", "0"), json.replace("0.1.32", "0.1.29"))) {
            assertThrows(IllegalArgumentException::class.java) { ApkUpdater.parseManifest(invalid, mirrored = true) }
        }
        val api = """[{"tag_name":"v0.1.32","assets":[{"state":"uploaded","browser_download_url":"$apk","digest":"sha256:$hash"}]}]"""
        assertEquals(hash, ApkUpdater.parseReleases(api, false).versions.single().sha256)
        assertThrows(IllegalArgumentException::class.java) { ApkUpdater.parseReleases(api.replace(hash, "ab"), false) }
    }

    @Test
    fun cachedApkIsCheckedAgainAfterChange() {
        val file = temp.newFile().apply { writeText("abc") }
        runBlocking { ApkInstaller.checkDigest(file, hash) }
        file.appendText("!")
        assertThrows(IllegalStateException::class.java) { runBlocking { ApkInstaller.checkDigest(file, hash) } }
    }

    @Test
    fun installationRequiresExactSignersPackageChannelNameAndIncreasingCode() {
        val installed = ApkInstaller.Identity("com.utwelve.newbil", "0.1.30", 120, setOf("A", "B"), false)
        val next = installed.copy(versionName = "0.1.32", code = 127)
        val update = ApkUpdater.RemoteUpdate("0.1.32", "", versionCode = 127)
        ApkInstaller.checkIdentity(installed, next, update)
        for (bad in listOf(next.copy(packageName = "foreign"), next.copy(debug = true), next.copy(versionName = "0.1.33"),
            next.copy(code = 128), next.copy(signers = setOf("A")), next.copy(signers = emptySet()), next.copy(signers = setOf("C")))) {
            assertThrows(IllegalStateException::class.java) { ApkInstaller.checkIdentity(installed, bad, update) }
        }
        for (code in listOf(119L, 120L)) {
            assertThrows(IllegalStateException::class.java) { ApkInstaller.checkIdentity(installed, next.copy(code = code), update.copy(versionCode = null)) }
        }
        for (version in listOf("0.1.29", "0.1.30", "0.1.28")) {
            assertThrows(IllegalStateException::class.java) { ApkInstaller.checkIdentity(installed, next.copy(versionName = version), update.copy(versionName = version)) }
        }
        assertThrows(IllegalStateException::class.java) {
            ApkInstaller.checkIdentity(installed.copy(signers = emptySet()), next.copy(signers = emptySet()), update)
        }
    }
}

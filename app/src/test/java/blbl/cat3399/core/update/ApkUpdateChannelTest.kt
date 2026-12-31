package blbl.cat3399.core.update

import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ApkUpdateChannelTest {
    private val api = "https://api.github.com/repos/UTwelve/NewBiL/releases"
    private val root = "https://github.com/UTwelve/NewBiL/releases"
    private val mirror = "https://mirror.example/"
    private val hash = "a".repeat(64)
    private val manifest = """{"version":"0.1.34","versionCode":8,"sha256":"$hash"}"""

    private fun release(version: String, beta: Boolean = false, draft: Boolean = false, suffix: String = ""): String {
        val url = "$root/download/v$version/NewBiL-v$version$suffix.apk"
        return """{"tag_name":"v$version","draft":$draft,"prerelease":$beta,"body":"Notes $version",
            "assets":[{"state":"uploaded","browser_download_url":"$url","digest":"sha256:$hash"}]}"""
    }

    private val releases = listOf(
        release("0.1.34"), release("0.1.35", beta = true), release("0.1.36", draft = true),
        release("0.1.37", beta = true, draft = true), release("0.1.38", beta = true, suffix = "-debug"),
        release("0.1.39", beta = true, suffix = "-api19"), release("0.1.29", beta = true),
        release("0.1.40-beta", beta = true),
    ).joinToString(prefix = "[", postfix = "]")

    @Test
    fun numericPrereleaseNeedsOptInAndKeepsTheInstalledBuildType() {
        val stable = ApkUpdater.parseReleases(releases, debug = false)
        assertEquals("0.1.34", stable.versions.single().displayVersion)
        assertFalse(stable.prerelease)
        val both = ApkUpdater.parseReleases(releases, debug = false, includePrereleases = true)
        assertEquals("0.1.35", both.versionName)
        assertEquals(listOf("0.1.35（测试版）", "0.1.34"), both.versions.map { it.displayVersion })
        assertEquals("Notes 0.1.35", both.displayChangelog)
        assertTrue(both.officialDigest)
        assertTrue(ApkUpdater.parseReleases(releases, debug = true).versions.isEmpty())
        val debug = ApkUpdater.parseReleases(releases, debug = true, includePrereleases = true)
        assertEquals("0.1.38", debug.versions.single().versionName)
        assertTrue(debug.prerelease)
    }

    @Test
    fun returningToStableRejectsStaleBetaAndNeverOffersADowngrade() {
        val both = ApkUpdater.parseReleases(releases, debug = false, includePrereleases = true)
        assertTrue(both.availableVersions(includePrereleases = false, current = "0.1.33").isEmpty())
        assertTrue(both.availableVersions(includePrereleases = true, current = "0.1.35").isEmpty())
        val stable = ApkUpdater.parseReleases(releases, debug = false)
        assertTrue(stable.availableVersions(includePrereleases = false, current = "0.1.35").isEmpty())
        val newer = ApkUpdater.parseReleases("[${release("0.1.100")},${release("0.1.99", beta = true)}]",
            debug = false, includePrereleases = true)
        assertEquals("0.1.100", newer.availableVersions(false, "0.1.35").single().versionName)
        assertFalse(newer.prerelease)
    }

    @Test
    fun betaChecksTryOfficialListFirstAndNeverSubstituteStableLatest() = runTest {
        for (automatic in listOf(false, true)) {
            val calls = mutableListOf<String>()
            val direct = ApkUpdater.fetchFromSources(mirror, automatic, includePrereleases = true, debug = false) {
                calls += it
                releases
            }
            assertEquals(listOf(api), calls)
            assertTrue(direct.prerelease && direct.officialDigest)
            calls.clear()
            val fallback = ApkUpdater.fetchFromSources(mirror, automatic, includePrereleases = true, debug = false) {
                calls += it
                if (it != mirror + api) throw IOException()
                releases
            }
            assertEquals(api, calls.first())
            assertTrue(calls.all { it.endsWith(api) })
            assertEquals("0.1.35", fallback.versionName)
            assertTrue(fallback.prerelease)
            assertTrue(fallback.versions.all { it.sha256 == hash && !it.officialDigest && !it.changelog.contains("Notes") })
        }
        assertEquals(listOf(api), ApkUpdater.sources("", debug = false, includePrereleases = true))
        assertFalse(ApkUpdater.allowedRedirect((mirror + api).toHttpUrl(), "https://release-assets.githubusercontent.com/a".toHttpUrl()))
    }

    @Test
    fun mirrorCannotOmitDigestOrChannelFlagsOrSubstituteAssets() {
        val beta = release("0.1.35", beta = true)
        for (invalid in listOf(
            beta.replace("\"sha256:$hash\"", "null"), beta.replace(hash, "bad"),
            beta.replace("\"prerelease\":true,", ""), beta.replace("\"draft\":false,", ""),
            beta.replace(root, "https://other.example"), beta.replace("uploaded", "pending"),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                ApkUpdater.parseReleases("[$invalid]", debug = false, includePrereleases = true, mirrored = true)
            }
        }
    }

    @Test
    fun stableAutomaticFallbackPrefersOfficialManifestAndRejectsPreviewFlags() = runTest {
        val update = ApkUpdater.fetchFromSources(mirror, automatic = true, includePrereleases = false, debug = false) {
            when (it) {
                api -> throw IOException()
                "$root/latest/download/NewBiL-update.json" -> manifest
                else -> manifest.replace("0.1.34", "0.1.99")
            }
        }
        assertEquals("0.1.34", update.versionName)
        assertTrue(update.officialDigest)
        for (flag in listOf("draft", "prerelease")) {
            assertThrows(IllegalArgumentException::class.java) {
                ApkUpdater.parseManifest(manifest.replace("{", "{\"$flag\":true,"), mirrored = true)
            }
        }
    }
}

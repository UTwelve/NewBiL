package blbl.cat3399.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkUpdaterChangelogTest {
    @Test
    fun releases_match_package_and_channel_without_offering_the_archive() {
        fun release(version: String, suffix: String = "", preview: Boolean = false): String {
            val url = "https://github.com/UTwelve/NewBiL/releases/download/v$version/NewBiL-v$version$suffix.apk"
            return """{"tag_name":"v$version","prerelease":$preview,"body":"Notes $version","assets":[{"state":"uploaded","browser_download_url":"$url"}]}"""
        }
        val releases = listOf(
            release("0.1.29"), release("0.1.30"), release("0.1.31", "-debug"),
            release("0.1.32", preview = true), release("0.1.100"), release("0.1.101", "-api19"),
        ).joinToString(prefix = "[", postfix = "]")
        val stable = ApkUpdater.parseReleases(releases, debug = false)
        assertEquals("0.1.100", stable.versionName)
        assertEquals("Notes 0.1.100", stable.changelog)
        assertEquals(listOf("0.1.100", "0.1.30"), stable.versions.map { it.versionName })
        assertEquals(listOf("0.1.31"), ApkUpdater.parseReleases(releases, debug = true).versions.map { it.versionName })
        assertTrue(ApkUpdater.parseReleases("[${release("0.1.29")}]", debug = false).versions.isEmpty())
    }

    @Test
    fun parseChangelog_should_use_first_version_section() {
        val update =
            ApkUpdater.parseChangelog(
                """
                # CHANGELOG

                ## 0.2.0 - 2026-05-01

                ### 修复

                - 修复启动检查。

                ## 0.1.9

                - 旧版本内容。
                """.trimIndent(),
            )

        assertEquals("0.2.0", update.versionName)
        assertTrue(update.changelog.contains("修复启动检查"))
        assertFalse(update.changelog.contains("旧版本内容"))
    }

    @Test
    fun parseChangelog_should_accept_bracketed_v_prefix() {
        val update =
            ApkUpdater.parseChangelog(
                """
                # CHANGELOG

                ## [v0.3.1]

                - 新版本。
                """.trimIndent(),
            )

        assertEquals("0.3.1", update.versionName)
        assertTrue(update.changelog.contains("新版本"))
    }
}

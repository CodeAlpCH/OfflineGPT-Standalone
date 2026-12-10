package com.offlinegpt.app.standalone.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GitHubUpdateCheckerTest {

    @Test
    fun compareVersions_handlesStandardNumericSemver() {
        assertTrue(GitHubUpdateChecker.compareVersions("3.2.5", "3.2.4") > 0)
        assertTrue(GitHubUpdateChecker.compareVersions("3.10.0", "3.2.9") > 0)
        assertTrue(GitHubUpdateChecker.compareVersions("4.0.0", "3.99.99") > 0)
        assertEquals(0, GitHubUpdateChecker.compareVersions("3.2.4", "3.2.4"))
        assertTrue(GitHubUpdateChecker.compareVersions("3.2.3", "3.2.4") < 0)
    }

    @Test
    fun compareVersions_handlesLeadingVAndDifferentSegmentCounts() {
        assertEquals(0, GitHubUpdateChecker.compareVersions("v3.2.4", "3.2.4"))
        assertEquals(0, GitHubUpdateChecker.compareVersions("V3.2.0", "3.2"))
        assertTrue(GitHubUpdateChecker.compareVersions("v3.2.4.1", "3.2.4") > 0)
        assertTrue(GitHubUpdateChecker.compareVersions("3.2", "3.2.1") < 0)
    }

    @Test
    fun compareVersions_ranksStableAbovePreRelease() {
        assertTrue(GitHubUpdateChecker.compareVersions("3.2.5", "3.2.5-beta1") > 0)
        assertTrue(GitHubUpdateChecker.compareVersions("3.2.5-beta1", "3.2.5") < 0)
        assertTrue(GitHubUpdateChecker.compareVersions("3.2.5-rc1", "3.2.5-beta1") > 0)
        assertEquals(0, GitHubUpdateChecker.compareVersions("3.2.5+build12", "3.2.5"))
    }

    @Test
    fun parseLatestReleaseJson_parsesValidRelease() {
        val json = """
            {
              "tag_name": "v3.3.0",
              "html_url": "https://github.com/CodeAlpCH/OfflineGPT-Standalone/releases/tag/v3.3.0",
              "draft": false
            }
        """.trimIndent()

        val parsed = GitHubUpdateChecker.parseLatestReleaseJson(json)
        assertNotNull(parsed)
        assertEquals("3.3.0", parsed!!.version)
        assertEquals(
            "https://github.com/CodeAlpCH/OfflineGPT-Standalone/releases/tag/v3.3.0",
            parsed.htmlUrl,
        )
    }

    @Test
    fun parseLatestReleaseJson_ignoresDraftAndSanitizesForeignUrl() {
        val draftJson = """{"tag_name": "v3.4.0", "draft": true}"""
        assertNull(GitHubUpdateChecker.parseLatestReleaseJson(draftJson))

        val foreignUrlJson = """
            {
              "tag_name": "v3.3.0",
              "html_url": "https://evil.example.com/phish",
              "draft": false
            }
        """.trimIndent()
        val parsed = GitHubUpdateChecker.parseLatestReleaseJson(foreignUrlJson)
        assertNotNull(parsed)
        assertEquals(GitHubUpdateChecker.RELEASES_FALLBACK_URL, parsed!!.htmlUrl)
    }

    @Test
    fun evaluateRelease_returnsUpdateAvailableOrUpToDate() {
        val newer = GitHubUpdateChecker.ParsedRelease(
            version = "3.3.0",
            htmlUrl = "https://github.com/CodeAlpCH/OfflineGPT-Standalone/releases/tag/v3.3.0",
        )
        val r1 = GitHubUpdateChecker.evaluateRelease("3.2.4", newer)
        assertTrue(r1 is GitHubUpdateChecker.CheckResult.UpdateAvailable)
        val avail = r1 as GitHubUpdateChecker.CheckResult.UpdateAvailable
        assertEquals("3.2.4", avail.installedVersion)
        assertEquals("3.3.0", avail.latestVersion)

        val same = GitHubUpdateChecker.ParsedRelease(
            version = "3.2.4",
            htmlUrl = "https://github.com/CodeAlpCH/OfflineGPT-Standalone/releases/tag/v3.2.4",
        )
        val r2 = GitHubUpdateChecker.evaluateRelease("3.2.4", same)
        assertTrue(r2 is GitHubUpdateChecker.CheckResult.UpToDate)
    }
}

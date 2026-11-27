package app.reelbrake.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateManagerTest {

    @Test
    fun semverComparisonHandlesTagsAndMultiDigitVersions() {
        assertTrue(GitHubUpdateManager.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(GitHubUpdateManager.isNewerVersion("v1.10.0", "1.2.0"))
        assertTrue(GitHubUpdateManager.isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(GitHubUpdateManager.isNewerVersion("v1.0.0", "1.0.0-ci.4"))

        assertFalse(GitHubUpdateManager.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(GitHubUpdateManager.isNewerVersion("v1.2.0", "1.10.0"))
    }

    @Test
    fun parsesGitHubReleaseJsonAndFindsApkAsset() {
        val sampleJson = """
            {
              "tag_name": "v1.3.0",
              "name": "ReelBrake Android v1.3.0",
              "body": "Improved Instagram Reels detection.",
              "html_url": "https://github.com/Rafan02/reelbrake/releases/tag/v1.3.0",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://example.com/checksums.txt"
                },
                {
                  "name": "reelbrake-android-v1.3.0.apk",
                  "size": 7340032,
                  "browser_download_url": "https://github.com/Rafan02/reelbrake/releases/download/v1.3.0/reelbrake-android-v1.3.0.apk"
                }
              ]
            }
        """.trimIndent()

        val release = GitHubUpdateManager.parseReleaseJson(sampleJson)
        assertNotNull(release)
        assertEquals("v1.3.0", release!!.tagName)
        assertEquals("1.3.0", release.versionName)
        assertEquals(7340032L, release.apkSizeBytes)
        assertEquals(
            "https://github.com/Rafan02/reelbrake/releases/download/v1.3.0/reelbrake-android-v1.3.0.apk",
            release.apkDownloadUrl
        )
    }
}

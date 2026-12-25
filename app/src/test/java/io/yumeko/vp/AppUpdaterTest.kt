package io.yumeko.vp

import io.yumeko.vp.update.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun semverComparisonDetectsNewerVersions() {
        assertTrue(AppUpdater.isNewerVersion("1.0.5", "1.0.4"))
        assertTrue(AppUpdater.isNewerVersion("v1.1.0", "1.0.9"))
        assertTrue(AppUpdater.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(AppUpdater.isNewerVersion("1.0.4", "1.0.4"))
        assertFalse(AppUpdater.isNewerVersion("1.0.3", "1.0.4"))
    }

    @Test
    fun parsesGitHubLatestReleaseWithApkAsset() {
        val sampleJson = """
            {
              "tag_name": "v1.0.5",
              "body": "Bug fixes and performance improvements",
              "assets": [
                {
                  "name": "YumekoVP-v1.0.5-debug.apk",
                  "size": 12345678,
                  "browser_download_url": "https://github.com/TunaZpxv/YumekoVP/releases/download/v1.0.5/YumekoVP-v1.0.5-debug.apk"
                }
              ]
            }
        """.trimIndent()

        val update = AppUpdater.parseLatestReleaseJson(sampleJson, "1.0.4")
        assertNotNull(update)
        assertEquals("1.0.5", update!!.versionName)
        assertEquals("v1.0.5", update.tagName)
        assertTrue(update.apkUrl.endsWith(".apk"))

        // Same or older version should return null
        assertNull(AppUpdater.parseLatestReleaseJson(sampleJson, "1.0.5"))
        assertNull(AppUpdater.parseLatestReleaseJson(sampleJson, "1.1.0"))
    }
}

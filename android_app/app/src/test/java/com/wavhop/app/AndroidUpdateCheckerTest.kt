package com.wavhop.app

import com.wavhop.app.data.AndroidUpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidUpdateCheckerTest {

    private val sampleReleaseJson = """
        {
          "tag_name": "v1.0.9",
          "html_url": "https://github.com/mmaarij/wavhop/releases/tag/v1.0.9",
          "assets": [
            {
              "name": "Wavhop-Setup-win-x64.exe",
              "browser_download_url": "https://github.com/mmaarij/wavhop/releases/download/v1.0.9/Wavhop-Setup-win-x64.exe"
            },
            {
              "name": "Wavhop-android.apk",
              "browser_download_url": "https://github.com/mmaarij/wavhop/releases/download/v1.0.9/Wavhop-android.apk"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parseLatestReleaseJson_returnsApkUpdate_whenReleaseIsNewer() {
        val update = AndroidUpdateChecker.parseLatestReleaseJson(sampleReleaseJson, "1.0.4")
        assertNotNull(update)
        assertEquals("v1.0.9", update!!.tagName)
        assertEquals("1.0.9", update.versionName)
        assertEquals("Wavhop-android.apk", update.assetName)
        assertEquals(
            "https://github.com/mmaarij/wavhop/releases/download/v1.0.9/Wavhop-android.apk",
            update.downloadUrl
        )
    }

    @Test
    fun parseLatestReleaseJson_returnsNull_whenAlreadyUpToDate() {
        assertNull(AndroidUpdateChecker.parseLatestReleaseJson(sampleReleaseJson, "1.0.9"))
        assertNull(AndroidUpdateChecker.parseLatestReleaseJson(sampleReleaseJson, "1.0.12"))
    }

    @Test
    fun isNewerVersion_comparesSemanticTripletsCorrectly() {
        assertTrue(AndroidUpdateChecker.isNewerVersion("v1.0.10", "1.0.2"))
        assertTrue(AndroidUpdateChecker.isNewerVersion("2.0.0", "1.9.99"))
        assertFalse(AndroidUpdateChecker.isNewerVersion("v1.0.2", "1.0.10"))
        assertFalse(AndroidUpdateChecker.isNewerVersion("1.0.5", "1.0.5"))
    }
}

package com.wavhop.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AndroidAvailableUpdate(
    val tagName: String,
    val versionName: String,
    val downloadUrl: String,
    val assetName: String,
    val releasePageUrl: String
)

/**
 * Checks GitHub Releases (`mmaarij/wavhop`) for newer `Wavhop-android.apk` builds
 * and compares semantic versions against the installed APK's `PackageInfo.versionName`.
 */
object AndroidUpdateChecker {
    private const val DEFAULT_GITHUB_REPO = "mmaarij/wavhop"

    suspend fun checkForUpdate(
        currentVersionName: String,
        githubRepo: String = DEFAULT_GITHUB_REPO
    ): AndroidAvailableUpdate? = withContext(Dispatchers.IO) {
        val url = URL("https://api.github.com/repos/$githubRepo/releases/latest")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Wavhop-Android/$currentVersionName")
        }

        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return@withContext null
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseLatestReleaseJson(body, currentVersionName)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    fun parseLatestReleaseJson(
        releaseJson: String,
        currentVersionName: String
    ): AndroidAvailableUpdate? {
        if (releaseJson.isBlank()) return null

        val root = try {
            JSONObject(releaseJson)
        } catch (_: Exception) {
            return null
        }

        val tagName = root.optString("tag_name", "").trim()
        if (tagName.isEmpty()) return null

        val latestVersionClean = normalizeVersionString(tagName)
        if (!isNewerVersion(latestVersionClean, currentVersionName)) {
            return null
        }

        val releasePageUrl = root.optString("html_url", "https://github.com/$DEFAULT_GITHUB_REPO/releases/latest")
        val assets = root.optJSONArray("assets")

        var apkUrl: String? = null
        var apkName: String? = null

        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val downloadUrl = asset.optString("browser_download_url", "")
                if (name.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                    apkName = name
                    apkUrl = downloadUrl
                    if (name.contains("wavhop", ignoreCase = true)) {
                        break
                    }
                }
            }
        }

        return AndroidAvailableUpdate(
            tagName = tagName,
            versionName = latestVersionClean,
            downloadUrl = apkUrl ?: releasePageUrl,
            assetName = apkName ?: "Wavhop-android.apk",
            releasePageUrl = releasePageUrl
        )
    }

    fun normalizeVersionString(raw: String): String {
        val trimmed = raw.trim().trimStart('v', 'V')
        val dashIdx = trimmed.indexOf('-')
        return if (dashIdx > 0) trimmed.substring(0, dashIdx) else trimmed
    }

    fun isNewerVersion(candidateRaw: String, currentRaw: String): Boolean {
        val candidate = parseVersionTriplet(candidateRaw) ?: return false
        val current = parseVersionTriplet(currentRaw) ?: return false

        for (i in 0..2) {
            if (candidate[i] > current[i]) return true
            if (candidate[i] < current[i]) return false
        }
        return false
    }

    private fun parseVersionTriplet(raw: String): IntArray? {
        val cleaned = normalizeVersionString(raw)
        if (cleaned.isBlank()) return null
        val parts = cleaned.split(".")
        if (parts.isEmpty()) return null

        val result = IntArray(3) { 0 }
        for (i in 0 until minOf(3, parts.size)) {
            result[i] = parts[i].toIntOrNull() ?: return null
        }
        return result
    }
}

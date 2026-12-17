package com.openclaw.assistant.utils

import android.util.Log
import com.openclaw.assistant.BuildConfig
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val hasUpdate: Boolean,
    val latestVersion: String,
    val downloadUrl: String
)

data class GithubRelease(
    @SerializedName("tag_name") val tagName: String,
    @SerializedName("html_url") val htmlUrl: String
)

object UpdateChecker {
    private const val TAG = "UpdateChecker"
    // Include pre-releases so branch builds published by CI are visible.
    private const val GITHUB_API_URL = "https://api.github.com/repos/C0R3DMP/Hermes-Assistant/releases?per_page=1"
    private val TRAILING_SHA = Regex("g?([0-9a-f]{7,40})$", RegexOption.IGNORE_CASE)

    // Use a short timeout for update checks so it doesn't block startup long
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val gson = Gson()

    suspend fun checkUpdate(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(GITHUB_API_URL)
                .header("Accept", "application/vnd.github.v3+json")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Failed to check update: HTTP ${response.code}")
                    return@withContext null
                }

                val responseBody = response.body?.string() ?: return@withContext null
                val release = gson.fromJson(responseBody, Array<GithubRelease>::class.java)?.firstOrNull()
                    ?: return@withContext null

                val latestVersion = release.tagName.removePrefix("v")
                val current = currentVersion.removePrefix("v")
                val hasUpdate = isNewerVersion(current, latestVersion)

                return@withContext UpdateInfo(
                    hasUpdate = hasUpdate,
                    latestVersion = latestVersion,
                    downloadUrl = release.htmlUrl
                )
            }
        } catch (e: java.io.IOException) {
            // Expected network errors (timeout, DNS failure, etc.) — not worth reporting to Crashlytics
            Log.w(TAG, "Update check failed: ${e.message}")
            return@withContext null
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Error checking for updates", e)
            if (BuildConfig.FIREBASE_ENABLED) {
                FirebaseCrashlytics.getInstance().recordException(e)
            }
            return@withContext null
        }
    }

    internal fun isNewerVersion(current: String, latest: String): Boolean {
        val currentSha = extractCommitSha(current)
        val latestSha = extractCommitSha(latest)
        if (currentSha != null && latestSha != null) {
            return !currentSha.equals(latestSha, ignoreCase = true)
        }

        if (current.contains("-debug") || current.contains("test")) return false

        val currentCore = current.substringBefore("-")
        val latestCore = latest.substringBefore("-")
        return try {
            val currentParts = currentCore.split(".").map { it.toIntOrNull() ?: 0 }
            val latestParts = latestCore.split(".").map { it.toIntOrNull() ?: 0 }

            val maxLength = maxOf(currentParts.size, latestParts.size)
            for (i in 0 until maxLength) {
                val c = currentParts.getOrElse(i) { 0 }
                val l = latestParts.getOrElse(i) { 0 }
                if (l > c) return true
                if (l < c) return false
            }
            false
        } catch (_: Exception) {
            current != latest
        }
    }

    private fun extractCommitSha(version: String): String? {
        val clean = version.removeSuffix("-dirty")
        return TRAILING_SHA.find(clean)?.groupValues?.get(1)
    }
}

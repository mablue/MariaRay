package com.mariaray.app.core.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class CoreReleaseInfo(
    val name: String,
    val latestTag: String,
    val publishedAt: String,
    val htmlUrl: String
)

object CoreReleaseChecker {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun checkLatestReleases(): Result<List<CoreReleaseInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            listOf(
                fetchLatest("sing-box", "SagerNet/sing-box"),
                fetchLatest("Xray-core", "XTLS/Xray-core")
            )
        }
    }

    private fun fetchLatest(name: String, repo: String): CoreReleaseInfo {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MariaRay")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return CoreReleaseInfo(
                    name = name,
                    latestTag = "Unavailable (${resp.code})",
                    publishedAt = "",
                    htmlUrl = "https://github.com/$repo/releases"
                )
            }
            val j = JSONObject(resp.body?.string().orEmpty())
            return CoreReleaseInfo(
                name = name,
                latestTag = j.optString("tag_name", "unknown"),
                publishedAt = j.optString("published_at", "").take(10),
                htmlUrl = j.optString("html_url", "https://github.com/$repo/releases")
            )
        }
    }
}

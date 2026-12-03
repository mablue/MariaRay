package com.mariaray.app.core.github

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class DeviceCodeInfo(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSec: Int,
    val intervalSec: Int
)

data class GitHubUser(
    val login: String,
    val avatarUrl: String
)

object GitHubPublisher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    suspend fun requestDeviceCode(clientId: String): Result<DeviceCodeInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val id = clientId.trim()
            require(id.isNotEmpty()) { "Enter your GitHub OAuth App Client ID first (or use a Personal Access Token)." }
            val body = FormBody.Builder()
                .add("client_id", id)
                .add("scope", "gist repo read:user")
                .build()
            val req = Request.Builder()
                .url("https://github.com/login/device/code")
                .header("Accept", "application/json")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                val txt = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("GitHub Device Flow error (${resp.code}): $txt")
                val j = JSONObject(txt)
                if (j.has("error")) error(j.optString("error_description", j.optString("error")))
                DeviceCodeInfo(
                    deviceCode = j.getString("device_code"),
                    userCode = j.getString("user_code"),
                    verificationUri = j.getString("verification_uri"),
                    expiresInSec = j.optInt("expires_in", 900),
                    intervalSec = j.optInt("interval", 5)
                )
            }
        }
    }

    suspend fun pollDeviceToken(clientId: String, deviceInfo: DeviceCodeInfo): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val deadline = System.currentTimeMillis() + deviceInfo.expiresInSec * 1000L
                var intervalMs = (deviceInfo.intervalSec.coerceAtLeast(5)) * 1000L
                while (System.currentTimeMillis() < deadline) {
                    delay(intervalMs)
                    val body = FormBody.Builder()
                        .add("client_id", clientId.trim())
                        .add("device_code", deviceInfo.deviceCode)
                        .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                        .build()
                    val req = Request.Builder()
                        .url("https://github.com/login/oauth/access_token")
                        .header("Accept", "application/json")
                        .post(body)
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val j = JSONObject(resp.body?.string().orEmpty())
                        val token = j.optString("access_token")
                        if (token.isNotBlank()) return@runCatching token
                        when (val err = j.optString("error")) {
                            "authorization_pending" -> Unit
                            "slow_down" -> intervalMs += 5000L
                            "expired_token", "access_denied" -> error("GitHub authorization cancelled or expired ($err)")
                            "" -> Unit
                            else -> error(j.optString("error_description", err))
                        }
                    }
                }
                error("Timed out waiting for GitHub authorization")
            }
        }

    suspend fun fetchUser(token: String): Result<GitHubUser> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/user")
                .header("Authorization", "Bearer ${token.trim()}")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "MariaRay")
                .build()
            client.newCall(req).execute().use { resp ->
                val txt = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Token check failed (${resp.code})")
                val j = JSONObject(txt)
                GitHubUser(
                    login = j.getString("login"),
                    avatarUrl = j.optString("avatar_url")
                )
            }
        }
    }

    suspend fun publishToGist(
        token: String,
        uris: List<String>,
        encodeBase64: Boolean,
        isPublic: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(uris.isNotEmpty()) { "No verified proxies to publish yet." }
            val rawText = uris.joinToString("\n")
            val content = if (encodeBase64) {
                Base64.encodeToString(rawText.toByteArray(), Base64.NO_WRAP)
            } else {
                rawText
            }
            val payload = JSONObject().apply {
                put("description", "MariaRay Auto-Filtered Subscription (${uris.size} nodes)")
                put("public", isPublic)
                put(
                    "files",
                    JSONObject().put(
                        "mariaray_sub.txt",
                        JSONObject().put("content", content)
                    )
                )
            }
            val req = Request.Builder()
                .url("https://api.github.com/gists")
                .header("Authorization", "Bearer ${token.trim()}")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "MariaRay")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                val txt = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Gist publish failed (${resp.code}): $txt")
                val j = JSONObject(txt)
                val files = j.getJSONObject("files")
                files.getJSONObject("mariaray_sub.txt").getString("raw_url")
            }
        }
    }

    suspend fun publishToRepoFile(
        token: String,
        owner: String,
        repo: String,
        filePath: String,
        uris: List<String>,
        encodeBase64: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(uris.isNotEmpty()) { "No verified proxies to publish yet." }
            val cleanOwner = owner.trim()
            val cleanRepo = repo.trim()
            val cleanPath = filePath.trim().trimStart('/')
            require(cleanOwner.isNotEmpty() && cleanRepo.isNotEmpty() && cleanPath.isNotEmpty()) {
                "Owner, repository, and file path are required."
            }

            val apiUrl = "https://api.github.com/repos/$cleanOwner/$cleanRepo/contents/$cleanPath"
            // Check existing SHA so updates work seamlessly
            val existingSha = runCatching {
                val getReq = Request.Builder()
                    .url(apiUrl)
                    .header("Authorization", "Bearer ${token.trim()}")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MariaRay")
                    .build()
                client.newCall(getReq).execute().use { r ->
                    if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()).optString("sha").takeIf { it.isNotBlank() }
                    else null
                }
            }.getOrNull()

            val rawText = uris.joinToString("\n")
            val subPayload = if (encodeBase64) {
                Base64.encodeToString(rawText.toByteArray(), Base64.NO_WRAP)
            } else {
                rawText
            }
            val encodedFileContent = Base64.encodeToString(subPayload.toByteArray(), Base64.NO_WRAP)
            val bodyJson = JSONObject().apply {
                put("message", "Update MariaRay subscription (${uris.size} verified nodes)")
                put("content", encodedFileContent)
                if (existingSha != null) put("sha", existingSha)
            }

            val putReq = Request.Builder()
                .url(apiUrl)
                .header("Authorization", "Bearer ${token.trim()}")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "MariaRay")
                .put(bodyJson.toString().toRequestBody(JSON_MEDIA))
                .build()

            client.newCall(putReq).execute().use { resp ->
                val txt = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Repo publish failed (${resp.code}): $txt")
                val j = JSONObject(txt)
                j.getJSONObject("content").getString("download_url")
            }
        }
    }
}

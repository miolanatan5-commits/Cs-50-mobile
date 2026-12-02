package com.natam.cs50mobile.core.github.auth

import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import java.net.HttpURLConnection
import kotlinx.coroutines.CancellationException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.math.max

/** Implements GitHub's OAuth 2.0 Device Authorization Grant for a GitHub App. */
class GitHubDeviceFlow(
    private val clientId: String,
    private val transport: DeviceFlowTransport = HttpUrlConnectionTransport()
) {
    data class Challenge(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val expiresInSeconds: Long,
        val intervalSeconds: Long
    )

    data class Tokens(
        val accessToken: String,
        val refreshToken: String?,
        val expiresInSeconds: Long?,
        val refreshTokenExpiresInSeconds: Long?,
        val tokenType: String,
        val scope: String
    )

    sealed interface PollResult {
        data class Authorized(val tokens: Tokens) : PollResult
        data object Expired : PollResult
        data object Denied : PollResult
        data class Failed(val message: String) : PollResult
    }

    /** Requests the code the user enters on GitHub's official device activation page. */
    suspend fun requestChallenge(): Result<Challenge> = runCatching {
        require(clientId.isNotBlank()) { "GitHub App client ID is not configured." }
        val response = transport.postForm(
            DEVICE_CODE_URL,
            mapOf("client_id" to clientId, "scope" to "offline_access")
        )
        val json = JSONObject(response)
        Challenge(
            deviceCode = json.getString("device_code"),
            userCode = json.getString("user_code"),
            verificationUri = json.optString("verification_uri", DEFAULT_VERIFICATION_URI),
            expiresInSeconds = json.getLong("expires_in"),
            intervalSeconds = max(1L, json.optLong("interval", DEFAULT_INTERVAL_SECONDS))
        )
    }

    /** Polls at GitHub's requested interval. Never logs or returns a token in status text. */
    suspend fun waitForAuthorization(
        challenge: Challenge,
        onWaiting: suspend (secondsRemaining: Long) -> Unit = {}
    ): PollResult {
        val deadline = System.currentTimeMillis() + challenge.expiresInSeconds * 1_000L
        var interval = challenge.intervalSeconds

        while (System.currentTimeMillis() < deadline) {
            val remaining = max(0L, (deadline - System.currentTimeMillis()) / 1_000L)
            onWaiting(remaining)
            delay(interval * 1_000L)
            if (System.currentTimeMillis() >= deadline) break

            val response = try {
                transport.postForm(
                    ACCESS_TOKEN_URL,
                    mapOf(
                        "client_id" to clientId,
                        "device_code" to challenge.deviceCode,
                        "grant_type" to DEVICE_GRANT_TYPE
                    )
                )
            } catch (e: DeviceFlowHttpException) {
                // OAuth error responses are JSON and may arrive with a non-2xx status.
                e.responseBody
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return PollResult.Failed("Could not contact GitHub. Check your connection and try again.")
            }

            val json = try {
                JSONObject(response)
            } catch (_: Exception) {
                return PollResult.Failed("GitHub returned an unreadable response. Try again.")
            }
            when (json.optString("error")) {
                "authorization_pending" -> Unit
                "slow_down" -> interval += SLOW_DOWN_EXTRA_SECONDS
                "expired_token" -> return PollResult.Expired
                "access_denied" -> return PollResult.Denied
                "" -> {
                    val token = json.optString("access_token")
                    if (token.isBlank()) return PollResult.Failed("GitHub did not return an access token.")
                    return PollResult.Authorized(
                        Tokens(
                            accessToken = token,
                            refreshToken = json.optString("refresh_token").takeIf(String::isNotBlank),
                            expiresInSeconds = json.takeIf { it.has("expires_in") }?.optLong("expires_in"),
                            refreshTokenExpiresInSeconds = json.takeIf { it.has("refresh_token_expires_in") }
                                ?.optLong("refresh_token_expires_in"),
                            tokenType = json.optString("token_type", "bearer"),
                            scope = json.optString("scope")
                        )
                    )
                }
                else -> return PollResult.Failed("GitHub authorization failed: ${safeError(json.optString("error_description"))}")
            }
        }
        return PollResult.Expired
    }

    private fun safeError(raw: String): String = raw
        .replace(Regex("[\\r\\n\\t]"), " ")
        .take(180)
        .ifBlank { "please start authorization again" }

    companion object {
        const val DEFAULT_VERIFICATION_URI = "https://github.com/login/device"
        private const val DEVICE_CODE_URL = "https://github.com/login/device/code"
        private const val ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token"
        private const val DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        private const val DEFAULT_INTERVAL_SECONDS = 5L
        private const val SLOW_DOWN_EXTRA_SECONDS = 5L
    }
}

/** Small injectable boundary so the protocol can be tested without network access. */
fun interface DeviceFlowTransport {
    suspend fun postForm(url: String, fields: Map<String, String>): String
}

class DeviceFlowHttpException(val responseBody: String) : Exception("GitHub OAuth HTTP error")

private class HttpUrlConnectionTransport : DeviceFlowTransport {
    override suspend fun postForm(url: String, fields: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            }
            try {
                val body = fields.entries.joinToString("&") { (key, value) ->
                    "${encode(key)}=${encode(value)}"
                }
                connection.outputStream.use { stream ->
                    stream.write(body.toByteArray(StandardCharsets.UTF_8))
                }
                val status = connection.responseCode
                val input = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = input?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (status !in 200..299 && runCatching { JSONObject(response).has("error") }.getOrDefault(false)) {
                    throw DeviceFlowHttpException(response)
                }
                if (status !in 200..299) throw IllegalStateException("GitHub request failed with HTTP $status")
                response
            } finally {
                connection.disconnect()
            }
        }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}

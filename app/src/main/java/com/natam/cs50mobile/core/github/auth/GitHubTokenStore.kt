package com.natam.cs50mobile.core.github.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores GitHub OAuth credentials encrypted with an AES-GCM key held by Android Keystore.
 * Token material is never written to logs or copied to the clipboard.
 */
class GitHubTokenStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class StoredTokens(
        val accessToken: String,
        val refreshToken: String?,
        val accessTokenExpiresAtEpochMs: Long?,
        val refreshTokenExpiresAtEpochMs: Long?,
        val tokenType: String,
        val scope: String
    )

    @Synchronized
    fun save(tokens: GitHubDeviceFlow.Tokens): Boolean = runCatching {
        val now = System.currentTimeMillis()
        val json = JSONObject()
            .put("access_token", tokens.accessToken)
            .put("refresh_token", tokens.refreshToken)
            .put("access_token_expires_at", tokens.expiresInSeconds?.let { now + it * 1_000L })
            .put("refresh_token_expires_at", tokens.refreshTokenExpiresInSeconds?.let { now + it * 1_000L })
            .put("token_type", tokens.tokenType)
            .put("scope", tokens.scope)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(json)
        val editor = preferences.edit()
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_CIPHERTEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP))
        check(editor.commit()) { "Could not save encrypted GitHub credentials." }
    }.isSuccess

    @Synchronized
    fun load(): StoredTokens? = runCatching {
        val iv = preferences.getString(KEY_IV, null) ?: return null
        val ciphertext = preferences.getString(KEY_CIPHERTEXT, null) ?: return null
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            GCMParameterSpec(GCM_TAG_LENGTH_BITS, Base64.decode(iv, Base64.NO_WRAP))
        )
        val json = JSONObject(String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), StandardCharsets.UTF_8))
        StoredTokens(
            accessToken = json.getString("access_token"),
            refreshToken = json.optString("refresh_token").takeIf(String::isNotBlank),
            accessTokenExpiresAtEpochMs = json.takeIf { it.has("access_token_expires_at") && !it.isNull("access_token_expires_at") }
                ?.optLong("access_token_expires_at"),
            refreshTokenExpiresAtEpochMs = json.takeIf { it.has("refresh_token_expires_at") && !it.isNull("refresh_token_expires_at") }
                ?.optLong("refresh_token_expires_at"),
            tokenType = json.optString("token_type", "bearer"),
            scope = json.optString("scope")
        )
    }.getOrNull()

    @Synchronized
    fun clear() {
        preferences.edit().remove(KEY_IV).remove(KEY_CIPHERTEXT).commit()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "cs50mobile.github.oauth.aes"
        private const val PREFS_NAME = "github_oauth_encrypted"
        private const val KEY_IV = "encrypted_iv"
        private const val KEY_CIPHERTEXT = "encrypted_tokens"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}

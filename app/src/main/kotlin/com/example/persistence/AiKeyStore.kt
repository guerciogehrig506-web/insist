package com.example.persistence

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API Key 按服务商分别以 Android Keystore 保护的 AES/GCM 密文写入首选项。 */
internal class AiKeyStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        AI_PREFERENCES,
        Context.MODE_PRIVATE,
    )

    @Synchronized
    fun loadKey(provider: AiProvider): String = loadKey(provider.id)

    @Synchronized
    private fun loadKey(providerId: String): String {
        val encrypted = preferences.getString(ciphertextKey(providerId), null)
        val iv = preferences.getString(ivKey(providerId), null)
        if (!encrypted.isNullOrBlank() && !iv.isNullOrBlank()) {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateSecretKey(providerId),
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(iv, Base64.NO_WRAP)),
            )
            return String(
                cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)),
                Charsets.UTF_8,
            )
        }

        // 兼容旧版：单 Key 仅属于 DeepSeek，读取后迁移到 DeepSeek 的独立槽位。
        if (providerId != AiProvider.DEEPSEEK.id) return ""
        val legacyEncrypted = preferences.getString(KEY_CIPHERTEXT, null)
        val legacyIv = preferences.getString(KEY_IV, null)
        if (!legacyEncrypted.isNullOrBlank() && !legacyIv.isNullOrBlank()) {
            val legacyKey = legacySecretKey() ?: return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                legacyKey,
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(legacyIv, Base64.NO_WRAP)),
            )
            val key = String(
                cipher.doFinal(Base64.decode(legacyEncrypted, Base64.NO_WRAP)),
                Charsets.UTF_8,
            )
            saveKey(providerId, key)
            preferences.edit().remove(KEY_CIPHERTEXT).remove(KEY_IV).apply()
            return key
        }

        val legacy = preferences.getString(KEY_LEGACY_API_KEY, null)?.trim().orEmpty()
        if (legacy.isEmpty()) return ""
        saveKey(providerId, legacy)
        return legacy
    }

    @Synchronized
    fun saveKey(provider: AiProvider, value: String) = saveKey(provider.id, value)

    @Synchronized
    private fun saveKey(providerId: String, value: String) {
        val key = value.trim()
        if (key.isEmpty()) {
            clearKey(providerId)
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey(providerId))
        val ciphertext = cipher.doFinal(key.toByteArray(Charsets.UTF_8))
        val saved = preferences.edit()
            .putString(ciphertextKey(providerId), Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .putString(ivKey(providerId), Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .remove(KEY_LEGACY_API_KEY)
            .commit()
        if (!saved) throw IllegalStateException("无法安全保存 API Key")
    }

    @Synchronized
    fun clearKey(provider: AiProvider) = clearKey(provider.id)

    @Synchronized
    private fun clearKey(providerId: String) {
        preferences.edit()
            .remove(ciphertextKey(providerId))
            .remove(ivKey(providerId))
            .commit()
        if (providerId == AiProvider.DEEPSEEK.id) {
            preferences.edit()
                .remove(KEY_LEGACY_API_KEY)
                .remove(KEY_CIPHERTEXT)
                .remove(KEY_IV)
                .commit()
        }
    }

    fun hasKey(provider: AiProvider): Boolean =
        runCatching { loadKey(provider).isNotEmpty() }.getOrDefault(false)

    private fun ciphertextKey(providerId: String) = "api_key_gcm_ciphertext_$providerId"

    private fun ivKey(providerId: String) = "api_key_gcm_iv_$providerId"

    /** 旧版本单 Key 使用的 Keystore 别名，仅用于一次性迁移。 */
    private fun legacySecretKey(): SecretKey? = runCatching {
        KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            .getKey(LEGACY_ALIAS, null) as? SecretKey
    }.getOrNull()

    private fun getOrCreateSecretKey(providerId: String): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val alias = "$ALIAS_PREFIX${providerId}_v3"
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val AI_PREFERENCES = "ai_settings"
        const val KEY_LEGACY_API_KEY = "api_key"
        const val KEY_CIPHERTEXT = "api_key_gcm_ciphertext"
        const val KEY_IV = "api_key_gcm_iv"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val ALIAS_PREFIX = "insist_api_key_"
        const val LEGACY_ALIAS = "insist_deepseek_api_key_v2"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}

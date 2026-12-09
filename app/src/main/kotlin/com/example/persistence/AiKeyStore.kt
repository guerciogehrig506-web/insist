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

/** API Key 只以 Android Keystore 保护的 AES/GCM 密文写入首选项。 */
class AiKeyStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        AI_PREFERENCES,
        Context.MODE_PRIVATE,
    )

    @Synchronized
    fun loadKey(): String {
        val encrypted = preferences.getString(KEY_CIPHERTEXT, null)
        val iv = preferences.getString(KEY_IV, null)
        if (!encrypted.isNullOrBlank() && !iv.isNullOrBlank()) {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateSecretKey(),
                GCMParameterSpec(GCM_TAG_BITS, Base64.decode(iv, Base64.NO_WRAP)),
            )
            return String(
                cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)),
                Charsets.UTF_8,
            )
        }

        // 读取并迁移旧版本明文；只有新密文成功落盘后才删除旧值。
        val legacy = preferences.getString(KEY_LEGACY_API_KEY, null)?.trim().orEmpty()
        if (legacy.isEmpty()) return ""
        saveKey(legacy)
        return legacy
    }

    @Synchronized
    fun saveKey(value: String) {
        val key = value.trim()
        if (key.isEmpty()) {
            clearKey()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val ciphertext = cipher.doFinal(key.toByteArray(Charsets.UTF_8))
        val saved = preferences.edit()
            .putString(KEY_CIPHERTEXT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .remove(KEY_LEGACY_API_KEY)
            .commit()
        if (!saved) throw IllegalStateException("无法安全保存 API Key")
    }

    @Synchronized
    fun clearKey() {
        preferences.edit()
            .remove(KEY_LEGACY_API_KEY)
            .remove(KEY_CIPHERTEXT)
            .remove(KEY_IV)
            .commit()
    }

    fun hasKey(): Boolean = runCatching { loadKey().isNotEmpty() }.getOrDefault(false)

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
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
        const val ALIAS = "insist_deepseek_api_key_v2"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}

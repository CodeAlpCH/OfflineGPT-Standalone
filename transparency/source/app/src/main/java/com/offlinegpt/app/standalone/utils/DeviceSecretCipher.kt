package com.offlinegpt.app.standalone.utils

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.offlinegpt.app.standalone.chat.codelab.CodeLabSecretCipher
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AndroidKeyStore-backed AES-256-GCM encryption for API keys and gateway tokens.
 *
 * Ciphertext strings are prefixed with [PREFIX] so callers can transparently detect
 * legacy plaintext values from earlier app versions and migrate them in-place on first read
 * without losing any user configuration.
 */
object DeviceSecretCipher {
    private const val TAG = "DeviceSecretCipher"
    internal const val PREFIX = "enc:v1:"
    private const val KEY_ALIAS = "offlinegpt_api_secrets_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val keyLock = Any()

    @Volatile
    private var testCipherOverride: CodeLabSecretCipher? = null

    private val robolectricKey: SecretKey? by lazy {
        if (isRobolectricRuntime()) {
            javax.crypto.spec.SecretKeySpec(ByteArray(32) { (it * 11 + 5).toByte() }, "AES")
        } else {
            null
        }
    }

    private fun isRobolectricRuntime(): Boolean = try {
        Class.forName("org.robolectric.Robolectric")
        true
    } catch (_: Throwable) {
        false
    }

    data class DecryptedSecret(
        val value: String,
        val needsMigration: Boolean,
    )

    @VisibleForTesting
    internal fun setCipherForTesting(cipher: CodeLabSecretCipher?) {
        testCipherOverride = cipher
    }

    fun isEncrypted(stored: String?): Boolean =
        stored != null && stored.startsWith(PREFIX)

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val plainBytes = plain.toByteArray(StandardCharsets.UTF_8)
        val blob = testCipherOverride?.encrypt(plainBytes) ?: encryptWithKeystore(plainBytes)
        return PREFIX + Base64.getEncoder().encodeToString(blob)
    }

    /**
     * Decrypts a stored secret string.
     *
     * - Blank input returns empty with [DecryptedSecret.needsMigration] = false.
     * - Values starting with [PREFIX] are decrypted via AndroidKeyStore.
     * - Legacy plaintext values (without [PREFIX]) are returned as-is with
     *   [DecryptedSecret.needsMigration] = true so the caller can re-encrypt and persist them.
     */
    fun decryptOrMigrate(stored: String?): DecryptedSecret {
        if (stored.isNullOrEmpty()) {
            return DecryptedSecret(value = "", needsMigration = false)
        }
        if (!stored.startsWith(PREFIX)) {
            return DecryptedSecret(value = stored, needsMigration = true)
        }
        val payload = stored.removePrefix(PREFIX)
        return try {
            val blob = Base64.getDecoder().decode(payload)
            val plainBytes = testCipherOverride?.decrypt(blob) ?: decryptWithKeystore(blob)
            DecryptedSecret(
                value = String(plainBytes, StandardCharsets.UTF_8),
                needsMigration = false,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt stored secret (${e.javaClass.simpleName})")
            DecryptedSecret(value = "", needsMigration = false)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        robolectricKey?.let { return it }
        synchronized(keyLock) {
            val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        setUnlockedDeviceRequired(false)
                    }
                }
                .build()
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(spec)
            return generator.generateKey()
        }
    }

    private fun encryptWithKeystore(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        require(iv.size == GCM_IV_BYTES) { "Unexpected GCM IV length" }
        val ct = cipher.doFinal(plain)
        return iv + ct
    }

    private fun decryptWithKeystore(blob: ByteArray): ByteArray {
        require(blob.size > GCM_IV_BYTES) { "Encrypted secret blob truncated" }
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ct)
    }
}

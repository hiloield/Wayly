package kz.uralsk.citymap.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * Криптографический модуль защиты данных приложения:
 * - Android Keystore AES-256-GCM для шифрования токенов сессии;
 * - Android Keystore HMAC-SHA256 для контроля целостности записей пользователей в SQLite;
 * - PBKDF2WithHmacSHA256 (100 000 итераций, 256-бит соль) для стойкого хеширования паролей;
 * - санитизация пользовательского ввода и валидация внешних URL.
 */
internal object SecurityVault {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val AES_KEY_ALIAS = "uralsk_citymap_session_aes256_v1"
    private const val HMAC_KEY_ALIAS = "uralsk_citymap_integrity_hmac_v1"
    private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128

    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val PBKDF2_ITERATIONS = 100_000
    private const val PBKDF2_KEY_BITS = 256
    private const val SALT_BYTES = 32
    private const val TOKEN_BYTES = 32

    private val secureRandom = SecureRandom()

    fun generateSalt(): ByteArray = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)

    fun generateSessionToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also(secureRandom::nextBytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
    }

    fun hashPassword(password: String, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): ByteArray {
        val chars = password.toCharArray()
        return try {
            val spec = PBEKeySpec(chars, salt, iterations, PBKDF2_KEY_BITS)
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            Arrays.fill(chars, '\u0000')
        }
    }

    fun verifyPassword(
        password: String,
        saltBase64: String,
        expectedHashBase64: String,
        iterations: Int = PBKDF2_ITERATIONS,
    ): Boolean {
        return try {
            val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
            val expected = Base64.decode(expectedHashBase64, Base64.NO_WRAP)
            val actual = hashPassword(password, salt, iterations)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        }
    }

    fun sha256Base64(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    fun encrypt(plaintext: String): String? {
        return try {
            val cipher = Cipher.getInstance(AES_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = ByteBuffer.allocate(1 + iv.size + encrypted.size)
                .put(iv.size.toByte())
                .put(iv)
                .put(encrypted)
                .array()
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun decrypt(payloadBase64: String): String? {
        return try {
            val combined = Base64.decode(payloadBase64, Base64.NO_WRAP)
            if (combined.size < 1 + GCM_IV_LENGTH + 16) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen != GCM_IV_LENGTH || combined.size <= 1 + ivLen) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(AES_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun signRecord(canonicalData: String): String {
        return try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(getOrCreateHmacKey())
            val bytes = mac.doFinal(canonicalData.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (_: Exception) {
            ""
        }
    }

    fun verifyRecord(canonicalData: String, signatureBase64: String): Boolean {
        if (signatureBase64.isBlank()) return false
        return try {
            val expected = Base64.decode(signatureBase64, Base64.NO_WRAP)
            val actual = Base64.decode(signRecord(canonicalData), Base64.NO_WRAP)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        }
    }

    fun isStrongPassword(password: String): Boolean {
        if (password.length < 8 || password.length > 128) return false
        val hasLetter = password.any { it.isLetter() }
        val hasDigit = password.any { it.isDigit() }
        return hasLetter && hasDigit
    }

    fun sanitizeText(input: String, maxLength: Int): String {
        val cleaned = buildString(input.length.coerceAtMost(maxLength)) {
            for (ch in input) {
                if (ch == '\n' || ch == '\t' || !Character.isISOControl(ch)) {
                    append(ch)
                }
            }
        }
        return cleaned.trim().take(maxLength)
    }

    fun isSafeExternalUrl(url: String): Boolean {
        val normalized = url.trim().lowercase()
        if (normalized.startsWith("https://") || normalized.startsWith("http://")) return true
        if (normalized.startsWith("tel:")) {
            val number = normalized.removePrefix("tel:")
            return number.isNotEmpty() && number.all { it.isDigit() || it in "+-()" }
        }
        return false
    }

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(AES_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            AES_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun getOrCreateHmacKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(HMAC_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            HMAC_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
        )
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}

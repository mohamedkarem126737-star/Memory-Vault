package com.example.crypto

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class LockedPayload(
    val encryptedContent: String,
    val passwordSalt: String,
    val passwordHash: String,
)

object MemoryCrypto {
    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 65_536
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    fun lockMemory(plainDescription: String, password: String): LockedPayload {
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }

        val keyBytes = deriveKey(password, salt)
        val passwordDigest = sha256(keyBytes + salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val secretKey = SecretKeySpec(keyBytes, "AES")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plainDescription.toByteArray(Charsets.UTF_8))

        val combined = iv + cipherBytes
        return LockedPayload(
            encryptedContent = Base64.encodeToString(combined, Base64.NO_WRAP),
            passwordSalt = Base64.encodeToString(salt, Base64.NO_WRAP),
            passwordHash = Base64.encodeToString(passwordDigest, Base64.NO_WRAP),
        )
    }

    fun unlockMemory(
        encryptedContent: String,
        passwordSalt: String,
        passwordHash: String,
        candidatePassword: String,
    ): String? {
        return try {
            val salt = Base64.decode(passwordSalt, Base64.NO_WRAP)
            val expectedHash = Base64.decode(passwordHash, Base64.NO_WRAP)
            val keyBytes = deriveKey(candidatePassword, salt)
            val actualHash = sha256(keyBytes + salt)

            if (!MessageDigest.isEqual(expectedHash, actualHash)) {
                return null
            }

            val combined = Base64.decode(encryptedContent, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_BYTES) return null
            val iv = combined.copyOfRange(0, GCM_IV_BYTES)
            val cipherBytes = combined.copyOfRange(GCM_IV_BYTES, combined.size)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val secretKey = SecretKeySpec(keyBytes, "AES")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun deriveKey(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun sha256(input: ByteArray): ByteArray {
        return MessageDigest.getInstance("SHA-256").digest(input)
    }
}

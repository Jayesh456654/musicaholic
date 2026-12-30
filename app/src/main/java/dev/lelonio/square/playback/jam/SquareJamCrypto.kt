package dev.lelonio.square.playback.jam

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end AES-128-GCM encryption for Jam messages routed over a public or
 * self-hosted WebSocket relay. Only people holding the invite link's room key
 * can decrypt room state, song titles, or member names.
 */
object SquareJamCrypto {
    private const val KEY_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    fun generateKeyB64(): String {
        val raw = ByteArray(KEY_BYTES)
        random.nextBytes(raw)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
    }

    fun isValidKey(keyB64: String?): Boolean {
        if (keyB64.isNullOrBlank()) return false
        return runCatching { Base64.getUrlDecoder().decode(keyB64).size == KEY_BYTES }.getOrDefault(false)
    }

    fun encrypt(keyB64: String, plaintext: String): String {
        val keyBytes = Base64.getUrlDecoder().decode(keyB64)
        require(keyBytes.size == KEY_BYTES) { "Invalid Jam room key" }
        val iv = ByteArray(IV_BYTES)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(combined)
    }

    fun decrypt(keyB64: String, encoded: String): String? = runCatching {
        val keyBytes = Base64.getUrlDecoder().decode(keyB64)
        if (keyBytes.size != KEY_BYTES) return@runCatching null
        val combined = Base64.getUrlDecoder().decode(encoded)
        if (combined.size <= IV_BYTES + 16) return@runCatching null
        val iv = combined.copyOfRange(0, IV_BYTES)
        val payload = combined.copyOfRange(IV_BYTES, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(payload), StandardCharsets.UTF_8)
    }.getOrNull()
}

package io.yumeko.vp.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class VaultHeader(
    val chunkSize: Int,
    val plainSize: Long,
    val baseNonce: ByteArray
)

/**
 * Seekable Chunked AES-256-GCM cipher.
 *
 * File layout ("YMKV"):
 *   [0..3]   Magic "YMKV"
 *   [4..7]   Version (1) [LE int]
 *   [8..11]  Chunk plain size (65536) [LE int]
 *   [12..19] Total plaintext byte length [LE long]
 *   [20..31] 12-byte base nonce
 *   [32..]   Sequence of AES-256-GCM encrypted chunks (up to chunkSize + 16 tag bytes each).
 *
 * Each chunk i uses IV = baseNonce XOR (8-byte LE i in last 8 bytes) and AAD = 8-byte LE i.
 * Supports O(1) random-access byte-range decryption without writing plaintext to disk.
 */
object ChunkedVaultCipher {
    const val MAGIC = "YMKV"
    const val VERSION = 1
    const val HEADER_SIZE = 32
    const val DEFAULT_CHUNK_SIZE = 64 * 1024 // 64 KiB
    const val GCM_TAG_BITS = 128
    const val GCM_TAG_BYTES = 16
    const val NONCE_BYTES = 12

    private val secureRandom = SecureRandom()

    fun generateAesKey(): SecretKey {
        val raw = ByteArray(32)
        secureRandom.nextBytes(raw)
        return SecretKeySpec(raw, "AES")
    }

    fun encryptStream(
        input: InputStream,
        outputFile: File,
        key: SecretKey,
        chunkSize: Int = DEFAULT_CHUNK_SIZE
    ): Long {
        val baseNonce = ByteArray(NONCE_BYTES).also { secureRandom.nextBytes(it) }
        val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
        var totalPlain = 0L

        RandomAccessFile(tempFile, "rw").use { raf ->
            raf.setLength(0)
            raf.write(ByteArray(HEADER_SIZE)) // placeholder

            val buf = ByteArray(chunkSize)
            var chunkIndex = 0L

            while (true) {
                var readTotal = 0
                while (readTotal < chunkSize) {
                    val n = input.read(buf, readTotal, chunkSize - readTotal)
                    if (n < 0) break
                    readTotal += n
                }
                if (readTotal == 0) break

                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.ENCRYPT_MODE,
                    key,
                    GCMParameterSpec(GCM_TAG_BITS, deriveChunkIv(baseNonce, chunkIndex))
                )
                cipher.updateAAD(longToLeBytes(chunkIndex))
                val encrypted = cipher.doFinal(buf, 0, readTotal)
                raf.write(encrypted)

                totalPlain += readTotal
                chunkIndex++
            }

            // Write final 32-byte header
            raf.seek(0)
            val headerBuf = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            headerBuf.put(MAGIC.toByteArray(Charsets.US_ASCII))
            headerBuf.putInt(VERSION)
            headerBuf.putInt(chunkSize)
            headerBuf.putLong(totalPlain)
            headerBuf.put(baseNonce)
            raf.write(headerBuf.array())
        }

        if (outputFile.exists()) outputFile.delete()
        if (!tempFile.renameTo(outputFile)) {
            tempFile.copyTo(outputFile, overwrite = true)
            tempFile.delete()
        }
        return totalPlain
    }

    fun readHeader(file: File): VaultHeader {
        RandomAccessFile(file, "r").use { raf ->
            val hdr = ByteArray(HEADER_SIZE)
            raf.readFully(hdr)
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4)
            bb.get(magic)
            require(String(magic, Charsets.US_ASCII) == MAGIC) { "Invalid YMKV magic" }
            val version = bb.int
            require(version == VERSION) { "Unsupported YMKV version: $version" }
            val chunkSize = bb.int
            val plainSize = bb.long
            val baseNonce = ByteArray(NONCE_BYTES)
            bb.get(baseNonce)
            return VaultHeader(chunkSize, plainSize, baseNonce)
        }
    }

    fun decryptRange(
        file: File,
        key: SecretKey,
        start: Long,
        length: Int
    ): ByteArray {
        if (length <= 0) return ByteArray(0)
        val header = readHeader(file)
        if (start >= header.plainSize) return ByteArray(0)

        val actualLen = minOf(length.toLong(), header.plainSize - start).toInt()
        val endExclusive = start + actualLen
        val firstChunk = start / header.chunkSize
        val lastChunk = (endExclusive - 1) / header.chunkSize
        val encChunkStride = header.chunkSize.toLong() + GCM_TAG_BYTES
        val totalChunks = (header.plainSize + header.chunkSize - 1) / header.chunkSize

        val result = ByteArray(actualLen)
        var outOffset = 0

        RandomAccessFile(file, "r").use { raf ->
            for (chunkIdx in firstChunk..lastChunk) {
                val fileOffset = HEADER_SIZE.toLong() + chunkIdx * encChunkStride
                val expectedPlainLen = if (chunkIdx == totalChunks - 1) {
                    val rem = (header.plainSize % header.chunkSize).toInt()
                    if (rem == 0) header.chunkSize else rem
                } else {
                    header.chunkSize
                }
                val encLen = expectedPlainLen + GCM_TAG_BYTES
                val encBuf = ByteArray(encLen)
                raf.seek(fileOffset)
                raf.readFully(encBuf)

                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    GCMParameterSpec(GCM_TAG_BITS, deriveChunkIv(header.baseNonce, chunkIdx))
                )
                cipher.updateAAD(longToLeBytes(chunkIdx))
                val plainChunk = cipher.doFinal(encBuf)

                val chunkStartPlain = chunkIdx * header.chunkSize
                val sliceStart = maxOf(0L, start - chunkStartPlain).toInt()
                val sliceEnd = minOf(plainChunk.size.toLong(), endExclusive - chunkStartPlain).toInt()
                val copyLen = sliceEnd - sliceStart
                System.arraycopy(plainChunk, sliceStart, result, outOffset, copyLen)
                outOffset += copyLen
            }
        }
        return result
    }

    fun encryptBytes(plain: ByteArray, key: SecretKey): ByteArray {
        val iv = ByteArray(NONCE_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val enc = cipher.doFinal(plain)
        return iv + enc
    }

    fun decryptBytes(payload: ByteArray, key: SecretKey): ByteArray {
        require(payload.size > NONCE_BYTES + GCM_TAG_BYTES) { "Payload too short" }
        val iv = payload.copyOfRange(0, NONCE_BYTES)
        val enc = payload.copyOfRange(NONCE_BYTES, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(enc)
    }

    internal fun deriveChunkIv(baseNonce: ByteArray, chunkIndex: Long): ByteArray {
        val iv = baseNonce.copyOf()
        val idxBytes = longToLeBytes(chunkIndex)
        for (i in 0 until 8) {
            iv[4 + i] = (iv[4 + i].toInt() xor idxBytes[i].toInt()).toByte()
        }
        return iv
    }

    private fun longToLeBytes(v: Long): ByteArray {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()
    }
}

/**
 * Pure PBKDF2WithHmacSHA256 PIN verifier + Android Keystore master key wrapper.
 */
class PinSecurityManager(private val context: Context) {
    companion object {
        private const val PREFS_NAME = "yumeko_vp_security"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_WRAPPED_VAULT_KEY = "wrapped_vault_key"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_UNTIL = "lockout_until_ms"
        private const val KEY_AUTO_LOCK = "auto_lock_bg"
        private const val KEY_START_MUTED = "start_muted"
        private const val KEYSTORE_ALIAS = "yumeko_vp_master_key"
        private const val PBKDF2_ITERATIONS = 120_000

        fun pbkdf2(pin: String, salt: ByteArray): ByteArray {
            val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        }
    }

    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val random = SecureRandom()

    fun hasPin(): Boolean =
        prefs.contains(KEY_PIN_SALT) && prefs.contains(KEY_PIN_HASH)

    fun isAutoLockEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_LOCK, true)

    fun setAutoLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_LOCK, enabled).apply()
    }

    fun isStartMutedEnabled(): Boolean = prefs.getBoolean(KEY_START_MUTED, false)

    fun setStartMutedEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_START_MUTED, enabled).apply()
    }

    fun remainingLockoutSeconds(): Long {
        val until = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        val diff = until - System.currentTimeMillis()
        return if (diff > 0) (diff + 999) / 1000 else 0L
    }

    fun createPin(pin: String): SecretKey {
        require(pin.length in 4..6 && pin.all { it.isDigit() }) {
            "PIN must be 4 to 6 digits"
        }
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val hash = pbkdf2(pin, salt)
        val vaultKey = getOrCreateVaultKey()

        prefs.edit()
            .putString(KEY_PIN_SALT, android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP))
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .apply()

        return vaultKey
    }

    fun verifyPin(pin: String): SecretKey? {
        if (remainingLockoutSeconds() > 0) return null
        val saltB64 = prefs.getString(KEY_PIN_SALT, null) ?: return null
        val hashB64 = prefs.getString(KEY_PIN_HASH, null) ?: return null
        val salt = android.util.Base64.decode(saltB64, android.util.Base64.NO_WRAP)
        val expectedHash = android.util.Base64.decode(hashB64, android.util.Base64.NO_WRAP)
        val actualHash = pbkdf2(pin, salt)

        return if (MessageDigest.isEqual(expectedHash, actualHash)) {
            prefs.edit().putInt(KEY_FAILED_ATTEMPTS, 0).putLong(KEY_LOCKOUT_UNTIL, 0L).apply()
            getOrCreateVaultKey()
        } else {
            val attempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
            val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, attempts)
            if (attempts >= 5) {
                editor.putLong(KEY_LOCKOUT_UNTIL, System.currentTimeMillis() + 30_000L)
            }
            editor.apply()
            null
        }
    }

    fun changePin(oldPin: String, newPin: String): Boolean {
        if (verifyPin(oldPin) == null) return false
        createPin(newPin)
        return true
    }

    private fun getOrCreateVaultKey(): SecretKey {
        val masterKey = getOrCreateKeystoreMasterKey()
        val wrappedB64 = prefs.getString(KEY_WRAPPED_VAULT_KEY, null)
        if (wrappedB64 != null) {
            val wrapped = android.util.Base64.decode(wrappedB64, android.util.Base64.NO_WRAP)
            val rawKey = decryptWithKeystore(wrapped, masterKey)
            return SecretKeySpec(rawKey, "AES")
        }

        val vaultKey = ChunkedVaultCipher.generateAesKey()
        val wrapped = encryptWithKeystore(vaultKey.encoded, masterKey)
        prefs.edit()
            .putString(KEY_WRAPPED_VAULT_KEY, android.util.Base64.encodeToString(wrapped, android.util.Base64.NO_WRAP))
            .apply()
        return vaultKey
    }

    /**
     * AndroidKeyStore keys with setRandomizedEncryptionRequired(true) reject caller-supplied IVs
     * during ENCRYPT_MODE. Let Keystore generate cipher.iv and store [ivLen][iv][ciphertext].
     */
    private fun encryptWithKeystore(plain: ByteArray, masterKey: SecretKey): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val iv = cipher.iv
        val enc = cipher.doFinal(plain)
        return byteArrayOf(iv.size.toByte()) + iv + enc
    }

    private fun decryptWithKeystore(payload: ByteArray, masterKey: SecretKey): ByteArray {
        require(payload.size > 2) { "Wrapped key payload too short" }
        val ivLen = payload[0].toInt() and 0xFF
        require(payload.size > 1 + ivLen + ChunkedVaultCipher.GCM_TAG_BYTES) {
            "Corrupted wrapped key payload"
        }
        val iv = payload.copyOfRange(1, 1 + ivLen)
        val enc = payload.copyOfRange(1 + ivLen, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            masterKey,
            GCMParameterSpec(ChunkedVaultCipher.GCM_TAG_BITS, iv)
        )
        return cipher.doFinal(enc)
    }

    private fun getOrCreateKeystoreMasterKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(KEYSTORE_ALIAS)) {
            return (ks.getEntry(KEYSTORE_ALIAS, null) as KeyStore.SecretKeyEntry).secretKey
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }
}

package io.yumeko.vp

import io.yumeko.vp.crypto.ChunkedVaultCipher
import io.yumeko.vp.crypto.PinSecurityManager
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import javax.crypto.AEADBadTagException

class VaultCryptoManagerTest {

    @Test
    fun chunkedAesGcmEncryptsAndDecryptsArbitraryByteRanges() {
        val key = ChunkedVaultCipher.generateAesKey()
        // 210 KiB payload spanning 4 chunks (64 KiB each)
        val plain = ByteArray(210 * 1024) { i -> (i % 251).toByte() }
        val tmpFile = File.createTempFile("yumekovp_test_", ".ymkv")
        try {
            val written = ChunkedVaultCipher.encryptStream(ByteArrayInputStream(plain), tmpFile, key)
            assertEquals(plain.size.toLong(), written)

            val header = ChunkedVaultCipher.readHeader(tmpFile)
            assertEquals(plain.size.toLong(), header.plainSize)

            // Cross-chunk range read (starts in chunk 0, spans chunk 1 & 2)
            val start = 60_000L
            val len = 80_000
            val slice = ChunkedVaultCipher.decryptRange(tmpFile, key, start, len)
            assertArrayEquals(plain.copyOfRange(start.toInt(), start.toInt() + len), slice)
        } finally {
            tmpFile.delete()
        }
    }

    @Test(expected = AEADBadTagException::class)
    fun chunkedAesGcmDetectsTampering() {
        val key = ChunkedVaultCipher.generateAesKey()
        val plain = "Top secret YumekoVP video bytes".toByteArray()
        val tmpFile = File.createTempFile("yumekovp_tamper_", ".ymkv")
        try {
            ChunkedVaultCipher.encryptStream(ByteArrayInputStream(plain), tmpFile, key)
            val bytes = tmpFile.readBytes()
            // Flip a bit in the encrypted payload after the 32-byte header
            bytes[40] = (bytes[40].toInt() xor 0xFF).toByte()
            tmpFile.writeBytes(bytes)

            ChunkedVaultCipher.decryptRange(tmpFile, key, 0L, plain.size)
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun pbkdf2PinHashingMatchesDeterministically() {
        val salt = ByteArray(16) { it.toByte() }
        val h1 = PinSecurityManager.pbkdf2("192837", salt)
        val h2 = PinSecurityManager.pbkdf2("192837", salt)
        val hWrong = PinSecurityManager.pbkdf2("000000", salt)

        assertTrue(MessageDigest.isEqual(h1, h2))
        assertFalse(MessageDigest.isEqual(h1, hWrong))
    }
}

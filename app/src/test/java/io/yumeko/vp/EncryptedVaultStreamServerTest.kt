package io.yumeko.vp

import io.yumeko.vp.crypto.ChunkedVaultCipher
import io.yumeko.vp.server.EncryptedVaultStreamServer
import io.yumeko.vp.server.StreamTarget
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.Random

class EncryptedVaultStreamServerTest {

    @Test
    fun servesRootAndPrefixedPlayerAssetsAndExactRanges() {
        val tempDir = Files.createTempDirectory("yumeko_srv_test").toFile()
        try {
            val plainSize = 300 * 1024 // 300 KiB across 5 AES-GCM chunks
            val original = ByteArray(plainSize)
            Random(42L).nextBytes(original)

            val key = ChunkedVaultCipher.generateAesKey()
            val encFile = File(tempDir, "vid1.ymkv")
            ChunkedVaultCipher.encryptStream(ByteArrayInputStream(original), encFile, key)

            val fakeAssets = mapOf(
                "index.html" to "<!doctype html><script src=\"./assets/app.js\"></script>".toByteArray(),
                "assets/app.js" to "console.log('yumeko');".toByteArray(),
                "logo.png" to byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
            )

            val server = EncryptedVaultStreamServer(
                assetLoader = { rel -> fakeAssets[rel] },
                streamResolver = { id ->
                    if (id == "vid1") StreamTarget(encFile, "video/webm") else null
                }
            )
            server.start(key)
            val base = "http://127.0.0.1:${server.port}"

            try {
                // 1. Root and /player/ asset routes must all return 200 OK
                assertHttpText("$base/index.html", 200, "text/html")
                assertHttpText("$base/assets/app.js", 200, "application/javascript")
                assertHttpText("$base/player/index.html", 200, "text/html")
                assertHttpText("$base/player/assets/app.js", 200, "application/javascript")
                assertHttpText("$base/logo.png", 200, "image/png")

                // 2. OPTIONS preflight for Range
                val optConn = (URL("$base/stream/vid1").openConnection() as HttpURLConnection).apply {
                    requestMethod = "OPTIONS"
                }
                assertEquals(204, optConn.responseCode)
                assertEquals("*", optConn.getHeaderField("Access-Control-Allow-Origin"))
                optConn.disconnect()

                // 3. Invalid token must return 403
                val badConn = URL("$base/stream/vid1?token=wrong").openConnection() as HttpURLConnection
                assertEquals(403, badConn.responseCode)
                badConn.disconnect()

                val streamUrl = "$base/stream/vid1?token=${server.authToken}"

                // 4. Open-ended range bytes=0- (Chromium initial request)
                val openConn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Range", "bytes=0-")
                }
                assertEquals(206, openConn.responseCode)
                assertEquals("video/webm", openConn.getHeaderField("Content-Type"))
                assertEquals("bytes 0-${plainSize - 1}/$plainSize", openConn.getHeaderField("Content-Range"))
                val openBytes = openConn.inputStream.use { it.readBytes() }
                assertArrayEquals(original, openBytes)
                openConn.disconnect()

                // 5. Cross-chunk range bytes=60000-150000
                val midConn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Range", "bytes=60000-150000")
                }
                assertEquals(206, midConn.responseCode)
                assertEquals("bytes 60000-150000/$plainSize", midConn.getHeaderField("Content-Range"))
                val midBytes = midConn.inputStream.use { it.readBytes() }
                assertArrayEquals(original.copyOfRange(60000, 150001), midBytes)
                midConn.disconnect()

                // 6. Suffix range bytes=-1024 (MP4 moov atom tail probe)
                val tailConn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Range", "bytes=-1024")
                }
                assertEquals(206, tailConn.responseCode)
                assertEquals("bytes ${plainSize - 1024}-${plainSize - 1}/$plainSize", tailConn.getHeaderField("Content-Range"))
                val tailBytes = tailConn.inputStream.use { it.readBytes() }
                assertArrayEquals(original.copyOfRange(plainSize - 1024, plainSize), tailBytes)
                tailConn.disconnect()

                // 7. Out-of-bounds range must return 416
                val oobConn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Range", "bytes=999999-")
                }
                assertEquals(416, oobConn.responseCode)
                oobConn.disconnect()
            } finally {
                server.stop()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun assertHttpText(url: String, expectedCode: Int, expectedMimePrefix: String) {
        val conn = URL(url).openConnection() as HttpURLConnection
        assertEquals("Failed for $url", expectedCode, conn.responseCode)
        val ct = conn.getHeaderField("Content-Type") ?: ""
        assertTrue("Expected $expectedMimePrefix for $url, got $ct", ct.startsWith(expectedMimePrefix))
        conn.inputStream.use { it.readBytes() }
        conn.disconnect()
    }
}

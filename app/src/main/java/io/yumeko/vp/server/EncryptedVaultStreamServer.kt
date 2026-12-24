package io.yumeko.vp.server

import android.content.Context
import io.yumeko.vp.crypto.ChunkedVaultCipher
import io.yumeko.vp.data.VaultRepository
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.crypto.SecretKey

/**
 * Loopback-only (127.0.0.1) HTTP server with ephemeral 256-bit token authentication.
 * Serves:
 *  - /player/ -> Bundled Yumeko Video Player V2.0 web assets
 *  - /stream/{id}?token=... -> On-the-fly AES-256-GCM decrypted HTTP 206 Range streams
 */
class EncryptedVaultStreamServer(
    private val context: Context,
    private val repo: VaultRepository
) {
    private val executor = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var activeKey: SecretKey? = null

    @Volatile
    private var running = false

    val authToken: String = ByteArray(24).let { bytes ->
        SecureRandom().nextBytes(bytes)
        bytes.joinToString("") { "%02x".format(it) }
    }

    val port: Int
        get() = serverSocket?.localPort ?: 0

    fun start(key: SecretKey) {
        activeKey = key
        if (running) return
        val ss = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        running = true

        executor.execute {
            while (running && !ss.isClosed) {
                try {
                    val client = ss.accept()
                    executor.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        }
    }

    fun updateKey(key: SecretKey?) {
        activeKey = key
    }

    fun stop() {
        running = false
        activeKey = null
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            val input = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()

            val headerBytes = ByteArrayOutputStream()
            var prev = 0
            var cur: Int
            var matchCount = 0
            while (input.read().also { cur = it } != -1) {
                headerBytes.write(cur)
                if ((prev == '\r'.code && cur == '\n'.code)) {
                    matchCount++
                    if (matchCount == 2) break
                } else if (cur != '\r'.code) {
                    matchCount = 0
                }
                prev = cur
                if (headerBytes.size() > 16384) return
            }

            val rawHeader = headerBytes.toString(Charsets.US_ASCII.name())
            val lines = rawHeader.split("\r\n").filter { it.isNotEmpty() }
            if (lines.isEmpty()) return

            val reqParts = lines[0].split(" ")
            if (reqParts.size < 2) return
            val method = reqParts[0].uppercase()
            val fullTarget = reqParts[1]
            val path = fullTarget.substringBefore("?")
            val query = fullTarget.substringAfter("?", "")
            val rangeHeader = lines.firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()

            if (path.startsWith("/stream/")) {
                val token = query.split("&")
                    .firstOrNull { it.startsWith("token=") }
                    ?.substringAfter("=")
                if (token != authToken) {
                    out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    return
                }
                val id = path.removePrefix("/stream/")
                val key = activeKey ?: run {
                    out.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    return
                }
                serveDecryptedStream(id, key, method, rangeHeader, out)
                return
            }

            if (path.startsWith("/player")) {
                val assetRel = path.removePrefix("/player").trimStart('/').ifEmpty { "index.html" }
                servePlayerAsset(assetRel, out)
                return
            }

            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
        }
    }

    private fun servePlayerAsset(assetRel: String, out: java.io.OutputStream) {
        val safePath = "yumeko-player/${assetRel.replace("..", "")}"
        val bytes = try {
            context.assets.open(safePath).use { it.readBytes() }
        } catch (_: Exception) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
            return
        }

        val contentType = when {
            safePath.endsWith(".html") -> "text/html; charset=utf-8"
            safePath.endsWith(".js") -> "application/javascript; charset=utf-8"
            safePath.endsWith(".css") -> "text/css; charset=utf-8"
            safePath.endsWith(".png") -> "image/png"
            safePath.endsWith(".jpg") || safePath.endsWith(".jpeg") -> "image/jpeg"
            safePath.endsWith(".json") -> "application/json"
            safePath.endsWith(".vtt") -> "text/vtt; charset=utf-8"
            else -> "application/octet-stream"
        }

        val hdr = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(hdr.toByteArray())
        out.write(bytes)
        out.flush()
    }

    private fun serveDecryptedStream(
        id: String,
        key: SecretKey,
        method: String,
        rangeHeader: String?,
        out: java.io.OutputStream
    ) {
        val file = repo.getEncryptedVideoFile(id)
        if (!file.exists()) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
            return
        }

        val header = ChunkedVaultCipher.readHeader(file)
        val totalSize = header.plainSize
        var start = 0L
        var end = totalSize - 1

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").split("-")
            start = spec.getOrNull(0)?.toLongOrNull() ?: 0L
            end = spec.getOrNull(1)?.toLongOrNull() ?: minOf(start + 1024 * 1024 - 1, totalSize - 1)
            if (end >= totalSize) end = totalSize - 1
            if (start > end || start < 0) {
                out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$totalSize\r\n\r\n".toByteArray())
                return
            }
        } else if (totalSize > 1024 * 1024) {
            // Stream in manageable chunks even on initial non-range request
            end = totalSize - 1
        }

        val contentLen = end - start + 1
        val status = if (rangeHeader != null) "206 Partial Content" else "200 OK"
        val respHdr = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: video/mp4\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Content-Length: $contentLen\r\n")
            if (rangeHeader != null) {
                append("Content-Range: bytes $start-$end/$totalSize\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        out.write(respHdr.toByteArray())

        if (method == "HEAD") {
            out.flush()
            return
        }

        var cursor = start
        val windowSize = 256 * 1024 // 256 KiB streaming slices
        while (cursor <= end) {
            val toRead = minOf(windowSize.toLong(), end - cursor + 1).toInt()
            val plain = ChunkedVaultCipher.decryptRange(file, key, cursor, toRead)
            if (plain.isEmpty()) break
            out.write(plain)
            cursor += plain.size
        }
        out.flush()
    }
}

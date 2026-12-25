package io.yumeko.vp.server

import android.content.Context
import io.yumeko.vp.crypto.ChunkedVaultCipher
import io.yumeko.vp.data.VaultRepository
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.crypto.SecretKey

data class StreamTarget(
    val file: File,
    val mimeType: String
)

data class ByteRangeSpec(
    val start: Long,
    val end: Long,
    val isPartial: Boolean
)

/**
 * Loopback-only (127.0.0.1) HTTP server with ephemeral 192-bit token authentication.
 * Serves:
 *  - / and /player/ -> Bundled Yumeko Video Player V2.0 web assets
 *  - /stream/{id}?token=... -> On-the-fly AES-256-GCM decrypted HTTP 206 Range streams
 */
class EncryptedVaultStreamServer(
    private val assetLoader: (String) -> ByteArray?,
    private val streamResolver: (String) -> StreamTarget?
) {
    constructor(context: Context, repo: VaultRepository) : this(
        assetLoader = { relPath ->
            try {
                context.assets.open("yumeko-player/$relPath").use { it.readBytes() }
            } catch (_: Exception) {
                null
            }
        },
        streamResolver = { id ->
            val file = repo.getEncryptedVideoFile(id)
            if (file.exists()) {
                StreamTarget(file = file, mimeType = repo.getVideoMimeType(id))
            } else {
                null
            }
        }
    )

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

    @Synchronized
    fun start(key: SecretKey) {
        activeKey = key
        val existing = serverSocket
        if (running && existing != null && !existing.isClosed) return

        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        running = true

        executor.execute {
            while (running && !ss.isClosed) {
                try {
                    val client = ss.accept()
                    executor.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (!running || ss.isClosed) break
                }
            }
        }
    }

    fun updateKey(key: SecretKey?) {
        activeKey = key
    }

    @Synchronized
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
        try {
            socket.use { s ->
                s.tcpNoDelay = true
                val input = BufferedInputStream(s.getInputStream())
                val out = s.getOutputStream()

                val headerBytes = ByteArrayOutputStream()
                var prev = 0
                var cur: Int
                var matchCount = 0
                while (input.read().also { cur = it } != -1) {
                    headerBytes.write(cur)
                    if (prev == '\r'.code && cur == '\n'.code) {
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

                if (method == "OPTIONS") {
                    val preflight = buildString {
                        append("HTTP/1.1 204 No Content\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                        append("Access-Control-Allow-Headers: Range\r\n")
                        append("Access-Control-Expose-Headers: Content-Range, Content-Length, Accept-Ranges\r\n")
                        append("Content-Length: 0\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(preflight.toByteArray())
                    out.flush()
                    return
                }

                if (path.startsWith("/stream/")) {
                    val token = query.split("&")
                        .firstOrNull { it.startsWith("token=") }
                        ?.substringAfter("=")
                    if (token != authToken) {
                        writeEmpty(out, "403 Forbidden")
                        return
                    }
                    val id = path.removePrefix("/stream/")
                    val key = activeKey ?: run {
                        writeEmpty(out, "401 Unauthorized")
                        return
                    }
                    serveDecryptedStream(id, key, method, rangeHeader, out)
                    return
                }

                // Serve bundled Yumeko player assets from both "/" and "/player/"
                val normalized = when {
                    path == "/" || path == "/player" || path == "/player/" -> "index.html"
                    path.startsWith("/player/") -> path.removePrefix("/player/").trimStart('/')
                    else -> path.trimStart('/')
                }
                servePlayerAsset(normalized.ifEmpty { "index.html" }, method, out)
            }
        } catch (_: IOException) {
            // Normal when Chromium MediaPlayer aborts an open-ended range request while seeking
        }
    }

    private fun writeEmpty(out: OutputStream, status: String) {
        out.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        out.flush()
    }

    private fun servePlayerAsset(assetRel: String, method: String, out: OutputStream) {
        val safeRel = assetRel.split("/").filter { it.isNotEmpty() && it != ".." && it != "." }.joinToString("/")
        if (safeRel.isEmpty()) {
            writeEmpty(out, "404 Not Found")
            return
        }

        val bytes = assetLoader(safeRel) ?: run {
            writeEmpty(out, "404 Not Found")
            return
        }

        val contentType = when {
            safeRel.endsWith(".html", true) -> "text/html; charset=utf-8"
            safeRel.endsWith(".js", true) || safeRel.endsWith(".mjs", true) -> "application/javascript; charset=utf-8"
            safeRel.endsWith(".css", true) -> "text/css; charset=utf-8"
            safeRel.endsWith(".png", true) -> "image/png"
            safeRel.endsWith(".jpg", true) || safeRel.endsWith(".jpeg", true) -> "image/jpeg"
            safeRel.endsWith(".webp", true) -> "image/webp"
            safeRel.endsWith(".svg", true) -> "image/svg+xml"
            safeRel.endsWith(".woff2", true) -> "font/woff2"
            safeRel.endsWith(".json", true) -> "application/json; charset=utf-8"
            safeRel.endsWith(".vtt", true) -> "text/vtt; charset=utf-8"
            safeRel.endsWith(".mp3", true) -> "audio/mpeg"
            safeRel.endsWith(".m4a", true) -> "audio/mp4"
            else -> "application/octet-stream"
        }

        val hdr = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(hdr.toByteArray())
        if (method != "HEAD") {
            out.write(bytes)
        }
        out.flush()
    }

    private fun serveDecryptedStream(
        id: String,
        key: SecretKey,
        method: String,
        rangeHeader: String?,
        out: OutputStream
    ) {
        val target = streamResolver(id)
        if (target == null || !target.file.exists()) {
            writeEmpty(out, "404 Not Found")
            return
        }

        val file = target.file
        val header = ChunkedVaultCipher.readHeader(file)
        val totalSize = header.plainSize
        if (totalSize <= 0L) {
            val emptyHdr = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ${target.mimeType}\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(emptyHdr.toByteArray())
            out.flush()
            return
        }

        val range = parseRangeHeader(rangeHeader, totalSize)
        if (range == null) {
            val err = buildString {
                append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                append("Content-Range: bytes */$totalSize\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(err.toByteArray())
            out.flush()
            return
        }

        val contentLen = range.end - range.start + 1
        val status = if (range.isPartial) "206 Partial Content" else "200 OK"
        val respHdr = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: ${target.mimeType}\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Range\r\n")
            append("Access-Control-Expose-Headers: Content-Range, Content-Length, Accept-Ranges\r\n")
            append("Content-Length: $contentLen\r\n")
            if (range.isPartial) {
                append("Content-Range: bytes ${range.start}-${range.end}/$totalSize\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        out.write(respHdr.toByteArray())
        out.flush()

        if (method == "HEAD") return

        var cursor = range.start
        val windowSize = 256 * 1024 // 256 KiB streaming slices
        while (cursor <= range.end) {
            val toRead = minOf(windowSize.toLong(), range.end - cursor + 1).toInt()
            val plain = ChunkedVaultCipher.decryptRange(file, key, cursor, toRead)
            if (plain.isEmpty()) break
            out.write(plain)
            cursor += plain.size
        }
        out.flush()
    }

    companion object {
        /**
         * Parses RFC 7233 single byte ranges:
         *  - "bytes=start-end"
         *  - "bytes=start-"   (open-ended to EOF; common for MP4 moov-at-end seeking)
         *  - "bytes=-suffix"  (last suffix bytes)
         */
        internal fun parseRangeHeader(rangeHeader: String?, totalSize: Long): ByteRangeSpec? {
            if (rangeHeader == null || !rangeHeader.startsWith("bytes=", ignoreCase = true)) {
                return ByteRangeSpec(start = 0L, end = totalSize - 1, isPartial = false)
            }
            val rawSpec = rangeHeader.substring(6).substringBefore(",").trim()
            val dashIdx = rawSpec.indexOf('-')
            if (dashIdx < 0) return null

            val startStr = rawSpec.substring(0, dashIdx).trim()
            val endStr = rawSpec.substring(dashIdx + 1).trim()

            return if (startStr.isEmpty()) {
                // Suffix range: bytes=-N
                val suffixLen = endStr.toLongOrNull() ?: return null
                if (suffixLen <= 0L) return null
                val start = maxOf(0L, totalSize - suffixLen)
                ByteRangeSpec(start = start, end = totalSize - 1, isPartial = true)
            } else {
                val start = startStr.toLongOrNull() ?: return null
                if (start < 0L || start >= totalSize) return null
                val end = if (endStr.isEmpty()) {
                    totalSize - 1
                } else {
                    val parsedEnd = endStr.toLongOrNull() ?: return null
                    if (parsedEnd < start) return null
                    minOf(parsedEnd, totalSize - 1)
                }
                ByteRangeSpec(start = start, end = end, isPartial = true)
            }
        }
    }
}

package io.yumeko.vp.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import io.yumeko.vp.crypto.ChunkedVaultCipher
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKey

data class VaultVideoItem(
    val id: String,
    val title: String,
    val description: String = "",
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val importedAtMs: Long
)

class VaultRepository(private val context: Context) {
    private val vaultDir = File(context.filesDir, "vault").apply {
        mkdirs()
        File(this, ".nomedia").apply { if (!exists()) createNewFile() }
    }
    private val thumbsDir = File(context.filesDir, "thumbs").apply {
        mkdirs()
        File(this, ".nomedia").apply { if (!exists()) createNewFile() }
    }
    private val indexFile = File(context.filesDir, "vault_index.enc")
    private val mimeCache = ConcurrentHashMap<String, String>()

    fun getEncryptedVideoFile(id: String): File = File(vaultDir, "$id.ymkv")

    fun getVideoMimeType(id: String): String = mimeCache[id] ?: "video/mp4"

    fun loadIndex(key: SecretKey): List<VaultVideoItem> {
        if (!indexFile.exists()) return emptyList()
        return try {
            val plain = ChunkedVaultCipher.decryptBytes(indexFile.readBytes(), key)
            val arr = JSONArray(String(plain, Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val item = VaultVideoItem(
                        id = o.getString("id"),
                        title = o.getString("title"),
                        description = o.optString("description", ""),
                        fileName = o.getString("fileName"),
                        mimeType = o.optString("mimeType", "video/mp4"),
                        sizeBytes = o.getLong("sizeBytes"),
                        durationMs = o.optLong("durationMs", 0L),
                        importedAtMs = o.getLong("importedAtMs")
                    )
                    mimeCache[item.id] = item.mimeType
                    add(item)
                }
            }.sortedByDescending { it.importedAtMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveIndex(items: List<VaultVideoItem>, key: SecretKey) {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("description", item.description)
                    put("fileName", item.fileName)
                    put("mimeType", item.mimeType)
                    put("sizeBytes", item.sizeBytes)
                    put("durationMs", item.durationMs)
                    put("importedAtMs", item.importedAtMs)
                }
            )
        }
        val enc = ChunkedVaultCipher.encryptBytes(arr.toString().toByteArray(Charsets.UTF_8), key)
        val tmp = File(indexFile.parentFile, "vault_index.enc.tmp")
        tmp.writeBytes(enc)
        if (indexFile.exists()) indexFile.delete()
        tmp.renameTo(indexFile)
    }

    fun importFromGallery(uri: Uri, key: SecretKey): VaultVideoItem {
        val id = UUID.randomUUID().toString()
        val displayName = resolveDisplayName(uri) ?: "video_${System.currentTimeMillis()}.mp4"
        val mime = context.contentResolver.getType(uri) ?: "video/mp4"
        val outFile = getEncryptedVideoFile(id)

        val plainSize = context.contentResolver.openInputStream(uri)?.use { input ->
            ChunkedVaultCipher.encryptStream(input, outFile, key)
        } ?: error("Cannot open selected gallery video")

        var durationMs = 0L
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
            if (frame != null) {
                val scaled = Bitmap.createScaledBitmap(frame, 640, 360, true)
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 84, baos)
                val encThumb = ChunkedVaultCipher.encryptBytes(baos.toByteArray(), key)
                File(thumbsDir, "$id.ymkt").writeBytes(encThumb)
                if (scaled != frame) scaled.recycle()
                frame.recycle()
            }
            retriever.release()
        } catch (_: Exception) {
            // Thumbnail extraction is best-effort
        }

        val item = VaultVideoItem(
            id = id,
            title = displayName.substringBeforeLast('.'),
            fileName = displayName,
            mimeType = mime,
            sizeBytes = plainSize,
            durationMs = durationMs,
            importedAtMs = System.currentTimeMillis()
        )

        mimeCache[id] = mime
        val current = loadIndex(key).toMutableList()
        current.add(0, item)
        saveIndex(current, key)
        return item
    }

    fun loadDecryptedThumbnail(id: String, key: SecretKey): ByteArray? {
        val f = File(thumbsDir, "$id.ymkt")
        if (!f.exists()) return null
        return try {
            ChunkedVaultCipher.decryptBytes(f.readBytes(), key)
        } catch (_: Exception) {
            null
        }
    }

    fun updateVideoMetadata(id: String, newTitle: String, newDescription: String, key: SecretKey) {
        val cleanTitle = newTitle.trim()
        val cleanDesc = newDescription.trim()
        val updated = loadIndex(key).map { item ->
            if (item.id == id) {
                item.copy(
                    title = cleanTitle.ifEmpty { item.title },
                    description = cleanDesc
                )
            } else {
                item
            }
        }
        saveIndex(updated, key)
    }

    fun deleteVideo(id: String, key: SecretKey) {
        getEncryptedVideoFile(id).delete()
        File(thumbsDir, "$id.ymkt").delete()
        val updated = loadIndex(key).filterNot { it.id == id }
        saveIndex(updated, key)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }
}

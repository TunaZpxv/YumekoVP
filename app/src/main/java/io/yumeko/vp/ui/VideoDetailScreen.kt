package io.yumeko.vp.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.yumeko.vp.data.VaultVideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Video watch page ("Küçük Mod") + seamless in-place Fullscreen ("Büyük Mod", Portrait or Landscape).
 * YumekoWebPlayerView stays in a single unconditional Compose tree slot so toggling modes
 * NEVER reloads the WebView or interrupts playback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoDetailScreen(
    serverPort: Int,
    authToken: String,
    video: VaultVideoItem,
    allVideos: List<VaultVideoItem>,
    isFullscreen: Boolean,
    startMuted: Boolean,
    loadThumbnail: (String) -> ByteArray?,
    onSelectVideo: (VaultVideoItem) -> Unit,
    onEditMetadata: (VaultVideoItem, String, String) -> Unit,
    onWebViewReady: (WebView?) -> Unit,
    onOpenFileChooser: (ValueCallback<Array<Uri>>, Array<String>) -> Boolean,
    onFullscreenChanged: (Boolean) -> Unit,
    onToggleOrientation: () -> Unit,
    onBackToFeed: () -> Unit
) {
    var showEditDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isFullscreen) Color.Black else Color(0xFF07070B))
    ) {
        if (!isFullscreen) {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF101016)),
                navigationIcon = {
                    IconButton(onClick = onBackToFeed) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Listeye Dön",
                            tint = Color.White
                        )
                    }
                },
                title = {
                    Text(
                        text = "YumekoVP",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    IconButton(onClick = { showEditDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Başlığı Düzenle",
                            tint = Color.White
                        )
                    }
                }
            )

            // Video Title & Meta Header above the embedded Small Mode player (Reference Image 4)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    text = video.title,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 23.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                val mb = video.sizeBytes / (1024.0 * 1024.0)
                val dateStr = remember(video.importedAtMs) {
                    SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(video.importedAtMs))
                }
                Text(
                    text = "$dateStr • ${String.format("%.1f MB", mb)} • Şifreli Kasa",
                    color = Color(0xFFA1A1AA),
                    fontSize = 12.sp
                )
            }
        }

        // Persistent WebView Player Slot (switches seamlessly between 16:9 Small Mode and Fullscreen Large Mode)
        YumekoWebPlayerView(
            serverPort = serverPort,
            authToken = authToken,
            videoId = video.id,
            videoTitle = video.title,
            startMuted = startMuted,
            modifier = if (isFullscreen) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            },
            onWebViewReady = onWebViewReady,
            onOpenFileChooser = onOpenFileChooser,
            onFullscreenChanged = onFullscreenChanged,
            onToggleOrientation = onToggleOrientation
        )

        if (!isFullscreen) {
            val otherVideos = remember(allVideos, video.id) {
                allVideos.filterNot { it.id == video.id }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF13131B))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Açıklama",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Düzenle",
                                color = Color(0xFFE50914),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { showEditDialog = true }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = video.description.ifBlank {
                                "Büyük mod (dikey veya yatay tam ekran) için oynatıcının sağ altındaki büyütme simgesine dokunun."
                            },
                            color = Color(0xFFB4B4BE),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }

                if (otherVideos.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Kasadaki Diğer Videolar",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    items(otherVideos, key = { it.id }) { item ->
                        val thumbBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = item.id) {
                            value = withContext(Dispatchers.IO) {
                                loadThumbnail(item.id)?.let {
                                    BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF13131B))
                                .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                                .clickable { onSelectVideo(item) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(124.dp)
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.Black)
                            ) {
                                if (thumbBitmap != null) {
                                    Image(
                                        bitmap = thumbBitmap!!,
                                        contentDescription = item.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(
                                        Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.55f),
                                        modifier = Modifier
                                            .size(28.dp)
                                            .align(Alignment.Center)
                                    )
                                }
                                if (item.durationMs > 0) {
                                    val sec = item.durationMs / 1000
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(4.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color.Black.copy(alpha = 0.8f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            "%02d:%02d".format(sec / 60, sec % 60),
                                            color = Color.White,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(4.dp))
                                val mb = item.sizeBytes / (1024.0 * 1024.0)
                                Text(
                                    text = String.format("%.1f MB • Şifreli", mb),
                                    color = Color(0xFFA1A1AA),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditDialog) {
        EditVideoMetadataDialog(
            item = video,
            onSave = { newTitle, newDesc ->
                onEditMetadata(video, newTitle, newDesc)
                showEditDialog = false
            },
            onDismiss = { showEditDialog = false }
        )
    }
}

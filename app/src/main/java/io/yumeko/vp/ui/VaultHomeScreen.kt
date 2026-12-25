package io.yumeko.vp.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.yumeko.vp.R
import io.yumeko.vp.data.VaultVideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultHomeScreen(
    videos: List<VaultVideoItem>,
    isImporting: Boolean,
    autoLockEnabled: Boolean,
    startMutedEnabled: Boolean,
    loadThumbnail: (String) -> ByteArray?,
    onImportFromGallery: () -> Unit,
    onPlayVideo: (VaultVideoItem) -> Unit,
    onEditMetadata: (VaultVideoItem, String, String) -> Unit,
    onDeleteVideo: (VaultVideoItem) -> Unit,
    onLockVault: () -> Unit,
    onToggleAutoLock: (Boolean) -> Unit,
    onToggleStartMuted: (Boolean) -> Unit,
    onChangePin: (String, String) -> Boolean
) {
    var pendingDelete by remember { mutableStateOf<VaultVideoItem?>(null) }
    var pendingEdit by remember { mutableStateOf<VaultVideoItem?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Color(0xFF07070B),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF101016)),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.yumeko_logo),
                            contentDescription = "YumekoVP",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                "YumekoVP",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "${videos.size} Şifreli Video",
                                color = Color(0xFFA1A1AA),
                                fontSize = 11.sp
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Ayarlar", tint = Color.White)
                    }
                    IconButton(onClick = onLockVault) {
                        Icon(Icons.Default.Lock, contentDescription = "Kilitle", tint = Color(0xFFE50914))
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (!isImporting) onImportFromGallery() },
                containerColor = Color(0xFFE50914),
                contentColor = Color.White,
                icon = {
                    if (isImporting) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(Icons.Default.Add, contentDescription = "Video Yükle")
                    }
                },
                text = { Text(if (isImporting) "Şifreleniyor..." else "Video Yükle") }
            )
        }
    ) { padding ->
        if (videos.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.VideoLibrary,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.25f),
                        modifier = Modifier.size(68.dp)
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Kasanız Şu An Boş",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Galeriden video yükleyin; galeriden silseniz bile şifreli olarak burada saklanır.",
                        color = Color(0xFFA1A1AA),
                        fontSize = 13.sp
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                items(videos, key = { it.id }) { item ->
                    val thumbBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = item.id) {
                        value = withContext(Dispatchers.IO) {
                            loadThumbnail(item.id)?.let {
                                BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
                            }
                        }
                    }
                    VaultFeedCard(
                        item = item,
                        bitmap = thumbBitmap,
                        onOpenVideo = { onPlayVideo(item) },
                        onEdit = { pendingEdit = item },
                        onDelete = { pendingDelete = item }
                    )
                }
            }
        }
    }

    pendingEdit?.let { item ->
        EditVideoMetadataDialog(
            item = item,
            onSave = { newTitle, newDesc ->
                onEditMetadata(item, newTitle, newDesc)
                pendingEdit = null
            },
            onDismiss = { pendingEdit = null }
        )
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = Color(0xFF181820),
            title = { Text("Şifreli Videoyu Sil?", color = Color.White) },
            text = {
                Text(
                    "\"${item.title}\" kalıcı olarak kasadan silinecek.",
                    color = Color(0xFFA1A1AA)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteVideo(item)
                    pendingDelete = null
                }) {
                    Text("Sil", color = Color(0xFFFF4D58), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("İptal", color = Color.White)
                }
            }
        )
    }

    if (showSettings) {
        VaultSettingsDialog(
            autoLockEnabled = autoLockEnabled,
            startMutedEnabled = startMutedEnabled,
            onToggleAutoLock = onToggleAutoLock,
            onToggleStartMuted = onToggleStartMuted,
            onChangePin = onChangePin,
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun VaultFeedCard(
    item: VaultVideoItem,
    bitmap: ImageBitmap?,
    onOpenVideo: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF13131B))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .clickable { onOpenVideo() }
    ) {
        // Full-width 16:9 Thumbnail
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black)
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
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
                        .size(48.dp)
                        .align(Alignment.Center)
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    "AES-256",
                    color = Color(0xFF4ADE80),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (item.durationMs > 0) {
                val totalSec = item.durationMs / 1000
                val durText = "%02d:%02d".format(totalSec / 60, totalSec % 60)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.8f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        durText,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Title + Description + Action Row (matches Reference Image 3 feed style in Dark Theme)
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 22.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(6.dp))

            val mb = item.sizeBytes / (1024.0 * 1024.0)
            val dateStr = remember(item.importedAtMs) {
                SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(item.importedAtMs))
            }
            val descText = item.description.ifBlank {
                "$dateStr • ${String.format("%.1f MB", mb)} • Şifreli kasa içinde güvenle saklanıyor."
            }

            Text(
                text = descText,
                color = Color(0xFFB4B4BE),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "Seçenekler",
                            tint = Color(0xFFA1A1AA)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = Color(0xFF1F1F28)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Başlık & Açıklama Düzenle", color = Color.White) },
                            leadingIcon = {
                                Icon(Icons.Default.Edit, contentDescription = null, tint = Color.White)
                            },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Videoyu Sil", color = Color(0xFFFF4D58)) },
                            leadingIcon = {
                                Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFFF4D58))
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }

                Surface(
                    onClick = onOpenVideo,
                    shape = RoundedCornerShape(50),
                    color = Color(0xFFE50914)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "Videoyu İzle",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun darkOutlinedTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedContainerColor = Color(0xFF101016),
    unfocusedContainerColor = Color(0xFF101016),
    cursorColor = Color(0xFFE50914),
    focusedBorderColor = Color(0xFFE50914),
    unfocusedBorderColor = Color(0xFF3F3F4A),
    focusedLabelColor = Color(0xFFFF4D58),
    unfocusedLabelColor = Color(0xFFA1A1AA)
)

@Composable
fun EditVideoMetadataDialog(
    item: VaultVideoItem,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember(item.id) { mutableStateOf(item.title) }
    var description by remember(item.id) { mutableStateOf(item.description) }
    val fieldColors = darkOutlinedTextFieldColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF181820),
        title = { Text("Video Bilgilerini Düzenle", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Başlık") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Açıklama (isteğe bağlı)") },
                    minLines = 2,
                    maxLines = 4,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title, description) }) {
                Text("Kaydet", color = Color(0xFFE50914), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("İptal", color = Color.White)
            }
        }
    )
}

@Composable
private fun VaultSettingsDialog(
    autoLockEnabled: Boolean,
    startMutedEnabled: Boolean,
    onToggleAutoLock: (Boolean) -> Unit,
    onToggleStartMuted: (Boolean) -> Unit,
    onChangePin: (String, String) -> Boolean,
    onDismiss: () -> Unit
) {
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val fieldColors = darkOutlinedTextFieldColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF181820),
        title = { Text("Kasa ve Oynatıcı Ayarları", color = Color.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Videoları Sessiz Başlat",
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = startMutedEnabled, onCheckedChange = onToggleStartMuted)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Arka Planda Otomatik Kilitle",
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = autoLockEnabled, onCheckedChange = onToggleAutoLock)
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                Text("PIN Değiştir (4–6 hane)", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                OutlinedTextField(
                    value = oldPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) oldPin = it },
                    label = { Text("Mevcut PIN") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) newPin = it },
                    label = { Text("Yeni PIN") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                msg?.let { Text(it, color = Color(0xFF4ADE80), fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (newPin.length in 4..6 && onChangePin(oldPin, newPin)) {
                    msg = "PIN güncellendi!"
                    oldPin = ""
                    newPin = ""
                } else {
                    msg = "Mevcut veya yeni PIN geçersiz."
                }
            }) {
                Text("Güncelle", color = Color(0xFFE50914), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Kapat", color = Color.White)
            }
        }
    )
}

package io.yumeko.vp.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.yumeko.vp.R
import io.yumeko.vp.data.VaultVideoItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultHomeScreen(
    videos: List<VaultVideoItem>,
    isImporting: Boolean,
    autoLockEnabled: Boolean,
    loadThumbnail: (String) -> ByteArray?,
    onImportFromGallery: () -> Unit,
    onPlayVideo: (VaultVideoItem) -> Unit,
    onDeleteVideo: (VaultVideoItem) -> Unit,
    onLockVault: () -> Unit,
    onToggleAutoLock: (Boolean) -> Unit,
    onChangePin: (String, String) -> Boolean
) {
    var pendingDelete by remember { mutableStateOf<VaultVideoItem?>(null) }
    var showSettings by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = Color(0xFF050507),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0A0A0F)),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.yumeko_logo),
                            contentDescription = "YumekoVP",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                "YumekoVP",
                                color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "AES-256-GCM Encrypted Vault",
                                color = Color(0xFF4ADE80),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings", tint = Color.White)
                    }
                    IconButton(onClick = onLockVault) {
                        Icon(Icons.Default.Lock, contentDescription = "Lock Vault", tint = Color(0xFFFF4D58))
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
                        Icon(Icons.Default.Add, contentDescription = "Import")
                    }
                },
                text = { Text(if (isImporting) "Encrypting..." else "Import Video") }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(12.dp))

            // Security Status Banner
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF121218))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Security,
                    contentDescription = null,
                    tint = Color(0xFF4ADE80),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Imported videos are encrypted inside app storage (.ymkv) and remain safe even if deleted from your Gallery.",
                    color = Color(0xFFD4D4D8),
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }

            Spacer(Modifier.height(16.dp))

            if (videos.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.VideoLibrary,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.25f),
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Your Encrypted Vault is Empty",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Tap \"Import Video\" to encrypt and store videos from your Gallery.",
                            color = Color(0xFFA1A1AA),
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 160.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 96.dp)
                ) {
                    items(videos, key = { it.id }) { item ->
                        val thumbBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = item.id) {
                            value = withContext(Dispatchers.IO) {
                                loadThumbnail(item.id)?.let {
                                    BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
                                }
                            }
                        }
                        VaultVideoCard(
                            item = item,
                            bitmap = thumbBitmap,
                            onClick = { onPlayVideo(item) },
                            onDelete = { pendingDelete = item }
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = Color(0xFF14141B),
            title = { Text("Delete Encrypted Video?", color = Color.White) },
            text = {
                Text(
                    "\"${item.fileName}\" will be permanently erased from the vault.",
                    color = Color(0xFFA1A1AA)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteVideo(item)
                    pendingDelete = null
                }) {
                    Text("Delete", color = Color(0xFFFF4D58), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", color = Color.White)
                }
            }
        )
    }

    if (showSettings) {
        VaultSettingsDialog(
            autoLockEnabled = autoLockEnabled,
            onToggleAutoLock = onToggleAutoLock,
            onChangePin = onChangePin,
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun VaultVideoCard(
    item: VaultVideoItem,
    bitmap: ImageBitmap?,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF121218))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .clickable { onClick() }
    ) {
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
                    tint = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier
                        .size(36.dp)
                        .align(Alignment.Center)
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text("AES-256", color = Color(0xFF4ADE80), fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
            ) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color.White, modifier = Modifier.size(15.dp))
            }

            if (item.durationMs > 0) {
                val totalSec = item.durationMs / 1000
                val durText = "%02d:%02d".format(totalSec / 60, totalSec % 60)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.75f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(durText, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = item.title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            val mb = item.sizeBytes / (1024.0 * 1024.0)
            Text(
                text = String.format("%.1f MB • Encrypted", mb),
                color = Color(0xFFA1A1AA),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun VaultSettingsDialog(
    autoLockEnabled: Boolean,
    onToggleAutoLock: (Boolean) -> Unit,
    onChangePin: (String, String) -> Boolean,
    onDismiss: () -> Unit
) {
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF14141B),
        title = { Text("Vault Security Settings", color = Color.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-Lock in Background", color = Color.White, fontSize = 13.sp)
                    Switch(checked = autoLockEnabled, onCheckedChange = onToggleAutoLock)
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                Text("Change PIN (4–6 digits)", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                OutlinedTextField(
                    value = oldPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) oldPin = it },
                    label = { Text("Current PIN") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) newPin = it },
                    label = { Text("New PIN") },
                    singleLine = true
                )
                msg?.let { Text(it, color = Color(0xFF4ADE80), fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (newPin.length in 4..6 && onChangePin(oldPin, newPin)) {
                    msg = "PIN updated!"
                    oldPin = ""
                    newPin = ""
                } else {
                    msg = "Invalid current or new PIN."
                }
            }) {
                Text("Update PIN", color = Color(0xFFE50914), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = Color.White)
            }
        }
    )
}

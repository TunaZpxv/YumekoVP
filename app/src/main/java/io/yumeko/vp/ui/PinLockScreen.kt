package io.yumeko.vp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.yumeko.vp.R

@Composable
fun PinLockScreen(
    isSetupMode: Boolean,
    lockoutSeconds: Long,
    isUnlocking: Boolean,
    errorMessage: String?,
    onPinComplete: (String) -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var firstSetupPin by remember { mutableStateOf<String?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }

    val activeError = errorMessage ?: localError
    val titleText = when {
        isSetupMode && firstSetupPin == null -> "Create Your Vault PIN"
        isSetupMode && firstSetupPin != null -> "Confirm Your Vault PIN"
        else -> "YumekoVP Encrypted Vault"
    }
    val subtitleText = when {
        isSetupMode && firstSetupPin == null -> "Choose a 4–6 digit PIN to protect your private videos"
        isSetupMode && firstSetupPin != null -> "Re-enter your PIN to verify"
        lockoutSeconds > 0 -> "Too many failed attempts. Wait ${lockoutSeconds}s"
        else -> "Enter your PIN to unlock AES-256-GCM storage"
    }

    fun submitDigit(d: String) {
        if (lockoutSeconds > 0 || pin.length >= 6) return
        localError = null
        pin += d
    }

    fun handleConfirm() {
        if (pin.length < 4) {
            localError = "Enter at least 4 digits"
            return
        }
        if (isSetupMode) {
            if (firstSetupPin == null) {
                firstSetupPin = pin
                pin = ""
            } else if (firstSetupPin == pin) {
                val finalPin = pin
                pin = ""
                firstSetupPin = null
                onPinComplete(finalPin)
            } else {
                localError = "PINs did not match. Try again."
                firstSetupPin = null
                pin = ""
            }
        } else {
            val attempt = pin
            pin = ""
            onPinComplete(attempt)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A0A0F), Color(0xFF050507))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 400.dp)
                .verticalScroll(rememberScrollState())
                .align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(Modifier.height(12.dp))

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(
                    painter = painterResource(id = R.drawable.yumeko_logo),
                    contentDescription = "YumekoVP Logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(88.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .border(2.dp, Color(0xFFE50914), RoundedCornerShape(22.dp))
                )

                Spacer(Modifier.height(18.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = Color(0xFFE50914),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = titleText,
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(6.dp))

                Text(
                    text = subtitleText,
                    color = Color(0xFFA1A1AA),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(24.dp))

                // 6-dot PIN indicator
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(6) { idx ->
                        val filled = idx < pin.length
                        Box(
                            modifier = Modifier
                                .size(if (filled) 15.dp else 13.dp)
                                .clip(CircleShape)
                                .background(
                                    if (filled) Color(0xFFE50914) else Color.White.copy(alpha = 0.16f)
                                )
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = activeError ?: " ",
                    color = Color(0xFFFF4D58),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // Keypad
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9")
                )
                for (row in rows) {
                    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        for (digit in row) {
                            PinKeyButton(label = digit) { submitDigit(digit) }
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .clickable(enabled = pin.isNotEmpty()) {
                                pin = pin.dropLast(1)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Backspace,
                            contentDescription = "Backspace",
                            tint = Color.White.copy(alpha = 0.8f)
                        )
                    }

                    PinKeyButton(label = "0") { submitDigit("0") }

                    Button(
                        onClick = { handleConfirm() },
                        enabled = pin.length >= 4 && lockoutSeconds == 0L && !isUnlocking,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE50914),
                            disabledContainerColor = Color.White.copy(alpha = 0.1f)
                        ),
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.size(72.dp)
                    ) {
                        if (isUnlocking) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(22.dp)
                            )
                        } else {
                            Text("OK", fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PinKeyButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

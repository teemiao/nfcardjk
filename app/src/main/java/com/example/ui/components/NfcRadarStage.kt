package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.AmberChip
import com.example.ui.theme.CoralAlert
import com.example.ui.theme.CyanPulse
import com.example.ui.theme.EmeraldSignal
import com.example.viewmodel.NfcHardwareState

@Composable
fun NfcRadarHeroCard(
    hardwareState: NfcHardwareState,
    isReading: Boolean,
    onOpenNfcSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "nfc_radar_pulse")
    val pulseProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isReading) 900 else 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_progress"
    )

    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = shape
            )
            .testTag("nfc_radar_hero")
    ) {
        // Background generated studio NFC artwork
        Image(
            painter = painterResource(id = R.drawable.img_nfc_radar_card),
            contentDescription = "NFC 非接触式感应示意图",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(256.dp)
        )

        // Dark readability scrim
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(256.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xBB070D19),
                            Color(0x660B1528),
                            Color(0xEE080E1C)
                        )
                    )
                )
        )

        // Live animated RF pulse rings when hardware is ready
        if (hardwareState == NfcHardwareState.READY) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(256.dp)
            ) {
                val center = Offset(size.width * 0.5f, size.height * 0.44f)
                val maxRadius = size.minDimension * 0.56f
                for (ring in 0..2) {
                    val phase = (pulseProgress + ring * 0.33f) % 1f
                    val radius = 24.dp.toPx() + phase * maxRadius
                    val alpha = (1f - phase) * if (isReading) 0.72f else 0.45f
                    drawCircle(
                        color = CyanPulse.copy(alpha = alpha),
                        radius = radius,
                        center = center,
                        style = Stroke(width = if (isReading) 2.5.dp.toPx() else 1.5.dp.toPx())
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(256.dp)
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top hardware live status badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val (statusText, dotColor) = when (hardwareState) {
                    NfcHardwareState.READY -> stringResource(R.string.nfc_status_ready) to EmeraldSignal
                    NfcHardwareState.DISABLED -> stringResource(R.string.nfc_status_disabled) to AmberChip
                    NfcHardwareState.UNSUPPORTED -> stringResource(R.string.nfc_status_unsupported) to CoralAlert
                }
                StatusDotBadge(
                    label = if (isReading) stringResource(R.string.scan_reading) else statusText,
                    dotColor = if (isReading) CyanPulse else dotColor,
                    containerColor = Color(0xCC0D1628),
                    contentColor = Color.White
                )

                Icon(
                    imageVector = Icons.Filled.Nfc,
                    contentDescription = "NFC 标志",
                    tint = CyanPulse,
                    modifier = Modifier.size(26.dp)
                )
            }

            // Bottom instructional copy + actionable NFC Settings button when disabled
            Column {
                Text(
                    text = stringResource(R.string.scan_hero_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(6.dp))
                val description = when (hardwareState) {
                    NfcHardwareState.READY -> stringResource(R.string.scan_hero_subtitle)
                    NfcHardwareState.DISABLED -> stringResource(R.string.scan_disabled_tip)
                    NfcHardwareState.UNSUPPORTED -> stringResource(R.string.scan_unsupported_tip)
                }
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFCBD5E1)
                )

                if (hardwareState == NfcHardwareState.DISABLED) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onOpenNfcSettings,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanPulse,
                            contentColor = Color(0xFF001F29)
                        ),
                        modifier = Modifier.testTag("open_nfc_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.nfc_open_settings))
                    }
                }
            }
        }
    }
}

package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Contactless
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CardEntity
import com.example.nfc.CardCategory
import com.example.nfc.HexUtils
import com.example.ui.theme.AccessCardEnd
import com.example.ui.theme.AccessCardMid
import com.example.ui.theme.AccessCardStart
import com.example.ui.theme.ChipGoldDark
import com.example.ui.theme.ChipGoldLight
import com.example.ui.theme.ChipGoldMid
import com.example.ui.theme.MonoLargeStyle
import com.example.ui.theme.MonoSmallStyle
import com.example.ui.theme.NdefCardEnd
import com.example.ui.theme.NdefCardMid
import com.example.ui.theme.NdefCardStart
import com.example.ui.theme.SmartCardEnd
import com.example.ui.theme.SmartCardMid
import com.example.ui.theme.SmartCardStart
import com.example.ui.theme.TransitCardEnd
import com.example.ui.theme.TransitCardMid
import com.example.ui.theme.TransitCardStart

@Composable
fun SmartCardArtwork(
    card: CardEntity,
    modifier: Modifier = Modifier,
    onToggleFavorite: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val gradientColors = when (card.category) {
        CardCategory.TRANSIT -> listOf(TransitCardStart, TransitCardMid, TransitCardEnd)
        CardCategory.NDEF_TAG -> listOf(NdefCardStart, NdefCardMid, NdefCardEnd)
        CardCategory.ACCESS_CHIP -> listOf(AccessCardStart, AccessCardMid, AccessCardEnd)
        CardCategory.SMART_CARD -> listOf(SmartCardStart, SmartCardMid, SmartCardEnd)
    }

    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1.62f)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = gradientColors,
                    start = Offset.Zero,
                    end = Offset(1000f, 700f)
                )
            )
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.22f),
                shape = shape
            )
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
            .testTag("smart_card_artwork_${card.uid}")
    ) {
        // Subtle RF wave watermark & diagonal sheen
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.92f, size.height * 0.22f)
            for (i in 1..4) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.055f),
                    radius = size.height * (0.28f * i),
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.15f, size.height * 0.12f),
                    radius = size.width * 0.65f
                ),
                radius = size.width * 0.65f,
                center = Offset(size.width * 0.15f, size.height * 0.12f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Row: Category pill + Favorite star & Contactless icon
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = card.category.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Contactless,
                        contentDescription = "非接触式 NFC 卡片",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(22.dp)
                    )
                    if (onToggleFavorite != null) {
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = onToggleFavorite,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("card_favorite_button")
                        ) {
                            Icon(
                                imageVector = if (card.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = if (card.isFavorite) "取消收藏" else "收藏卡片",
                                tint = if (card.isFavorite) ChipGoldLight else Color.White.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
            }

            // Middle Row: Metallic EMV Chip + Title / Balance + Full Card Number Row
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        MetallicChipIcon(modifier = Modifier.size(width = 40.dp, height = 30.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = card.displayName,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (card.balanceCents != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "电子钱包余额",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f)
                            )
                            Text(
                                text = HexUtils.formatCurrencyYuan(card.balanceCents),
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                    }
                }

                if (card.cardNumber != null) {
                    Text(
                        text = card.cardNumber,
                        style = MonoLargeStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White.copy(alpha = 0.95f),
                        maxLines = 2
                    )
                }
            }

            // Bottom Row: UID + Tech badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text(
                        text = "UID",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.6f)
                    )
                    Text(
                        text = card.uid,
                        style = MonoLargeStyle,
                        color = Color.White
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    card.techList.take(2).forEach { tech ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.25f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = tech,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.92f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetallicChipIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(ChipGoldLight, ChipGoldMid, ChipGoldDark),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            ),
            cornerRadius = corner
        )
        val strokeColor = Color(0xFF78350F).copy(alpha = 0.55f)
        val strokeWidth = 1.dp.toPx()
        // Horizontal pad lines
        drawLine(strokeColor, Offset(0f, size.height * 0.34f), Offset(size.width, size.height * 0.34f), strokeWidth)
        drawLine(strokeColor, Offset(0f, size.height * 0.66f), Offset(size.width, size.height * 0.66f), strokeWidth)
        // Vertical pad lines
        drawLine(strokeColor, Offset(size.width * 0.33f, 0f), Offset(size.width * 0.33f, size.height), strokeWidth)
        drawLine(strokeColor, Offset(size.width * 0.67f, 0f), Offset(size.width * 0.67f, size.height), strokeWidth)
        // Center contact rectangle
        drawRoundRect(
            color = ChipGoldLight.copy(alpha = 0.45f),
            topLeft = Offset(size.width * 0.33f, size.height * 0.34f),
            size = Size(size.width * 0.34f, size.height * 0.32f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
        )
        drawRoundRect(
            color = strokeColor,
            cornerRadius = corner,
            style = Stroke(width = strokeWidth)
        )
    }
}

@Composable
fun StatusDotBadge(
    label: String,
    dotColor: Color,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = containerColor,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor
            )
        }
    }
}

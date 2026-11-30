package com.frament.numera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.frament.numera.data.model.ListingType
import com.frament.numera.ui.theme.Gold
import com.frament.numera.ui.theme.Green
import com.frament.numera.ui.theme.Orange
import com.frament.numera.ui.theme.Red
import com.frament.numera.util.Format

/** "Продажа" (green) or "Аукцион" (gold) pill. */
@Composable
fun TypeBadge(type: ListingType, modifier: Modifier = Modifier) {
    val label: String
    val icon: ImageVector
    val color: Color
    when (type) {
        ListingType.SALE -> {
            label = "Продажа"; icon = Icons.Filled.Sell; color = Green
        }
        ListingType.AUCTION -> {
            label = "Аукцион"; icon = Icons.Filled.Gavel; color = Gold
        }
    }
    Pill(icon = icon, text = label, color = color, modifier = modifier)
}

/** Time left in an auction: green > 1 day, orange ≤ 1 day, red ≤ 1 hour, grey when over. */
@Composable
fun AuctionCountdown(endsAt: Long, now: Long, modifier: Modifier = Modifier) {
    val left = Format.timeLeft(now, endsAt)
    val color = when {
        left == null -> MaterialTheme.colorScheme.onSurfaceVariant
        endsAt - now <= 3_600_000L -> Red
        endsAt - now <= 86_400_000L -> Orange
        else -> Green
    }
    Pill(
        icon = Icons.Filled.Timer,
        text = left?.let { "$it до конца" } ?: "Аукцион завершён",
        color = color,
        modifier = modifier,
    )
}

@Composable
private fun Pill(icon: ImageVector, text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, color = color, style = MaterialTheme.typography.labelSmall)
    }
}

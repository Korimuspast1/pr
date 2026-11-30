package com.frament.numera.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.frament.numera.ui.theme.Gold
import com.frament.numera.ui.theme.Green
import com.frament.numera.ui.theme.OnGold
import com.frament.numera.ui.theme.Orange

/** The "feed is empty" state — the first thing every new user sees. */
@Composable
fun EmptyFeedState(onSellClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        EmptyIllustration()
        Spacer(Modifier.height(28.dp))
        Text("Пока пусто", style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Здесь появятся номера, которые пользователи выставят на продажу.\nСтаньте первым — это займёт меньше минуты.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onSellClick,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = OnGold),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Выставить номер", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Shown when the search/filter matched nothing (as opposed to a brand-new empty feed). */
@Composable
fun NoResultsState(onReset: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(16.dp))
        Text("Ничего не найдено", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "Попробуйте другой номер или сбросьте фильтр",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onReset, shape = RoundedCornerShape(12.dp)) {
            Text("Сбросить", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Offline hint: the list is rendered from the local cache. */
@Composable
fun OfflineBanner(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Orange.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.CloudOff, contentDescription = null, tint = Orange, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            "Нет связи — показаны сохранённые номера",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurface,
        )
    }
}

/** Two stacked "cards" with a gold accent — a lightweight illustration for the empty feed. */
@Composable
private fun EmptyIllustration() {
    val colors = MaterialTheme.colorScheme
    Box(modifier = Modifier.size(width = 168.dp, height = 124.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = CornerRadius(14.dp.toPx())
            // Back card
            drawRoundRect(
                color = colors.surfaceContainerHigh,
                topLeft = Offset(66.dp.toPx(), 4.dp.toPx()),
                size = Size(96.dp.toPx(), 64.dp.toPx()),
                cornerRadius = radius,
            )
            // Front card
            drawRoundRect(
                color = colors.surfaceContainerHighest,
                topLeft = Offset(14.dp.toPx(), 34.dp.toPx()),
                size = Size(112.dp.toPx(), 78.dp.toPx()),
                cornerRadius = radius,
            )
            // Accent bar + "text lines" on the front card
            drawRoundRect(
                color = Gold,
                topLeft = Offset(28.dp.toPx(), 50.dp.toPx()),
                size = Size(36.dp.toPx(), 7.dp.toPx()),
                cornerRadius = CornerRadius(3.5f.dp.toPx()),
            )
            drawRoundRect(
                color = colors.onSurfaceVariant.copy(alpha = 0.55f),
                topLeft = Offset(28.dp.toPx(), 66.dp.toPx()),
                size = Size(78.dp.toPx(), 6.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx()),
            )
            drawRoundRect(
                color = colors.onSurfaceVariant.copy(alpha = 0.3f),
                topLeft = Offset(28.dp.toPx(), 80.dp.toPx()),
                size = Size(52.dp.toPx(), 6.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx()),
            )
        }
        // "+" badge
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 12.dp)
                .size(34.dp)
                .clip(CircleShape)
                .background(Gold),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = OnGold, modifier = Modifier.size(20.dp))
        }
    }
}

/** Inline form error with an icon. */
@Composable
fun FormError(message: String?, modifier: Modifier = Modifier) {
    if (message.isNullOrBlank()) return
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.error.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.error, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
    }
}

/** Inline info banner (e.g. "password reset email sent"). */
@Composable
fun InfoBanner(message: String?, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    if (message.isNullOrBlank()) return
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Green.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Green, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(message, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
    }
}

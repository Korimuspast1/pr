package com.dot.agent.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dot.agent.ui.theme.AccentBlue
import com.dot.agent.ui.theme.AccentInk
import com.dot.agent.ui.theme.GeminiPurple
import com.dot.agent.ui.theme.Surface
import com.dot.agent.ui.theme.SurfaceHigh
import com.dot.agent.ui.theme.SurfaceStroke
import com.dot.agent.ui.theme.TextMuted
import com.dot.agent.ui.theme.TextPrimary

/** Gemini-style suggestion pill. */
@Composable
fun SuggestionChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: String? = null,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(percent = 50),
        color = SurfaceHigh,
        modifier = modifier,
    ) {
        Text(
            text = if (leading == null) text else "$leading  $text",
            color = TextPrimary,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
}

/** Charcoal rounded card; pass [onClick] to make the whole card tappable. */
@Composable
fun DotCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    corner: Dp = 24.dp,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    val frame = modifier
        .fillMaxWidth()
        .background(Surface, shape)
        .border(BorderStroke(1.dp, SurfaceStroke), shape)
    val clickable = if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)
    Column(frame.then(clickable).padding(contentPadding), content = content)
}

/** Light-blue pill button (Gemini's "Try now" control), or an outlined one. */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = true,
) {
    val shape: Shape = RoundedCornerShape(percent = 50)
    val skin = if (filled) {
        Modifier.background(AccentBlue, shape)
    } else {
        Modifier.border(BorderStroke(1.dp, SurfaceStroke), shape)
    }
    Box(
        modifier
            .then(skin)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
    ) {
        Text(
            text = text,
            color = if (filled) AccentInk else TextPrimary,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Settings section header. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = TextMuted,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(start = 8.dp, top = 22.dp, bottom = 8.dp),
    )
}

/** One settings row: title + optional subtitle + optional trailing control. */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Surface, shape)
            .border(BorderStroke(1.dp, SurfaceStroke), shape)
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, style = MaterialTheme.typography.titleMedium)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = TextMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        trailing?.invoke()
    }
}

/** Small rounded badge (provider kind, model name, step counter). */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, color: Color = SurfaceHigh) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier
            .background(color, shape)
            .border(BorderStroke(1.dp, SurfaceStroke), shape)
            .clip(shape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(text, color = TextMuted, style = MaterialTheme.typography.labelMedium)
    }
}

/** Purple/grey dot: at a glance whether a permission or switch is on. */
@Composable
fun StatusDot(ok: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(10.dp)
            .background(if (ok) GeminiPurple else Color(0xFF5A5B60), CircleShape),
    )
}

/** Muted helper text. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = TextMuted,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier.padding(vertical = 6.dp),
    )
}
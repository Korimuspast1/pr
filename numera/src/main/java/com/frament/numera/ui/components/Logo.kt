package com.frament.numera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frament.numera.ui.theme.Blue
import com.frament.numera.ui.theme.Gold
import com.frament.numera.ui.theme.GoldDeep
import com.frament.numera.ui.theme.OnGold

/** App mark: gold rounded tile with a "#". */
@Composable
fun NumeraLogo(size: Dp = 40.dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape((size.value * 0.28f).dp))
            .background(Brush.linearGradient(listOf(Gold, GoldDeep))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "#",
            color = OnGold,
            fontSize = (size.value * 0.58f).sp,
            fontWeight = FontWeight.Black,
        )
    }
}

/** Circular initials avatar; falls back to "#" when the name is empty. */
@Composable
fun Avatar(name: String, size: Dp, modifier: Modifier = Modifier) {
    val initials = name.trim()
        .split(' ')
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.take(1).uppercase() }
        .ifBlank { "#" }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(Gold, Blue))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            color = OnGold,
            fontSize = (size.value * 0.38f).sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Small coloured dot used for "online / cached" indicators. */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
fun rememberAppColors() = MaterialTheme.colorScheme

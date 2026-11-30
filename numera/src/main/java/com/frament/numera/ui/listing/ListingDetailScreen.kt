@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.frament.numera.ui.listing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.frament.numera.data.model.ListingType
import com.frament.numera.ui.components.AuctionCountdown
import com.frament.numera.ui.components.Avatar
import com.frament.numera.ui.components.FormError
import com.frament.numera.ui.components.SecondaryButton
import com.frament.numera.ui.components.TypeBadge
import com.frament.numera.ui.theme.Blue
import com.frament.numera.ui.theme.Gold
import com.frament.numera.util.Format

@Composable
fun ListingDetailScreen(
    listingId: String,
    currentUid: String?,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ListingDetailViewModel = viewModel(key = "listing-$listingId") {
        ListingDetailViewModel(listingId, currentUid)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    val now = remember { System.currentTimeMillis() }
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(state.deleted) {
        if (state.deleted) onDeleted()
    }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Номер", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    if (state.isOwner) {
                        IconButton(onClick = { confirmDelete = true }, enabled = !state.isDeleting) {
                            Icon(Icons.Filled.Delete, contentDescription = "Снять с продажи", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { innerPadding ->
        val listing = state.listing
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Gold, strokeWidth = 3.dp)
            }

            listing == null -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp, alignment = Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Filled.CloudOff, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(48.dp))
                Text("Номер не найден", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Возможно, продавец уже снял его с продажи",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                state.error?.let { FormError(it) }
                SecondaryButton(text = "Назад", onClick = onBack, fillWidth = false)
            }

            else -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TypeBadge(listing.type)
                    Spacer(Modifier.width(10.dp))
                    if (state.isOwner) {
                        Text("Это ваш номер", style = MaterialTheme.typography.labelMedium, color = Gold)
                    }
                }
                Text(
                    text = listing.number,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.onBackground,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                )
                HorizontalDivider(color = colors.outlineVariant)

                InfoRow(label = if (listing.type == ListingType.AUCTION) "Стартовая цена" else "Цена") {
                    Text(Format.price(listing.price, listing.currency), color = Gold, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                listing.endsAt?.let { endsAt ->
                    InfoRow(label = "Аукцион") { AuctionCountdown(endsAt = endsAt, now = now) }
                    InfoRow(label = "До конца") { Text(Format.date(endsAt), color = colors.onSurface) }
                }
                if (listing.description.isNotBlank()) {
                    InfoRow(label = "Описание") {
                        Text(listing.description, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                    }
                }
                InfoRow(label = "Продавец") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(listing.sellerName.ifBlank { listing.sellerHandle }, size = 28.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("@${listing.sellerHandle}", color = Blue, style = MaterialTheme.typography.bodyLarge)
                        if (listing.sellerName.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Text("· ${listing.sellerName}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                InfoRow(label = "Опубликовано") { Text(Format.date(listing.createdAt), color = colors.onSurface) }

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
                ) {
                    Text(
                        text = "Ставки, чат с продавцом и оплата появятся в следующих версиях. Пока это тестовая лента.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }

                FormError(state.error)

                if (state.isOwner) {
                    SecondaryButton(
                        text = "Снять с продажи",
                        onClick = { confirmDelete = true },
                        icon = Icons.Filled.Delete,
                        destructive = true,
                        loading = state.isDeleting,
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Снять номер с продажи?") },
            text = { Text("Объявление исчезнет из ленты у всех пользователей. Отменить это действие нельзя.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.delete()
                }) { Text("Снять", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
            containerColor = colors.surfaceContainerHigh,
        )
    }
}

@Composable
private fun InfoRow(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

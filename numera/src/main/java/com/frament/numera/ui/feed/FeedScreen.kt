package com.frament.numera.ui.feed

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.frament.numera.ui.components.ChoiceChip
import com.frament.numera.ui.components.EmptyFeedState
import com.frament.numera.ui.components.FormError
import com.frament.numera.ui.components.ListingCard
import com.frament.numera.ui.components.NoResultsState
import com.frament.numera.ui.components.NumeraLogo
import com.frament.numera.ui.components.OfflineBanner
import com.frament.numera.ui.components.SearchField
import com.frament.numera.ui.components.StatusDot
import com.frament.numera.ui.theme.Gold
import com.frament.numera.ui.theme.Green
import kotlinx.coroutines.delay

@Composable
fun FeedScreen(
    onOpenListing: (String) -> Unit,
    onSellClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FeedViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Re-evaluate countdowns / relative times every 30 seconds.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    val items = state.visible

    Column(modifier = modifier.fillMaxSize()) {
        FeedHeader(online = !state.fromCache)
        SearchField(
            value = state.query,
            onValueChange = viewModel::setQuery,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FeedFilter.entries.forEach { filter ->
                val icon = when (filter) {
                    FeedFilter.ALL -> null
                    FeedFilter.SALE -> Icons.Filled.Sell
                    FeedFilter.AUCTION -> Icons.Filled.Gavel
                }
                ChoiceChip(
                    label = filter.label,
                    selected = state.filter == filter,
                    onClick = { viewModel.setFilter(filter) },
                    leadingIcon = icon,
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        when {
            state.loading && state.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Gold, strokeWidth = 3.dp)
            }

            state.items.isEmpty() && state.error != null -> Column(
                Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Не удалось загрузить ленту", style = MaterialTheme.typography.titleMedium)
                FormError(state.error)
                Button(onClick = viewModel::retry, shape = RoundedCornerShape(12.dp)) {
                    Text("Повторить")
                }
            }

            items.isEmpty() && state.isFiltered -> NoResultsState(onReset = viewModel::resetFilters)

            items.isEmpty() -> EmptyFeedState(onSellClick = onSellClick)

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.fromCache) item { OfflineBanner() }
                if (state.error != null) item { FormError(state.error) }
                items(items, key = { it.id }) { listing ->
                    ListingCard(listing = listing, now = now, onClick = { onOpenListing(listing.id) })
                }
            }
        }
    }
}

@Composable
private fun FeedHeader(online: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NumeraLogo(size = 32.dp)
        Spacer(Modifier.width(10.dp))
        Text("Numera", style = MaterialTheme.typography.titleLarge, color = colors.onBackground)
        Spacer(Modifier.weight(1f))
        StatusDot(color = if (online) Green else colors.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (online) "online" else "офлайн",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = colors.onSurfaceVariant,
        )
    }
}

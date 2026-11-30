package com.frament.numera.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frament.numera.AppGraph
import com.frament.numera.data.firebase.ListingRepository
import com.frament.numera.data.firebase.toUserMessage
import com.frament.numera.data.model.Listing
import com.frament.numera.data.model.ListingType
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class FeedFilter(val label: String, val type: ListingType?) {
    ALL("Все", null),
    SALE("Продажа", ListingType.SALE),
    AUCTION("Аукцион", ListingType.AUCTION),
}

data class FeedUiState(
    val items: List<Listing> = emptyList(),
    val loading: Boolean = true,
    val fromCache: Boolean = false,
    val error: String? = null,
    val query: String = "",
    val filter: FeedFilter = FeedFilter.ALL,
) {
    /** Search matches the number (raw or digits-only), description or seller handle. */
    val visible: List<Listing>
        get() {
            val q = query.trim()
            val digits = q.filter { it.isDigit() }
            val handle = q.removePrefix("@").lowercase()
            return items.filter { listing ->
                val matchesFilter = filter.type == null || listing.type == filter.type
                val matchesQuery = q.isBlank() ||
                    listing.number.contains(q, ignoreCase = true) ||
                    (digits.length >= 2 && listing.number.filter { it.isDigit() }.contains(digits)) ||
                    listing.description.contains(q, ignoreCase = true) ||
                    listing.sellerHandle.lowercase().contains(handle)
                matchesFilter && matchesQuery
            }
        }

    val isFiltered: Boolean get() = query.isNotBlank() || filter != FeedFilter.ALL
}

class FeedViewModel(
    private val repository: ListingRepository = AppGraph.listings,
) : ViewModel() {

    private val _state = MutableStateFlow(FeedUiState())
    val state: StateFlow<FeedUiState> = _state.asStateFlow()

    private var subscription: Job? = null

    init {
        subscribe()
    }

    private fun subscribe() {
        subscription?.cancel()
        subscription = viewModelScope.launch {
            repository.observeFeed().collect { snapshot ->
                _state.update { current ->
                    current.copy(
                        items = snapshot.value ?: current.items,
                        loading = false,
                        fromCache = snapshot.fromCache,
                        error = snapshot.error?.toUserMessage(),
                    )
                }
            }
        }
    }

    fun retry() {
        _state.update { it.copy(loading = it.items.isEmpty(), error = null) }
        subscribe()
    }

    fun setQuery(value: String) = _state.update { it.copy(query = value) }

    fun setFilter(value: FeedFilter) = _state.update { it.copy(filter = value) }

    fun resetFilters() = _state.update { it.copy(query = "", filter = FeedFilter.ALL) }
}

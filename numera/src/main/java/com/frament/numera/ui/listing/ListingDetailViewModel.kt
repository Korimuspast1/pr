package com.frament.numera.ui.listing

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frament.numera.AppGraph
import com.frament.numera.data.firebase.ListingRepository
import com.frament.numera.data.firebase.toUserMessage
import com.frament.numera.data.model.Listing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ListingDetailUiState(
    val listing: Listing? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val isOwner: Boolean = false,
    val isDeleting: Boolean = false,
    val deleted: Boolean = false,
)

class ListingDetailViewModel(
    private val listingId: String,
    private val currentUid: String?,
    private val repository: ListingRepository = AppGraph.listings,
) : ViewModel() {

    private val _state = MutableStateFlow(ListingDetailUiState())
    val state: StateFlow<ListingDetailUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeOne(listingId).collect { snapshot ->
                _state.update {
                    it.copy(
                        listing = snapshot.value,
                        loading = false,
                        error = snapshot.error?.toUserMessage(),
                        isOwner = snapshot.value?.sellerId != null && snapshot.value.sellerId == currentUid,
                    )
                }
            }
        }
    }

    /** Owner removes the listing; the feed updates everywhere through the realtime listener. */
    fun delete() {
        val current = _state.value
        if (!current.isOwner || current.isDeleting) return
        _state.update { it.copy(isDeleting = true, error = null) }
        viewModelScope.launch {
            try {
                repository.delete(listingId)
                _state.update { it.copy(isDeleting = false, deleted = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "delete failed: ${e.message}")
                _state.update { it.copy(isDeleting = false, error = e.toUserMessage()) }
            }
        }
    }

    private companion object {
        const val TAG = "NumeraListing"
    }
}

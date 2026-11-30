package com.frament.numera.ui.profile

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frament.numera.AppGraph
import com.frament.numera.data.firebase.AuthRepository
import com.frament.numera.data.firebase.ListingRepository
import com.frament.numera.data.firebase.UserRepository
import com.frament.numera.data.firebase.toUserMessage
import com.frament.numera.data.model.Listing
import com.frament.numera.data.model.UserProfile
import com.frament.numera.util.Handle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileUiState(
    val uid: String = "",
    val email: String = "",
    /** Name from Firebase Auth — shown until the Firestore profile arrives. */
    val authName: String = "",
    val profile: UserProfile? = null,
    val profileLoading: Boolean = true,
    val profileMissing: Boolean = false,
    val profileError: String? = null,
    val handleInput: String = "",
    val handleEdited: Boolean = false,
    val isSaving: Boolean = false,
    val myListings: List<Listing> = emptyList(),
    val myLoading: Boolean = true,
    val myError: String? = null,
    val message: String? = null,
    val error: String? = null,
) {
    val displayName: String get() = profile?.displayName?.takeIf { it.isNotBlank() } ?: authName.ifBlank { "Пользователь" }
    val handle: String get() = profile?.handle ?: ""
    val canSave: Boolean get() = !isSaving && Handle.isValid(handleInput) && handleInput.trim() != handle
}

class ProfileViewModel(
    private val uid: String,
    private val users: UserRepository = AppGraph.users,
    private val listings: ListingRepository = AppGraph.listings,
    private val auth: AuthRepository = AppGraph.auth,
) : ViewModel() {

    private val _state = MutableStateFlow(ProfileUiState(uid = uid))
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    init {
        auth.currentUser?.let { user ->
            _state.update { it.copy(email = user.email ?: "", authName = user.displayName ?: "") }
        }
        viewModelScope.launch {
            users.observeProfile(uid).collect { snapshot ->
                _state.update { current ->
                    current.copy(
                        profile = snapshot.value,
                        profileLoading = false,
                        profileMissing = snapshot.value == null && snapshot.error == null,
                        profileError = snapshot.error?.toUserMessage(),
                        handleInput = if (current.handleEdited) current.handleInput else (snapshot.value?.handle ?: ""),
                    )
                }
            }
        }
        viewModelScope.launch {
            listings.observeBySeller(uid).collect { snapshot ->
                _state.update {
                    it.copy(
                        myListings = snapshot.value ?: it.myListings,
                        myLoading = false,
                        myError = snapshot.error?.toUserMessage(),
                    )
                }
            }
        }
    }

    fun onHandleInput(value: String) = _state.update {
        it.copy(
            handleInput = value.lowercase().filter { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '_' },
            handleEdited = true,
            message = null,
            error = null,
        )
    }

    fun saveHandle() {
        val current = _state.value
        if (!current.canSave) return
        _state.update { it.copy(isSaving = true, error = null, message = null) }
        viewModelScope.launch {
            try {
                auth.updateProfile(uid, displayName = current.displayName, handle = current.handleInput)
                // Keep the handle shown until Firestore confirms the write.
                _state.update {
                    it.copy(isSaving = false, message = "@${current.handleInput.trim()} сохранён", profile = it.profile?.copy(handle = it.handleInput.trim()))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update profile failed: ${e.message}")
                _state.update { it.copy(isSaving = false, error = e.toUserMessage()) }
            }
        }
    }

    private companion object {
        const val TAG = "NumeraProfile"
    }
}

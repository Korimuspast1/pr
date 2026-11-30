package com.frament.numera.ui.sell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.util.Log
import com.frament.numera.AppGraph
import com.frament.numera.data.firebase.AuthRepository
import com.frament.numera.data.firebase.ListingRepository
import com.frament.numera.data.firebase.UserRepository
import com.frament.numera.data.firebase.toUserMessage
import com.frament.numera.data.model.Currency
import com.frament.numera.data.model.ListingType
import com.frament.numera.data.model.NewListing
import com.frament.numera.util.Handle
import com.frament.numera.util.Validation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.floor

/** Auction length presets offered in the form (hours). */
val AUCTION_DURATIONS: List<Pair<Long, String>> = listOf(
    24L to "1 день",
    72L to "3 дня",
    168L to "7 дней",
)

data class SellUiState(
    val number: String = "",
    val type: ListingType = ListingType.SALE,
    val price: String = "",
    val currency: Currency = Currency.TON,
    val description: String = "",
    val durationHours: Long = 72,
    val isSubmitting: Boolean = false,
    val error: String? = null,
) {
    /** Parsed price or null when the field is empty / not a number. */
    val priceValue: Double?
        get() = price.trim()
            .replace(',', '.')
            .replace(" ", "")
            .replace("\u00A0", "")
            .toDoubleOrNull()
            ?.takeIf { it >= 0 && it == floor(it * 100) / 100 }

    val numberError: String?
        get() = if (number.isBlank() || Validation.isValidPhone(number)) null else "5–24 цифр, можно «+», скобки, пробелы и дефисы"

    val priceError: String?
        get() = when {
            price.isBlank() -> null
            priceValue == null -> "Введите число, например 1500 или 1500.5"
            priceValue == 0.0 -> "Цена должна быть больше нуля"
            else -> null
        }

    val canSubmit: Boolean
        get() = !isSubmitting && Validation.isValidPhone(number) && priceError == null && (priceValue ?: 0.0) > 0 && description.length <= 500
}

class SellViewModel(
    private val listings: ListingRepository = AppGraph.listings,
    private val users: UserRepository = AppGraph.users,
    private val auth: AuthRepository = AppGraph.auth,
) : ViewModel() {

    private val _state = MutableStateFlow(SellUiState())
    val state: StateFlow<SellUiState> = _state.asStateFlow()

    fun onNumberChange(value: String) = _state.update { it.copy(number = value.filter { ch -> ch.isDigit() || ch in "+()- ".toSet() }, error = null) }
    fun onPriceChange(value: String) = _state.update { it.copy(price = value.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' || ch == ' ' }, error = null) }
    fun onDescriptionChange(value: String) = _state.update { it.copy(description = value.take(500)) }
    fun setType(value: ListingType) = _state.update { it.copy(type = value) }
    fun setCurrency(value: Currency) = _state.update { it.copy(currency = value) }
    fun setDuration(hours: Long) = _state.update { it.copy(durationHours = hours) }

    fun submit(onPublished: () -> Unit) {
        val current = _state.value
        if (!current.canSubmit) return
        val price = current.priceValue ?: return
        _state.update { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            try {
                val user = auth.currentUser ?: throw IllegalStateException("Войдите, чтобы выставить номер")
                val profile = users.fetchProfile(user.uid)
                val sellerName = profile?.displayName?.takeIf { it.isNotBlank() }
                    ?: user.displayName
                    ?: user.email?.substringBefore('@')
                    ?: "Пользователь"
                val sellerHandle = profile?.handle?.takeIf { Handle.isValid(it) }
                    ?: Handle.suggest(sellerName)
                val draft = NewListing(
                    number = current.number.trim(),
                    type = current.type,
                    price = price,
                    currency = current.currency,
                    description = current.description.trim(),
                    durationHours = if (current.type == ListingType.AUCTION) current.durationHours else 0L,
                )
                listings.create(draft, sellerId = user.uid, sellerName = sellerName, sellerHandle = sellerHandle)
                _state.value = SellUiState(currency = current.currency)
                onPublished()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "create listing failed: ${e.message}")
                _state.update { it.copy(isSubmitting = false, error = e.toUserMessage()) }
            }
        }
    }

    private companion object {
        const val TAG = "NumeraSell"
    }
}

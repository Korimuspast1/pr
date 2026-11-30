@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.frament.numera.ui.sell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.frament.numera.data.model.Currency
import com.frament.numera.data.model.Listing
import com.frament.numera.data.model.ListingType
import com.frament.numera.ui.components.ChoiceChip
import com.frament.numera.ui.components.FormError
import com.frament.numera.ui.components.ListingCard
import com.frament.numera.ui.components.NumeraTextField
import com.frament.numera.ui.components.PrimaryButton
import com.frament.numera.ui.components.SectionLabel

@Composable
fun SellScreen(
    onPublished: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SellViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Выставить номер", style = MaterialTheme.typography.titleLarge) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            SectionLabel("Номер телефона")
            NumeraTextField(
                value = state.number,
                onValueChange = viewModel::onNumberChange,
                label = "Номер",
                placeholder = "+7 999 123-45-67",
                leadingIcon = Icons.Filled.PhoneIphone,
                isError = state.numberError != null,
                supportingText = state.numberError ?: "С кодом страны, как на сим-карте",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = KeyboardType.Phone),
                imeAction = ImeAction.Next,
            )

            SectionLabel("Формат")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(
                    label = "Продажа",
                    selected = state.type == ListingType.SALE,
                    onClick = { viewModel.setType(ListingType.SALE) },
                    leadingIcon = Icons.Filled.Sell,
                )
                ChoiceChip(
                    label = "Аукцион",
                    selected = state.type == ListingType.AUCTION,
                    onClick = { viewModel.setType(ListingType.AUCTION) },
                    leadingIcon = Icons.Filled.Gavel,
                )
            }
            AnimatedVisibility(visible = state.type == ListingType.AUCTION) {
                Column {
                    SectionLabel("Длительность аукциона")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AUCTION_DURATIONS.forEach { (hours, label) ->
                            ChoiceChip(
                                label = label,
                                selected = state.durationHours == hours,
                                onClick = { viewModel.setDuration(hours) },
                            )
                        }
                    }
                }
            }

            SectionLabel("Цена")
            NumeraTextField(
                value = state.price,
                onValueChange = viewModel::onPriceChange,
                label = "Цена, ${state.currency.code}",
                leadingIcon = Icons.Filled.Tag,
                isError = state.priceError != null,
                supportingText = state.priceError ?: "Например: 150 или 1500.5",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = KeyboardType.Decimal),
                imeAction = ImeAction.Next,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Currency.entries.forEach { currency ->
                    ChoiceChip(
                        label = currency.code,
                        selected = state.currency == currency,
                        onClick = { viewModel.setCurrency(currency) },
                    )
                }
            }

            SectionLabel("Описание · не обязательно")
            NumeraTextField(
                value = state.description,
                onValueChange = viewModel::onDescriptionChange,
                label = "Описание",
                placeholder = "Оператор, регион, чем хорош номер…",
                singleLine = false,
                minLines = 3,
                maxLines = 5,
                supportingText = "${state.description.length}/500",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, keyboardType = KeyboardType.Text),
                imeAction = ImeAction.Done,
            )

            SectionLabel("Так будет выглядеть в ленте")
            ListingCard(listing = state.toPreviewListing(), now = System.currentTimeMillis(), onClick = {})

            FormError(state.error)
            Spacer(Modifier.height(6.dp))
            PrimaryButton(
                text = if (state.type == ListingType.AUCTION) "Выставить на аукцион" else "Выставить на продажу",
                onClick = {
                    keyboard?.hide()
                    viewModel.submit(onPublished)
                },
                enabled = state.canSubmit,
                loading = state.isSubmitting,
            )
            Text(
                text = "Номер сразу появится в ленте у всех пользователей",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Local preview of the card built from the form as it is right now. */
private fun SellUiState.toPreviewListing(): Listing = Listing(
    id = "preview",
    number = number.ifBlank { "+7 000 000-00-00" },
    type = type,
    price = priceValue ?: 0.0,
    currency = currency,
    description = description,
    durationHours = if (type == ListingType.AUCTION) durationHours else 0L,
    sellerId = "",
    sellerName = "Вы",
    sellerHandle = "вы",
    createdAt = System.currentTimeMillis(),
)

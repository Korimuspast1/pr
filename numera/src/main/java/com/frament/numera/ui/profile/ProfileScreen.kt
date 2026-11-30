@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.frament.numera.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.frament.numera.data.model.ListingType
import com.frament.numera.ui.auth.AuthViewModel
import com.frament.numera.ui.components.Avatar
import com.frament.numera.ui.components.FormError
import com.frament.numera.ui.components.InfoBanner
import com.frament.numera.ui.components.ListingCard
import com.frament.numera.ui.components.NumeraTextField
import com.frament.numera.ui.components.SecondaryButton
import com.frament.numera.ui.components.SectionLabel
import com.frament.numera.ui.theme.Blue
import com.frament.numera.ui.theme.Gold
import com.frament.numera.util.Handle

@Composable
fun ProfileScreen(
    uid: String,
    authViewModel: AuthViewModel,
    onOpenListing: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ProfileViewModel = viewModel(key = "profile-$uid") { ProfileViewModel(uid) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmLogout by remember { mutableStateOf(false) }
    val now = remember { System.currentTimeMillis() }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Профиль", style = MaterialTheme.typography.titleLarge) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(name = state.displayName, size = 64.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(state.displayName, style = MaterialTheme.typography.titleLarge)
                        if (state.handle.isNotBlank()) {
                            Text("@${state.handle}", style = MaterialTheme.typography.bodyMedium, color = Blue)
                        }
                        if (state.email.isNotBlank()) {
                            Text(state.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (!state.profileLoading && state.profileMissing) {
                item {
                    FormError("Профиля нет в Firestore. Проверьте, что создана база и применены правила из firebase/firestore.rules, затем перезапустите приложение.")
                }
            }
            if (state.profileError != null) {
                item { FormError(state.profileError) }
            }

            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Stat(value = state.myListings.size.toString(), label = "моих номеров в ленте")
                        Spacer(Modifier.width(24.dp))
                        Stat(value = state.myListings.count { it.type == ListingType.AUCTION }.toString(), label = "на аукционе")
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel("@username")
                    NumeraTextField(
                        value = state.handleInput,
                        onValueChange = viewModel::onHandleInput,
                        label = "@username",
                        leadingIcon = Icons.Filled.Person,
                        isError = state.handleInput.isNotEmpty() && !Handle.isValid(state.handleInput),
                        supportingText = "Видно покупателям в карточках. 3–20 символов: a–z, 0–9, _",
                        imeAction = ImeAction.Done,
                        onImeAction = { viewModel.saveHandle() },
                    )
                    SecondaryButton(
                        text = "Сохранить",
                        onClick = viewModel::saveHandle,
                        enabled = state.canSave,
                        loading = state.isSaving,
                        fillWidth = false,
                    )
                }
            }

            state.message?.let { message -> item { InfoBanner(message) } }
            state.error?.let { error -> item { FormError(error) } }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Мои номера", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(
                        if (state.myLoading) "…" else state.myListings.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.myLoading && state.myListings.isEmpty()) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Gold) }
            }
            if (!state.myLoading && state.myListings.isEmpty()) {
                item {
                    Text(
                        "Вы ещё не выставляли номера. Нажмите «Продать» внизу — и они появятся здесь и в общей ленте.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            state.myError?.let { error -> item { FormError(error) } }

            items(state.myListings, key = { it.id }) { listing ->
                ListingCard(listing = listing, now = now, onClick = { onOpenListing(listing.id) })
            }

            item {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(18.dp))
                    SecondaryButton(
                        text = "Выйти из аккаунта",
                        onClick = { confirmLogout = true },
                        icon = Icons.Filled.Logout,
                        destructive = true,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Numera 0.1 · тестовая версия",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Выйти из аккаунта?") },
            text = { Text("Ваши номера останутся в ленте. Войти можно будет снова в любой момент.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    authViewModel.logout()
                }) { Text("Выйти", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Отмена") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleLarge, color = Gold, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

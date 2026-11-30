package com.frament.numera.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frament.numera.ui.components.FormError
import com.frament.numera.ui.components.NumeraLogo
import com.frament.numera.ui.components.NumeraTextField
import com.frament.numera.ui.components.PasswordField
import com.frament.numera.ui.components.PrimaryButton
import com.frament.numera.ui.theme.Gold
import com.frament.numera.util.Handle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegisterScreen(
    authViewModel: AuthViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by authViewModel.register.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun submit() {
        keyboard?.hide()
        focusManager.clearFocus()
        authViewModel.registerSubmit()
    }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Регистрация", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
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
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                NumeraLogo(size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Создайте аккаунт", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Это займёт полминуты",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            NumeraTextField(
                value = state.displayName,
                onValueChange = authViewModel::onDisplayNameChange,
                label = "Имя",
                placeholder = "Как к вам обращаться",
                leadingIcon = Icons.Filled.Person,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, keyboardType = KeyboardType.Text),
                imeAction = ImeAction.Next,
                onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
            )
            NumeraTextField(
                value = state.handle,
                onValueChange = authViewModel::onHandleChange,
                label = "@username",
                placeholder = "будет видно в карточках",
                leadingIcon = Icons.Filled.Person,
                isError = state.handle.isNotEmpty() && !Handle.isValid(state.handle),
                supportingText = "3–20 символов: a–z, 0–9, _",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = KeyboardType.Ascii),
                imeAction = ImeAction.Next,
                onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
            )
            NumeraTextField(
                value = state.email,
                onValueChange = authViewModel::onRegisterEmailChange,
                label = "Email",
                leadingIcon = Icons.Filled.Email,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = KeyboardType.Email),
                imeAction = ImeAction.Next,
                onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
            )
            PasswordField(
                value = state.password,
                onValueChange = authViewModel::onRegisterPasswordChange,
                label = "Пароль",
                supportingText = "Минимум 6 символов",
                imeAction = ImeAction.Next,
                onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
            )
            PasswordField(
                value = state.confirmPassword,
                onValueChange = authViewModel::onConfirmPasswordChange,
                label = "Повторите пароль",
                isError = state.confirmPassword.isNotEmpty() && !state.passwordsMatch,
                supportingText = if (state.confirmPassword.isNotEmpty() && !state.passwordsMatch) "Пароли не совпадают" else null,
                imeAction = ImeAction.Done,
                onImeAction = { submit() },
            )
            FormError(state.error)
            Spacer(Modifier.height(4.dp))
            PrimaryButton(text = "Создать аккаунт", onClick = { submit() }, loading = state.isLoading)
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Уже есть аккаунт?", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onBack) {
                    Text("Войти", color = Gold)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

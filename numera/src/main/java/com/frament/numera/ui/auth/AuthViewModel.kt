package com.frament.numera.ui.auth

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.frament.numera.AppGraph
import com.frament.numera.data.firebase.AuthRepository
import com.frament.numera.data.firebase.toUserMessage
import com.frament.numera.util.Handle
import com.frament.numera.util.Validation
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the app is in terms of authentication; drives the root navigation. */
sealed interface Session {
    data object Loading : Session
    data object SignedOut : Session
    data class SignedIn(val user: FirebaseUser) : Session
}

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
    val info: String? = null,
)

data class RegisterUiState(
    val displayName: String = "",
    val handle: String = "",
    /** Once the user typed a handle manually we stop re-suggesting one from the name. */
    val handleEdited: Boolean = false,
    val email: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val isLoading: Boolean = false,
    val error: String? = null,
) {
    val passwordsMatch: Boolean get() = password == confirmPassword
}

class AuthViewModel(
    private val auth: AuthRepository = AppGraph.auth,
) : ViewModel() {

    private val _session = MutableStateFlow<Session>(Session.Loading)
    val session: StateFlow<Session> = _session.asStateFlow()

    private val _login = MutableStateFlow(LoginUiState())
    val login: StateFlow<LoginUiState> = _login.asStateFlow()

    private val _register = MutableStateFlow(RegisterUiState())
    val register: StateFlow<RegisterUiState> = _register.asStateFlow()

    init {
        viewModelScope.launch {
            auth.observeAuthState().collect { user ->
                if (user == null) {
                    _session.value = Session.SignedOut
                } else {
                    _session.value = Session.SignedIn(user)
                    // Fire-and-forget: the public profile doc may still be missing
                    // (e.g. its write failed during registration because rules were not deployed yet).
                    viewModelScope.launch {
                        try {
                            auth.ensureProfile(user, Handle.suggest(user.displayName ?: user.email ?: "user"))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "users/${user.uid} not written: ${e.message}")
                        }
                    }
                }
            }
        }
    }

    // ---- Login ----

    fun onLoginEmailChange(value: String) = _login.update { it.copy(email = value, error = null, info = null) }
    fun onLoginPasswordChange(value: String) = _login.update { it.copy(password = value, error = null) }

    fun loginSubmit() {
        val state = _login.value
        if (state.isLoading) return
        val email = state.email.trim()
        when {
            !Validation.isValidEmail(email) -> {
                _login.update { it.copy(error = "Введите корректный email") }
                return
            }
            state.password.length < 6 -> {
                _login.update { it.copy(error = "Пароль должен быть не короче 6 символов") }
                return
            }
        }
        _login.update { it.copy(isLoading = true, error = null, info = null) }
        viewModelScope.launch {
            try {
                auth.login(email, state.password)
                _login.value = LoginUiState(email = email)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "login failed: ${e.message}")
                _login.update { it.copy(isLoading = false, error = e.toUserMessage()) }
            }
        }
    }

    fun resetPassword() {
        val email = _login.value.email.trim()
        if (!Validation.isValidEmail(email)) {
            _login.update { it.copy(error = "Введите email, на который отправить ссылку для сброса") }
            return
        }
        viewModelScope.launch {
            try {
                auth.sendPasswordReset(email)
                _login.update { it.copy(info = "Письмо со ссылкой для сброса отправлено на $email", error = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _login.update { it.copy(error = e.toUserMessage()) }
            }
        }
    }

    // ---- Register ----

    fun onDisplayNameChange(value: String) = _register.update {
        val handle = if (it.handleEdited) it.handle else Handle.suggest(value)
        it.copy(displayName = value, handle = handle, error = null)
    }

    fun onHandleChange(value: String) = _register.update {
        it.copy(handle = value.lowercase().filter { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '_' }, handleEdited = true, error = null)
    }

    fun onRegisterEmailChange(value: String) = _register.update { it.copy(email = value, error = null) }
    fun onRegisterPasswordChange(value: String) = _register.update { it.copy(password = value, error = null) }
    fun onConfirmPasswordChange(value: String) = _register.update { it.copy(confirmPassword = value, error = null) }

    fun registerSubmit() {
        val state = _register.value
        if (state.isLoading) return
        val name = state.displayName.trim()
        val handle = state.handle.trim()
        val email = state.email.trim()
        val problem = when {
            name.length < 2 -> "Укажите имя (минимум 2 символа)"
            !Handle.isValid(handle) -> "@username: 3–20 символов, только a–z, 0–9 и _"
            !Validation.isValidEmail(email) -> "Введите корректный email"
            state.password.length < 6 -> "Пароль должен быть не короче 6 символов"
            !state.passwordsMatch -> "Пароли не совпадают"
            else -> null
        }
        if (problem != null) {
            _register.update { it.copy(error = problem) }
            return
        }
        _register.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            try {
                auth.register(name, email, state.password, handle)
                // Session flips to SignedIn via the auth listener; clear the form.
                _register.value = RegisterUiState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "register failed: ${e.message}")
                _register.update { it.copy(isLoading = false, error = e.toUserMessage()) }
            }
        }
    }

    fun clearRegisterError() = _register.update { it.copy(error = null) }

    fun logout() {
        auth.logout()
        _login.value = LoginUiState()
        _register.value = RegisterUiState()
    }

    private companion object {
        const val TAG = "NumeraAuth"
    }
}

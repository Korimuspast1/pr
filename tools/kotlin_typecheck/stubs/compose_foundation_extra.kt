package androidx.compose.foundation.text

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType

/* KeyboardOptions / KeyboardActions live in foundation.text in real Compose. */

class KeyboardOptions(
    val capitalization: KeyboardCapitalization = KeyboardCapitalization.Unspecified,
    val autoCorrectEnabled: Boolean? = null,
    val autoCorrect: Boolean? = null,
    val keyboardType: KeyboardType = KeyboardType.Text,
    val imeAction: ImeAction = ImeAction.Unspecified,
    val showKeyboardOnFocus: Boolean = true,
) {
    fun copy(
        capitalization: KeyboardCapitalization = this.capitalization,
        autoCorrectEnabled: Boolean? = this.autoCorrectEnabled,
        keyboardType: KeyboardType = this.keyboardType,
        imeAction: ImeAction = this.imeAction,
    ): KeyboardOptions = KeyboardOptions(capitalization, autoCorrectEnabled, autoCorrect, keyboardType, imeAction, showKeyboardOnFocus)

    companion object {
        @JvmStatic val Default: KeyboardOptions = KeyboardOptions()
    }
}

class KeyboardActions(
    val onDone: ((KeyboardActions) -> Unit)? = null,
    val onGo: ((KeyboardActions) -> Unit)? = null,
    val onNext: ((KeyboardActions) -> Unit)? = null,
    val onPrevious: ((KeyboardActions) -> Unit)? = null,
    val onSearch: ((KeyboardActions) -> Unit)? = null,
    val onSend: ((KeyboardActions) -> Unit)? = null,
) {
    companion object {
        @JvmStatic val Default: KeyboardActions = KeyboardActions()
    }
}

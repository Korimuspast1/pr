package androidx.compose.foundation.text

import androidx.compose.ui.text.input.ImeAction

class KeyboardOptions(
    val capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    val autoCorrect: Boolean = true,
    val keyboardType: KeyboardType = KeyboardType.Text,
    val imeAction: ImeAction = ImeAction.Default,
)

class KeyboardCapitalization {
    companion object {
        val None: KeyboardCapitalization = KeyboardCapitalization()
        val Characters: KeyboardCapitalization = KeyboardCapitalization()
        val Words: KeyboardCapitalization = KeyboardCapitalization()
        val Sentences: KeyboardCapitalization = KeyboardCapitalization()
    }
}

class KeyboardType {
    companion object {
        val Text: KeyboardType = KeyboardType()
        val Ascii: KeyboardType = KeyboardType()
        val Number: KeyboardType = KeyboardType()
        val Phone: KeyboardType = KeyboardType()
        val Uri: KeyboardType = KeyboardType()
        val Email: KeyboardType = KeyboardType()
        val Password: KeyboardType = KeyboardType()
        val NumberPassword: KeyboardType = KeyboardType()
    }
}

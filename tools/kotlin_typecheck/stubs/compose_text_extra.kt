package androidx.compose.ui.text.input

/* Text input types used by Numera forms. */

class ImeAction {
    companion object {
        @JvmStatic val None: ImeAction = ImeAction()
        @JvmStatic val Done: ImeAction = ImeAction()
        @JvmStatic val Go: ImeAction = ImeAction()
        @JvmStatic val Next: ImeAction = ImeAction()
        @JvmStatic val Previous: ImeAction = ImeAction()
        @JvmStatic val Search: ImeAction = ImeAction()
        @JvmStatic val Send: ImeAction = ImeAction()
        @JvmStatic val Unspecified: ImeAction = ImeAction()
    }
}

class KeyboardType {
    companion object {
        @JvmStatic val Text: KeyboardType = KeyboardType()
        @JvmStatic val Ascii: KeyboardType = KeyboardType()
        @JvmStatic val Number: KeyboardType = KeyboardType()
        @JvmStatic val Decimal: KeyboardType = KeyboardType()
        @JvmStatic val Phone: KeyboardType = KeyboardType()
        @JvmStatic val Uri: KeyboardType = KeyboardType()
        @JvmStatic val Email: KeyboardType = KeyboardType()
        @JvmStatic val Password: KeyboardType = KeyboardType()
        @JvmStatic val NumberPassword: KeyboardType = KeyboardType()
    }
}

class KeyboardCapitalization {
    companion object {
        @JvmStatic val None: KeyboardCapitalization = KeyboardCapitalization()
        @JvmStatic val Characters: KeyboardCapitalization = KeyboardCapitalization()
        @JvmStatic val Words: KeyboardCapitalization = KeyboardCapitalization()
        @JvmStatic val Sentences: KeyboardCapitalization = KeyboardCapitalization()
        @JvmStatic val Unspecified: KeyboardCapitalization = KeyboardCapitalization()
    }
}

open class VisualTransformation {
    companion object {
        @JvmStatic val None: VisualTransformation = VisualTransformation()
    }
}

class PasswordVisualTransformation(val mask: Char = '•') : VisualTransformation()

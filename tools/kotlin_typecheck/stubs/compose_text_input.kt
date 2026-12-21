package androidx.compose.ui.text.input

class ImeAction private constructor(val value: Int) {
    companion object {
        val Default: ImeAction = ImeAction(0)
        val None: ImeAction = ImeAction(1)
        val Go: ImeAction = ImeAction(2)
        val Search: ImeAction = ImeAction(3)
        val Send: ImeAction = ImeAction(4)
        val Previous: ImeAction = ImeAction(5)
        val Next: ImeAction = ImeAction(6)
        val Done: ImeAction = ImeAction(7)
    }
}

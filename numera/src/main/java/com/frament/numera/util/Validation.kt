package com.frament.numera.util

/** Client-side validation. Keep the phone rule in sync with `validPhone()` in firebase/firestore.rules. */
object Validation {
    private val emailRegex = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    private val phoneRegex = Regex("^[+0-9][0-9 ()-]*$")

    fun isValidEmail(email: String): Boolean = emailRegex.matches(email.trim())

    fun isValidPhone(raw: String): Boolean {
        val value = raw.trim()
        return value.length in 5..24 &&
            phoneRegex.matches(value) &&
            value.count { it.isDigit() } >= 5
    }
}

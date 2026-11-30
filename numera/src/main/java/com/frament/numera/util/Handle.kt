package com.frament.numera.util

/** @username rules: 3–20 chars, lowercase latin, digits and underscores. Must match firestore.rules. */
object Handle {
    private val regex = Regex("^[a-z0-9_]{3,20}$")

    private val translit = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e",
        'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch",
        'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
    )

    fun isValid(handle: String): Boolean = regex.matches(handle.trim())

    /** Builds a handle like `ivan_4821` from a display name or email (Cyrillic is transliterated). */
    fun suggest(name: String): String {
        val source = name.trim().lowercase().substringBefore('@')
        val builder = StringBuilder()
        for (ch in source) {
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> builder.append(ch)
                ch == ' ' || ch == '_' || ch == '-' || ch == '.' -> builder.append('_')
                translit[ch] != null -> builder.append(translit[ch])
            }
        }
        val base = builder.toString().trim('_').ifBlank { "user" }
        return base.take(15) + "_" + (1000..9999).random()
    }
}

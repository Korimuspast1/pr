package com.frament.numera.util

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.floor

/** Human-readable prices, dates and relative times (Russian). */
object Format {

    private val symbols = DecimalFormatSymbols(Locale("ru")).apply {
        groupingSeparator = '\u00A0'
        decimalSeparator = '.'
    }

    private val dateFormat = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("ru"))

    fun price(value: Double, currency: com.frament.numera.data.model.Currency): String {
        val pattern = if (value == floor(value)) "#,##0" else "#,##0.##"
        val number = DecimalFormat(pattern, symbols).format(value)
        return when (currency) {
            com.frament.numera.data.model.Currency.USD -> "\$$number"
            com.frament.numera.data.model.Currency.RUB -> "$number ₽"
            com.frament.numera.data.model.Currency.TON -> "$number TON"
            com.frament.numera.data.model.Currency.USDT -> "$number USDT"
        }
    }

    fun date(epochMillis: Long): String {
        if (epochMillis <= 0) return "—"
        return dateFormat.format(Date(epochMillis)).replace(".", "")
    }

    fun relativeTime(now: Long, then: Long): String {
        if (then <= 0) return "сейчас"
        val diff = now - then
        return when {
            diff < 60_000L -> "только что"
            diff < 3_600_000L -> "${diff / 60_000L} мин назад"
            diff < 86_400_000L -> "${diff / 3_600_000L} ч назад"
            diff < 2 * 86_400_000L -> "вчера"
            else -> "${diff / 86_400_000L} д назад"
        }
    }

    /** "2 д 3 ч", "5 ч 10 мин", "45 мин"; null once the auction is over. */
    fun timeLeft(now: Long, endsAt: Long): String? {
        val left = endsAt - now
        if (left <= 0) return null
        val days = left / 86_400_000L
        val hours = (left % 86_400_000L) / 3_600_000L
        val minutes = (left % 3_600_000L) / 60_000L
        return when {
            days > 0 -> "${days} д ${hours} ч"
            hours > 0 -> "${hours} ч ${minutes} мин"
            else -> "${minutes} мин"
        }
    }
}

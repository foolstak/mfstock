package com.stockkeeper.app.ui.common

import com.stockkeeper.app.data.ServerMessageException
import com.stockkeeper.app.data.StockConflictException
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

fun Double.fmt(): String =
    BigDecimal(this).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

fun LocalDate.pretty(): String {
    val today = LocalDate.now()
    return when (this) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        today.minusDays(1) -> "Yesterday"
        else -> format(dayFormat)
    }
}

fun Date.toLocalDate(): LocalDate = toInstant().atZone(ZoneId.systemDefault()).toLocalDate()

fun Date.isToday(): Boolean = toLocalDate() == LocalDate.now()

fun Date.pretty(): String {
    val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(this)
    return if (isToday()) "today $time" else "${toLocalDate().pretty()} $time"
}

fun friendlyError(e: Throwable): String = when {
    e is ServerMessageException || e is StockConflictException -> e.message ?: "Something went wrong."
    e is AuthRestException && (e.message ?: "").contains("invalid", ignoreCase = true) ->
        "Wrong e-mail address or password."
    e is AuthRestException && (e.message ?: "").contains("banned", ignoreCase = true) ->
        "This account has been disabled. Ask the admin."
    e is HttpRequestException || e is HttpRequestTimeoutException || e is java.io.IOException ->
        "No internet connection. Try again."
    e is PostgrestRestException && e.code == "42501" -> "You are not allowed to do that."
    e is RestException -> e.error
    else -> e.message ?: "Something went wrong."
}

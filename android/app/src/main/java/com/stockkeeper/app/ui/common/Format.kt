package com.stockkeeper.app.ui.common

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctionsException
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

fun friendlyError(e: Throwable): String = when (e) {
    is FirebaseAuthInvalidCredentialsException, is FirebaseAuthInvalidUserException ->
        "Wrong username or PIN."
    is FirebaseNetworkException -> "No internet connection. Try again."
    is FirebaseFunctionsException -> e.message ?: "The server refused the request."
    is FirebaseFirestoreException ->
        if (e.code == FirebaseFirestoreException.Code.UNAVAILABLE) "No internet connection. Try again."
        else if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) "You are not allowed to do that."
        else e.message ?: "Something went wrong."
    else -> e.message ?: "Something went wrong."
}

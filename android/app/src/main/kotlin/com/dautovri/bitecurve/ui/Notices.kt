package com.dautovri.bitecurve.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dautovri.bitecurve.data.nowSeconds
import kotlinx.coroutines.delay

/** A short line that something did not work, so no button ever does nothing. */
fun notice(context: Context, text: Int) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

/**
 * The current quarter of an hour, as a key for whatever is worked out from "now": it changes
 * while the screen is open and when the app comes back after a while, so yesterday's window
 * is never left standing as today's.
 */
@Composable
fun quarterHour(): Long {
    fun current() = (nowSeconds() / 900).toLong()
    var quarter by remember { mutableLongStateOf(current()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                quarter = current()
                delay(((quarter + 1) * 900 - nowSeconds()).toLong().coerceAtLeast(0) * 1000 + 1000)
            }
        }
    }
    return quarter
}

/** A typed number: comma, dot or the Arabic mark as the decimal sign, and digits of any script. */
fun parseNumber(text: String): Double? = text.trim().map { c ->
    when {
        c == ',' || c == '٫' -> '.'
        c == '−' -> '-'
        c.isDigit() -> '0' + Character.digit(c, 10)
        else -> c
    }
}.filterNot { it in "\u200e\u200f\u061c" }.joinToString("").toDoubleOrNull()

/** A typed water temperature in °C; null when unreadable or not liquid water an angler can fish in. */
fun parseWaterTemperature(text: String): Double? = parseNumber(text)?.let(::fromDisplayTemperature)?.takeIf { it >= -3 && it <= 40 }

package com.tamimarafat.ferngeist.feature.chat.genui

/** `1200.0` reads as a count, not a measurement; anything with a fraction keeps it. */
internal fun Double.formatNumber(): String {
    val whole = toLong().toDouble() == this
    return if (whole) toLong().toString() else toString()
}

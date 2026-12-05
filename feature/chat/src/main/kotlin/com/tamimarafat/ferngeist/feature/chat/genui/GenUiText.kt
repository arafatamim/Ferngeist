package com.tamimarafat.ferngeist.feature.chat.genui

import com.tamimarafat.ferngeist.genui.GenUiValue

internal fun GenUiValue.displayText(): String =
    when (this) {
        GenUiValue.Null -> ""
        is GenUiValue.Bool -> if (value) "yes" else "no"
        is GenUiValue.Num -> value.formatNumber()
        is GenUiValue.Str -> value
        is GenUiValue.Arr -> items.joinToString(", ") { item -> item.displayText() }
        is GenUiValue.Obj -> entries.values.joinToString(", ") { item -> item.displayText() }
        is GenUiValue.Component -> type
    }

/** `1200.0` reads as a count, not a measurement; anything with a fraction keeps it. */
internal fun Double.formatNumber(): String {
    val whole = toLong().toDouble() == this
    return if (whole) toLong().toString() else toString()
}

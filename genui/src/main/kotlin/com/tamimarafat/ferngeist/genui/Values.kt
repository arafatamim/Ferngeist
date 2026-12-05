package com.tamimarafat.ferngeist.genui

import kotlin.math.abs
import kotlin.math.floor

/**
 * Value semantics of `spec/language.md` §3.1–3.3: JavaScript truthiness and coercion, the operator
 * table, and member access with pluck.
 */
internal object Values {
    fun truthy(value: GenUiValue): Boolean =
        when (value) {
            GenUiValue.Null -> false
            is GenUiValue.Bool -> value.value
            is GenUiValue.Num -> value.value != 0.0 && !value.value.isNaN()
            is GenUiValue.Str -> value.value.isNotEmpty()
            is GenUiValue.Arr, is GenUiValue.Obj, is GenUiValue.Component -> true
        }

    /** ECMA-262 `ToNumber`, as far as these values can express it. */
    fun toNumber(value: GenUiValue): Double =
        when (value) {
            GenUiValue.Null -> 0.0
            is GenUiValue.Bool -> if (value.value) 1.0 else 0.0
            is GenUiValue.Num -> value.value
            is GenUiValue.Str -> value.value.trim().toDoubleOrNull() ?: 0.0
            is GenUiValue.Arr, is GenUiValue.Obj, is GenUiValue.Component -> 0.0
        }

    fun asText(value: GenUiValue): String =
        when (value) {
            GenUiValue.Null -> ""
            is GenUiValue.Bool -> value.value.toString()
            is GenUiValue.Num -> formatNumber(value.value)
            is GenUiValue.Str -> value.value
            is GenUiValue.Arr, is GenUiValue.Obj, is GenUiValue.Component -> ""
        }

    fun binary(
        op: BinaryOp,
        left: GenUiValue,
        right: GenUiValue,
    ): GenUiValue =
        when (op) {
            BinaryOp.ADD -> add(left, right)
            BinaryOp.SUB -> GenUiValue.Num(toNumber(left) - toNumber(right))
            BinaryOp.MUL -> GenUiValue.Num(toNumber(left) * toNumber(right))
            BinaryOp.DIV -> divide(toNumber(left), toNumber(right))
            BinaryOp.MOD -> remainder(left, right)
            BinaryOp.EQ -> GenUiValue.Bool(looselyEquals(left, right))
            BinaryOp.NEQ -> GenUiValue.Bool(!looselyEquals(left, right))
            BinaryOp.GT, BinaryOp.LT, BinaryOp.GTE, BinaryOp.LTE -> compare(op, left, right)
            // Short-circuit operators are decided by the evaluator, which never reaches here.
            BinaryOp.AND, BinaryOp.OR -> right
        }

    private fun add(
        left: GenUiValue,
        right: GenUiValue,
    ): GenUiValue =
        if (left is GenUiValue.Str || right is GenUiValue.Str) {
            GenUiValue.Str(asText(left) + asText(right))
        } else {
            GenUiValue.Num(toNumber(left) + toNumber(right))
        }

    private fun compare(
        op: BinaryOp,
        left: GenUiValue,
        right: GenUiValue,
    ): GenUiValue {
        val a = toNumber(left)
        val b = toNumber(right)
        return GenUiValue.Bool(
            when (op) {
                BinaryOp.GT -> a > b
                BinaryOp.LT -> a < b
                BinaryOp.GTE -> a >= b
                else -> a <= b
            },
        )
    }

    private fun remainder(
        left: GenUiValue,
        right: GenUiValue,
    ): GenUiValue =
        GenUiValue.Num(
            if (toNumber(right) == 0.0) 0.0 else toNumber(left) % toNumber(right),
        )

    /** A divisor of 0 gives 0 (§3.2). */
    private fun divide(
        dividend: Double,
        divisor: Double,
    ): GenUiValue = GenUiValue.Num(if (divisor == 0.0) 0.0 else dividend / divisor)

    fun looselyEquals(
        left: GenUiValue,
        right: GenUiValue,
    ): Boolean =
        when {
            left is GenUiValue.Null || right is GenUiValue.Null -> left is GenUiValue.Null && right is GenUiValue.Null
            left is GenUiValue.Str && right is GenUiValue.Str -> left.value == right.value
            left is GenUiValue.Bool && right is GenUiValue.Bool -> left.value == right.value
            isReferenceValue(left) || isReferenceValue(right) -> false
            else -> toNumber(left) == toNumber(right)
        }

    /** Arrays, objects and component instances compare by identity, which two parsed values never share. */
    private fun isReferenceValue(value: GenUiValue): Boolean =
        value is GenUiValue.Arr || value is GenUiValue.Obj || value is GenUiValue.Component

    /** `a.b` on an object, pluck on an array, `.length`, and null anywhere else (§3.3). */
    fun member(
        target: GenUiValue,
        field: String,
    ): GenUiValue =
        when (target) {
            is GenUiValue.Obj -> target.entries[field] ?: GenUiValue.Null
            is GenUiValue.Arr ->
                when {
                    field == "length" -> GenUiValue.Num(target.items.size.toDouble())
                    // A numeric field plucks by index: `m.0` over [[1, 2], [3, 4]] is [1, 3].
                    field.isNotEmpty() && field.all(Char::isDigit) ->
                        GenUiValue.Arr(
                            target.items.map { item ->
                                index(item, GenUiValue.Num(field.toDouble()))
                            },
                        )
                    else -> GenUiValue.Arr(target.items.map { member(it, field) })
                }
            else -> GenUiValue.Null
        }

    fun index(
        target: GenUiValue,
        key: GenUiValue,
    ): GenUiValue =
        when (target) {
            is GenUiValue.Arr ->
                (key as? GenUiValue.Num)
                    ?.value
                    ?.takeIf { it == floor(it) && it >= 0 }
                    ?.toInt()
                    ?.let { target.items.getOrNull(it) }
                    ?: GenUiValue.Null
            is GenUiValue.Obj -> target.entries[asText(key)] ?: GenUiValue.Null
            else -> GenUiValue.Null
        }

    private fun formatNumber(value: Double): String =
        if (value.isFinite() && value == floor(value) && abs(value) < WHOLE_NUMBER_LIMIT) {
            value.toLong().toString()
        } else {
            value.toString()
        }

    private const val WHOLE_NUMBER_LIMIT = 1e15
}

/** The `@` builtins the sampled fixtures need (§3.4), on top of [Values]' semantics. */
internal object Builtins {
    fun count(value: GenUiValue): GenUiValue =
        GenUiValue.Num((value as? GenUiValue.Arr)?.items?.size?.toDouble() ?: 0.0)

    /** `@Filter(array, field, op, value)`; an empty field tests the elements themselves (§3.4). */
    fun filter(
        array: GenUiValue,
        field: String,
        op: String,
        expected: GenUiValue,
    ): GenUiValue {
        val items = (array as? GenUiValue.Arr)?.items ?: return GenUiValue.Arr(emptyList())
        return GenUiValue.Arr(items.filter { item -> matches(path(item, field), op, expected) })
    }

    private fun path(
        item: GenUiValue,
        field: String,
    ): GenUiValue =
        if (field.isEmpty()) {
            item
        } else {
            field.split('.').fold(item) { value, part -> Values.member(value, part) }
        }

    private fun matches(
        actual: GenUiValue,
        op: String,
        expected: GenUiValue,
    ): Boolean =
        when (op) {
            "!=" -> !Values.looselyEquals(actual, expected)
            ">" -> Values.toNumber(actual) > Values.toNumber(expected)
            "<" -> Values.toNumber(actual) < Values.toNumber(expected)
            ">=" -> Values.toNumber(actual) >= Values.toNumber(expected)
            "<=" -> Values.toNumber(actual) <= Values.toNumber(expected)
            "contains" -> Values.asText(actual).contains(Values.asText(expected))
            "==" -> Values.looselyEquals(actual, expected)
            else -> false
        }
}

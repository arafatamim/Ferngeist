package com.tamimarafat.ferngeist.genui

internal sealed interface Expr {
    data class Lit(
        val value: GenUiValue,
    ) : Expr

    data class Ref(
        val name: String,
    ) : Expr

    data class ListLit(
        val items: List<Expr>,
    ) : Expr

    data class ObjLit(
        val entries: List<Pair<String, Expr>>,
    ) : Expr

    data class Unary(
        val op: UnaryOp,
        val operand: Expr,
    ) : Expr

    data class Binary(
        val op: BinaryOp,
        val left: Expr,
        val right: Expr,
    ) : Expr

    data class Ternary(
        val condition: Expr,
        val whenTrue: Expr,
        val whenFalse: Expr,
    ) : Expr

    data class Member(
        val target: Expr,
        val field: String,
    ) : Expr

    data class Index(
        val target: Expr,
        val index: Expr,
    ) : Expr

    /** A component call, or a `@` call when [builtin] is set. */
    data class Call(
        val name: String,
        val builtin: Boolean,
        val args: List<Expr>,
    ) : Expr

    /** `$x = expr` inside an expression: a binding assignment, evaluated as its value for now. */
    data class Binding(
        val name: String,
        val value: Expr,
    ) : Expr
}

internal enum class UnaryOp { NOT, NEGATE }

internal enum class BinaryOp { ADD, SUB, MUL, DIV, MOD, EQ, NEQ, GT, LT, GTE, LTE, AND, OR }

/**
 * One statement, classified in the order §2.1 gives: query, mutation, state declaration, value.
 * A query keeps only its defaults — execution belongs to the host and the spike never runs one.
 */
internal sealed interface Statement {
    val name: String

    data class Value(
        override val name: String,
        val expr: Expr,
    ) : Statement

    data class State(
        override val name: String,
        val expr: Expr,
    ) : Statement

    data class Query(
        override val name: String,
        val defaults: Expr?,
    ) : Statement

    data class Mutation(
        override val name: String,
    ) : Statement
}

/** What a `root` expression must produce to render. */
internal fun GenUiValue.asComponent(): GenUiValue.Component? = this as? GenUiValue.Component

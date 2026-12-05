package com.tamimarafat.ferngeist.genui

/**
 * The codes from `spec/language.md` §8.2 that this client can produce today. Codes arrive with the
 * area that needs them, so an unused constant never suggests support that does not exist.
 */
enum class GenUiErrorCode(
    val wireName: String,
) {
    UNKNOWN_COMPONENT("unknown-component"),
    MISSING_REQUIRED("missing-required"),
    NULL_REQUIRED("null-required"),
    TYPE_MISMATCH("type-mismatch"),
    EXCESS_ARGS("excess-args"),
    UNKNOWN_FUNCTION("unknown-function"),
    NO_ROOT("no-root"),
    PARSE_FAILED("parse-failed"),
}

/**
 * One reported removal, in the shape a model-facing repair turn needs (§8.3). [warning] marks the
 * non-fatal `no-root` that renders through the fallback entry and nothing else.
 */
data class GenUiError(
    val code: GenUiErrorCode,
    val statementId: String? = null,
    val hint: String? = null,
    val warning: Boolean = false,
)

package com.tamimarafat.ferngeist.genui

internal enum class TokenType {
    IDENT,
    STATE,
    FUNCTION,
    STRING,
    NUMBER,
    TRUE,
    FALSE,
    NULL,
    ASSIGN,
    EQ,
    NEQ,
    GT,
    LT,
    GTE,
    LTE,
    PLUS,
    MINUS,
    STAR,
    SLASH,
    PERCENT,
    BANG,
    AND,
    OR,
    QUESTION,
    COLON,
    DOT,
    COMMA,
    LPAREN,
    RPAREN,
    LBRACKET,
    RBRACKET,
    LBRACE,
    RBRACE,
    EOF,
}

internal data class Token(
    val type: TokenType,
    val text: String = "",
    val number: Double = 0.0,
)

/**
 * Tokenizer for one statement's text (`spec/language.md` §1.3).
 *
 * Newlines are whitespace here: statement boundaries are decided before lexing, so a newline that
 * survives into a statement is one the boundary rules continued over — a multiline ternary or a
 * string holding a raw newline.
 *
 * Lexing never fails: a character that matches no rule is skipped, as the spec requires.
 */
internal object Lexer {
    private val keywords =
        mapOf(
            "true" to TokenType.TRUE,
            "false" to TokenType.FALSE,
            "null" to TokenType.NULL,
        )

    private val operators =
        mapOf(
            "==" to TokenType.EQ,
            "!=" to TokenType.NEQ,
            ">=" to TokenType.GTE,
            "<=" to TokenType.LTE,
            "&&" to TokenType.AND,
            "||" to TokenType.OR,
            "=" to TokenType.ASSIGN,
            "!" to TokenType.BANG,
            ">" to TokenType.GT,
            "<" to TokenType.LT,
            "&" to TokenType.AND,
            "|" to TokenType.OR,
            "+" to TokenType.PLUS,
            "-" to TokenType.MINUS,
            "*" to TokenType.STAR,
            "/" to TokenType.SLASH,
            "%" to TokenType.PERCENT,
            "?" to TokenType.QUESTION,
            ":" to TokenType.COLON,
            "." to TokenType.DOT,
            "," to TokenType.COMMA,
            "(" to TokenType.LPAREN,
            ")" to TokenType.RPAREN,
            "[" to TokenType.LBRACKET,
            "]" to TokenType.RBRACKET,
            "{" to TokenType.LBRACE,
            "}" to TokenType.RBRACE,
        )

    private val valueTokens =
        setOf(
            TokenType.STRING,
            TokenType.NUMBER,
            TokenType.TRUE,
            TokenType.FALSE,
            TokenType.NULL,
            TokenType.IDENT,
            TokenType.STATE,
            TokenType.RPAREN,
            TokenType.RBRACKET,
        )

    private const val EXHAUSTED = -1

    fun tokenize(source: String): List<Token> {
        val tokens = ArrayList<Token>()
        var index = 0
        while (index < source.length) {
            val previousIsValue = tokens.lastOrNull()?.type?.let { it in valueTokens } == true
            index = readToken(source, index, tokens, previousIsValue)
        }
        tokens += Token(TokenType.EOF)
        return tokens
    }

    private fun readToken(
        source: String,
        index: Int,
        tokens: MutableList<Token>,
        previousIsValue: Boolean,
    ): Int {
        val c = source[index]
        return when {
            c.isWhitespace() -> index + 1
            c == '"' || c == '\'' -> readString(source, index, tokens)
            isNumberStart(source, index, previousIsValue) -> readNumber(source, index, tokens)
            c.isLetter() || c == '_' -> readIdentifier(source, index, tokens, prefix = "")
            c == '$' || c == '@' -> readIdentifier(source, index, tokens, prefix = c.toString())
            else -> readOperator(source, index, tokens)
        }
    }

    /** `-` starts a number only when a digit follows and the previous token is not a value. */
    private fun isNumberStart(
        source: String,
        index: Int,
        previousIsValue: Boolean,
    ): Boolean =
        source[index].isDigit() ||
            (source[index] == '-' && source.getOrNull(index + 1)?.isDigit() == true && !previousIsValue)

    private fun readIdentifier(
        source: String,
        start: Int,
        tokens: MutableList<Token>,
        prefix: String,
    ): Int {
        var index = start + prefix.length
        if (index >= source.length || !(source[index].isLetter() || source[index] == '_')) {
            // A dangling `$` or `@` is not a token.
            return start + 1
        }
        val nameStart = index
        while (index < source.length && (source[index].isLetterOrDigit() || source[index] == '_')) index++
        val name = source.substring(nameStart, index)
        val type =
            when (prefix) {
                "$" -> TokenType.STATE
                "@" -> TokenType.FUNCTION
                else -> keywords[name] ?: TokenType.IDENT
            }
        tokens += Token(type, prefix + name)
        return index
    }

    private fun readNumber(
        source: String,
        start: Int,
        tokens: MutableList<Token>,
    ): Int {
        var index = skipDigits(source, if (source[start] == '-') start + 1 else start)
        if (source.getOrNull(index) == '.' && source.getOrNull(index + 1)?.isDigit() == true) {
            index = skipDigits(source, index + 1)
        }
        val exponent = exponentEnd(source, index)
        // An `e` with no exponent digits makes the token unusable (§1.3), so it is skipped whole.
        if (exponent == EXHAUSTED) return index + 1
        index = exponent ?: index

        val raw = source.substring(start, index)
        raw.toDoubleOrNull()?.let { tokens += Token(TokenType.NUMBER, text = raw, number = it) }
        return index
    }

    /** The index after a valid exponent, [EXHAUSTED] for a dangling `e`, or null when there is none. */
    private fun exponentEnd(
        source: String,
        index: Int,
    ): Int? {
        if (source.getOrNull(index) != 'e' && source.getOrNull(index) != 'E') return null
        var cursor = index + 1
        if (source.getOrNull(cursor) == '+' || source.getOrNull(cursor) == '-') cursor++
        val digits = skipDigits(source, cursor)
        return if (digits == cursor) EXHAUSTED else digits
    }

    private fun skipDigits(
        source: String,
        from: Int,
    ): Int {
        var index = from
        while (index < source.length && source[index].isDigit()) index++
        return index
    }

    private fun readString(
        source: String,
        start: Int,
        tokens: MutableList<Token>,
    ): Int {
        val quote = source[start]
        val text = StringBuilder()
        var index = start + 1
        while (index < source.length) {
            val c = source[index]
            if (c == quote) {
                tokens += Token(TokenType.STRING, text.toString())
                return index + 1
            }
            if (c != '\\' || index + 1 >= source.length) {
                text.append(c)
                index++
            } else {
                index = readEscape(source, index, quote, text)
            }
        }
        // Implicit closing is applied before lexing, so this is unreachable for streamed input.
        tokens += Token(TokenType.STRING, text.toString())
        return index
    }

    /** Single-quoted strings keep any escape they do not define; only double quotes read `\uXXXX`. */
    private fun readEscape(
        source: String,
        start: Int,
        quote: Char,
        text: StringBuilder,
    ): Int {
        val escaped = source[start + 1]
        if (escaped == 'u' && quote == '"') return readUnicodeEscape(source, start, text)
        text.append(simpleEscape(escaped) ?: escaped)
        return start + 2
    }

    private fun simpleEscape(escaped: Char): String? =
        when (escaped) {
            'n' -> "\n"
            't' -> "\t"
            'b' -> "\b"
            'f' -> "\u000C"
            'r' -> "\r"
            else -> null
        }

    private fun readUnicodeEscape(
        source: String,
        start: Int,
        text: StringBuilder,
    ): Int {
        val digits = source.substring(start + 2, minOf(start + 6, source.length))
        val code = if (digits.length == UNICODE_DIGITS) digits.toIntOrNull(radix = 16) else null
        if (code == null) {
            text.append(source, start, minOf(start + 2, source.length))
            return minOf(start + 2, source.length)
        }
        text.append(code.toChar())
        return start + 2 + UNICODE_DIGITS
    }

    private fun readOperator(
        source: String,
        start: Int,
        tokens: MutableList<Token>,
    ): Int {
        val two = source.substring(start, minOf(start + 2, source.length))
        val pair = operators[two]
        if (pair != null) {
            tokens += Token(pair)
            return start + 2
        }
        operators[source[start].toString()]?.let { tokens += Token(it) }
        return start + 1
    }

    private const val UNICODE_DIGITS = 4
}

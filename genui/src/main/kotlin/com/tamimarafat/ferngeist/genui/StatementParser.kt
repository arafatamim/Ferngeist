package com.tamimarafat.ferngeist.genui

/**
 * Parses one statement's text into the §2.1 model.
 *
 * A statement that does not have the `name = expression` shape is skipped without an error (§1.4),
 * so a failure here is `null`, not an error code.
 */
internal object StatementParser {
    fun parse(text: String): Statement? =
        try {
            Parser(Lexer.tokenize(text)).parseStatement()
        } catch (_: ParseFailure) {
            null
        }
}

private class ParseFailure : Exception()

private class Parser(
    tokens: List<Token>,
) {
    private val cursor = TokenCursor(tokens)

    fun parseStatement(): Statement? {
        val head = cursor.peek()
        if (head.type != TokenType.IDENT && head.type != TokenType.STATE) return null
        cursor.skip()
        if (!cursor.match(TokenType.ASSIGN)) return null
        return classify(head, parseExpression())
    }

    private fun classify(
        head: Token,
        expr: Expr,
    ): Statement {
        if (expr is Expr.Call && !expr.builtin) {
            when (expr.name) {
                "Query" -> return Statement.Query(head.text, expr.args.getOrNull(2))
                "Mutation" -> return Statement.Mutation(head.text)
            }
        }
        return if (head.type == TokenType.STATE) {
            Statement.State(head.text, expr)
        } else {
            Statement.Value(head.text, expr)
        }
    }

    private fun parseExpression(): Expr = parseTernary()

    private fun parseTernary(): Expr {
        val condition = parseBinary(0)
        if (!cursor.match(TokenType.QUESTION)) return condition
        val whenTrue = parseTernary()
        cursor.expect(TokenType.COLON)
        val whenFalse = parseTernary()
        return Expr.Ternary(condition, whenTrue, whenFalse)
    }

    /** Left-associative binary operators at [level] of [binaryLevels]; past the last level, a unary. */
    private fun parseBinary(level: Int): Expr {
        if (level == binaryLevels.size) return parseUnary()
        val operators = binaryLevels[level]
        var left = parseBinary(level + 1)
        while (true) {
            val operator = operators[cursor.peek().type] ?: return left
            cursor.skip()
            left = Expr.Binary(operator, left, parseBinary(level + 1))
        }
    }

    private fun parseUnary(): Expr {
        val operators = ArrayList<UnaryOp>()
        while (true) {
            when (cursor.peek().type) {
                TokenType.BANG -> {
                    cursor.skip()
                    operators += UnaryOp.NOT
                }
                TokenType.MINUS -> {
                    cursor.skip()
                    operators += UnaryOp.NEGATE
                }
                else -> break
            }
        }
        var operand = parsePostfix()
        for (operator in operators.asReversed()) operand = Expr.Unary(operator, operand)
        return operand
    }

    private fun parsePostfix(): Expr {
        var target = parsePrimary()
        while (true) {
            target =
                when (cursor.peek().type) {
                    TokenType.DOT -> {
                        cursor.skip()
                        Expr.Member(target, readKeyText())
                    }
                    TokenType.LBRACKET -> {
                        cursor.skip()
                        val subscript = parseExpression()
                        cursor.expect(TokenType.RBRACKET)
                        Expr.Index(target, subscript)
                    }
                    else -> return target
                }
        }
    }

    private fun parsePrimary(): Expr {
        val token = cursor.advance()
        return when (token.type) {
            TokenType.STRING -> Expr.Lit(GenUiValue.Str(token.text))
            TokenType.NUMBER -> Expr.Lit(GenUiValue.Num(token.number))
            TokenType.TRUE -> Expr.Lit(GenUiValue.Bool(true))
            TokenType.FALSE -> Expr.Lit(GenUiValue.Bool(false))
            TokenType.NULL -> Expr.Lit(GenUiValue.Null)
            TokenType.STATE -> parseStatePrimary(token)
            TokenType.IDENT, TokenType.FUNCTION -> parseNamedPrimary(token)
            TokenType.LPAREN -> {
                val inner = parseExpression()
                cursor.expect(TokenType.RPAREN)
                inner
            }
            TokenType.LBRACKET -> Expr.ListLit(parseArguments(TokenType.RBRACKET))
            TokenType.LBRACE -> parseObject()
            else -> throw ParseFailure()
        }
    }

    private fun parseStatePrimary(token: Token): Expr =
        if (cursor.match(TokenType.ASSIGN)) Expr.Binding(token.text, parseExpression()) else Expr.Ref(token.text)

    /** A component name or a `@` call; a name with no arguments is a plain reference. */
    private fun parseNamedPrimary(token: Token): Expr {
        if (!cursor.match(TokenType.LPAREN)) return Expr.Ref(token.text)
        val builtin = token.type == TokenType.FUNCTION
        val name = if (builtin) token.text.removePrefix("@") else token.text
        return Expr.Call(name, builtin = builtin, args = parseArguments(TokenType.RPAREN))
    }

    /** Arguments, array elements and object entries: commas optional, trailing commas ignored. */
    private fun parseArguments(close: TokenType): List<Expr> {
        val arguments = ArrayList<Expr>()
        while (true) {
            cursor.skipCommas()
            if (cursor.match(close)) return arguments
            if (cursor.peek().type == TokenType.EOF) throw ParseFailure()
            val before = cursor.position
            arguments += parseExpression()
            if (cursor.position == before) throw ParseFailure()
            cursor.skipCommas()
        }
    }

    private fun parseObject(): Expr {
        val entries = ArrayList<Pair<String, Expr>>()
        while (true) {
            cursor.skipCommas()
            if (cursor.match(TokenType.RBRACE)) return Expr.ObjLit(entries)
            if (cursor.peek().type == TokenType.EOF) throw ParseFailure()
            val key = readKeyText()
            cursor.expect(TokenType.COLON)
            entries += key to parseExpression()
        }
    }

    /** Keys and fields accept names, strings, numbers and `$` names; anything else reads as `?`. */
    private fun readKeyText(): String {
        val token = cursor.advance()
        return when (token.type) {
            TokenType.IDENT, TokenType.STRING, TokenType.NUMBER -> token.text
            TokenType.STATE -> token.text.removePrefix("$")
            else -> "?"
        }
    }

    private companion object {
        /** Binary operator precedence, loosest first. */
        val binaryLevels: List<Map<TokenType, BinaryOp>> =
            listOf(
                mapOf(TokenType.OR to BinaryOp.OR),
                mapOf(TokenType.AND to BinaryOp.AND),
                mapOf(TokenType.EQ to BinaryOp.EQ, TokenType.NEQ to BinaryOp.NEQ),
                mapOf(
                    TokenType.GT to BinaryOp.GT,
                    TokenType.LT to BinaryOp.LT,
                    TokenType.GTE to BinaryOp.GTE,
                    TokenType.LTE to BinaryOp.LTE,
                ),
                mapOf(TokenType.PLUS to BinaryOp.ADD, TokenType.MINUS to BinaryOp.SUB),
                mapOf(
                    TokenType.STAR to BinaryOp.MUL,
                    TokenType.SLASH to BinaryOp.DIV,
                    TokenType.PERCENT to BinaryOp.MOD,
                ),
            )
    }
}

/** Reads past the last token as `EOF`, so the parser never indexes out of range. */
private class TokenCursor(
    private val tokens: List<Token>,
) {
    var position = 0
        private set

    fun peek(): Token = tokens[minOf(position, tokens.lastIndex)]

    fun advance(): Token = tokens[minOf(position++, tokens.lastIndex)]

    fun skip() {
        position++
    }

    fun match(type: TokenType): Boolean {
        if (peek().type != type) return false
        position++
        return true
    }

    fun expect(type: TokenType) {
        if (!match(type)) throw ParseFailure()
    }

    fun skipCommas() {
        while (peek().type == TokenType.COMMA) position++
    }
}

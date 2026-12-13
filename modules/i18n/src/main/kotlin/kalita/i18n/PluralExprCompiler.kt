// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.i18n

internal fun interface IntExpr {
    fun eval(n: Int): Int
}

internal class PluralExprCompiler(
    private val input: String,
) {
    private var pos = 0

    fun compile(): IntExpr {
        val expr = parseTernary()
        skipSpaces()
        require(pos == input.length) { "Unexpected trailing token at $pos" }
        return expr
    }

    private fun parseTernary(): IntExpr {
        val cond = parseBinary(0)
        skipSpaces()
        if (!consume("?")) return cond
        val whenTrue = parseTernary()
        skipSpaces()
        require(consume(":")) { "Expected ':' at $pos" }
        val whenFalse = parseTernary()
        return IntExpr { n -> if (cond.eval(n) != 0) whenTrue.eval(n) else whenFalse.eval(n) }
    }

    private fun parseBinary(minLevel: Int): IntExpr {
        if (minLevel >= LEVELS.size) return parseUnary()
        var left = parseBinary(minLevel + 1)
        while (true) {
            val matched = LEVELS[minLevel].firstOrNull { (token, _) -> consume(token) } ?: return left
            val rhs = parseBinary(minLevel + 1)
            val lhs = left
            val op = matched.second
            left = IntExpr { n -> op(lhs.eval(n), rhs.eval(n)) }
        }
    }

    private fun parseUnary(): IntExpr {
        skipSpaces()
        return if (consume("!")) {
            val inner = parseUnary()
            IntExpr { n -> if (inner.eval(n) == 0) 1 else 0 }
        } else {
            parsePrimary()
        }
    }

    private fun parsePrimary(): IntExpr {
        skipSpaces()
        return when {
            consume("(") -> {
                val inner = parseTernary()
                skipSpaces()
                require(consume(")")) { "Expected ')' at $pos" }
                inner
            }
            pos < input.length && input[pos] == 'n' -> {
                pos++
                IntExpr { n -> n }
            }
            else -> {
                val start = pos
                while (pos < input.length && input[pos].isDigit()) pos++
                require(pos > start) { "Expected number or 'n' at $pos" }
                val literal = input.substring(start, pos).toInt()
                IntExpr { literal }
            }
        }
    }

    private fun skipSpaces() {
        while (pos < input.length && input[pos].isWhitespace()) pos++
    }

    private fun consume(token: String): Boolean {
        skipSpaces()
        val matches = input.startsWith(token, pos)
        val nextIsEq = pos + 1 < input.length && input[pos + 1] == '='
        val overlaps = token.length == 1 && token[0] in SINGLE_OVERLAP && nextIsEq
        return if (matches && !overlaps) {
            pos += token.length
            true
        } else {
            false
        }
    }

    private companion object {
        val SINGLE_OVERLAP = setOf('<', '>', '=', '!')

        val LEVELS: List<List<Pair<String, (Int, Int) -> Int>>> =
            listOf(
                listOf("||" to { a, b -> if (a != 0 || b != 0) 1 else 0 }),
                listOf("&&" to { a, b -> if (a != 0 && b != 0) 1 else 0 }),
                listOf(
                    "==" to { a, b -> if (a == b) 1 else 0 },
                    "!=" to { a, b -> if (a != b) 1 else 0 },
                ),
                listOf(
                    "<=" to { a, b -> if (a <= b) 1 else 0 },
                    ">=" to { a, b -> if (a >= b) 1 else 0 },
                    "<" to { a, b -> if (a < b) 1 else 0 },
                    ">" to { a, b -> if (a > b) 1 else 0 },
                ),
                listOf(
                    "+" to { a, b -> a + b },
                    "-" to { a, b -> a - b },
                ),
                listOf(
                    "*" to { a, b -> a * b },
                    "/" to { a, b -> if (b == 0) 0 else a / b },
                    "%" to { a, b -> if (b == 0) 0 else a % b },
                ),
            )
    }
}

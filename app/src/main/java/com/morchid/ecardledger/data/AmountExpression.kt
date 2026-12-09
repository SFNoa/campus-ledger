package com.morchid.ecardledger.data

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 安全的本地金额与轻量四则算式求值器（支持 AA/拼单算式，如 `12.5+6`、`38/2`、`(18+12)/2`）。
 *
 * - 全部使用 [BigDecimal] 运算，避免浮点误差；
 * - 兼容全角符号（`＋－×÷（）`，以及 `*` `/`）；
 * - 拒绝除零、括号不匹配、非法字符、负数或超大金额，解析失败返回 null。
 */
object AmountExpression {

    private const val MAX_AMOUNT_CENTS = 100_000_000_00L // 1 亿元上限，防异常溢出

    /**
     * 计算纯数字或简单算式并返回「分」（四舍五入至分）。
     * @param allowZero 是否允许结果为 0（余额允许 0，记账金额不允许 0）
     */
    fun evalToCents(raw: String, allowZero: Boolean = false): Long? {
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return null
        val parser = Parser(normalized)
        val value = runCatching { parser.parseAll() }.getOrNull() ?: return null
        val cents = runCatching {
            value.multiply(BigDecimal(100))
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
        }.getOrNull() ?: return null
        if (cents > MAX_AMOUNT_CENTS) return null
        if (if (allowZero) cents < 0L else cents <= 0L) return null
        return cents
    }

    /** 输入里是否包含四则运算符（用于在界面实时展示 `= ¥xx.xx` 算式预览） */
    fun looksLikeExpression(raw: String): Boolean {
        val n = normalize(raw)
        return n.any { it == '+' || it == '-' || it == '*' || it == '/' || it == '(' || it == ')' }
    }

    private fun normalize(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                ' ', '\t', '\n', '¥', '￥', ',', '，' -> Unit
                '＋' -> append('+')
                '－', '—', '–' -> append('-')
                '×', 'x', 'X' -> append('*')
                '÷' -> append('/')
                '（' -> append('(')
                '）' -> append(')')
                else -> append(ch)
            }
        }
    }

    private class Parser(private val s: String) {
        private var pos = 0

        fun parseAll(): BigDecimal {
            val result = parseExpr()
            if (pos != s.length) throw IllegalArgumentException("unexpected trailing char")
            return result
        }

        private fun parseExpr(): BigDecimal {
            var left = parseTerm()
            while (pos < s.length) {
                when (s[pos]) {
                    '+' -> {
                        pos++
                        left = left.add(parseTerm())
                    }
                    '-' -> {
                        pos++
                        left = left.subtract(parseTerm())
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parseTerm(): BigDecimal {
            var left = parseFactor()
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> {
                        pos++
                        left = left.multiply(parseFactor())
                    }
                    '/' -> {
                        pos++
                        val right = parseFactor()
                        if (right.compareTo(BigDecimal.ZERO) == 0) {
                            throw ArithmeticException("division by zero")
                        }
                        left = left.divide(right, 6, RoundingMode.HALF_UP)
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parseFactor(): BigDecimal {
            if (pos >= s.length) throw IllegalArgumentException("unexpected end")
            return when (s[pos]) {
                '+' -> {
                    pos++
                    parseFactor()
                }
                '-' -> {
                    pos++
                    parseFactor().negate()
                }
                '(' -> {
                    pos++
                    val inner = parseExpr()
                    if (pos >= s.length || s[pos] != ')') {
                        throw IllegalArgumentException("unclosed paren")
                    }
                    pos++
                    inner
                }
                else -> parseNumber()
            }
        }

        private fun parseNumber(): BigDecimal {
            val start = pos
            var dotCount = 0
            while (pos < s.length) {
                val c = s[pos]
                when {
                    c in '0'..'9' -> pos++
                    c == '.' -> {
                        dotCount++
                        if (dotCount > 1) throw IllegalArgumentException("multiple dots")
                        pos++
                    }
                    else -> break
                }
            }
            if (pos == start || (pos == start + 1 && s[start] == '.')) {
                throw IllegalArgumentException("invalid number")
            }
            return BigDecimal(s.substring(start, pos))
        }
    }
}

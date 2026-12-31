package com.example.ui.tools

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.pencilOutline
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class CalculatorDisplayMode {
    SIMPLE,
    SCIENTIFIC
}

data class CalculatorHistoryEntry(
    val expression: String,
    val result: String
)

/**
 * Single shared mathematical expression evaluator powering both
 * Simple Calculator and Scientific Calculator Quick Access entry points.
 */
object QuickAccessCalculatorEngine {

    sealed class EvalResult {
        data class Success(val value: Double, val formatted: String) : EvalResult()
        data class Error(val message: String) : EvalResult()
    }

    fun evaluate(
        rawExpression: String,
        useDegrees: Boolean = true,
        lastAnswer: Double = 0.0
    ): EvalResult {
        val cleaned = rawExpression
            .trim()
            .replace("×", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace("–", "-")
            .replace("√(", "sqrt(")
            .replace("√", "sqrt")
            .replace("π", "pi")
            .replace("Ans", "ans", ignoreCase = true)

        if (cleaned.isBlank()) return EvalResult.Success(0.0, "0")

        return try {
            val tokens = tokenize(cleaned)
            if (tokens.isEmpty()) return EvalResult.Success(0.0, "0")
            val parser = Parser(tokens, useDegrees, lastAnswer)
            val value = parser.parseExpression()
            if (parser.hasRemaining()) {
                return EvalResult.Error("Syntax error")
            }
            if (!value.isFinite()) {
                return EvalResult.Error(if (value.isInfinite()) "Divide by zero" else "Math error")
            }
            EvalResult.Success(value, formatNumber(value))
        } catch (e: IllegalArgumentException) {
            EvalResult.Error(e.message ?: "Error")
        } catch (_: ArithmeticException) {
            EvalResult.Error("Divide by zero")
        } catch (_: Throwable) {
            EvalResult.Error("Error")
        }
    }

    fun formatNumber(value: Double): String {
        if (!value.isFinite()) return "Error"
        val normalized = if (abs(value) < 1e-12) 0.0 else value
        if (abs(normalized) >= 1e12 || (abs(normalized) > 0 && abs(normalized) < 1e-9)) {
            return String.format(Locale.US, "%.6E", normalized)
                .replace(Regex("\\.?0+E"), "E")
        }
        val rounded = BigDecimal(normalized, MathContext(12)).stripTrailingZeros()
        val plain = rounded.toPlainString()
        return if (plain == "-0") "0" else plain
    }

    private sealed class Token {
        data class NumberLit(val value: Double) : Token()
        data class Ident(val name: String) : Token()
        data class Op(val symbol: Char) : Token()
        data object LParen : Token()
        data object RParen : Token()
        data object Factorial : Token()
        data object Percent : Token()
    }

    private fun tokenize(input: String): List<Token> {
        val raw = mutableListOf<Token>()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch.isWhitespace() -> i++
                ch.isDigit() || ch == '.' -> {
                    val start = i
                    var dotSeen = ch == '.'
                    i++
                    while (i < input.length) {
                        val c = input[i]
                        if (c.isDigit()) {
                            i++
                        } else if (c == '.' && !dotSeen) {
                            dotSeen = true
                            i++
                        } else if ((c == 'E' || c == 'e') && i + 1 < input.length &&
                            (input[i + 1].isDigit() || input[i + 1] == '+' || input[i + 1] == '-')
                        ) {
                            i++
                            if (i < input.length && (input[i] == '+' || input[i] == '-')) i++
                        } else {
                            break
                        }
                    }
                    val numStr = input.substring(start, i)
                    val num = numStr.toDoubleOrNull()
                        ?: throw IllegalArgumentException("Invalid number")
                    raw.add(Token.NumberLit(num))
                }
                ch.isLetter() -> {
                    val start = i
                    while (i < input.length && (input[i].isLetter() || input[i].isDigit())) {
                        i++
                    }
                    raw.add(Token.Ident(input.substring(start, i).lowercase(Locale.US)))
                }
                ch == '(' -> {
                    raw.add(Token.LParen)
                    i++
                }
                ch == ')' -> {
                    raw.add(Token.RParen)
                    i++
                }
                ch == '!' -> {
                    raw.add(Token.Factorial)
                    i++
                }
                ch == '%' -> {
                    raw.add(Token.Percent)
                    i++
                }
                ch in charArrayOf('+', '-', '*', '/', '^') -> {
                    raw.add(Token.Op(ch))
                    i++
                }
                else -> throw IllegalArgumentException("Unsupported symbol '$ch'")
            }
        }

        // Insert implicit multiplication (e.g., 2pi, 2(3+4), (2)(3), 2sin(30))
        val out = mutableListOf<Token>()
        for (idx in raw.indices) {
            val cur = raw[idx]
            if (out.isNotEmpty()) {
                val prev = out.last()
                val prevCanMultiply = prev is Token.NumberLit ||
                    prev is Token.RParen ||
                    prev is Token.Factorial ||
                    prev is Token.Percent ||
                    (prev is Token.Ident && prev.name in CONSTANTS)
                val curCanMultiply = cur is Token.NumberLit || cur is Token.LParen || cur is Token.Ident
                if (prevCanMultiply && curCanMultiply) {
                    out.add(Token.Op('*'))
                }
            }
            out.add(cur)
        }
        return out
    }

    private val CONSTANTS = setOf("pi", "e", "ans")

    private class Parser(
        private val tokens: List<Token>,
        private val useDegrees: Boolean,
        private val lastAnswer: Double
    ) {
        private var pos = 0

        fun hasRemaining(): Boolean = pos < tokens.size

        fun parseExpression(): Double {
            var left = parseTerm()
            while (pos < tokens.size) {
                val tok = tokens[pos]
                if (tok is Token.Op && (tok.symbol == '+' || tok.symbol == '-')) {
                    pos++
                    val right = parseTerm()
                    left = if (tok.symbol == '+') left + right else left - right
                } else {
                    break
                }
            }
            return left
        }

        private fun parseTerm(): Double {
            var left = parsePower()
            while (pos < tokens.size) {
                val tok = tokens[pos]
                if (tok is Token.Op && (tok.symbol == '*' || tok.symbol == '/')) {
                    pos++
                    val right = parsePower()
                    if (tok.symbol == '*') {
                        left *= right
                    } else {
                        if (abs(right) == 0.0) throw ArithmeticException("Divide by zero")
                        left /= right
                    }
                } else {
                    break
                }
            }
            return left
        }

        private fun parsePower(): Double {
            val base = parseUnary()
            if (pos < tokens.size) {
                val tok = tokens[pos]
                if (tok is Token.Op && tok.symbol == '^') {
                    pos++
                    val exponent = parsePower()
                    return base.pow(exponent)
                }
            }
            return base
        }

        private fun parseUnary(): Double {
            if (pos < tokens.size) {
                val tok = tokens[pos]
                if (tok is Token.Op && tok.symbol == '+') {
                    pos++
                    return parseUnary()
                }
                if (tok is Token.Op && tok.symbol == '-') {
                    pos++
                    return -parseUnary()
                }
            }
            return parsePostfix()
        }

        private fun parsePostfix(): Double {
            var value = parsePrimary()
            while (pos < tokens.size) {
                when (tokens[pos]) {
                    Token.Factorial -> {
                        pos++
                        value = factorial(value)
                    }
                    Token.Percent -> {
                        pos++
                        value /= 100.0
                    }
                    else -> break
                }
            }
            return value
        }

        private fun parsePrimary(): Double {
            if (pos >= tokens.size) throw IllegalArgumentException("Incomplete expression")
            return when (val tok = tokens[pos]) {
                is Token.NumberLit -> {
                    pos++
                    tok.value
                }
                Token.LParen -> {
                    pos++
                    val inner = parseExpression()
                    if (pos >= tokens.size || tokens[pos] != Token.RParen) {
                        throw IllegalArgumentException("Missing ')'")
                    }
                    pos++
                    inner
                }
                is Token.Ident -> {
                    pos++
                    when (tok.name) {
                        "pi" -> PI
                        "e" -> kotlin.math.E
                        "ans" -> lastAnswer
                        else -> {
                            val arg = if (pos < tokens.size && tokens[pos] == Token.LParen) {
                                pos++
                                val inside = parseExpression()
                                if (pos >= tokens.size || tokens[pos] != Token.RParen) {
                                    throw IllegalArgumentException("Missing ')'")
                                }
                                pos++
                                inside
                            } else {
                                parseUnary()
                            }
                            applyFunction(tok.name, arg)
                        }
                    }
                }
                else -> throw IllegalArgumentException("Syntax error")
            }
        }

        private fun applyFunction(name: String, arg: Double): Double {
            val rad = if (useDegrees) Math.toRadians(arg) else arg
            return when (name) {
                "sin" -> sin(rad)
                "cos" -> cos(rad)
                "tan" -> {
                    val c = cos(rad)
                    if (abs(c) < 1e-12) throw IllegalArgumentException("Undefined tan")
                    tan(rad)
                }
                "asin" -> {
                    if (arg < -1.0 || arg > 1.0) throw IllegalArgumentException("Domain error")
                    val r = asin(arg)
                    if (useDegrees) Math.toDegrees(r) else r
                }
                "acos" -> {
                    if (arg < -1.0 || arg > 1.0) throw IllegalArgumentException("Domain error")
                    val r = acos(arg)
                    if (useDegrees) Math.toDegrees(r) else r
                }
                "atan" -> {
                    val r = atan(arg)
                    if (useDegrees) Math.toDegrees(r) else r
                }
                "sqrt" -> {
                    if (arg < 0.0) throw IllegalArgumentException("Negative root")
                    sqrt(arg)
                }
                "ln" -> {
                    if (arg <= 0.0) throw IllegalArgumentException("Domain error")
                    ln(arg)
                }
                "log" -> {
                    if (arg <= 0.0) throw IllegalArgumentException("Domain error")
                    log10(arg)
                }
                "abs" -> abs(arg)
                "exp" -> exp(arg)
                "inv" -> {
                    if (abs(arg) == 0.0) throw ArithmeticException("Divide by zero")
                    1.0 / arg
                }
                else -> throw IllegalArgumentException("Unknown fn '$name'")
            }
        }

        private fun factorial(n: Double): Double {
            if (n < 0 || n > 170 || abs(n - floor(n)) > 1e-9) {
                throw IllegalArgumentException("Invalid factorial")
            }
            var res = 1.0
            for (k in 2..n.toInt()) {
                res *= k.toDouble()
            }
            return res
        }
    }
}

private enum class CalcKeyRole {
    DIGIT,
    OPERATOR,
    FUNCTION,
    ACTION_CLEAR,
    EQUALS
}

private data class CalcKeySpec(
    val label: String,
    val insertText: String = label,
    val role: CalcKeyRole = CalcKeyRole.DIGIT,
    val weight: Float = 1f,
    val testTag: String? = null
)

/**
 * Shared Calculator UI serving both Quick Access entries:
 * - Simple Calculator (`mode = CalculatorDisplayMode.SIMPLE`)
 * - Scientific Calculator (`mode = CalculatorDisplayMode.SCIENTIFIC`)
 * Both run on the single shared [QuickAccessCalculatorEngine].
 */
@Composable
fun UnifiedCalculatorToolScreen(
    mode: CalculatorDisplayMode,
    context: Context
) {
    val c = CtecsTheme.colors
    val haptic = LocalHapticFeedback.current
    var expression by remember(mode) { mutableStateOf("") }
    var useDegrees by remember(mode) { mutableStateOf(true) }
    var isInverse by remember(mode) { mutableStateOf(false) }
    var lastAnswer by remember { mutableDoubleStateOf(0.0) }
    var explicitError by remember(mode) { mutableStateOf<String?>(null) }
    var hasEvaluatedResult by remember(mode) { mutableStateOf(false) }
    val history = remember(mode) { mutableStateListOf<CalculatorHistoryEntry>() }

    val liveEvaluation = remember(expression, useDegrees, lastAnswer) {
        if (expression.isBlank()) {
            QuickAccessCalculatorEngine.EvalResult.Success(0.0, "0")
        } else {
            val opens = expression.count { it == '(' }
            val closes = expression.count { it == ')' }
            val balanced = if (opens > closes) {
                expression + ")".repeat(opens - closes)
            } else {
                expression
            }
            QuickAccessCalculatorEngine.evaluate(
                rawExpression = balanced,
                useDegrees = useDegrees,
                lastAnswer = lastAnswer
            )
        }
    }

    val livePreviewText = when {
        explicitError != null -> explicitError.orEmpty()
        expression.isBlank() -> "0"
        liveEvaluation is QuickAccessCalculatorEngine.EvalResult.Success -> liveEvaluation.formatted
        else -> ""
    }

    fun appendToken(token: String, isDigitOrConstant: Boolean = false) {
        explicitError = null
        if (hasEvaluatedResult && isDigitOrConstant) {
            expression = token
        } else if (hasEvaluatedResult && !isDigitOrConstant) {
            expression += token
        } else {
            expression += token
        }
        hasEvaluatedResult = false
    }

    fun toggleParenthesis() {
        explicitError = null
        hasEvaluatedResult = false
        val opens = expression.count { it == '(' }
        val closes = expression.count { it == ')' }
        val lastChar = expression.lastOrNull()
        val shouldClose = opens > closes && lastChar != null &&
            (lastChar.isDigit() || lastChar == ')' || lastChar == '!' || lastChar == '%' || lastChar == 'π' || lastChar == 'e')
        expression += if (shouldClose) ")" else "("
    }

    fun toggleNegateLastNumber() {
        explicitError = null
        hasEvaluatedResult = false
        if (expression.isBlank()) {
            expression = "−"
            return
        }
        if (expression.startsWith("−") && expression.drop(1).all { it.isDigit() || it == '.' }) {
            expression = expression.drop(1)
        } else if (expression.all { it.isDigit() || it == '.' }) {
            expression = "−$expression"
        } else {
            expression += "×(−"
        }
    }

    fun performBackspace() {
        explicitError = null
        hasEvaluatedResult = false
        if (expression.isEmpty()) return
        val multiSuffixes = listOf("asin(", "acos(", "atan(", "sqrt(", "sin(", "cos(", "tan(", "log(", "ln(", "exp(", "Ans")
        val matched = multiSuffixes.firstOrNull { expression.endsWith(it) }
        expression = if (matched != null) {
            expression.dropLast(matched.length)
        } else {
            expression.dropLast(1)
        }
    }

    fun evaluateAndCommit() {
        if (expression.isBlank()) return
        val opens = expression.count { it == '(' }
        val closes = expression.count { it == ')' }
        val balanced = if (opens > closes) {
            expression + ")".repeat(opens - closes)
        } else {
            expression
        }
        when (val res = QuickAccessCalculatorEngine.evaluate(balanced, useDegrees, lastAnswer)) {
            is QuickAccessCalculatorEngine.EvalResult.Success -> {
                lastAnswer = res.value
                history.add(0, CalculatorHistoryEntry(balanced, res.formatted))
                if (history.size > 15) {
                    history.removeAt(history.lastIndex)
                }
                expression = res.formatted
                explicitError = null
                hasEvaluatedResult = true
            }
            is QuickAccessCalculatorEngine.EvalResult.Error -> {
                explicitError = res.message
            }
        }
    }

    fun handleKeyTap(key: CalcKeySpec) {
        try {
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        } catch (_: Throwable) {}

        when (key.insertText) {
            "AC" -> {
                expression = ""
                explicitError = null
                hasEvaluatedResult = false
            }
            "BACK" -> performBackspace()
            "=" -> evaluateAndCommit()
            "PAREN" -> toggleParenthesis()
            "NEG" -> toggleNegateLastNumber()
            "DEG_RAD" -> useDegrees = !useDegrees
            "INV" -> isInverse = !isInverse
            else -> {
                val isDigitOrConst = key.role == CalcKeyRole.DIGIT ||
                    key.insertText == "π" ||
                    key.insertText == "e" ||
                    key.insertText == "Ans"
                appendToken(key.insertText, isDigitOrConstant = isDigitOrConst)
            }
        }
    }

    val isScientific = mode == CalculatorDisplayMode.SCIENTIFIC

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag(if (isScientific) "scientific_calculator_screen" else "simple_calculator_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Display Panel
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = if (c.isDark) 0.55f else 0.75f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = c.accent.copy(alpha = if (c.isDark) 0.2f else 0.12f)
                        ) {
                            Text(
                                text = if (isScientific) "SCIENTIFIC" else "STANDARD",
                                color = c.accent,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                    .testTag("calculator_mode_badge")
                            )
                        }
                        if (isScientific) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = c.secondarySurface,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { useDegrees = !useDegrees }
                                    .testTag("calculator_angle_unit_toggle")
                            ) {
                                Text(
                                    text = if (useDegrees) "DEG" else "RAD",
                                    color = c.textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { performBackspace() },
                            modifier = Modifier.testTag("calculator_backspace_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Backspace,
                                contentDescription = "Backspace",
                                tint = c.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                val toCopy = livePreviewText.ifBlank { expression }
                                if (toCopy.isNotBlank()) {
                                    copyToolResult(context, toCopy)
                                }
                            },
                            modifier = Modifier.testTag("calculator_copy_button")
                        ) {
                            Icon(
                                imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtActionIcons.Copy else Icons.Default.ContentCopy,
                                contentDescription = "Copy Result",
                                tint = c.accent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Text(
                        text = expression.ifBlank { "0" },
                        color = c.textPrimary,
                        fontSize = if (expression.length > 16) 24.sp else 32.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = if (c.isPencilArt) com.example.ui.theme.PencilNumeralFontFamily else FontFamily.Monospace,
                        maxLines = 1,
                        textAlign = TextAlign.End,
                        modifier = Modifier.testTag("calculator_expression_text")
                    )
                }

                SmartFadeDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (explicitError != null) "Status" else "=",
                        color = if (explicitError != null) c.error else c.textSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = livePreviewText,
                        color = if (explicitError != null) c.error else c.accent,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = if (c.isPencilArt) com.example.ui.theme.PencilNumeralFontFamily else FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("calculator_result_text")
                    )
                }
            }
        }

        // Scientific Keyrows (only shown in Scientific Calculator mode)
        if (isScientific) {
            val sciRows = listOf(
                listOf(
                    CalcKeySpec(if (isInverse) "2nd*" else "INV", "INV", CalcKeyRole.FUNCTION, testTag = "calc_key_inv"),
                    CalcKeySpec(if (isInverse) "sin⁻¹" else "sin", if (isInverse) "asin(" else "sin(", CalcKeyRole.FUNCTION, testTag = "calc_key_sin"),
                    CalcKeySpec(if (isInverse) "cos⁻¹" else "cos", if (isInverse) "acos(" else "cos(", CalcKeyRole.FUNCTION, testTag = "calc_key_cos"),
                    CalcKeySpec(if (isInverse) "tan⁻¹" else "tan", if (isInverse) "atan(" else "tan(", CalcKeyRole.FUNCTION, testTag = "calc_key_tan"),
                    CalcKeySpec("π", "π", CalcKeyRole.FUNCTION, testTag = "calc_key_pi")
                ),
                listOf(
                    CalcKeySpec("xʸ", "^", CalcKeyRole.FUNCTION, testTag = "calc_key_pow"),
                    CalcKeySpec("x²", "^2", CalcKeyRole.FUNCTION, testTag = "calc_key_sq"),
                    CalcKeySpec("√", "√(", CalcKeyRole.FUNCTION, testTag = "calc_key_sqrt"),
                    CalcKeySpec("ln", "ln(", CalcKeyRole.FUNCTION, testTag = "calc_key_ln"),
                    CalcKeySpec("log", "log(", CalcKeyRole.FUNCTION, testTag = "calc_key_log")
                ),
                listOf(
                    CalcKeySpec("e", "e", CalcKeyRole.FUNCTION, testTag = "calc_key_e"),
                    CalcKeySpec("1/x", "inv(", CalcKeyRole.FUNCTION, testTag = "calc_key_inv_x"),
                    CalcKeySpec("x!", "!", CalcKeyRole.FUNCTION, testTag = "calc_key_fact"),
                    CalcKeySpec("|x|", "abs(", CalcKeyRole.FUNCTION, testTag = "calc_key_abs"),
                    CalcKeySpec("Ans", "Ans", CalcKeyRole.FUNCTION, testTag = "calc_key_ans")
                )
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sciRows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.forEach { spec ->
                            CalculatorPadButton(
                                spec = spec,
                                isCompact = true,
                                onClick = { handleKeyTap(spec) },
                                modifier = Modifier.weight(spec.weight)
                            )
                        }
                    }
                }
            }
        }

        // Standard Keypad (shared by both Simple & Scientific Calculator modes)
        val mainRows = listOf(
            listOf(
                CalcKeySpec("AC", "AC", CalcKeyRole.ACTION_CLEAR, testTag = "calc_key_ac"),
                CalcKeySpec("( )", "PAREN", CalcKeyRole.OPERATOR, testTag = "calc_key_paren"),
                CalcKeySpec("%", "%", CalcKeyRole.OPERATOR, testTag = "calc_key_percent"),
                CalcKeySpec("÷", "÷", CalcKeyRole.OPERATOR, testTag = "calc_key_div")
            ),
            listOf(
                CalcKeySpec("7", "7", CalcKeyRole.DIGIT, testTag = "calc_key_7"),
                CalcKeySpec("8", "8", CalcKeyRole.DIGIT, testTag = "calc_key_8"),
                CalcKeySpec("9", "9", CalcKeyRole.DIGIT, testTag = "calc_key_9"),
                CalcKeySpec("×", "×", CalcKeyRole.OPERATOR, testTag = "calc_key_mul")
            ),
            listOf(
                CalcKeySpec("4", "4", CalcKeyRole.DIGIT, testTag = "calc_key_4"),
                CalcKeySpec("5", "5", CalcKeyRole.DIGIT, testTag = "calc_key_5"),
                CalcKeySpec("6", "6", CalcKeyRole.DIGIT, testTag = "calc_key_6"),
                CalcKeySpec("−", "−", CalcKeyRole.OPERATOR, testTag = "calc_key_sub")
            ),
            listOf(
                CalcKeySpec("1", "1", CalcKeyRole.DIGIT, testTag = "calc_key_1"),
                CalcKeySpec("2", "2", CalcKeyRole.DIGIT, testTag = "calc_key_2"),
                CalcKeySpec("3", "3", CalcKeyRole.DIGIT, testTag = "calc_key_3"),
                CalcKeySpec("+", "+", CalcKeyRole.OPERATOR, testTag = "calc_key_add")
            ),
            listOf(
                CalcKeySpec("+/-", "NEG", CalcKeyRole.OPERATOR, testTag = "calc_key_neg"),
                CalcKeySpec("0", "0", CalcKeyRole.DIGIT, testTag = "calc_key_0"),
                CalcKeySpec(".", ".", CalcKeyRole.DIGIT, testTag = "calc_key_dot"),
                CalcKeySpec("=", "=", CalcKeyRole.EQUALS, testTag = "calc_key_eq")
            )
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            mainRows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEach { spec ->
                        CalculatorPadButton(
                            spec = spec,
                            isCompact = isScientific,
                            onClick = { handleKeyTap(spec) },
                            modifier = Modifier.weight(spec.weight)
                        )
                    }
                }
            }
        }

        // Session Calculation History (tap any entry to reuse)
        if (history.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtActionIcons.History else Icons.Default.History,
                            contentDescription = null,
                            tint = c.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Session History",
                            color = c.textSecondary,
                            fontFamily = if (c.isPencilArt) com.example.ui.theme.PencilHeadingFontFamily else null,
                            fontSize = 12.sp,
                            fontWeight = if (c.isPencilArt) FontWeight.Normal else FontWeight.Bold
                        )
                    }
                    history.take(5).forEach { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(c.secondarySurface)
                                .clickable {
                                    expression = entry.result
                                    hasEvaluatedResult = false
                                    explicitError = null
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = entry.expression,
                                color = c.textSecondary,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "= ${entry.result}",
                                color = c.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

@Composable
private fun CalculatorPadButton(
    spec: CalcKeySpec,
    isCompact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val containerColor = when (spec.role) {
        CalcKeyRole.DIGIT -> c.surface
        CalcKeyRole.OPERATOR -> c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f)
        CalcKeyRole.FUNCTION -> c.secondarySurface
        CalcKeyRole.ACTION_CLEAR -> c.error.copy(alpha = if (c.isDark) 0.22f else 0.14f)
        CalcKeyRole.EQUALS -> c.accent
    }
    val contentColor = when (spec.role) {
        CalcKeyRole.DIGIT -> c.textPrimary
        CalcKeyRole.OPERATOR -> c.accent
        CalcKeyRole.FUNCTION -> c.textPrimary
        CalcKeyRole.ACTION_CLEAR -> c.error
        CalcKeyRole.EQUALS -> Color.White
    }
    val heightDp = when {
        spec.role == CalcKeyRole.FUNCTION -> 48.dp
        isCompact -> 52.dp
        else -> 58.dp
    }
    val fontSizeSp = when {
        spec.role == CalcKeyRole.FUNCTION -> 13.sp
        spec.label.length > 2 -> 16.sp
        else -> 21.sp
    }

    val isPencil = c.isPencilArt
    val keyShape = RoundedCornerShape(if (isPencil) 6.dp else 16.dp)
    Surface(
        shape = keyShape,
        color = containerColor,
        border = if (!isPencil && spec.role == CalcKeyRole.DIGIT) {
            BorderStroke(1.dp, c.subtleSeparator.copy(alpha = if (c.isDark) 0.45f else 0.7f))
        } else null,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(heightDp)
            .clip(keyShape)
            .then(
                if (isPencil) {
                    Modifier.pencilOutline(
                        color = when (spec.role) {
                            CalcKeyRole.EQUALS -> c.textPrimary.copy(alpha = 0.72f)
                            CalcKeyRole.ACTION_CLEAR -> c.error.copy(alpha = 0.65f)
                            CalcKeyRole.OPERATOR -> c.accent.copy(alpha = 0.72f)
                            else -> c.outline
                        },
                        strokeWidth = if (spec.role == CalcKeyRole.EQUALS) 1.3.dp else 1.0.dp,
                        cornerRadius = 6.dp,
                        doubleStroke = spec.role == CalcKeyRole.EQUALS || spec.role == CalcKeyRole.DIGIT
                    )
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .let { base -> if (spec.testTag != null) base.testTag(spec.testTag) else base }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = spec.label,
                color = contentColor,
                fontFamily = if (isPencil) {
                    if (spec.role == CalcKeyRole.DIGIT) com.example.ui.theme.PencilNumeralFontFamily else com.example.ui.theme.PencilHandFontFamily
                } else {
                    null
                },
                fontSize = fontSizeSp,
                fontWeight = if (spec.role == CalcKeyRole.DIGIT) FontWeight.SemiBold else FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

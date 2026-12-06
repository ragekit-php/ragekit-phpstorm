package dev.ragekit.phpstorm.lang.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.tree.IElementType
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes as T

/**
 * Lexer for `.rk` templates. Mirrors RageKit's `Cli/Rageblade/Directives.php` (what is markup, text,
 * a directive, an expression) and `Parser.php` (the expression tokens).
 *
 * A plain state machine. The whole state lives in the `Int` returned by [getState] (see the `STATE`
 * constants), so lexing can restart at any token start with that token's recorded state and reproduce
 * the same tokens. State 0 is "line start in content", which is also the state at file start.
 */
class RkLexer : LexerBase() {
    private var buffer: CharSequence = ""
    private var bufferEnd = 0

    private var tokenType: IElementType? = null
    private var tokenStart = 0
    private var tokenEnd = 0
    private var state = 0
    private var nextState = 0

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        this.bufferEnd = endOffset
        this.tokenEnd = startOffset
        this.nextState = initialState
        advance()
    }

    override fun getState(): Int = state
    override fun getTokenType(): IElementType? = tokenType
    override fun getTokenStart(): Int = tokenStart
    override fun getTokenEnd(): Int = tokenEnd
    override fun getBufferSequence(): CharSequence = buffer
    override fun getBufferEnd(): Int = bufferEnd

    override fun advance() {
        tokenStart = tokenEnd
        state = nextState
        if (tokenStart >= bufferEnd) {
            tokenType = null
            return
        }
        var s = state
        // Each branch either emits a token (returns NONE) or switches mode without consuming anything.
        while (true) {
            s = when (s and MODE_MASK) {
                LINE_START -> content(true)
                CONTENT -> content(false)
                TAG_NAME -> tagName()
                TAG -> tag(s)
                ATTR_VALUE -> attrValue(s)
                EXPR -> expr(s)
                ARGS -> args(s)
                else -> content(false) // unknown state (shouldn't happen): recover as content
            }
            if (s == NONE) return
        }
    }

    // ---- content ----------------------------------------------------------------------------

    private fun content(lineStart: Boolean): Int {
        val p = tokenStart
        val c = buffer[p]
        if (lineStart && c == '@') {
            val e = directiveEnd(p)
            if (e > 0) {
                val word = buffer.subSequence(p + 1, e).toString()
                val next = when (word) {
                    "if", "elseif" -> ARGS
                    "foreach" -> ARGS or F_FOREACH
                    else -> CONTENT
                }
                return emit(T.DIRECTIVE, e, next)
            }
        }
        if (startsWith(p, "{{")) return emit(T.EXPR_OPEN, p + 2, EXPR)
        if (startsWith(p, "<!--")) {
            val close = indexOf("-->", p + 4)
            return emit(T.COMMENT, if (close < 0) bufferEnd else close + 3, CONTENT)
        }
        if (c == '<' && at(p + 1) == '/') return emit(T.END_TAG_OPEN, p + 2, TAG_NAME)
        if (c == '<' && isAsciiLetter(at(p + 1))) return emit(T.TAG_OPEN, p + 1, TAG_NAME)
        if (isWhite(c)) {
            var i = p
            var ls = lineStart
            while (i < bufferEnd && isWhite(buffer[i])) {
                ls = nextLineStart(ls, buffer[i])
                i++
            }
            return emit(T.WHITE_SPACE, i, if (ls) LINE_START else CONTENT)
        }
        // Text: up to the next tag, comment, {{ or line-start directive; trailing whitespace is left
        // for a WHITE_SPACE token so a directive's indentation never ends up inside TEXT.
        var i = p
        var ls = lineStart
        while (true) {
            ls = nextLineStart(ls, buffer[i])
            i++
            if (i >= bufferEnd || isContentBoundary(i, ls)) break
        }
        while (isWhite(buffer[i - 1])) i--
        return emit(T.TEXT, i, CONTENT)
    }

    private fun isContentBoundary(i: Int, lineStart: Boolean): Boolean {
        val c = buffer[i]
        return when (c) {
            '{' -> at(i + 1) == '{'
            '<' -> at(i + 1) == '/' || isAsciiLetter(at(i + 1)) || startsWith(i, "<!--")
            '@' -> lineStart && directiveEnd(i) > 0
            else -> false
        }
    }

    /** `@(foreach|endforeach|if|elseif|else|endif)\b` at [p]: its end, or -1. */
    private fun directiveEnd(p: Int): Int {
        var i = p + 1
        while (i < bufferEnd && isWordChar(buffer[i])) i++
        val word = buffer.subSequence(p + 1, i).toString()
        return if (word in DIRECTIVES) i else -1
    }

    // ---- tags -------------------------------------------------------------------------------

    private fun tagName(): Int {
        val p = tokenStart
        if (!isNameStart(buffer[p])) return TAG
        return emit(T.TAG_NAME, nameEnd(p), TAG)
    }

    private fun tag(s: Int): Int {
        val p = tokenStart
        val c = buffer[p]
        val handler = s and F_HANDLER
        return when {
            isWhite(c) -> emit(T.WHITE_SPACE, whiteEnd(p), TAG or handler)
            c == '>' -> emit(T.TAG_CLOSE, p + 1, CONTENT)
            c == '/' && at(p + 1) == '>' -> emit(T.EMPTY_TAG_CLOSE, p + 2, CONTENT)
            c == '=' -> emit(T.EQ, p + 1, TAG or handler)
            c == '"' || c == '\'' -> emit(T.QUOTE, p + 1, ATTR_VALUE or quoteFlag(c) or handler)
            startsWith(p, "@style(") -> emit(T.STYLE_DIRECTIVE, p + 6, ARGS or F_STYLE)
            isNameStart(c) -> {
                val e = nameEnd(p)
                val isHandler = e - p >= 3 && buffer[p] == 'o' && buffer[p + 1] == 'n' && buffer[p + 2] in 'A'..'Z'
                emit(T.ATTR_NAME, e, TAG or (if (isHandler) F_HANDLER else 0))
            }
            else -> emit(T.BAD_CHARACTER, p + 1, TAG)
        }
    }

    private fun attrValue(s: Int): Int {
        val p = tokenStart
        val c = buffer[p]
        val quote = quoteOf(s)
        if (c == quote) return emit(T.QUOTE, p + 1, TAG)
        if (s and F_HANDLER != 0) {
            // onClick="press('x')": the whole value is an expression.
            if (isWhite(c)) return emit(T.WHITE_SPACE, whiteEnd(p), s)
            return exprToken(p, quote, false, s)
        }
        if (startsWith(p, "{{")) {
            val unterminated = if (expressionClose(p + 2) < 0) F_UNTERMINATED else 0
            return emit(T.EXPR_OPEN, p + 2, EXPR or F_IN_ATTR or quoteFlag(quote) or unterminated)
        }
        var i = p + 1
        while (i < bufferEnd && buffer[i] != quote && !startsWith(i, "{{")) i++
        return emit(T.ATTR_TEXT, i, s)
    }

    // ---- expressions ------------------------------------------------------------------------

    private fun expr(s: Int): Int {
        val p = tokenStart
        val c = buffer[p]
        val inAttr = s and F_IN_ATTR != 0
        // An attribute expression with no "}}" anywhere ahead ends at the attribute's closing quote.
        val stop: Char? = if (inAttr && s and F_UNTERMINATED != 0) quoteOf(s) else null
        if (c == '}' && at(p + 1) == '}') {
            return emit(T.EXPR_CLOSE, p + 2, if (inAttr) ATTR_VALUE or (s and F_SINGLE) else CONTENT)
        }
        if (c == stop) return emit(T.QUOTE, p + 1, TAG)
        if (isWhite(c)) return emit(T.WHITE_SPACE, whiteEnd(p), s)
        return exprToken(p, stop, false, s)
    }

    /** Directive arguments `@if (…)` and `@style(…)`: depth 0 means the "(" is still to come. */
    private fun args(s: Int): Int {
        val p = tokenStart
        val c = buffer[p]
        val style = s and F_STYLE != 0
        val exit = if (style) TAG else CONTENT
        val depth = s ushr DEPTH_SHIFT
        if (depth == 0) {
            var j = p
            if (!style) while (j < bufferEnd && buffer[j] == ' ') j++
            if (at(j) != '(') return exit
            if (j > p) return emit(T.WHITE_SPACE, j, s)
            return emit(T.LPAREN, p + 1, withDepth(s, 1))
        }
        // Arguments must fit on one line: a newline ends them, unclosed.
        if (c == '\n') return exit
        if (isWhite(c)) {
            var j = p
            while (j < bufferEnd && isWhite(buffer[j]) && buffer[j] != '\n') j++
            if (at(j) == '\n') return exit
            return emit(T.WHITE_SPACE, j, s)
        }
        exprToken(p, null, s and F_FOREACH != 0, s)
        val newDepth = when (tokenType) {
            T.LPAREN, T.LBRACKET -> depth + 1
            T.RPAREN, T.RBRACKET -> depth - 1
            else -> depth
        }
        nextState = if (newDepth == 0) exit else withDepth(s, newDepth)
        return NONE
    }

    /** One expression token at [p] (never whitespace). Strings end before [stop] if they reach it. */
    private fun exprToken(p: Int, stop: Char?, foreach: Boolean, next: Int): Int {
        val c = buffer[p]
        val c1 = at(p + 1)
        if (c == '$' && isIdentStart(c1)) return emit(T.VARIABLE, identEnd(p + 1), next)
        if (isIdentStart(c)) {
            val e = identEnd(p)
            val type = if (foreach && e - p == 2 && c == 'a' && c1 == 's') T.AS else T.IDENT
            return emit(type, e, next)
        }
        if (c in '0'..'9' || (c == '.' && c1 in '0'..'9')) return number(p, next)
        if (c == '\'' || c == '"') return emit(T.STRING, stringEnd(p, stop), next)
        for ((text, type) in OPERATORS) {
            if (startsWith(p, text)) return emit(type, p + text.length, next)
        }
        return emit(T.BAD_CHARACTER, p + 1, next)
    }

    /** PHP's LNUMBER / DNUMBER. */
    private fun number(p: Int, next: Int): Int {
        if (buffer[p] == '0' && (at(p + 1) == 'x' || at(p + 1) == 'X') && isHexDigit(at(p + 2))) {
            var i = p + 2
            while (i < bufferEnd && (isHexDigit(buffer[i]) || buffer[i] == '_')) i++
            return emit(T.INT, i, next)
        }
        if (buffer[p] == '0' && (at(p + 1) == 'b' || at(p + 1) == 'B') && at(p + 2) in '0'..'1') {
            var i = p + 2
            while (i < bufferEnd && (buffer[i] in '0'..'1' || buffer[i] == '_')) i++
            return emit(T.INT, i, next)
        }
        var i = digitsEnd(p)
        var float = false
        if (at(i) == '.') {
            float = true
            i = digitsEnd(i + 1)
        }
        if ((at(i) == 'e' || at(i) == 'E')) {
            val sign = if (at(i + 1) == '+' || at(i + 1) == '-') 1 else 0
            if (at(i + 1 + sign) in '0'..'9') {
                float = true
                i = digitsEnd(i + 1 + sign)
            }
        }
        return emit(if (float) T.FLOAT else T.INT, i, next)
    }

    private fun digitsEnd(from: Int): Int {
        var i = from
        while (i < bufferEnd && (buffer[i] in '0'..'9' || (buffer[i] == '_' && at(i + 1) in '0'..'9' && i > from))) i++
        return i
    }

    private fun stringEnd(p: Int, stop: Char?): Int {
        val quote = buffer[p]
        var i = p + 1
        while (i < bufferEnd) {
            val ch = buffer[i]
            if (ch == stop) return i
            if (ch == '\\') {
                if (stop != null && at(i + 1) == stop) return i + 1
                i += 2
                continue
            }
            i++
            if (ch == quote) return i
        }
        return bufferEnd
    }

    /** Where the `}}` closing an expression whose body starts at [from] is (Directives::expression()), or -1. */
    private fun expressionClose(from: Int): Int {
        var quote: Char? = null
        var i = from
        while (i < bufferEnd - 1) {
            val ch = buffer[i]
            if (quote != null) {
                if (ch == '\\') i++ else if (ch == quote) quote = null
            } else if (ch == '"' || ch == '\'') {
                quote = ch
            } else if (ch == '}' && buffer[i + 1] == '}') {
                return i
            }
            i++
        }
        return -1
    }

    // ---- helpers ----------------------------------------------------------------------------

    private fun emit(type: IElementType, end: Int, next: Int): Int {
        tokenType = type
        tokenEnd = end.coerceAtMost(bufferEnd)
        nextState = next
        return NONE
    }

    private fun at(i: Int): Char = if (i < bufferEnd) buffer[i] else EOF_CHAR

    private fun startsWith(i: Int, text: String): Boolean {
        if (i + text.length > bufferEnd) return false
        for (k in text.indices) if (buffer[i + k] != text[k]) return false
        return true
    }

    private fun indexOf(text: String, from: Int): Int {
        var i = from
        while (i + text.length <= bufferEnd) {
            if (startsWith(i, text)) return i
            i++
        }
        return -1
    }

    private fun whiteEnd(p: Int): Int {
        var i = p
        while (i < bufferEnd && isWhite(buffer[i])) i++
        return i
    }

    private fun nameEnd(p: Int): Int {
        var i = p + 1
        while (i < bufferEnd && isNameChar(buffer[i])) i++
        return i
    }

    private fun identEnd(p: Int): Int {
        var i = p + 1
        while (i < bufferEnd && (isIdentStart(buffer[i]) || buffer[i] in '0'..'9')) i++
        return i
    }

    private fun quoteOf(s: Int): Char = if (s and F_SINGLE != 0) '\'' else '"'

    private fun quoteFlag(quote: Char): Int = if (quote == '\'') F_SINGLE else 0

    private fun withDepth(s: Int, depth: Int): Int =
        (s and DEPTH_MASK.inv()) or (depth.coerceAtMost(MAX_DEPTH) shl DEPTH_SHIFT)

    private companion object {
        /** Returned by mode handlers once they have emitted a token. */
        const val NONE = -1
        /** What [at] returns past the end; only ever compared with specific characters. */
        const val EOF_CHAR = '\u0000'

        // ---- STATE: bits 0-3 mode, then flags, then the argument nesting depth ----
        const val MODE_MASK = 0xF
        const val LINE_START = 0 // content, at the start of a line (directives allowed); also file start
        const val CONTENT = 1 // content, mid-line
        const val TAG_NAME = 2 // right after < or </
        const val TAG = 3 // inside a tag; F_HANDLER = the last attribute name is on[A-Z]…
        const val ATTR_VALUE = 4 // between quotes; F_SINGLE = quote is ', F_HANDLER = value is an expression
        const val EXPR = 5 // inside {{ }}; F_IN_ATTR (+ F_SINGLE quote, F_UNTERMINATED = no }} ahead)
        const val ARGS = 6 // @if/@elseif/@foreach (…) or @style(…); F_FOREACH, F_STYLE, depth
        const val F_SINGLE = 1 shl 4
        const val F_HANDLER = 1 shl 5
        const val F_IN_ATTR = 1 shl 6
        const val F_UNTERMINATED = 1 shl 7
        const val F_FOREACH = 1 shl 8
        const val F_STYLE = 1 shl 9
        const val DEPTH_SHIFT = 10
        const val MAX_DEPTH = (1 shl 21) - 1
        const val DEPTH_MASK = MAX_DEPTH shl DEPTH_SHIFT

        val DIRECTIVES = setOf("foreach", "endforeach", "if", "elseif", "else", "endif")

        /** Longest first. */
        val OPERATORS: List<Pair<String, IElementType>> = listOf(
            "===" to T.OP, "!==" to T.OP,
            "->" to T.ARROW, "::" to T.DOUBLE_COLON, "=>" to T.FAT_ARROW,
            "==" to T.OP, "!=" to T.OP, "<=" to T.OP, ">=" to T.OP, "&&" to T.OP, "||" to T.OP,
            "<" to T.OP, ">" to T.OP, "." to T.OP, "+" to T.OP, "-" to T.OP, "*" to T.OP,
            "/" to T.OP, "%" to T.OP, "!" to T.OP,
            "?" to T.QUESTION, ":" to T.COLON, "(" to T.LPAREN, ")" to T.RPAREN,
            "[" to T.LBRACKET, "]" to T.RBRACKET, "," to T.COMMA,
        )

        fun isWhite(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C'

        /** Directives.php: a newline starts a line; spaces and tabs keep it; anything else ends it. */
        fun nextLineStart(lineStart: Boolean, c: Char) = when (c) {
            '\n' -> true
            ' ', '\t' -> lineStart
            else -> false
        }

        fun isAsciiLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
        fun isWordChar(c: Char) = isAsciiLetter(c) || c in '0'..'9' || c == '_'
        fun isNameStart(c: Char) = isAsciiLetter(c) || c == '_' || c == ':'
        fun isNameChar(c: Char) = isWordChar(c) || c == '-' || c == ':' || c == '.'
        fun isIdentStart(c: Char) = isAsciiLetter(c) || c == '_' || c.code >= 0x80
        fun isHexDigit(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
    }
}

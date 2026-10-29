package dev.ragekit.phpstorm.lang.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes as T
import dev.ragekit.phpstorm.lang.parser.RkElementTypes as E

/**
 * Recursive-descent parser for `.rk` templates.
 *
 * Markup follows XML (as libxml sees RageKit's output); `@if`/`@foreach` blocks follow
 * `Cli/Rageblade/Directives.php`, which pairs directives with a stack of its own, ignoring tags. A pre-pass
 * replays that stack over the DIRECTIVE tokens, so the tree pass knows up front which directive closes which
 * block and which are errors. Expressions follow `Cli/Rageblade/Parser.php` (a Pratt loop over `BINARY`).
 *
 * Errors use RageKit's wording. Within one expression only the first error is reported (RageKit stops there
 * too); the tree is still built as far as it goes.
 */
class RkParser : PsiParser {
    override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
        val marker = builder.mark()
        Impl(builder).parseFile()
        marker.done(root)
        return builder.treeBuilt
    }
}

private enum class RegionKind { HOLDER, ARGS, HANDLER }

private class Impl(private val b: PsiBuilder) {
    private val text: CharSequence = b.originalText
    private val lineStarts: IntArray = run {
        val starts = mutableListOf(0)
        for (i in text.indices) if (text[i] == '\n') starts += i + 1
        starts.toIntArray()
    }

    /** Offsets that already carry a markup error (several unwinding tags report one problem once). */
    private val reported = HashSet<Int>()

    // ---- directive pre-pass (Directives.php) -----------------------------------------------------

    private sealed class Role {
        /** `@if` / `@foreach`; [error] when it is never closed. */
        class Open(val error: String?) : Role()

        /** `@elseif` / `@else` of the `@if` at [owner]. */
        class Branch(val owner: Int) : Role()

        /** The `@endif` / `@endforeach` of the block at [owner]; [error] when it also ends inner blocks. */
        class Close(val owner: Int, val error: String?) : Role()

        /** A directive that matches nothing. */
        class Stray(val error: String) : Role()
    }

    private val roles = HashMap<Int, Role>()

    /** Opener offset → offset of the directive that ends the block (its own closer, or a mismatched one). */
    private val blockEnds = HashMap<Int, Int>()

    private fun prepass() {
        class Open(val kind: String, val offset: Int, val line: Int)

        val stack = ArrayList<Open>()
        var i = 0
        while (true) {
            val type = b.rawLookup(i) ?: break
            if (type == T.DIRECTIVE) {
                val start = b.rawTokenTypeStart(i)
                val word = text.subSequence(start + 1, b.rawTokenTypeStart(i + 1)).toString()
                val line = lineOf(start)
                when (word) {
                    "if", "foreach" -> {
                        stack += Open(word, start, line)
                        roles[start] = Role.Open(null)
                    }
                    "elseif", "else" -> {
                        val top = stack.lastOrNull()
                        roles[start] = if (top != null && top.kind == "if") Role.Branch(top.offset) else Role.Stray("@$word without @if")
                    }
                    else -> {
                        val opener = if (word == "endif") "if" else "foreach"
                        val top = stack.lastOrNull()
                        when {
                            top == null -> roles[start] = Role.Stray("@$word without @$opener")
                            top.kind == opener -> {
                                stack.removeAt(stack.size - 1)
                                blockEnds[top.offset] = start
                                roles[start] = Role.Close(top.offset, null)
                            }
                            else -> {
                                val error = "@$word closes @${top.kind} (line ${top.line}); expected @${closerOf(top.kind)}"
                                val match = stack.indexOfLast { it.kind == opener }
                                if (match < 0) {
                                    roles[start] = Role.Stray(error)
                                } else {
                                    // Recovery: end the inner blocks here too and close the one this names.
                                    val owner = stack[match]
                                    while (stack.size > match) blockEnds[stack.removeAt(stack.size - 1).offset] = start
                                    roles[start] = Role.Close(owner.offset, error)
                                }
                            }
                        }
                    }
                }
            }
            i++
        }
        for (open in stack) roles[open.offset] = Role.Open("@${open.kind} is never closed with @${closerOf(open.kind)}")
    }

    private fun closerOf(kind: String) = if (kind == "if") "endif" else "endforeach"

    // ---- content -------------------------------------------------------------------------------

    private sealed class Frame
    private class TagFrame(val name: String, val line: Int) : Frame()
    private class BlockFrame(val kind: String, val opener: Int, val line: Int, val end: Int?) : Frame()

    fun parseFile() {
        prepass()
        val stack = ArrayList<Frame>()
        while (!b.eof()) {
            parseContent(stack)
            if (b.eof()) break
            // Only a close tag with nothing open, or a closer of a block that isn't open, gets here.
            straySequence("unexpected ${describe()}")
        }
    }

    /** Content until EOF or something an enclosing frame (in [stack]) has to handle. */
    private fun parseContent(stack: ArrayList<Frame>) {
        while (!b.eof()) {
            when (b.tokenType) {
                T.TAG_OPEN -> parseTag(stack)
                T.END_TAG_OPEN -> {
                    val name = closeTagName()
                    if (name != null && closeReachable(stack, name)) return
                    strayCloseTag(stack, name)
                }
                T.DIRECTIVE -> {
                    val offset = b.currentOffset
                    val role = roles[offset]
                    if (stack.any { it is BlockFrame && it.end == offset }) return
                    when (role) {
                        is Role.Open -> if (b.tokenText == "@if") parseIf(stack, role) else parseForeach(stack, role)
                        is Role.Branch -> if (stack.any { it is BlockFrame && it.opener == role.owner }) return else strayDirective("unexpected ${b.tokenText}")
                        is Role.Stray -> strayDirective(role.error)
                        else -> strayDirective("unexpected ${b.tokenText}")
                    }
                }
                T.TEXT, T.EXPR_OPEN -> parseText()
                else -> straySequence("unexpected ${describe()}")
            }
        }
    }

    /** Whether `</name>` closes a tag that the frames on top of the stack let it reach. */
    private fun closeReachable(stack: List<Frame>, name: String): Boolean {
        for (frame in stack.asReversed()) {
            when (frame) {
                is TagFrame -> if (frame.name == name) return true
                is BlockFrame -> if (frame.end != null) return false
            }
        }
        return false
    }

    private fun closeTagName(): String? {
        if (b.rawLookup(1) != T.TAG_NAME) return null
        return text.subSequence(b.rawTokenTypeStart(1), b.rawTokenTypeStart(2)).toString()
    }

    /** `</Y>` that closes nothing reachable: an error around it, consumed. */
    private fun strayCloseTag(stack: List<Frame>, name: String?) {
        val offset = b.currentOffset
        val message = if (name == null) {
            "expected a tag name after </"
        } else {
            var innerTag: TagFrame? = null
            var barrier: BlockFrame? = null
            for (frame in stack.asReversed()) {
                if (frame is TagFrame) { innerTag = frame; break }
                if (frame is BlockFrame && frame.end != null) { barrier = frame; break }
            }
            when {
                innerTag != null -> "Opening and ending tag mismatch: ${innerTag.name} line ${innerTag.line} and $name"
                barrier != null && stack.any { it is TagFrame && it.name == name } ->
                    "</$name> is inside @${barrier.kind} (line ${barrier.line}); close it with @${closerOf(barrier.kind)} first"
                else -> "</$name> has no matching <$name>"
            }
        }
        val m = b.mark()
        b.advanceLexer()
        if (b.tokenType == T.TAG_NAME) b.advanceLexer()
        if (b.tokenType == T.TAG_CLOSE) b.advanceLexer()
        if (reported.add(offset)) m.error(message) else m.drop()
    }

    /** A directive that belongs to no open block: it and its arguments, inside an error. */
    private fun strayDirective(message: String) {
        val m = b.mark()
        val word = b.tokenText
        b.advanceLexer()
        if ((word == "@elseif" || word == "@if" || word == "@foreach") && b.tokenType == T.LPAREN) {
            b.advanceLexer()
            parseRegion(RegionKind.ARGS, quiet = true)
            if (b.tokenType == T.RPAREN) b.advanceLexer()
        }
        m.error(message)
    }

    /** Tokens content can't hold (left over after a malformed tag, …): one error around the run. */
    private fun straySequence(message: String) {
        val m = b.mark()
        b.advanceLexer()
        while (!b.eof() && b.tokenType !in CONTENT_STARTS) b.advanceLexer()
        m.error(message)
    }

    private fun describe(): String = b.tokenText?.let { "\"$it\"" } ?: "end of file"

    private fun parseText() {
        val m = b.mark()
        while (true) {
            when (b.tokenType) {
                T.TEXT -> b.advanceLexer()
                T.EXPR_OPEN -> parseHolder()
                else -> break
            }
        }
        m.done(E.TEXT)
    }

    // ---- tags ----------------------------------------------------------------------------------

    private fun parseTag(stack: ArrayList<Frame>) {
        val m = b.mark()
        val start = b.currentOffset
        val line = lineOf(start)
        b.advanceLexer() // <
        val name = if (b.tokenType == T.TAG_NAME) b.tokenText!!.also { b.advanceLexer() } else ""
        if (name.isEmpty()) b.error("expected a tag name")
        while (true) {
            when (b.tokenType) {
                T.ATTR_NAME -> parseAttribute()
                T.STYLE_DIRECTIVE -> parseStyleDirective()
                T.EMPTY_TAG_CLOSE -> {
                    b.advanceLexer()
                    m.done(E.TAG)
                    return
                }
                T.TAG_CLOSE -> {
                    b.advanceLexer()
                    break
                }
                null -> {
                    b.error("Couldn't find end of Start Tag $name line $line")
                    m.done(E.TAG)
                    return
                }
                T.EQ, T.QUOTE -> {
                    val bad = b.mark()
                    if (b.tokenType == T.EQ) b.advanceLexer()
                    if (b.tokenType == T.QUOTE) parseAttributeValue(handler = false)
                    bad.error("expected an attribute name")
                }
                else -> {
                    val bad = b.mark()
                    b.advanceLexer()
                    bad.error("unexpected character in <$name>")
                }
            }
        }

        stack += TagFrame(name, line)
        parseContent(stack)
        stack.removeAt(stack.size - 1)

        val offset = b.currentOffset
        when {
            b.tokenType == T.END_TAG_OPEN && closeTagName() == name -> {
                b.advanceLexer()
                b.advanceLexer()
                if (b.tokenType == T.TAG_CLOSE) b.advanceLexer() else b.error("expected '>'")
            }
            b.eof() -> if (reported.add(offset)) b.error("Premature end of data in tag $name line $line")
            b.tokenType == T.END_TAG_OPEN ->
                if (reported.add(offset)) b.error("Opening and ending tag mismatch: $name line $line and ${closeTagName() ?: ""}")
            else -> if (reported.add(offset)) b.error("<$name> (line $line) must be closed before ${b.tokenText}")
        }
        m.done(E.TAG)
    }

    private fun parseAttribute() {
        val m = b.mark()
        val name = b.tokenText!!
        b.advanceLexer()
        if (b.tokenType == T.EQ) {
            b.advanceLexer()
            if (b.tokenType == T.QUOTE) parseAttributeValue(isHandlerName(name)) else b.error("AttValue: \" or ' expected")
        } else {
            b.error("Specification mandates value for attribute $name")
        }
        m.done(E.ATTRIBUTE)
    }

    private fun parseAttributeValue(handler: Boolean) {
        val m = b.mark()
        b.advanceLexer() // opening quote
        if (handler) {
            parseHandler()
        } else {
            while (true) {
                when (b.tokenType) {
                    T.ATTR_TEXT -> b.advanceLexer()
                    T.EXPR_OPEN -> parseHolder()
                    else -> break
                }
            }
        }
        if (b.tokenType == T.QUOTE) b.advanceLexer() else b.error("attribute value is never closed")
        m.done(E.ATTRIBUTE_VALUE)
    }

    private fun parseStyleDirective() {
        val m = b.mark()
        b.advanceLexer() // @style
        if (b.tokenType == T.LPAREN) {
            b.advanceLexer()
            parseRegion(RegionKind.ARGS)
            if (b.tokenType == T.RPAREN) b.advanceLexer() else b.error(UNCLOSED_ARGS)
        } else {
            b.error("@style takes a list: @style(['row', 'selected' => \$isSelected])")
        }
        m.done(E.STYLE_DIRECTIVE)
    }

    // ---- directive blocks ----------------------------------------------------------------------

    /** The directive token, inside an error when the pre-pass found one for it. */
    private fun directiveToken(error: String?) {
        if (error == null) {
            b.advanceLexer()
        } else {
            val m = b.mark()
            b.advanceLexer()
            m.error(error)
        }
    }

    /** `(condition)` after `@if` / `@elseif`. */
    private fun condition(word: String) {
        if (b.tokenType != T.LPAREN) {
            b.error("@$word needs its condition in parentheses, e.g. @$word (\$value)")
            return
        }
        b.advanceLexer()
        parseRegion(RegionKind.ARGS)
        if (b.tokenType == T.RPAREN) b.advanceLexer() else b.error(UNCLOSED_ARGS)
    }

    private fun parseIf(stack: ArrayList<Frame>, role: Role.Open) {
        val opener = b.currentOffset
        val frame = BlockFrame("if", opener, lineOf(opener), blockEnds[opener])
        val block = b.mark()
        var branch = b.mark()
        directiveToken(role.error)
        condition("if")
        stack += frame
        while (true) {
            parseContent(stack)
            val role2 = if (b.tokenType == T.DIRECTIVE) roles[b.currentOffset] else null
            if (role2 is Role.Branch && role2.owner == opener && b.currentOffset != frame.end) {
                branch.done(E.BRANCH)
                branch = b.mark()
                val word = b.tokenText!!.removePrefix("@")
                b.advanceLexer()
                if (word == "elseif") condition(word)
                continue
            }
            break
        }
        branch.done(E.BRANCH)
        stack.removeAt(stack.size - 1)
        closeBlock(frame)
        block.done(E.IF_BLOCK)
    }

    private fun parseForeach(stack: ArrayList<Frame>, role: Role.Open) {
        val opener = b.currentOffset
        val frame = BlockFrame("foreach", opener, lineOf(opener), blockEnds[opener])
        val block = b.mark()
        directiveToken(role.error)
        if (b.tokenType == T.LPAREN) {
            b.advanceLexer()
            foreachArguments()
        } else {
            b.error("@foreach needs its condition in parentheses, e.g. @foreach (\$value)")
        }
        stack += frame
        parseContent(stack)
        stack.removeAt(stack.size - 1)
        closeBlock(frame)
        block.done(E.FOREACH_BLOCK)
    }

    /** `$items as $item` / `$items as $i => $item`, then `)`. */
    private fun foreachArguments() {
        val shape = "@foreach must look like @foreach (\$items as \$item) or @foreach (\$items as \$i => \$item)"
        val region = Region(regionEnd(RegionKind.ARGS), stopAtAs = true)
        var ok = true
        if (b.tokenType == T.AS || region.atEnd()) {
            ok = false
        } else {
            expression(region, 0)
        }
        if (ok && b.tokenType == T.AS) {
            b.advanceLexer()
            ok = variableDecl()
            if (ok && b.tokenType == T.FAT_ARROW) {
                b.advanceLexer()
                ok = variableDecl()
            }
        } else {
            ok = false
        }
        if (!ok || !(b.tokenType == T.RPAREN || region.atEnd())) {
            val m = b.mark()
            consumeRegionRest(region)
            m.error(shape)
        } else if (b.tokenType != T.RPAREN) {
            b.error(UNCLOSED_ARGS)
        }
        if (b.tokenType == T.RPAREN) b.advanceLexer()
    }

    private fun variableDecl(): Boolean {
        if (b.tokenType != T.VARIABLE) return false
        val m = b.mark()
        b.advanceLexer()
        m.done(E.VARIABLE_DECL)
        return true
    }

    /** At the end of a block's content: consume its closer if it is the one ending it. */
    private fun closeBlock(frame: BlockFrame) {
        if (b.tokenType != T.DIRECTIVE || b.currentOffset != frame.end) return
        val role = roles[b.currentOffset]
        if (role is Role.Close && role.owner == frame.opener) directiveToken(role.error)
    }

    // ---- expressions ---------------------------------------------------------------------------

    /** One expression context: `{{ }}`, directive arguments, or a handler value. */
    private inner class Region(val endOffset: Int, val stopAtAs: Boolean = false, var quiet: Boolean = false) {
        private val startOffset = b.currentOffset

        /** The expression's source, for RageKit's "… in SOURCE" messages. */
        val source: String get() = text.subSequence(minOf(startOffset, endOffset), endOffset).toString().trim()

        fun atEnd(): Boolean = b.tokenType == null || b.tokenType !in REGION_TOKENS || b.currentOffset >= endOffset

        fun error(message: String) {
            if (quiet) return
            quiet = true
            b.error(message)
        }

        /** An error around the tokens [m] has covered (plain tokens once an error was reported). */
        fun error(m: PsiBuilder.Marker, message: String) {
            if (quiet) {
                m.drop()
            } else {
                quiet = true
                m.error(message)
            }
        }
    }

    /** Where a region starting at the current token ends (the offset of its closer, or of what stops it). */
    private fun regionEnd(kind: RegionKind): Int {
        var depth = 0
        var i = 0
        while (true) {
            val type = b.rawLookup(i) ?: return b.rawTokenTypeStart(i)
            if (type != TokenType.WHITE_SPACE && type !in REGION_TOKENS) return b.rawTokenTypeStart(i)
            if (kind == RegionKind.ARGS) {
                when (type) {
                    T.LPAREN, T.LBRACKET -> depth++
                    T.RPAREN, T.RBRACKET -> if (depth == 0) return b.rawTokenTypeStart(i) else depth--
                }
            }
            i++
        }
    }

    /** A whole region: one expression, then anything left over up to its end as an error. */
    private fun parseRegion(kind: RegionKind, quiet: Boolean = false) {
        val region = Region(regionEnd(kind), quiet = quiet)
        if (region.atEnd()) {
            region.error("empty expression")
            return
        }
        expression(region, 0)
        if (!region.atEnd()) {
            val m = b.mark()
            val found = b.tokenText
            consumeRegionRest(region)
            region.error(m, "unexpected \"$found\" in ${region.source}")
        }
    }

    private fun consumeRegionRest(region: Region) {
        while (!region.atEnd()) b.advanceLexer()
    }

    /** `{{ expression }}`. */
    private fun parseHolder() {
        val m = b.mark()
        val closed = holderClosed()
        directiveToken(if (closed) null else "{{ is never closed with }}")
        val region = Region(regionEnd(RegionKind.HOLDER), quiet = !closed)
        if (region.atEnd()) {
            region.error("empty expression")
        } else {
            expression(region, 0)
            if (!region.atEnd()) {
                val bad = b.mark()
                val found = b.tokenText
                consumeRegionRest(region)
                region.error(bad, "unexpected \"$found\" in ${region.source}")
            }
        }
        if (b.tokenType == T.EXPR_CLOSE) b.advanceLexer()
        m.done(E.EXPRESSION_HOLDER)
    }

    /** At `{{`: whether a `}}` ends it (the lexer runs the expression up to there). */
    private fun holderClosed(): Boolean {
        var i = 1
        while (true) {
            val type = b.rawLookup(i) ?: return false
            if (type == T.EXPR_CLOSE) return true
            if (type != TokenType.WHITE_SPACE && type !in REGION_TOKENS) return false
            i++
        }
    }

    /** The value of an `on[A-Z]…` attribute, after its opening quote. */
    private fun parseHandler() {
        val m = b.mark()
        val end = regionEnd(RegionKind.HANDLER)
        val raw = text.subSequence(b.currentOffset.coerceAtMost(end), end).toString()
        // ValueCompiler::handler(): a value with a "$" is an expression; else the older method / method(item) form.
        if ('$' in raw) {
            parseRegion(RegionKind.HANDLER)
        } else if (LEGACY_HANDLER.matches(raw)) {
            legacyHandler()
        } else {
            b.error("\"$raw\" must look like method, method(item) or method('text')")
            if (!Region(end).atEnd()) parseRegion(RegionKind.HANDLER, quiet = true)
        }
        m.done(E.HANDLER)
    }

    /** `name`, `context.name`, `name('text', item)`: matched by [LEGACY_HANDLER] already, so no errors here. */
    private fun legacyHandler() {
        val region = Region(regionEnd(RegionKind.HANDLER))
        val call = b.mark()
        if (b.tokenText == "context" && b.lookAhead(1) == T.OP) {
            b.advanceLexer()
            b.advanceLexer()
        }
        if (b.tokenType == T.IDENT) b.advanceLexer()
        if (b.tokenType == T.LPAREN) {
            val args = b.mark()
            b.advanceLexer()
            while (!region.atEnd() && !(b.tokenType == T.RPAREN && b.lookAhead(1).let { it == null || it !in REGION_TOKENS })) {
                when (b.tokenType) {
                    T.STRING -> literal(region)
                    T.IDENT -> {
                        val item = b.mark()
                        b.advanceLexer()
                        item.done(E.VARIABLE_EXPR)
                    }
                    else -> b.advanceLexer()
                }
            }
            if (b.tokenType == T.RPAREN) b.advanceLexer()
            args.done(E.ARGUMENT_LIST)
        }
        call.done(E.CALL_EXPR)
        consumeRegionRest(region)
    }

    /** Parser::expression(): a Pratt loop; returns the marker of what it parsed, or null. */
    private fun expression(region: Region, minPower: Int): PsiBuilder.Marker? {
        var left = unary(region) ?: return null
        while (!region.atEnd()) {
            val type = b.tokenType
            val op = b.tokenText ?: ""
            when {
                type == T.QUESTION -> {
                    if (minPower != 0) return left
                    val m = left.precede()
                    b.advanceLexer()
                    expression(region, 0)
                    if (expect(region, T.COLON, ":")) expression(region, 0)
                    m.done(E.TERNARY_EXPR)
                    return m
                }
                type == T.LBRACKET -> {
                    val m = b.mark()
                    b.advanceLexer()
                    if (!region.atEnd() && b.tokenType != T.RBRACKET) expression(region, 0)
                    if (b.tokenType == T.RBRACKET) b.advanceLexer()
                    region.error(m, "array access (\$x[...]) isn't supported: lists hold text")
                }
                type == T.OP && op in BINARY -> {
                    val power = BINARY.getValue(op)
                    if (power <= minPower) return left
                    val m = left.precede()
                    b.advanceLexer()
                    if (expression(region, power) == null) endError(region)
                    m.done(E.BINARY_EXPR)
                    left = m
                }
                type in STOPPERS || (type == T.AS && region.stopAtAs) -> return left
                type == T.OP || type in OP_LIKE -> {
                    region.error("unexpected \"$op\" in ${region.source}")
                    return left
                }
                else -> return left // a value after a value: the caller reports what is left over
            }
        }
        return left
    }

    private fun unary(region: Region): PsiBuilder.Marker? {
        if (b.tokenType == T.OP && (b.tokenText == "!" || b.tokenText == "-")) {
            val m = b.mark()
            b.advanceLexer()
            if (unary(region) == null) endError(region)
            m.done(E.UNARY_EXPR)
            return m
        }
        return primary(region)
    }

    /** "unexpected end of …" when nothing is left, else "unexpected X in …" (Parser::primary()). */
    private fun endError(region: Region) {
        if (region.atEnd()) region.error("unexpected end of ${region.source}")
    }

    private fun primary(region: Region): PsiBuilder.Marker? {
        if (region.atEnd()) {
            region.error("unexpected end of ${region.source}")
            return null
        }
        return when (b.tokenType) {
            T.INT, T.FLOAT, T.STRING -> literal(region)
            T.VARIABLE -> variable(region)
            T.IDENT -> identifier(region)
            T.LPAREN -> {
                val m = b.mark()
                b.advanceLexer()
                if (expression(region, 0) != null) expect(region, T.RPAREN, ")") else if (b.tokenType == T.RPAREN) b.advanceLexer()
                m.done(E.PAREN_EXPR)
                m
            }
            T.LBRACKET -> arrayLiteral(region)
            else -> {
                region.error("unexpected \"${b.tokenText}\" in ${region.source}")
                if (b.tokenType !in STOPPERS && b.tokenType != T.AS) {
                    b.advanceLexer()
                }
                null
            }
        }
    }

    private fun literal(region: Region): PsiBuilder.Marker {
        val token = b.tokenText ?: ""
        if (b.tokenType == T.STRING && token.startsWith('"') && interpolates(token)) {
            region.error("variables inside \"...\" aren't supported; join with . instead")
        }
        val m = b.mark()
        b.advanceLexer()
        m.done(E.LITERAL_EXPR)
        return m
    }

    /** Parser::variable(). */
    private fun variable(region: Region): PsiBuilder.Marker {
        val name = b.tokenText!!.substring(1)
        if (name == "store") return store(region)
        if (name == "assets") return assets(region)
        val nextIsArrow = b.lookAhead(1) == T.ARROW && !region.isEndAfterCurrent()
        if (name == "this" && !nextIsArrow) region.error("\$this on its own isn't supported; call a method: \$this->name()")
        val qualifier = b.mark()
        b.advanceLexer()
        qualifier.done(E.VARIABLE_EXPR)
        if (!nextIsArrow) return qualifier

        val m = qualifier.precede()
        b.advanceLexer() // ->
        if (name == "this" || name == "context") {
            val method = b.tokenText
            if (region.atEnd()) {
                region.error("unexpected end of ${region.source}")
            } else if (b.tokenType != T.IDENT || b.lookAhead(1) != T.LPAREN) {
                region.error("\$$name->$method: only method calls are supported, e.g. \$$name->title()")
            }
            if (b.tokenType == T.IDENT) b.advanceLexer()
            if (b.tokenType == T.LPAREN) arguments(region)
            m.done(E.MEMBER_EXPR)
            return m
        }
        if (region.atEnd()) {
            region.error("unexpected end of ${region.source}")
        } else if (b.tokenType != T.IDENT) {
            region.error("unexpected \"${b.tokenText}\" after \$$name->")
        }
        val member = if (b.tokenType == T.IDENT) b.tokenText.also { b.advanceLexer() } else null
        if (b.tokenType == T.LPAREN && !region.atEnd()) arguments(region)
        m.done(E.MEMBER_EXPR)
        if (b.tokenType == T.ARROW && !region.atEnd() && member != null) {
            val next = b.lookAhead(1)?.let { if (it in REGION_TOKENS) nextTokenText() else "" } ?: ""
            val extra = b.mark()
            b.advanceLexer()
            if (b.tokenType == T.IDENT && !region.atEnd()) b.advanceLexer()
            if (b.tokenType == T.LPAREN && !region.atEnd()) arguments(region)
            region.error(extra, "\$$name->$member->$next: only one level is supported, e.g. \$$name->$member")
        }
        return m
    }

    /** Parser::store(): `$store->name->member` / `$store->name->method(…)`. */
    private fun store(region: Region): PsiBuilder.Marker {
        val m = b.mark()
        b.advanceLexer()
        run {
            if (b.tokenType != T.ARROW || region.atEnd()) {
                region.error("\$store on its own isn't supported; read a store's member: \$store->session->userName")
                return@run
            }
            b.advanceLexer()
            if (b.tokenType != T.IDENT || region.atEnd()) {
                region.error(if (region.atEnd()) "unexpected end of ${region.source}" else "unexpected \"${b.tokenText}\" after \$store->")
                return@run
            }
            val store = b.tokenText
            b.advanceLexer()
            if (b.tokenType != T.ARROW || region.atEnd()) {
                region.error("\$store->$store: read one of its members, e.g. \$store->$store->userName")
                return@run
            }
            b.advanceLexer()
            if (b.tokenType != T.IDENT || region.atEnd()) {
                region.error(if (region.atEnd()) "unexpected end of ${region.source}" else "unexpected \"${b.tokenText}\" after \$store->$store->")
                return@run
            }
            b.advanceLexer()
            if (b.tokenType == T.LPAREN && !region.atEnd()) arguments(region)
        }
        m.done(E.STORE_EXPR)
        return m
    }

    /** Parser::assets(): `$assets->group->image`. */
    private fun assets(region: Region): PsiBuilder.Marker {
        val m = b.mark()
        b.advanceLexer()
        val parts = mutableListOf<String>()
        for (what in listOf("group", "image")) {
            if (b.tokenType != T.ARROW || region.atEnd()) {
                region.error("\$assets" + parts.joinToString("") { "->$it" } + ": name the $what, e.g. \$assets->images->logo")
                break
            }
            b.advanceLexer()
            if (b.tokenType != T.IDENT || region.atEnd()) {
                region.error(if (region.atEnd()) "unexpected end of ${region.source}" else "unexpected \"${b.tokenText}\" after \$assets->" + parts.joinToString("->"))
                break
            }
            parts += b.tokenText!!
            b.advanceLexer()
        }
        m.done(E.ASSETS_EXPR)
        return m
    }

    /** Parser::identifier(). */
    private fun identifier(region: Region): PsiBuilder.Marker {
        val name = b.tokenText!!
        val lower = name.lowercase()
        if (lower == "true" || lower == "false" || lower == "null") {
            if (lower == "null") region.error("null isn't supported in templates")
            val m = b.mark()
            b.advanceLexer()
            m.done(E.LITERAL_EXPR)
            return m
        }
        val next = if (region.isEndAfterCurrent()) null else b.lookAhead(1)
        val m = b.mark()
        if ((lower == "self" || lower == "static") && next == T.DOUBLE_COLON) {
            b.advanceLexer()
            b.advanceLexer()
            if (region.atEnd()) {
                region.error("unexpected end of ${region.source}")
            } else if (b.tokenType !in STOPPERS) {
                b.advanceLexer()
            }
            m.done(E.CONST_EXPR)
            return m
        }
        if (next != T.LPAREN) region.error("$name: write constants as self::$name and methods with ()")
        b.advanceLexer()
        if (next == T.LPAREN) arguments(region)
        m.done(E.CALL_EXPR)
        return m
    }

    /** Parser::arguments(): `(a, b)`, a trailing comma allowed. */
    private fun arguments(region: Region) {
        val m = b.mark()
        b.advanceLexer() // (
        while (!region.atEnd() && b.tokenType != T.RPAREN) {
            if (expression(region, 0) == null && b.tokenType != T.COMMA) break
            if (b.tokenType == T.RPAREN) break
            if (!expect(region, T.COMMA, ",")) break
        }
        expect(region, T.RPAREN, ")")
        m.done(E.ARGUMENT_LIST)
    }

    /** Parser::arrayLiteral(): `[a, 'k' => b]`, a trailing comma allowed. */
    private fun arrayLiteral(region: Region): PsiBuilder.Marker {
        val m = b.mark()
        b.advanceLexer() // [
        while (!region.atEnd() && b.tokenType != T.RBRACKET) {
            val item = b.mark()
            val first = expression(region, 0)
            if (b.tokenType == T.FAT_ARROW && !region.atEnd()) {
                b.advanceLexer()
                if (expression(region, 0) == null) endError(region)
            } else if (first == null) {
                item.drop()
                if (b.tokenType != T.COMMA) break
                expect(region, T.COMMA, ",")
                continue
            }
            item.done(E.ARRAY_ITEM)
            if (b.tokenType == T.RBRACKET) break
            if (!expect(region, T.COMMA, ",")) break
        }
        expect(region, T.RBRACKET, "]")
        m.done(E.ARRAY_EXPR)
        return m
    }

    /** Parser::expect(): consumes [type] or reports what is there instead. */
    private fun expect(region: Region, type: IElementType, display: String): Boolean {
        if (b.tokenType == type && !region.atEnd()) {
            b.advanceLexer()
            return true
        }
        if (region.atEnd()) region.error("unexpected end of ${region.source}")
        else region.error("expected \"$display\", found \"${b.tokenText}\" in ${region.source}")
        return false
    }

    /** Whether the token after the current one is past the region's end. */
    private fun Region.isEndAfterCurrent(): Boolean {
        var i = 1
        while (b.rawLookup(i) == TokenType.WHITE_SPACE) i++
        return b.rawLookup(i) == null || b.rawTokenTypeStart(i) >= endOffset
    }

    private fun nextTokenText(): String {
        var i = 1
        while (b.rawLookup(i) == TokenType.WHITE_SPACE) i++
        return text.subSequence(b.rawTokenTypeStart(i), b.rawTokenTypeStart(i + 1)).toString()
    }

    // ---- helpers -------------------------------------------------------------------------------

    private fun lineOf(offset: Int): Int {
        var lo = 0
        var hi = lineStarts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (lineStarts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo + 1
    }

    private companion object {
        const val UNCLOSED_ARGS = "unclosed parenthesis (directives and their arguments must fit on one line)"

        /** Parser::BINARY. */
        val BINARY = mapOf(
            "||" to 10, "&&" to 20,
            "===" to 30, "!==" to 30, "==" to 30, "!=" to 30,
            "<" to 40, "<=" to 40, ">" to 40, ">=" to 40,
            "." to 50, "+" to 60, "-" to 60, "*" to 70, "/" to 70, "%" to 70,
        )

        /** Tokens Parser::expression() stops at without an error: `) ] , : =>` (and `?` below the top level). */
        val STOPPERS = TokenSet.create(T.RPAREN, T.RBRACKET, T.COMMA, T.COLON, T.FAT_ARROW, T.QUESTION)

        /** Tokens PHP's tokenizer calls operators that Parser::expression() rejects after a value. */
        val OP_LIKE = TokenSet.create(T.ARROW, T.DOUBLE_COLON, T.LPAREN, T.AS, TokenType.BAD_CHARACTER)

        val REGION_TOKENS = TokenSet.orSet(T.EXPRESSION_TOKENS, TokenSet.create(TokenType.BAD_CHARACTER))

        val CONTENT_STARTS = TokenSet.create(T.TAG_OPEN, T.END_TAG_OPEN, T.DIRECTIVE, T.TEXT, T.EXPR_OPEN)

        /** ValueCompiler::handler()'s pattern for handlers without `$`. */
        val LEGACY_HANDLER = Regex("""\s*((?:context\.)?[A-Za-z_][A-Za-z0-9_]*)\s*(?:\((.*)\))?\s*""")

        fun isHandlerName(name: String) = name.length >= 3 && name.startsWith("on") && name[2] in 'A'..'Z'

        /** Whether a double-quoted PHP string interpolates (`"$x"`, `"{$x}"`, `"${x}"`). */
        fun interpolates(literal: String): Boolean {
            var i = 1
            while (i < literal.length - 1) {
                val c = literal[i]
                if (c == '\\') {
                    i += 2
                    continue
                }
                val n = literal.getOrNull(i + 1) ?: break
                if (c == '$' && (n.isLetter() || n == '_' || n.code >= 0x80 || n == '{')) return true
                if (c == '{' && n == '$') return true
                i++
            }
            return false
        }
    }
}

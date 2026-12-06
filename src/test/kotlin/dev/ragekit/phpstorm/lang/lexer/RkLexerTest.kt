package dev.ragekit.phpstorm.lang.lexer

import com.intellij.lexer.Lexer
import com.intellij.psi.tree.IElementType
import com.intellij.testFramework.LexerTestCase
import java.io.File

class RkLexerTest : LexerTestCase() {
    override fun createLexer(): Lexer = RkLexer()

    override fun getDirPath(): String = "src/test/testData/lexer"

    // LexerTestCase resolves getDirPath() against the IDE home; our test data lives in the project.
    override fun getPathToTestDataFile(extension: String): String =
        File(getDirPath(), getTestName(false) + extension).path

    fun testCounterScreen() = doFileTest("rk")

    fun testHandlerWithRawLessThan() = doFileTest("rk")

    fun testStyleDirectiveInTag() = doFileTest("rk")

    fun testForeachWithIndex() = doFileTest("rk")

    fun testAtSignMidLineIsText() = doFileTest("rk")

    fun testTextWithLessThanAndAmpersand() = doFileTest("rk")

    fun testExpressionWithBracesInString() = doFileTest("rk")

    fun testCommentHidesDirectives() = doFileTest("rk")

    // Inline, with \r and \t escaped: loadTestDataFile() and assertSameLines() would normalise the CRLFs away.
    fun testCrlfAndTabsBeforeDirective() {
        val text = "<VStack>\r\n\t@if (\$ok)\r\n\t\t<Label />\r\n\t@endif\r\n</VStack>"
        assertEquals(
            """
            TAG_OPEN ('<')
            TAG_NAME ('VStack')
            TAG_CLOSE ('>')
            WHITE_SPACE ('\r\n\t')
            DIRECTIVE ('@if')
            WHITE_SPACE (' ')
            LPAREN ('(')
            VARIABLE ('${'$'}ok')
            RPAREN (')')
            WHITE_SPACE ('\r\n\t\t')
            TAG_OPEN ('<')
            TAG_NAME ('Label')
            WHITE_SPACE (' ')
            EMPTY_TAG_CLOSE ('/>')
            WHITE_SPACE ('\r\n\t')
            DIRECTIVE ('@endif')
            WHITE_SPACE ('\r\n')
            END_TAG_OPEN ('</')
            TAG_NAME ('VStack')
            TAG_CLOSE ('>')
            """.trimIndent(),
            lex(text).joinToString("\n") { token ->
                val shown = text.substring(token.start, token.end).replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t")
                "${token.type} ('$shown')"
            },
        )
        assertEquals(2, lex(text).count { it.type == RkTokenTypes.DIRECTIVE })
    }

    fun testEveryPrefixOfDemoTemplatesLexes() {
        for (file in demoTemplates()) {
            val text = file.readText()
            for (length in 0..text.length) {
                val prefix = text.substring(0, length)
                val tokens = try {
                    lex(prefix)
                } catch (e: Throwable) {
                    throw AssertionError("${file.path}: lexing a prefix of length $length threw", e)
                }
                var at = 0
                for (token in tokens) {
                    assertEquals("${file.path} prefix $length: token ${token.type} does not start where the last ended", at, token.start)
                    assertTrue("${file.path} prefix $length: empty token ${token.type} at $at", token.end > token.start)
                    at = token.end
                }
                assertEquals("${file.path} prefix $length: tokens do not cover the prefix", length, at)
            }
        }
    }

    // Every token start is a valid restart point (not only state-0 ones): the state Int carries all of it.
    fun testRestartFromStateMatchesFullLex() {
        for (file in demoTemplates()) assertRestartable(file.path, file.readText())
        val halfTyped = listOf(
            "<Label text=\"{{ \$a . 'x\" />\n@if (\$b)\n<X />",
            "<Label text=\"{{ \$a\" b=\"x }}\" />",
            "<View @style(['a' => (\$x\n<Y onClick=\"go('\" />",
            "\t @foreach ([1, [2]] as \$k => \$v) tail\r\n  @endforeach",
            "<Text>a {{ 'b }}' }} @if c\n @else</Text><!-- x",
        )
        for ((index, text) in halfTyped.withIndex()) assertRestartable("snippet #$index", text)
    }

    private fun assertRestartable(name: String, text: String) {
        val full = lex(text)
        for ((index, token) in full.withIndex()) {
            val restarted = lex(text, token.start, token.state)
            assertEquals(
                "$name: restarting at token #$index (${token.type} at ${token.start}, state ${token.state}) diverged",
                full.subList(index, full.size),
                restarted,
            )
        }
    }

    private data class Token(val type: IElementType, val start: Int, val end: Int, val state: Int)

    private fun lex(text: CharSequence, start: Int = 0, state: Int = 0): List<Token> {
        val lexer = RkLexer()
        lexer.start(text, start, text.length, state)
        val tokens = mutableListOf<Token>()
        while (true) {
            val type = lexer.tokenType ?: break
            tokens += Token(type, lexer.tokenStart, lexer.tokenEnd, lexer.state)
            check(tokens.size <= text.length + 1) { "lexer does not advance" }
            lexer.advance()
        }
        return tokens
    }

    private fun demoTemplates(): List<File> {
        val templates = File("src/test/testData/demo").walkTopDown().filter { it.isFile && it.extension == "rk" }.sortedBy { it.path }.toList()
        assertTrue("no demo templates found", templates.isNotEmpty())
        return templates
    }
}

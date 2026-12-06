package dev.ragekit.phpstorm.editor

import com.intellij.codeInsight.highlighting.BraceMatchingUtil
import com.intellij.codeInsight.highlighting.HighlightUsagesHandler
import com.intellij.codeInsight.folding.CodeFoldingManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ragekit.phpstorm.lang.lexer.RkLexer
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import java.io.File

class RkEditorTest : BasePlatformTestCase() {
    fun testHighlighterMapsTokens() {
        val highlighter = RkSyntaxHighlighter()
        val expected = mapOf(
            RkTokenTypes.DIRECTIVE to RkColors.RK_DIRECTIVE,
            RkTokenTypes.TAG_NAME to RkColors.RK_TAG_NAME,
            RkTokenTypes.VARIABLE to RkColors.RK_VARIABLE,
            RkTokenTypes.EXPR_OPEN to RkColors.RK_EXPR_BRACES,
            RkTokenTypes.STRING to RkColors.RK_STRING,
            RkTokenTypes.COMMENT to RkColors.RK_COMMENT,
        )
        for ((token, key) in expected) {
            assertTrue("$token -> $key", key in highlighter.getTokenHighlights(token))
        }
    }

    fun testColorSettingsDemoTextLexesWithoutBadCharacters() {
        val page = RkColorSettingsPage()
        val lexer = RkLexer()
        lexer.start(page.demoText)
        val highlighter = RkSyntaxHighlighter()
        val seen = mutableSetOf<Any>()
        while (lexer.tokenType != null) {
            val type = lexer.tokenType!!
            assertTrue("bad character at ${lexer.tokenStart}", type != RkTokenTypes.BAD_CHARACTER)
            seen.addAll(highlighter.getTokenHighlights(type))
            lexer.advance()
        }
        for (descriptor in page.attributeDescriptors) {
            assertTrue("${descriptor.displayName} never appears in demo text", descriptor.key in seen)
        }
    }

    /** The file text with `<fold text='…'>…</fold>` markers around every fold region. */
    private fun foldingDescription(): String =
        (myFixture as com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl).getFoldingDescription(false)

    fun testFoldsMultilineTagAndDirectiveBlocks() {
        val text = File("src/test/testData/demo/counter-slint/templates/CounterScreen.rk").readText()
        myFixture.configureByText("CounterScreen.rk", text)
        val d = foldingDescription()
        assertTrue(d, d.startsWith("<fold text='<VStack …>'><VStack>"))
        assertTrue(d, d.contains("text='<HStack …>'"))
        assertTrue(d, d.contains("<fold text='@if (…)'>@if (\$showHistory)"))
        assertTrue(d, d.contains("@endif</fold>"))
        assertFalse(d, d.contains("expand="))
    }

    fun testFoldsForeachBlock() {
        myFixture.configureByText("a.rk", "<VStack>\n@foreach (\$items as \$i)\n<Label />\n@endforeach\n</VStack>")
        val d = foldingDescription()
        assertTrue(d, d.contains("<fold text='@foreach (…)'>@foreach"))
        assertTrue(d, d.contains("@endforeach</fold>"))
    }

    fun testCommenterTogglesXmlComment() {
        myFixture.configureByText("a.rk", "<caret><Label />")
        myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)
        myFixture.checkResult("<!--<Label />-->")
    }

    fun testBraceMatchingExpression() {
        val text = "<Label text=\"{{ \$x }}\" />"
        myFixture.configureByText("a.rk", text)
        myFixture.editor.caretModel.moveToOffset(text.indexOf("{{"))
        val matched = BraceMatchingUtil.getMatchedBraceOffset(myFixture.editor, true, myFixture.file)
        assertEquals(text.indexOf("}}"), matched)
    }

    private fun highlighted(text: String, caretAt: String, nth: Int = 0): List<String> {
        myFixture.configureByText("a.rk", text)
        var offset = -1
        repeat(nth + 1) { offset = text.indexOf(caretAt, offset + 1) }
        myFixture.editor.caretModel.moveToOffset(offset + 1)
        val handler = HighlightUsagesHandler.createCustomHandler<com.intellij.psi.PsiElement>(myFixture.editor, myFixture.file)
        assertNotNull("no pair highlight handler", handler)
        handler!!
        handler.computeUsages(handler.targets)
        val ranges = handler.readUsages + handler.writeUsages
        return ranges.map { text.substring(it.startOffset, it.endOffset) to it.startOffset }
            .sortedBy { it.second }.map { "${it.first}@${it.second}" }
    }

    fun testPairHighlightDirectives() {
        val text = "<V>\n@if (\$a)\n@if (\$b)\n<X />\n@else\n<Y />\n@endif\n@else\n<Z />\n@endif\n</V>"
        val result = highlighted(text, "@if", 0)
        val outerElse = text.indexOf("@else", text.indexOf("@endif"))
        val outerEnd = text.lastIndexOf("@endif")
        assertEquals(listOf("@if@${text.indexOf("@if")}", "@else@$outerElse", "@endif@$outerEnd"), result)
    }

    fun testPairHighlightForeach() {
        val text = "<V>\n@foreach (\$a as \$b)\n<X />\n@endforeach\n</V>"
        val result = highlighted(text, "@foreach")
        assertEquals(listOf("@foreach@${text.indexOf("@foreach")}", "@endforeach@${text.indexOf("@endforeach")}"), result)
    }

    fun testPairHighlightTagName() {
        val text = "<Outer><Inner /></Outer>"
        val result = highlighted(text, "Outer")
        assertEquals(listOf("Outer@1", "Outer@${text.lastIndexOf("Outer")}"), result)
    }

    fun testPairHighlightWrongCloserDoesNotCrash() {
        val text = "<V>\n@if (\$a)\n<X />\n@endforeach\n</V>"
        myFixture.configureByText("a.rk", text)
        myFixture.editor.caretModel.moveToOffset(text.indexOf("@if") + 1)
        val handler = HighlightUsagesHandler.createCustomHandler<com.intellij.psi.PsiElement>(myFixture.editor, myFixture.file)
        handler?.computeUsages(handler.targets) // no end directive: nothing to pair, but no crash
    }
}

package dev.ragekit.phpstorm.lang.parser

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.DebugUtil
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.ParsingTestCase
import java.io.File

class RkParserTest : ParsingTestCase("parser", "rk", RkParserDefinition()) {
    override fun getTestDataPath(): String = "src/test/testData"

    fun testCounterScreen() = doTest(true)

    fun testForeachWithIndex() = doTest(true)

    fun testIfElseifElse() = doTest(true)

    fun testStyleDirective() = doTest(true)

    fun testHandlers() = doTest(true)

    fun testStoreAndAssets() = doTest(true)

    fun testTextContent() = doTest(true)

    fun testNestedForeachInIf() = doTest(true)

    fun testUnclosedIf() = doErrorTest("@if is never closed with @endif")

    fun testWrongEndDirective() = doErrorTest("@endforeach closes @if (line 2); expected @endif")

    fun testMismatchedCloseTag() = doErrorTest("Opening and ending tag mismatch: HStack line 2 and VStack")

    fun testUnclosedExpression() = doErrorTest("{{ is never closed with }}")

    private fun doErrorTest(message: String) {
        doTest(true)
        val errors = PsiTreeUtil.findChildrenOfType(myFile, PsiErrorElement::class.java).map { it.errorDescription }
        assertTrue("expected an error \"$message\", found $errors", message in errors)
    }

    // "Never flag what builds": every demo template builds with RageKit, so any error here is a parser bug.
    fun testAllDemoTemplatesParseWithoutErrors() {
        val failures = mutableListOf<String>()
        for (template in demoTemplates()) {
            val file = parse(template.name, template.readText())
            for (error in PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java)) {
                failures += "${template.path} @${error.textOffset}: ${error.errorDescription}"
            }
        }
        if (failures.isNotEmpty()) fail("parse errors in demo templates:\n" + failures.joinToString("\n"))
    }

    // Half-typed templates: the parser never throws and keeps every character.
    fun testEveryPrefixParses() {
        for (template in demoTemplates()) {
            val text = template.readText()
            val lengths = (0..text.length step 7) + text.length
            for (length in lengths) {
                val prefix = text.substring(0, length)
                val file = try {
                    parse(template.name, prefix).also { DebugUtil.psiToString(it, true) }
                } catch (e: Throwable) {
                    throw AssertionError("${template.path}: parsing a prefix of length $length threw", e)
                }
                assertEquals("${template.path}: PSI text of prefix $length", prefix, file.text)
            }
        }
    }

    // Tricky inputs, and every prefix of them: no throw, all text kept.
    fun testHalfTypedSnippetsParse() {
        val snippets = listOf(
            "<Button onClick=\"go({{ \$x }})\" />",
            "<VStack>\n@if (\$a\n<Label />\n</VStack>",
            "<Lab",
            "<Label text=\"abc",
            "<Label text=\"{{ \$a . 'x\" />\n@if (\$b)\n<X />",
            "@else\n</X>\n@endif\n@endforeach",
            "@if (\$a)\n@foreach (\$b as \$c)\n<X>\n@endif",
            "<A>\n@if (\$x)\n</A>\n@endif",
            "<L text=\"{{ \$x[0] }} {{ null }} {{ \$a->b->c }} {{ \$store }} {{ \$assets->x }} {{ foo }} {{ }}\" />",
            "@foreach (\$x)\n@endforeach\n@foreach (as \$x)\n@endforeach",
            "<View @style(['a' => (\$x\n<Y onClick=\"go('\" />",
            "<T>{{ \$a ? : }} {{ (\$a }} {{ [1, 2,] }} {{ f(1,) }} {{ - }} {{ \"\$x\" }} {{ self:: }}</T>",
            "<X a b= c=\"\" =\"v\" @ /></Y></X>",
        )
        for ((index, snippet) in snippets.withIndex()) {
            for (length in 0..snippet.length) {
                val prefix = snippet.substring(0, length)
                val file = try {
                    parse("snippet$index", prefix).also { DebugUtil.psiToString(it, true) }
                } catch (e: Throwable) {
                    throw AssertionError("snippet #$index: parsing a prefix of length $length threw", e)
                }
                assertEquals("snippet #$index prefix $length", prefix, file.text)
            }
        }
    }

    fun testPsiAccessors() {
        val file = parse(
            "Accessors",
            """
            <VStack @style(['row'])>
                @foreach (${'$'}items as ${'$'}i => ${'$'}item)
                    @if (${'$'}item->done)
                        <ui:ImageButton text="#{{ ${'$'}i }}: {{ ${'$'}item->title }}" onClick="pick(item)" />
                    @else
                        <Label onTap="context.refresh" />
                    @endif
                @endforeach
            </VStack>
            """.trimIndent(),
        ) as dev.ragekit.phpstorm.lang.psi.RkFile
        val root = file.rootTags.single()
        assertEquals("VStack", root.name)
        assertEquals("VStack", root.endNameElement?.text)
        assertEquals(listOf("'row'"), root.styleDirective!!.array!!.items.map { it.value!!.text })
        assertEquals(listOf("ui:ImageButton", "Label"), root.subTags.map { it.name })

        val foreach = PsiTreeUtil.findChildOfType(file, dev.ragekit.phpstorm.lang.psi.RkForeachBlock::class.java)!!
        assertEquals("\$items", foreach.source!!.text)
        assertEquals("i", foreach.indexVariable!!.name)
        assertEquals("item", foreach.itemVariable!!.name)
        assertEquals("@endforeach", foreach.endDirective!!.text)

        val ifBlock = PsiTreeUtil.findChildOfType(file, dev.ragekit.phpstorm.lang.psi.RkIfBlock::class.java)!!
        assertEquals(listOf("@if", "@else"), ifBlock.branches.map { it.directive.text })
        assertEquals("\$item->done", ifBlock.branches[0].condition!!.text)
        assertNull(ifBlock.branches[1].condition)
        assertEquals("@endif", ifBlock.endDirective!!.text)

        val button = root.subTags[0]
        assertEquals("ui", button.prefix)
        assertEquals("ImageButton", button.localName)
        assertSame(root, button.parentTag)
        val text = button.attribute("text")!!.value!!
        assertEquals("#{{ \$i }}: {{ \$item->title }}", text.literalText)
        val member = text.expressions[1].expression as dev.ragekit.phpstorm.lang.psi.RkMemberExpr
        assertEquals("item", member.qualifier.name)
        assertEquals("title", member.memberName)
        assertFalse(member.isCall)
        val pick = button.attribute("onClick")!!.handler!!.expression as dev.ragekit.phpstorm.lang.psi.RkCallExpr
        assertEquals("pick", pick.name)
        assertTrue(pick.hasParens)
        assertEquals("item", (pick.args.single() as dev.ragekit.phpstorm.lang.psi.RkVariableExpr).name)
        val refresh = root.subTags[1].attribute("onTap")!!.handler!!.expression as dev.ragekit.phpstorm.lang.psi.RkCallExpr
        assertEquals("refresh", refresh.name)
        assertTrue(refresh.isContext)
        assertFalse(refresh.hasParens)
        assertEmpty(PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java))
    }

    // What RageKit's Parser rejects still builds the closest node, plus RageKit's message.
    fun testRejectedExpressionsKeepTheirNodes() {
        val cases = mapOf(
            "{{ \$x[0] }}" to "array access (\$x[...]) isn't supported: lists hold text",
            "{{ null }}" to "null isn't supported in templates",
            "{{ \$a->b->c }}" to "\$a->b->c: only one level is supported, e.g. \$a->b",
            "{{ \$store }}" to "\$store on its own isn't supported; read a store's member: \$store->session->userName",
            "{{ \$store->session }}" to "\$store->session: read one of its members, e.g. \$store->session->userName",
            "{{ \$assets->images }}" to "\$assets->images: name the image, e.g. \$assets->images->logo",
            "{{ \$this }}" to "\$this on its own isn't supported; call a method: \$this->name()",
            "{{ \$this->title }}" to "\$this->title: only method calls are supported, e.g. \$this->title()",
            "{{ MAX }}" to "MAX: write constants as self::MAX and methods with ()",
            "{{ }}" to "empty expression",
            "{{ \$a \$b }}" to "unexpected \"\$b\" in \$a \$b",
            "{{ \"hi \$name\" }}" to "variables inside \"...\" aren't supported; join with . instead",
        )
        for ((expression, message) in cases) {
            val file = parse("Rejected", "<Text>$expression</Text>")
            val errors = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java).map { it.errorDescription }
            assertEquals(expression, listOf(message), errors)
            val holder = PsiTreeUtil.findChildOfType(file, dev.ragekit.phpstorm.lang.psi.RkExpressionHolder::class.java)!!
            if (expression != "{{ }}") assertNotNull(expression, holder.expression)
        }
        val handler = parse("Handler", "<Button onClick=\"go now\" />")
        assertEquals(
            listOf("\"go now\" must look like method, method(item) or method('text')"),
            PsiTreeUtil.findChildrenOfType(handler, PsiErrorElement::class.java).map { it.errorDescription },
        )
    }

    private fun parse(name: String, text: String): PsiFile {
        val file = createPsiFile(name.removeSuffix(".rk"), text)
        ensureParsed(file)
        return file
    }

    private fun demoTemplates(): List<File> {
        val templates = File("src/test/testData/demo").walkTopDown().filter { it.isFile && it.extension == "rk" }.sortedBy { it.path }.toList()
        assertTrue("no demo templates found", templates.isNotEmpty())
        return templates
    }
}

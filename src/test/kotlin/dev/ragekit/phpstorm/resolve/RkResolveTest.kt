package dev.ragekit.phpstorm.resolve

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.php.lang.psi.elements.Field
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression
import dev.ragekit.phpstorm.lang.RkLanguage
import dev.ragekit.phpstorm.lang.psi.RkForeachBlock
import dev.ragekit.phpstorm.lang.psi.RkVariableDecl
import dev.ragekit.phpstorm.testutil.RkFixtures

class RkResolveTest : BasePlatformTestCase() {

    private fun php(namespace: String, body: String) = "<?php\n\nnamespace $namespace;\n\n$body\n"

    /** Opens the fixture file [path] (rewritten to [text] first, if given) with the caret [inAnchor] chars into [anchor]. */
    private fun caret(path: String, anchor: String, inAnchor: Int = 3, text: String? = null, occurrence: Int = 0) {
        if (text != null) {
            val existing = myFixture.tempDirFixture.getFile(path)
            if (existing == null) RkFixtures.file(myFixture, path, text)
            else WriteAction.runAndWait<Throwable> { VfsUtil.saveText(existing, text) }
        }
        myFixture.configureFromExistingVirtualFile(myFixture.tempDirFixture.getFile(path) ?: error("no $path"))
        val doc = myFixture.editor.document.text
        var index = -1
        repeat(occurrence + 1) { index = doc.indexOf(anchor, index + 1) }
        assertTrue("'$anchor' not in $path", index >= 0)
        myFixture.editor.caretModel.moveToOffset(index + inAnchor)
    }

    private fun target(): PsiElement = myFixture.elementAtCaret

    private fun referenceAtCaret() = myFixture.file.findReferenceAt(myFixture.editor.caretModel.offset)

    private fun assertMember(target: PsiElement, cls: String, name: String) {
        val owner = when (target) {
            is Field -> target.containingClass
            is Method -> target.containingClass
            else -> null
        }
        assertEquals(cls, owner?.fqn)
        assertEquals(name, (target as com.intellij.psi.PsiNamedElement).name)
    }

    // ---- the brief's cases -----------------------------------------------------------------------------------

    fun testPropertyResolves() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret("demo/counter-slint/templates/CounterScreen.rk", "\$count")
        val target = target()
        assertInstanceOf(target, Field::class.java)
        assertMember(target, "\\Demo\\CounterScreen", "count")
        assertEquals("count", referenceAtCaret()!!.rangeInElement.substring(referenceAtCaret()!!.element.text))
    }

    fun testComputedMethodResolves() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret("demo/counter-slint/templates/CounterScreen.rk", "greeting()")
        val target = target()
        assertInstanceOf(target, Method::class.java)
        assertMember(target, "\\Demo\\CounterScreen", "greeting")
    }

    fun testHandlerResolves() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint", "kitchen-sink", "navigator"))
        caret("demo/counter-slint/templates/CounterScreen.rk", "\"increment\"", 4)
        assertMember(target(), "\\Demo\\CounterScreen", "increment")

        caret("demo/kitchen-sink/templates/Screens/Inputs.rk", "press('default')", 2)
        assertMember(target(), "\\Demo\\Screens\\InputsScreen", "press")

        // RageKit's base classes: Window::back (a window template's names resolve against the window class).
        caret("demo/navigator/templates/AppWindow.rk", "\"back\"", 2)
        assertMember(target(), "\\RageKit\\Window", "back")
        caret("demo/navigator/templates/AppWindow.rk", "canGoBack()", 2)
        assertMember(target(), "\\RageKit\\Window", "canGoBack")
    }

    fun testConstResolves() {
        RkFixtures.repoLayout(myFixture, demos = listOf("calculator"))
        caret("demo/calculator/templates/CalculatorScreen.rk", "KEYPAD", 3)
        val target = target() as Field
        assertTrue(target.isConstant)
        assertMember(target, "\\Calculator\\CalculatorScreen", "KEYPAD")
    }

    private fun loopApp(template: String) = RkFixtures.app(myFixture, files = mapOf(
        "src/ListScreen.php" to php("App", """
            use RageKit\Screen;

            final class ListScreen extends Screen
            {
                public string ${'$'}name = '';
                public array ${'$'}items = [];
                public Devices ${'$'}devices;

                public static function template(): string
                {
                    return 'templates/List.rk';
                }

                public function pick(string ${'$'}item): void
                {
                }
            }
        """.trimIndent()),
        "src/Device.php" to php("App", """
            final class Device
            {
                public string ${'$'}name = '';
                public array ${'$'}ports = [];

                public function label(): string
                {
                    return ${'$'}this->name;
                }
            }
        """.trimIndent()),
        "src/Devices.php" to php("App", "final class Devices extends \\RageKit\\Collection\n{\n    public const OF = Device::class;\n}"),
        "templates/List.rk" to template,
    ))

    fun testLoopVariableShadowsProperty() {
        loopApp("""
            <VStack>
                <Label text="{{ ${'$'}name }}" />
                @foreach (${'$'}items as ${'$'}i => ${'$'}name)
                    <Label text="{{ ${'$'}i }}: {{ ${'$'}name }}" />
                    <Button text="x" onClick="pick(name)" />
                @endforeach
            </VStack>
        """.trimIndent())
        val path = "app/templates/List.rk"
        caret(path, "\$name }}", 3, occurrence = 0)
        assertMember(target(), "\\App\\ListScreen", "name")

        caret(path, "\$name }}", 3, occurrence = 1)
        val decl = target() as RkVariableDecl
        assertEquals("name", decl.name)
        assertSame(decl, decl.foreachBlock!!.itemVariable)

        caret(path, "\$i }}", 1)
        assertSame((target() as RkVariableDecl).foreachBlock!!.indexVariable, target())

        // A legacy handler's bare item argument is the loop variable.
        caret(path, "pick(name)", 6)
        assertSame(decl, target())

        // The loop source is outside the loop: $items is the property.
        caret(path, "\$items as", 2)
        assertMember(target(), "\\App\\ListScreen", "items")

        val scope = RkScope.visibleVariables(myFixture.file.findElementAt(myFixture.file.text.indexOf("pick(name)"))!!)
        assertInstanceOf(scope["name"], RkVarTarget.LoopItem::class.java)
        assertInstanceOf(scope["i"], RkVarTarget.LoopIndex::class.java)
        assertInstanceOf(scope["items"], RkVarTarget.OwnerProperty::class.java)
    }

    fun testNestedLoopsInnermostFirst() {
        loopApp("""
            <VStack>
                @foreach (${'$'}devices as ${'$'}d)
                    @foreach (${'$'}d->ports as ${'$'}d)
                        <Label text="{{ ${'$'}d }}" />
                    @endforeach
                @endforeach
            </VStack>
        """.trimIndent())
        val path = "app/templates/List.rk"
        caret(path, "\$d }}", 1)
        val inner = target() as RkVariableDecl
        caret(path, "\$d->ports", 1)
        val outer = target() as RkVariableDecl
        assertNotSame(inner, outer)
        assertTrue(PsiTreeUtil.isAncestor(outer.foreachBlock, inner, true))
        // ->ports is a member of the outer item, a Device.
        caret(path, "ports", 2)
        assertMember(target(), "\\App\\Device", "ports")
    }

    fun testCollectionMemberResolves() {
        loopApp("""
            <VStack>
                @foreach (${'$'}devices as ${'$'}device)
                    <Label text="{{ ${'$'}device->label() }} {{ ${'$'}device->name }}" />
                @endforeach
            </VStack>
        """.trimIndent())
        val path = "app/templates/List.rk"
        caret(path, "label()", 3)
        assertMember(target(), "\\App\\Device", "label")
        caret(path, "name }}", 2)
        assertMember(target(), "\\App\\Device", "name")

        val decl = PsiTreeUtil.findChildOfType(myFixture.file, RkVariableDecl::class.java)!!
        val item = RkScope.resolveVariable("device", myFixture.file.findElementAt(myFixture.file.text.indexOf("label()"))!!)
        assertSame(decl, (item as RkVarTarget.LoopItem).decl)
        assertEquals("\\App\\Device", item.itemClass?.fqn)
        assertEquals("\\App\\Device", RkScope.typeOfSource(decl.foreachBlock!!.source!!)?.fqn)
    }

    fun testStoreChainResolves() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        val path = "demo/navigator/templates/AppWindow.rk"
        caret(path, "session->userName", 3)
        assertMember(target(), "\\Demo\\AppStore", "session")
        caret(path, "userName }}", 4)
        assertMember(target(), "\\Demo\\Session", "userName")
        caret(path, "signOut()", 3)
        assertMember(target(), "\\Demo\\Session", "signOut")
        assertEquals("\\Demo\\Session", RkScope.storeClass("session", myFixture.file)?.fqn)
        assertNull(RkScope.storeClass("nope", myFixture.file))
    }

    private fun assetApp(template: String) = RkFixtures.app(myFixture, files = mapOf(
        "src/MyApp.php" to php("App", """
            use App\Assets\Images;

            final class MyApp extends \RageKit\App
            {
                protected function assets(): array
                {
                    return ['images' => Images::class];
                }
            }
        """.trimIndent()),
        "src/Assets/Images.php" to php("App\\Assets", "final class Images\n{\n    public const LOGO = 'assets/logo.svg';\n    public const APP_ICON = 'assets/icon.svg';\n}"),
        "src/HomeScreen.php" to php("App", "final class HomeScreen extends \\RageKit\\Screen\n{\n    public static function template(): string\n    {\n        return 'templates/Home.rk';\n    }\n}"),
        "templates/Home.rk" to template,
    ))

    fun testAssetResolves() {
        assetApp("<VStack>\n    <Image source=\"{{ \$assets->images->logo }}\" />\n    <Image source=\"{{ \$assets->images->appIcon }}\" />\n</VStack>")
        val path = "app/templates/Home.rk"
        caret(path, "logo }}", 2)
        val logo = target() as Field
        assertTrue(logo.isConstant)
        assertMember(logo, "\\App\\Assets\\Images", "LOGO")
        caret(path, "appIcon", 2)
        assertMember(target(), "\\App\\Assets\\Images", "APP_ICON")
        caret(path, "images->logo", 2)
        assertEquals("images", (target() as StringLiteralExpression).contents)
        assertEquals("\\App\\Assets\\Images", RkScope.assetGroupClass("images", myFixture.file)?.fqn)
    }

    fun testStyleResolves() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        val path = "demo/kitchen-sink/templates/Screens/Layout.rk"
        val original = myFixture.tempDirFixture.getFile(path)!!.let { String(it.contentsToByteArray()) }
        val text = original.replace("<View style=\"tags\">", "<View style=\"card tags\">")
            .replace("@style(['rowSelected' =>", "@style(['list', 'rowSelected' =>")
        caret(path, "card tags", 7, text = text)
        val tags = target() as StringLiteralExpression
        assertEquals("tags", tags.contents)
        assertEquals("LayoutScreen.php", tags.containingFile.name)
        caret(path, "card tags", 2)
        assertEquals("card", (target() as StringLiteralExpression).contents)

        caret(path, "'rowSelected'", 4)
        assertEquals("rowSelected", (target() as StringLiteralExpression).contents)
        caret(path, "'list',", 2)
        assertEquals("list", (target() as StringLiteralExpression).contents)
    }

    fun testComponentTagResolves() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret("demo/counter-slint/templates/CounterScreen.rk", "<History", 5)
        assertEquals("\\Demo\\History", (target() as PhpClass).fqn)
    }

    fun testBuiltinTagResolvesToCompiler() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val path = "demo/counter-slint/templates/CounterScreen.rk"
        caret(path, "<VStack", 3)
        assertEquals("\\RageKit\\Cli\\Slint\\Elements\\StackCompiler", (target() as PhpClass).fqn)
        // The closing tag too.
        caret(path, "</VStack", 4)
        assertEquals("\\RageKit\\Cli\\Slint\\Elements\\StackCompiler", (target() as PhpClass).fqn)
        val original = myFixture.tempDirFixture.getFile(path)!!.let { String(it.contentsToByteArray()) }
        caret(path, "<View", 3, text = original.replace("<VStack>", "<VStack>\n    <View />"))
        assertEquals("\\RageKit\\Cli\\Slint\\Elements\\ViewCompiler", (target() as PhpClass).fqn)
    }

    fun testKitTagResolvesToKitYmlEntry() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret("demo/counter-slint/templates/CounterScreen.rk", "<Button", 3)
        val target = target()
        assertEquals("kit.yml", target.containingFile.name)
        assertEquals("material", target.containingFile.virtualFile.parent.name)
        val line = target.containingFile.text.substring(target.textRange.startOffset).lineSequence().first()
        assertEquals("Button:", line.trim())
        assertTrue("an element key, not a nested one", target.containingFile.text.lines().any { it == "  Button:" })
    }

    fun testUnknownTagResolvesNothing() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val path = "demo/counter-slint/templates/CounterScreen.rk"
        val original = myFixture.tempDirFixture.getFile(path)!!.let { String(it.contentsToByteArray()) }
        caret(path, "<Nope", 3, text = original.replace("<VStack>", "<VStack>\n    <Nope />"))
        assertNull(referenceAtCaret()?.resolve())
    }

    fun testContextResolves() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        val path = "demo/navigator/templates/AppWindow.rk"
        val original = myFixture.tempDirFixture.getFile(path)!!.let { String(it.contentsToByteArray()) }
        caret(path, "title()", 3, text = original.replace("<WindowControls />", "<Button text=\"t\" onClick=\"context.title\" />\n        <WindowControls />"))
        val target = target() as Method
        assertMember(target, "\\Demo\\GalleryContext", "title")
        assertTrue(target.containingClass!!.isInterface)
        // The legacy handler form `context.title` resolves the same way.
        caret(path, "context.title", 9)
        assertSame(target, target())
    }

    fun testCountIsBuiltIn() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val path = "demo/counter-slint/templates/CounterScreen.rk"
        val original = myFixture.tempDirFixture.getFile(path)!!.let { String(it.contentsToByteArray()) }
        caret(path, "count(", 2, text = original.replace("Count: {{ \$count }}", "Count: {{ count(\$history) }}"))
        // The reference exists (deciding needs the index) but resolves to nothing: no `count` method of the owner's.
        assertNull(referenceAtCaret()?.resolve())
    }

    /** In dumb mode references are still handed out (getReferences never reaches the index) and resolve to nothing. */
    fun testReferencesInDumbMode() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret("demo/counter-slint/templates/CounterScreen.rk", "<VStack", text =
            "<VStack>\n    <History entries=\"{{ \$history }}\" />\n    <Label text=\"{{ count(\$history) }} {{ \$count }}\" />\n" +
                "    <Button text=\"+\" onClick=\"increment\" />\n</VStack>\n")
        val file = myFixture.file
        var seen = 0
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            for (element in PsiTreeUtil.collectElements(file) { true }) {
                for (reference in element.references) {
                    seen++
                    assertEmpty((reference as PsiPolyVariantReference).multiResolve(false))
                }
            }
        }
        assertTrue("no references in dumb mode", seen >= 4)
        val history = PsiTreeUtil.findChildrenOfType(file, dev.ragekit.phpstorm.lang.psi.RkTag::class.java).first { it.name == "History" }
        assertEquals("\\Demo\\History", (history.reference!!.resolve() as PhpClass).fqn)
    }

    fun testUnknownOwnerResolvesNothing() {
        val text = """
            <VStack style="card">
                <Label text="{{ ${'$'}count }} {{ greeting() }} {{ ${'$'}this->x() }} {{ self::KEY }}" />
                <Label text="{{ ${'$'}store->session->userName }} {{ ${'$'}context->title() }}" />
                <Image source="{{ ${'$'}assets->images->logo }}" @style(['row' => true]) />
                <Button text="+" onClick="increment" />
                @foreach (${'$'}items as ${'$'}item)
                    <Label text="{{ ${'$'}item->name }}" />
                @endforeach
            </VStack>
        """.trimIndent()
        RkFixtures.app(myFixture, files = mapOf("templates/Orphan.rk" to text))
        caret("app/templates/Orphan.rk", "<VStack", 1)
        var references = 0
        for (offset in 0 until text.length) {
            val reference = myFixture.file.findReferenceAt(offset) ?: continue
            if (reference.resolve() is RkVariableDecl) continue
            // Tags don't depend on the owner: <VStack> still reaches its compiler, <Label> its kit.yml entry.
            if (reference is RkTagReference) continue
            references++
            assertNull("at $offset (${reference.canonicalText})", reference.resolve())
            assertEmpty((reference as PsiPolyVariantReference).multiResolve(false))
        }
        assertTrue(references > 0)
        assertNull(RkScope.owner(myFixture.file))
    }

    // ---- extras --------------------------------------------------------------------------------------------

    fun testForeachHalfTypedIndexIsNotItem() {
        fun block(text: String) = PsiTreeUtil.findChildOfType(
            PsiFileFactory.getInstance(project).createFileFromText("a.rk", RkLanguage, text), RkForeachBlock::class.java,
        )!!
        val half = block("@foreach (\$xs as \$i =>")
        assertNull(half.itemVariable)
        assertEquals("i", half.indexVariable?.name)

        val plain = block("@foreach (\$xs as \$x)\n@endforeach")
        assertEquals("x", plain.itemVariable?.name)
        assertNull(plain.indexVariable)

        val both = block("@foreach (\$xs as \$i => \$x)\n@endforeach")
        assertEquals("x", both.itemVariable?.name)
        assertEquals("i", both.indexVariable?.name)
    }

    fun testRenameRewritesOnlyTheName() {
        loopApp("""
            <VStack>
                <Label text="{{ ${'$'}name }}" />
                @foreach (${'$'}devices as ${'$'}device)
                    <Label text="{{ ${'$'}device->label() }}" />
                @endforeach
            </VStack>
        """.trimIndent())
        val path = "app/templates/List.rk"
        caret(path, "\$name", 2)
        rename("title")
        caret(path, "label()", 2)
        rename("caption")
        assertEquals("""
            <VStack>
                <Label text="{{ ${'$'}title }}" />
                @foreach (${'$'}devices as ${'$'}device)
                    <Label text="{{ ${'$'}device->caption() }}" />
                @endforeach
            </VStack>
        """.trimIndent(), myFixture.file.text)
    }

    fun testRenameAssetConstantAndStyleAndTag() {
        assetApp("<VStack style=\"card tags\" @style(['row' => true])>\n    <Image source=\"{{ \$assets->images->logo }}\" />\n</VStack>")
        val path = "app/templates/Home.rk"
        caret(path, "logo", 2)
        rename("APP_LOGO")
        caret(path, "tags", 2)
        rename("chips")
        caret(path, "'row'", 2)
        rename("line")
        assertEquals("<VStack style=\"card chips\" @style(['line' => true])>\n    <Image source=\"{{ \$assets->images->appLogo }}\" />\n</VStack>", myFixture.file.text)

        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret("demo/counter-slint/templates/CounterScreen.rk", "<History", 3)
        rename("Log")
        assertTrue(myFixture.file.text.contains("<Log entries="))
    }

    private fun rename(newName: String) {
        val reference = referenceAtCaret() ?: error("no reference at caret")
        WriteCommandAction.runWriteCommandAction(project) { reference.handleElementRename(newName) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        FileDocumentManager.getInstance().saveAllDocuments()
    }
}

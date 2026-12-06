package dev.ragekit.phpstorm.inspections

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ragekit.phpstorm.testutil.RkFixtures
import java.io.File

class RkInspectionsTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(
            RkElementInspection(), RkAttributeInspection(), RkReferenceInspection(),
            RkTextAndDirectiveInspection(), RkTemplatePathInspection(),
        )
    }

    /** Writes [text] to the fixture file [path] (creating or overwriting it) and opens it. */
    private fun open(path: String, text: String) {
        val existing = myFixture.tempDirFixture.getFile(path)
        if (existing == null) RkFixtures.file(myFixture, path, text)
        else WriteAction.runAndWait<Throwable> { VfsUtil.saveText(existing, text) }
        myFixture.configureFromExistingVirtualFile(myFixture.tempDirFixture.getFile(path) ?: error("no $path"))
    }

    /** Puts `testData/inspections/[data]` (with `<error descr>` markup) at [path] and checks its highlighting. */
    private fun check(path: String, data: String) {
        open(path, File("${RkFixtures.testDataPath}/inspections/$data").readText())
        myFixture.checkHighlighting(true, false, true)
    }

    private fun counter() = RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))

    // ---- what each inspection reports --------------------------------------------------------------------------

    fun testUnknownElement() {
        counter()
        check("demo/counter-slint/templates/AboutScreen.rk", "UnknownElement.rk")
    }

    fun testUnknownAttributeListsAllowed() {
        counter()
        check("demo/counter-slint/templates/AboutScreen.rk", "UnknownAttribute.rk")
    }

    fun testBadEnumValue() {
        counter()
        check("demo/counter-slint/templates/CounterScreen.rk", "BadEnum.rk")
    }

    fun testWindowOnlyElementInScreen() {
        counter()
        check("demo/counter-slint/templates/AboutScreen.rk", "WindowOnly.rk")
    }

    fun testUnknownProperty() {
        counter()
        check("demo/counter-slint/templates/CounterScreen.rk", "UnknownProperty.rk")
    }

    fun testUnknownStyle() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        check("demo/kitchen-sink/templates/Screens/Layout.rk", "UnknownStyle.rk")
    }

    fun testUnknownStore() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        check("demo/navigator/templates/Login.rk", "UnknownStore.rk")
    }

    fun testUnknownItemMember() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        check("demo/kitchen-sink/templates/Screens/Chat.rk", "UnknownItemMember.rk")
    }

    fun testTextContentOutsideText() {
        counter()
        check("demo/counter-slint/templates/AboutScreen.rk", "TextContent.rk")
    }

    fun testDirectiveMidLine() {
        counter()
        check("demo/counter-slint/templates/AboutScreen.rk", "DirectiveMidLine.rk")
    }

    private fun aboutScreen(path: String) = """
        <?php

        namespace Demo;

        use RageKit\Screen;

        final class AboutScreen extends Screen
        {
            public static function template(): string
            {
                return '$path';
            }
        }
    """.trimIndent() + "\n"

    fun testMissingTemplatePath() {
        counter()
        open("demo/counter-slint/src/AboutScreen.php", aboutScreen("templates/Missing.rk"))
        val errors = ours(myFixture.doHighlighting())
        assertEquals(listOf("AboutScreen::template() points to templates/Missing.rk, which doesn't exist"), errors.map { it.description })
        assertEquals("templates/Missing.rk", myFixture.editor.document.text.substring(errors[0].startOffset, errors[0].endOffset))

        // An existing template and a computed path are fine.
        open("demo/counter-slint/src/AboutScreen.php", aboutScreen("templates/AboutScreen.rk"))
        assertEmpty(ours(myFixture.doHighlighting()))
        open("demo/counter-slint/src/AboutScreen.php", aboutScreen("templates/' . 'Nope.rk"))
        assertEmpty(ours(myFixture.doHighlighting()))
    }

    /** Problems from the PHP template-path inspection (PHP's own highlighting is not ours to judge). */
    private fun ours(infos: List<HighlightInfo>) = infos.filter { it.inspectionToolId == RkTemplatePathInspection.SHORT_NAME }

    // ---- quick fixes ------------------------------------------------------------------------------------------

    fun testDidYouMeanFix() {
        counter()
        open("demo/counter-slint/templates/CounterScreen.rk", "<VStack>\n    <Label text=\"{{ \$cu<caret>ont }}\" />\n</VStack>\n")
        val fix = myFixture.getAvailableIntention("Change to 'count'")
        assertNotNull("no Change to 'count' among ${myFixture.availableIntentions.map { it.text }}", fix)
        myFixture.launchAction(fix!!)
        assertTrue(myFixture.editor.document.text, myFixture.editor.document.text.contains("{{ \$count }}"))

        // A tag: start and end are both renamed.
        open("demo/counter-slint/templates/AboutScreen.rk", "<VStak<caret>>\n    <Label text=\"x\" />\n</VStak>\n")
        myFixture.launchAction(myFixture.findSingleIntention("Change to 'VStack'"))
        assertEquals("<VStack>\n    <Label text=\"x\" />\n</VStack>\n", myFixture.editor.document.text)

        assertEquals("count", RkQuickFixes.didYouMean("cuont", listOf("count", "name", "history")))
        assertNull(RkQuickFixes.didYouMean("zzzzz", listOf("count", "name")))
        assertNull(RkQuickFixes.didYouMean("count", listOf("count")))
    }

    fun testCreateTemplateFix() {
        counter()
        open("demo/counter-slint/src/AboutScreen.php", aboutScreen("templates/Mis<caret>sing.rk"))
        val fix = myFixture.getAvailableIntention("Create templates/Missing.rk")
        assertNotNull("no Create fix among ${myFixture.availableIntentions.map { it.text }}", fix)
        myFixture.launchAction(fix!!)
        val created = myFixture.tempDirFixture.getFile("demo/counter-slint/templates/Missing.rk")
        assertNotNull(created)
        assertEquals("<VStack>\n</VStack>\n", VfsUtilCore.loadText(created!!))
        assertEmpty(ours(myFixture.doHighlighting()))
    }

    // ---- unknown is not wrong ---------------------------------------------------------------------------------

    private fun rageKitProblems(): List<HighlightInfo> =
        myFixture.doHighlighting().filter { it.severity >= HighlightSeverity.WEAK_WARNING }

    fun testNoKitNoElementErrors() {
        RkFixtures.app(myFixture, projectYml = "name: app\nragekit:\n  kit: nope\n", rageKit = false)
        open("app/templates/Home.rk", "<VStack>\n    <Wibble foo=\"1\" />\n    <Label colour=\"x\" />\n</VStack>\n")
        assertEmpty(rageKitProblems().map { it.description })
    }

    fun testOrphanTemplateHasNoReferenceErrors() {
        counter()
        open("demo/counter-slint/templates/Orphan.rk", """
            <VStack style="x" @style(['y' => true])>
                <Button text="{{ ${'$'}anything }} {{ nothing() }} {{ self::NONE }}" onClick="nowhere" />
                <Label text="{{ ${'$'}store->a->b }}" />
            </VStack>
        """.trimIndent() + "\n")
        assertEmpty(rageKitProblems().map { it.description })
    }

    /** RageKit 0.10's new kit attributes are accepted, in both kits; a misspelt one still isn't. */
    fun testRageKit010Attributes() {
        for (kit in listOf("material", "shadcn")) {
            RkFixtures.app(myFixture, dir = kit, projectYml = "name: $kit\nragekit:\n  kit: $kit\n", rageKitVersion = "v0.10.0")
            open("$kit/templates/Home.rk", "<VStack>\n" +
                "    <Label text=\"a\" selectable=\"true\" maxLines=\"2\" />\n" +
                "    <Label text=\"b\" overflow=\"elide\" />\n" +
                "    <Entry value=\"x\" placeholder=\"Name\" password=\"true\" readonly=\"true\" />\n" +
                "    <Textarea value=\"x\" readonly=\"true\" />\n" +
                "    <Text text=\"c\" selectable=\"true\" />\n" +
                "    <Entry value=\"x\" placeholdr=\"Name\" />\n" +
                "</VStack>\n")
            val problems = rageKitProblems().map { it.description }
            assertEquals(kit, 1, problems.size)
            assertTrue(kit + ": " + problems, problems.single().startsWith("<Entry> has no attribute 'placeholdr'"))
        }
    }

    fun testNewerRageKitNoElementErrors() {
        RkFixtures.app(myFixture, rageKitVersion = "v0.11.0")
        open("app/templates/Home.rk", "<VStack>\n    <NewThing />\n    <VStack newAttr=\"1\" />\n</VStack>\n")
        assertEmpty(rageKitProblems().map { it.description })
    }

    /** RageKit installed at a version we know, but the project's kit isn't there: elements and attributes are unknown. */
    fun testMissingKitWithKnownVersionNoElementErrors() {
        RkFixtures.app(myFixture, projectYml = "name: app\nragekit:\n  kit: nope\n", rageKitVersion = "0.8.1")
        open("app/templates/Home.rk", "<VStack>\n    <Wibble foo=\"1\" />\n    <Label colour=\"x\" />\n</VStack>\n")
        assertEmpty(rageKitProblems().map { it.description })
    }

    private fun mainWindow() = php("App", """
        use RageKit\Window;

        final class MainWindow extends Window
        {
            public string ${'$'}title = 'x';

            public static function template(): string
            {
                return 'templates/Main.rk';
            }
        }
    """.trimIndent())

    private val windowTemplate =
        "<VStack>\n    <Label text=\"{{ \$title }} {{ \$maximized }}\" />\n    <Button text=\"x\" onClick=\"close\" />\n" +
            "    <Button text=\"m\" onClick=\"toggleMaximize\" />\n</VStack>\n"

    /** No RageKit PHP on disk (composer install not run): its base members can't be listed, so they aren't flagged. */
    fun testBaseMembersWithoutRageKitPhp() {
        RkFixtures.app(myFixture, rageKit = false, files = mapOf("src/MainWindow.php" to mainWindow()))
        open("app/templates/Main.rk", windowTemplate)
        assertEmpty(rageKitProblems().map { it.description })
    }

    /** The owner resolves (other apps' RageKit copies name Window), but this app's own RageKit isn't on disk. */
    fun testBaseMembersWhenOwnRageKitIsMissing() {
        RkFixtures.app(myFixture, dir = "a", projectYml = "name: a\n")
        RkFixtures.app(myFixture, dir = "b", projectYml = "name: b\n")
        RkFixtures.app(myFixture, rageKit = false, files = mapOf("src/MainWindow.php" to mainWindow()))
        open("app/templates/Main.rk", windowTemplate.replace("{{ \$title }}", "{{ \$titel }}"))
        // The owner is known (its own members are still checked)…
        assertEquals(listOf("'titel' is not a property, method or constant of MainWindow"), rageKitProblems().map { it.description })
        // …and RageKit's base members aren't flagged.
        open("app/templates/Main.rk", windowTemplate)
        assertEmpty(rageKitProblems().map { it.description })
    }

    /** A component whose parent lives outside `sources:` (vendor/, an unlisted folder) is still a component. */
    fun testChildComponentWithParentOutsideSources() {
        RkFixtures.app(myFixture, rageKitVersion = "0.8.1", files = mapOf(
            "src/MyCard.php" to php("App", "final class MyCard extends \\Lib\\BaseCard\n{\n    public string ${'$'}title = '';\n}"),
            "vendor/lib/BaseCard.php" to php("Lib", "abstract class BaseCard extends \\RageKit\\Component\n{\n    public string ${'$'}footer = '';\n}"),
            "src/Other.php" to php("App", "final class Other extends \\Missing\\Base\n{\n}"),
            "src/Plain.php" to php("App", "final class Plain\n{\n}"),
        ))
        open("app/templates/Home.rk", "<VStack>\n    <MyCard title=\"x\" footer=\"y\" />\n    <Other />\n    <Plain />\n</VStack>\n")
        assertEquals(listOf("unknown element <Plain>"), rageKitProblems().map { it.description })
        val catalog = dev.ragekit.phpstorm.model.ElementCatalogs.forFile(myFixture.file)
        assertEquals(setOf("title", "footer"), catalog.elements["MyCard"]!!.props.keys)
    }

    /** `xmlns="kit"`: unprefixed tags resolve in that kit (the DOM namespaces them; ElementDispatcher sends them to the kit). */
    fun testDefaultNamespaceKit() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kit-demo"))
        open("demo/kit-demo/templates/PlayerScreen.rk", """
            <VStack>
                <ImageButton xmlns="icons" image="assets/play.svg" text="Play" onClick="play" />
                <VStack xmlns:ui="icons">
                    <ui:ImageButton image="assets/stop.svg" text="Stop" onClick="stop" />
                </VStack>
                <HStack xmlns="nope">
                    <Wibble colour="x" />
                </HStack>
            </VStack>
        """.trimIndent() + "\n")
        assertEmpty(rageKitProblems().map { it.description })

        // Built-ins are namespaced too: RageKit looks them up in the kit.
        open("demo/kit-demo/templates/PlayerScreen.rk",
            "<VStack>\n    <HStack xmlns=\"icons\">\n        <ImageButton image=\"a\" text=\"b\" colour=\"x\" />\n    </HStack>\n</VStack>\n")
        assertEquals(
            listOf("kit icons has no element <HStack>", "<ImageButton> has no attribute 'colour' (allowed: image, text, onClick, grow, when, each)"),
            rageKitProblems().map { it.description },
        )
    }

    private fun php(namespace: String, body: String) = "<?php\n\nnamespace $namespace;\n\n$body\n"

    /** An app RageKit 0.8.1 checks confidently: ListScreen (templates/List.rk) and, optionally, more [files]. */
    private fun listApp(files: Map<String, String> = emptyMap()) = RkFixtures.app(myFixture, rageKitVersion = "0.8.1", files = mapOf(
        "src/ListScreen.php" to php("App", """
            use RageKit\Screen;

            final class ListScreen extends Screen
            {
                public string ${'$'}name = '';
                public bool ${'$'}ok = true;
                public array ${'$'}items = [];

                public static function template(): string
                {
                    return 'templates/List.rk';
                }

                public function pick(string ${'$'}item): void
                {
                }
            }
        """.trimIndent()),
    ) + files)

    /** Older syntax still builds (RageKit only hints): `{name}`, `each=`/`when=`, `pick(item)`. */
    fun testLegacySyntaxIsNotFlagged() {
        listApp()
        open("app/templates/List.rk", """
            <VStack>
                <Label text="Hello {name}" />
                <Label each="x in items" text="{x}" />
                <Label each="x in items" text="{{ ${'$'}x }}" />
                <VStack each="row in items">
                    <Label text="{{ ${'$'}row }}" />
                    <Button text="pick" onClick="pick(${'$'}row)" />
                    <Button text="legacy" onClick="pick(row)" />
                    @if (${'$'}row === 'a')
                        <Label text="a" />
                    @endif
                </VStack>
                <Label when="!ok" text="hidden" />
                @foreach (${'$'}items as ${'$'}item)
                    <Button text="{{ ${'$'}item }}" onClick="pick(item)" />
                    <Button text="again" onClick="pick(${'$'}item)" />
                @endforeach
            </VStack>
        """.trimIndent() + "\n")
        assertEmpty(rageKitProblems().map { it.description })

        // The each= item is only in scope for its element and children.
        open("app/templates/List.rk", "<VStack>\n    <Label each=\"x in items\" text=\"a\" />\n    <Label text=\"{{ ${'$'}x }}\" />\n</VStack>\n")
        assertEquals(listOf("'x' is not a property, method or constant of ListScreen"), rageKitProblems().map { it.description })
    }

    /** Two child components named Gadget (RageKit rejects the build): which one is meant is unknown, so no attribute errors. */
    fun testAmbiguousChildComponentHasNoAttributeErrors() {
        val gadget = "final class Gadget extends \\RageKit\\Component\n{\n    public string ${'$'}title = '';\n}"
        listApp(mapOf("src/A/Gadget.php" to php("App\\A", gadget), "src/B/Gadget.php" to php("App\\B", gadget)))
        open("app/templates/List.rk", "<VStack>\n    <Gadget title=\"x\" colour=\"red\" />\n</VStack>\n")
        assertEmpty(rageKitProblems().map { it.description })

        // The same tag on a single component is checked.
        val single = myFixture.tempDirFixture.getFile("app/src/B/Gadget.php")!!
        WriteAction.runAndWait<Throwable> { single.delete(this) }
        open("app/templates/List.rk", "<VStack>\n    <Gadget title=\"x\" colour=\"red\" />\n</VStack>\n")
        assertEquals(listOf("<Gadget> has no attribute 'colour' (allowed: title, grow, when, each)"),
            rageKitProblems().map { it.description })
    }

    // ---- the gate ---------------------------------------------------------------------------------------------

    /** Every demo template (and every demo class's template() path) builds, so nothing may be flagged. */
    fun testAllDemoTemplatesAreClean() {
        val root = RkFixtures.repoLayout(myFixture)
        val demo = root.findChild("demo")!!
        val templates = mutableListOf<VirtualFile>()
        val classes = mutableListOf<VirtualFile>()
        VfsUtilCore.iterateChildrenRecursively(demo, null) { file ->
            if (file.extension == "rk") templates += file
            if (file.extension == "php" && "/src/" in file.path) classes += file
            true
        }
        assertTrue("found ${templates.size} templates", templates.size >= 20)

        val problems = mutableListOf<String>()
        fun record(file: VirtualFile, infos: List<HighlightInfo>) {
            val doc = myFixture.editor.document
            for (info in infos) {
                val line = doc.getLineNumber(info.startOffset) + 1
                problems += "${VfsUtilCore.getRelativePath(file, demo)}:$line: ${info.severity}: ${info.description}"
            }
        }
        for (file in templates) {
            myFixture.configureFromExistingVirtualFile(file)
            record(file, rageKitProblems())
        }
        for (file in classes) {
            myFixture.configureFromExistingVirtualFile(file)
            record(file, ours(myFixture.doHighlighting()))
        }
        assertTrue("demo templates flagged:\n" + problems.joinToString("\n"), problems.isEmpty())
    }
}

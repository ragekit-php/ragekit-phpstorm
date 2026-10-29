package dev.ragekit.phpstorm.completion

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ragekit.phpstorm.testutil.RkFixtures

class RkCompletionTest : BasePlatformTestCase() {

    private var autocomplete = true

    override fun setUp() {
        super.setUp()
        val settings = CodeInsightSettings.getInstance()
        autocomplete = settings.AUTOCOMPLETE_ON_CODE_COMPLETION
        settings.AUTOCOMPLETE_ON_CODE_COMPLETION = false
    }

    override fun tearDown() {
        try {
            CodeInsightSettings.getInstance().AUTOCOMPLETE_ON_CODE_COMPLETION = autocomplete
        } finally {
            super.tearDown()
        }
    }

    private fun php(namespace: String, body: String) = "<?php\n\nnamespace $namespace;\n\n$body\n"

    /** Writes [text] (without its `<caret>` marker) to the fixture file [path], opens it with the caret there. */
    private fun open(path: String, text: String) {
        val caret = text.indexOf(CARET)
        assertTrue("no <caret> in text", caret >= 0)
        val clean = text.replace(CARET, "")
        val existing = myFixture.tempDirFixture.getFile(path)
        if (existing == null) RkFixtures.file(myFixture, path, clean)
        else WriteAction.runAndWait<Throwable> { VfsUtil.saveText(existing, clean) }
        myFixture.configureFromExistingVirtualFile(myFixture.tempDirFixture.getFile(path)!!)
        myFixture.editor.caretModel.moveToOffset(caret)
    }

    /** The lookup strings offered at the `<caret>` in [text], written to [path]. */
    private fun complete(path: String, text: String): List<String> {
        open(path, text)
        myFixture.completeBasic()
        return myFixture.lookupElementStrings.orEmpty()
    }

    /** Overwrites an existing fixture file. */
    private fun rewrite(path: String, transform: (String) -> String) {
        val vf = myFixture.tempDirFixture.getFile(path)!!
        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(vf, transform(VfsUtil.loadText(vf))) }
    }

    private fun assertContainsAll(actual: List<String>, vararg expected: String) {
        for (e in expected) assertTrue("'$e' not in $actual", e in actual)
    }

    private val counter = "demo/counter-slint/templates/CounterScreen.rk"

    // ---- elements ---------------------------------------------------------------------------------------------

    fun testElementNames() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint", "navigator"))
        val screen = complete(counter, "<VStack>\n    <Bu<caret>\n</VStack>\n")
        assertContainsAll(screen, "Button")
        assertFalse("Content offered in a screen template", "Content" in complete(counter, "<VStack>\n    <Co<caret>\n</VStack>\n"))

        val window = complete("demo/navigator/templates/AppWindow.rk", "<VStack>\n    <Co<caret>\n</VStack>\n")
        assertContainsAll(window, "Content")
    }

    fun testPrefixedKitElements() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kit-demo"))
        val items = complete("demo/kit-demo/templates/PlayerScreen.rk", "<VStack xmlns:ui=\"icons\">\n    <ui:<caret>\n</VStack>\n")
        assertContainsAll(items, "ui:ImageButton")
        assertFalse("unprefixed core elements offered after ui:", "Button" in items)
    }

    // ---- attributes -------------------------------------------------------------------------------------------

    fun testAttributeNames() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val button = complete(counter, "<VStack>\n    <Button <caret> />\n</VStack>\n")
        assertContainsAll(button, "text", "variant", "onClick", "grow", "width", "style")

        val present = complete(counter, "<VStack>\n    <Button text=\"x\" <caret> />\n</VStack>\n")
        assertFalse("an attribute already present is offered again", "text" in present)
        assertContainsAll(present, "variant")

        val dialog = complete(counter, "<VStack>\n    <Dialog <caret>>\n    </Dialog>\n</VStack>\n")
        assertFalse("width offered on Dialog: $dialog", "width" in dialog)
    }

    fun testAttributeInsertsQuotes() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        open(counter, "<VStack>\n    <Button varia<caret> />\n</VStack>\n")
        myFixture.completeBasic()
        val item = myFixture.lookupElements?.firstOrNull { it.lookupString == "variant" }
        if (item != null) {
            myFixture.lookup.currentItem = item
            myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        }
        myFixture.checkResult("<VStack>\n    <Button variant=\"<caret>\" />\n</VStack>\n")
    }

    fun testEnumValues() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val items = complete(counter, "<VStack>\n    <Button variant=\"<caret>\" />\n</VStack>\n")
        assertEquals(setOf("default", "secondary", "outline", "ghost", "destructive"), items.toSet())

        // A plain string prop offers nothing.
        assertEmpty(complete(counter, "<VStack>\n    <Button text=\"<caret>\" />\n</VStack>\n"))
    }

    fun testStyleNames() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        val path = "demo/kitchen-sink/templates/Screens/Layout.rk"
        val items = complete(path, "<VStack>\n    <View style=\"<caret>\">\n    </View>\n</VStack>\n")
        val owner = dev.ragekit.phpstorm.resolve.RkScope.owner(myFixture.file)!!
        val keys = dev.ragekit.phpstorm.php.RkPhp.styles(owner.phpClass).keys
        assertEquals(setOf("showcase", "card", "tags", "corner", "list", "row", "rowSelected"), keys)
        assertEquals(keys, items.toSet())

        // The second word of a style list.
        assertContainsAll(complete(path, "<VStack>\n    <View style=\"card <caret>\">\n    </View>\n</VStack>\n"), "card")
    }

    fun testStyleDirectiveKeys() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        val path = "demo/kitchen-sink/templates/Screens/Layout.rk"
        val expected = setOf("showcase", "card", "tags", "corner", "list", "row", "rowSelected")

        // Key before =>.
        assertEquals(expected, complete(path, "<VStack>\n    <View @style(['<caret>' => true])>\n    </View>\n</VStack>\n").toSet())
        // Keyless entry, after another one.
        assertEquals(setOf("row", "rowSelected"),
            complete(path, "<VStack>\n    <View @style(['list', 'ro<caret>'])>\n    </View>\n</VStack>\n").toSet())
        // A value after => is not a style name.
        val value = complete(path, "<VStack>\n    <View @style(['row' => '<caret>'])>\n    </View>\n</VStack>\n")
        assertTrue("style names offered as a value: $value", value.none { it in expected })

        // Only the name goes inside the quotes.
        open(path, "<VStack>\n    <View @style(['corn<caret>' => true])>\n    </View>\n</VStack>\n")
        myFixture.completeBasic()
        myFixture.lookupElements?.firstOrNull { it.lookupString == "corner" }?.let {
            myFixture.lookup.currentItem = it
            myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        }
        assertTrue(myFixture.editor.document.text, myFixture.editor.document.text.contains("@style(['corner' => true])"))
    }

    fun testHandlerMethods() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        rewrite("demo/counter-slint/src/CounterScreen.php") {
            it.replace("    private function log(", "    private function secret(): void\n    {\n    }\n\n    private function log(")
        }
        val items = complete(counter, "<VStack>\n    <Button text=\"x\" onClick=\"<caret>\" />\n</VStack>\n")
        assertContainsAll(items, "increment", "greeting", "reset")
        assertFalse("private method offered", "secret" in items)
        assertFalse("log offered", "log" in items)
    }

    // ---- expressions ------------------------------------------------------------------------------------------

    fun testVariablesInExpression() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint", "navigator"))
        val items = complete(counter, "<VStack>\n    <Label text=\"{{ \$<caret> }}\" />\n</VStack>\n")
        assertContainsAll(items, "count", "name", "history", "store", "assets", "this")
        assertFalse("context offered in a screen template", "context" in items)

        // In text content and directives too; a window template also sees $context.
        val window = complete("demo/navigator/templates/AppWindow.rk", "<VStack>\n    @if (\$<caret>)\n    @endif\n</VStack>\n")
        assertContainsAll(window, "store", "context")
    }

    fun testBareIdentifierInExpression() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val items = complete(counter, "<VStack>\n    <Label text=\"{{ <caret> }}\" />\n</VStack>\n")
        assertContainsAll(items, "greeting", "increment", "count")
    }

    private fun deviceApp(template: String) = RkFixtures.app(myFixture, files = mapOf(
        "src/ListScreen.php" to php("App", """
            use RageKit\Screen;

            final class ListScreen extends Screen
            {
                public Devices ${'$'}devices;

                public static function template(): string
                {
                    return 'templates/List.rk';
                }
            }
        """.trimIndent()),
        "src/Device.php" to php("App", """
            final class Device
            {
                public string ${'$'}name = '';
                public string ${'$'}image = '';
                public int ${'$'}battery = 0;
                private int ${'$'}secret = 0;

                public function label(): string
                {
                    return ${'$'}this->name;
                }

                public function rename(string ${'$'}to): void
                {
                }
            }
        """.trimIndent()),
        "src/Devices.php" to php("App", "final class Devices extends \\RageKit\\Collection\n{\n    public const OF = Device::class;\n}"),
        "templates/List.rk" to template,
    ))

    fun testLoopItemMembers() {
        deviceApp("<VStack>\n</VStack>\n")
        val items = complete("app/templates/List.rk", """
            <VStack>
                @foreach (${'$'}devices as ${'$'}device)
                    <Label text="{{ ${'$'}device-><caret> }}" />
                @endforeach
            </VStack>
        """.trimIndent())
        assertEquals(setOf("name", "image", "battery", "label"), items.toSet())

        val types = myFixture.lookupElements!!.associate { e ->
            val p = com.intellij.codeInsight.lookup.LookupElementPresentation()
            e.renderElement(p)
            e.lookupString to p.typeText
        }
        assertEquals("int", types["battery"])
        assertEquals("string", types["label"])
    }

    fun testStoreChain() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        RkFixtures.file(myFixture, "demo/navigator/src/Settings.php", php("Demo", """
            use RageKit\Store;

            final class Settings extends Store
            {
                public bool ${'$'}dark = false;
            }
        """.trimIndent()))
        rewrite("demo/navigator/src/AppStore.php") {
            it.replace("    public Session \$session;", "    public Session \$session;\n    public Settings \$settings;")
        }
        val path = "demo/navigator/templates/AppWindow.rk"
        val stores = complete(path, "<VStack>\n    <Label text=\"{{ \$store-><caret> }}\" />\n</VStack>\n")
        assertContainsAll(stores, "session", "settings")

        val members = complete(path, "<VStack>\n    <Label text=\"{{ \$store->session-><caret> }}\" />\n</VStack>\n")
        assertContainsAll(members, "userName", "signedIn", "signOut")

        // A handler reaches the store too.
        val handler = complete(path, "<VStack>\n    <Button text=\"x\" onClick=\"\$store->session-><caret>\" />\n</VStack>\n")
        assertContainsAll(handler, "signOut")
    }

    fun testThisAndContextMethods() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        val path = "demo/navigator/templates/AppWindow.rk"
        assertContainsAll(complete(path, "<VStack>\n    <Label text=\"{{ \$context-><caret> }}\" />\n</VStack>\n"), "title")
        assertContainsAll(complete(path, "<VStack>\n    <Label text=\"{{ \$this-><caret> }}\" />\n</VStack>\n"), "canGoBack")
    }

    fun testAssets() {
        RkFixtures.app(myFixture, files = mapOf(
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
        ))
        val path = "app/templates/Home.rk"
        assertContainsAll(complete(path, "<VStack>\n    <Image source=\"{{ \$assets-><caret> }}\" />\n</VStack>\n"), "images")
        assertEquals(setOf("logo", "appIcon"),
            complete(path, "<VStack>\n    <Image source=\"{{ \$assets->images-><caret> }}\" />\n</VStack>\n").toSet())
    }

    fun testSelfConstants() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        val path = "demo/kitchen-sink/templates/Screens/Layout.rk"
        val items = complete(path, "<VStack>\n    @foreach (self::<caret> as \$tag)\n    @endforeach\n</VStack>\n")
        assertContainsAll(items, "STYLES", "TAGS", "TASKS")
    }

    // ---- directives -------------------------------------------------------------------------------------------

    fun testDirectives() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val items = complete(counter, "<VStack>\n    @<caret>\n</VStack>\n")
        assertContainsAll(items, "if", "elseif", "else", "endif", "foreach", "endforeach")
    }

    fun testAutoPopupTriggers() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val handler = RkTypedHandler()
        fun popsUp(text: String, typed: Char): Boolean {
            open(counter, text)
            return handler.checkAutoPopup(typed, project, myFixture.editor, myFixture.file) ==
                com.intellij.codeInsight.editorActions.TypedHandlerDelegate.Result.STOP
        }
        assertTrue(popsUp("<VStack>\n    <caret>\n</VStack>\n", '<'))
        assertTrue(popsUp("<Label text=\"{{ <caret> }}\" />\n", '$'))
        assertTrue(popsUp("<Label text=\"{{ \$store-<caret> }}\" />\n", '>'))
        assertTrue(popsUp("<Label text=\"{{ self:<caret> }}\" />\n", ':'))
        assertTrue(popsUp("<VStack>\n    <caret>\n</VStack>\n", '@'))
        assertFalse(popsUp("<Label text=\"a <caret>\" />\n", '@'))
        assertFalse(popsUp("<Label text=\"{{ \$a <caret> }}\" />\n", '>'))
    }

    // ---- no kit -----------------------------------------------------------------------------------------------

    fun testNoKitStillCompletesBuiltins() {
        RkFixtures.app(myFixture, rageKit = false, projectYml = "name: app\nkit: nowhere\nsources:\n  - src\n")
        val path = "app/templates/Home.rk"
        assertContainsAll(complete(path, "<VStack>\n    <Bu<caret>\n</VStack>\n"), "Button")

        open(path, "<VSt<caret>\n")
        myFixture.completeBasic()
        myFixture.lookupElements?.firstOrNull { it.lookupString == "VStack" }?.let {
            myFixture.lookup.currentItem = it
            myFixture.finishLookup(Lookup.NORMAL_SELECT_CHAR)
        }
        assertTrue(myFixture.editor.document.text, myFixture.editor.document.text.startsWith("<VStack"))
    }

    private companion object {
        const val CARET = "<caret>"
    }
}

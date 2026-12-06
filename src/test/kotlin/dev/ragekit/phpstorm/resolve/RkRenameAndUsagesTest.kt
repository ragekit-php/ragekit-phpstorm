package dev.ragekit.phpstorm.resolve

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.php.lang.psi.elements.Field
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.PhpClass
import dev.ragekit.phpstorm.lang.RkFileType
import dev.ragekit.phpstorm.testutil.RkFixtures

class RkRenameAndUsagesTest : BasePlatformTestCase() {

    private fun php(namespace: String, body: String) = "<?php\n\nnamespace $namespace;\n\n$body\n"

    /** Opens [path] with the caret [inAnchor] chars into the first [anchor]. */
    private fun caret(path: String, anchor: String, inAnchor: Int = 2) {
        myFixture.configureFromExistingVirtualFile(myFixture.tempDirFixture.getFile(path) ?: error("no $path"))
        val index = myFixture.editor.document.text.indexOf(anchor)
        assertTrue("'$anchor' not in $path", index >= 0)
        myFixture.editor.caretModel.moveToOffset(index + inAnchor)
    }

    private fun text(path: String): String {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        FileDocumentManager.getInstance().saveAllDocuments()
        val vf = myFixture.tempDirFixture.getFile(path) ?: error("no $path")
        return PsiManager.getInstance(project).findFile(vf)!!.text
    }

    private fun overwrite(path: String, content: String) {
        val vf = myFixture.tempDirFixture.getFile(path) ?: error("no $path")
        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(vf, content) }
    }

    private val counter = "demo/counter-slint/templates/CounterScreen.rk"
    private val counterPhp = "demo/counter-slint/src/CounterScreen.php"

    fun testRenamePropertyUpdatesTemplate() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret(counterPhp, "\$count = 0")
        myFixture.renameElementAtCaret("total")
        val rk = text(counter)
        assertTrue(rk, rk.contains("{{ \$total }}"))
        assertFalse(rk, rk.contains("\$count"))
    }

    fun testRenameMethodUpdatesHandlerAndCall() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret(counterPhp, "function increment", 10)
        myFixture.renameElementAtCaret("bump")
        assertTrue(text(counter).contains("onClick=\"bump\""))
        assertFalse(text(counter).contains("increment"))

        caret(counterPhp, "function greeting", 10)
        myFixture.renameElementAtCaret("welcome")
        val rk = text(counter)
        assertTrue(rk, rk.contains("{{ welcome() }}"))
        assertFalse(rk, rk.contains("greeting"))
    }

    fun testRenameComponentClassUpdatesTag() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        // A paired open/close tag: both names are references to the class.
        overwrite(counter, text(counter).replace(
            "<History entries=\"{{ \$history }}\" />",
            "<History entries=\"{{ \$history }}\">\n        </History>",
        ))
        caret("demo/counter-slint/src/History.php", "class History", 8)
        myFixture.renameElementAtCaret("Log")
        val rk = text(counter)
        assertTrue(rk, rk.contains("<Log entries=\"{{ \$history }}\">\n        </Log>"))
        assertFalse(rk, rk.contains("<History") || rk.contains("</History"))
    }

    fun testRenameAssetConstantWritesTemplateName() {
        // The template names an asset constant in its own form: APP_ICON is written appIcon.
        RkFixtures.app(myFixture, files = mapOf(
            "src/MyApp.php" to php("App", "use App\\Assets\\Images;\n\nfinal class MyApp extends \\RageKit\\App\n{\n    protected function assets(): array\n    {\n        return ['images' => Images::class];\n    }\n}"),
            "src/Assets/Images.php" to php("App\\Assets", "final class Images\n{\n    public const APP_ICON = 'assets/icon.svg';\n}"),
            "src/HomeScreen.php" to php("App", "final class HomeScreen extends \\RageKit\\Screen\n{\n    public static function template(): string\n    {\n        return 'templates/Home.rk';\n    }\n}"),
            "templates/Home.rk" to "<Image source=\"{{ \$assets->images->appIcon }}\" />",
        ))
        caret("app/src/Assets/Images.php", "APP_ICON", 2)
        myFixture.renameElementAtCaret("BRAND_ICON")
        assertEquals("<Image source=\"{{ \$assets->images->brandIcon }}\" />", text("app/templates/Home.rk"))
    }

    fun testFindUsagesIncludesTemplate() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint", "calculator"))
        caret(counterPhp, "\$count = 0")
        val field = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), Field::class.java, false)!!
        val usages = myFixture.findUsages(field)
        val inTemplate = usages.filter { it.virtualFile?.fileType == RkFileType }
        assertEquals(1, inTemplate.size)
        assertEquals(counter.substringAfterLast('/'), inTemplate.single().virtualFile!!.name)
        assertEquals("count", inTemplate.single().element!!.text.substring(inTemplate.single().rangeInElement!!.startOffset, inTemplate.single().rangeInElement!!.endOffset))

        // A class constant reaches its template too.
        caret("demo/calculator/src/CalculatorScreen.php", "KEYPAD", 2)
        val keypad = myFixture.elementAtCaret
        assertTrue(myFixture.findUsages(keypad).any { it.virtualFile?.name == "CalculatorScreen.rk" })
    }

    private val sinkWindow = "demo/kitchen-sink/templates/KitchenSinkWindow.rk"
    private val sinkWindowPhp = "demo/kitchen-sink/src/KitchenSinkWindow.php"

    fun testRenameStyleKeyUpdatesStyleAttribute() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        caret(sinkWindowPhp, "'item' =>", 2)
        myFixture.renameElementAtCaret("row")
        assertTrue(text(sinkWindowPhp), text(sinkWindowPhp).contains("'row' => ['flexDirection'"))
        val rk = text(sinkWindow)
        assertTrue(rk, rk.contains("style=\"row\""))
        assertFalse(rk, rk.contains("style=\"item\""))
    }

    fun testRenameStyleKeyUpdatesStyleDirective() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        caret(sinkWindowPhp, "'hovered' =>", 3)
        myFixture.renameElementAtCaret("hover")
        assertTrue(text(sinkWindowPhp).contains("'hover' => ['backgroundColor'"))
        val rk = text(sinkWindow)
        assertTrue(rk, rk.contains("@style(['hover' => \$section === \$hovered"))
        // `$hovered` is a property of the same name, not the style: it stays.
        assertTrue(rk, rk.contains("\$section === \$hovered,"))
    }

    fun testFindUsagesOfStyleKey() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        caret(sinkWindowPhp, "'sidebar' =>", 3)
        val target = com.intellij.codeInsight.TargetElementUtil.findTargetElement(
            myFixture.editor, com.intellij.codeInsight.TargetElementUtil.getInstance().allAccepted,
        )
        assertNotNull("no target on a STYLES key", target)
        val usages = myFixture.findUsages(target!!)
        assertEquals(listOf("KitchenSinkWindow.rk"), usages.map { it.virtualFile!!.name })
        val usage = usages.single()
        assertEquals("sidebar", usage.element!!.text.substring(usage.rangeInElement!!.startOffset, usage.rangeInElement!!.endOffset))
    }

    /** A key in a shared `Theme::STYLES` reaches every template whose class spreads it in, and a dash is fine. */
    fun testRenameSpreadStyleKey() {
        val theme = php("App", "final class Theme\n{\n    public const STYLES = [\n        'top-bar' => ['height' => 40],\n    ];\n}")
        val home = php("App", "final class HomeScreen extends \\RageKit\\Screen\n{\n" +
            "    public const STYLES = [...Theme::STYLES, 'body' => ['gap' => 8]];\n\n" +
            "    public static function template(): string\n    {\n        return 'templates/HomeScreen.rk';\n    }\n}")
        RkFixtures.app(myFixture, files = mapOf(
            "src/Theme.php" to theme,
            "src/HomeScreen.php" to home,
            "templates/HomeScreen.rk" to "<VStack style=\"body\">\n    <View style=\"top-bar\" />\n</VStack>\n",
        ))
        caret("app/src/Theme.php", "'top-bar'", 3)
        myFixture.renameElementAtCaret("header-bar")
        assertTrue(text("app/src/Theme.php").contains("'header-bar' => ['height'"))
        assertTrue(text("app/templates/HomeScreen.rk"), text("app/templates/HomeScreen.rk").contains("style=\"header-bar\""))

        val target = com.intellij.codeInsight.TargetElementUtil.findTargetElement(
            myFixture.editor, com.intellij.codeInsight.TargetElementUtil.getInstance().allAccepted,
        )!!
        assertTrue(com.intellij.refactoring.rename.RenameUtil.isValidName(project, target, "side-bar"))
        assertFalse(com.intellij.refactoring.rename.RenameUtil.isValidName(project, target, "side bar"))
    }

    /** A string in another array, or a STYLES value, is not a style key. */
    fun testOnlyStyleKeysAreTargets() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kitchen-sink"))
        caret(sinkWindowPhp, "'row', 'alignItems'", 2)
        val target = com.intellij.codeInsight.TargetElementUtil.findTargetElement(
            myFixture.editor, com.intellij.codeInsight.TargetElementUtil.getInstance().allAccepted,
        )
        assertFalse(target is com.intellij.pom.PomTargetPsiElement)
    }

    fun testOtherAppNotSearched() {
        val home = php("App", "final class HomeScreen extends \\RageKit\\Screen\n{\n    public string \$title = '';\n}")
        for (dir in listOf("a", "b")) {
            RkFixtures.app(myFixture, dir = dir, files = mapOf(
                "src/HomeScreen.php" to home,
                "templates/HomeScreen.rk" to "<Label text=\"{{ \$title }}\" />",
            ))
        }
        caret("a/src/HomeScreen.php", "\$title", 2)
        val field = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), Field::class.java, false)!!
        val usages = myFixture.findUsages(field).filter { it.virtualFile?.fileType == RkFileType }
        assertEquals(1, usages.size)
        assertTrue(usages.single().virtualFile!!.path.endsWith("/a/templates/HomeScreen.rk"))
        // b's template is never even looked at.
        val searched = RkReferencesSearch.templatesFor(field, GlobalSearchScope.allScope(project)).map { it.path }
        assertTrue(searched.toString(), searched.any { it.endsWith("/a/templates/HomeScreen.rk") })
        assertFalse(searched.toString(), searched.any { it.endsWith("/b/templates/HomeScreen.rk") })

        // A class shared through `../shared` by both apps searches both apps' templates.
        val yml = "name: app\nsources:\n  - src\n  - ../shared\n"
        for (dir in listOf("c", "d")) {
            RkFixtures.app(myFixture, dir = dir, projectYml = yml, files = mapOf("templates/Use.rk" to "<VStack><Pill /></VStack>"))
        }
        RkFixtures.file(myFixture, "shared/Pill.php", php("Shared", "final class Pill extends \\RageKit\\Component\n{\n}"))
        caret("shared/Pill.php", "class Pill", 7)
        val pill = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), PhpClass::class.java, false)!!
        val shared = RkReferencesSearch.templatesFor(pill, GlobalSearchScope.allScope(project)).map { it.path }
        assertTrue(shared.toString(), shared.any { it.endsWith("/c/templates/Use.rk") })
        assertTrue(shared.toString(), shared.any { it.endsWith("/d/templates/Use.rk") })
        assertFalse(shared.toString(), shared.any { it.endsWith("/a/templates/HomeScreen.rk") })
    }

    /** Cheap filters first: a private member or a local scope without templates never gets to the app scan. */
    fun testSearchSkipsWhatTemplatesCantReach() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        caret(counterPhp, "function log", 10)
        val log = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), Method::class.java, false)!!
        assertEmpty(RkReferencesSearch.templatesFor(log, GlobalSearchScope.allScope(project)))

        caret(counterPhp, "function increment", 10)
        val increment = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), Method::class.java, false)!!
        assertEmpty(RkReferencesSearch.templatesFor(increment, LocalSearchScope(myFixture.file)))
        assertTrue(RkReferencesSearch.templatesFor(increment, GlobalSearchScope.allScope(project)).any { it.name == "CounterScreen.rk" })
        val template = PsiManager.getInstance(project).findFile(myFixture.tempDirFixture.getFile(counter)!!)!!
        assertEquals(listOf("CounterScreen.rk"), RkReferencesSearch.templatesFor(increment, LocalSearchScope(template)).map { it.name })
    }
}

package dev.ragekit.phpstorm.php

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.php.PhpIndex
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression
import dev.ragekit.phpstorm.model.ElementCatalogs
import dev.ragekit.phpstorm.model.ElementSource
import dev.ragekit.phpstorm.model.RkProject
import dev.ragekit.phpstorm.model.RkProjects
import dev.ragekit.phpstorm.testutil.RkFixtures

class OwnerResolverTest : BasePlatformTestCase() {

    private fun psi(path: String): PsiFile {
        val vf = myFixture.tempDirFixture.getFile(path) ?: error("no $path")
        return PsiManager.getInstance(project).findFile(vf)!!
    }

    private fun rk(path: String): RkProject = RkProjects.forFile(project, psi(path).virtualFile)!!

    /** The class [fqn] declared in [path]. */
    private fun cls(path: String, fqn: String): PhpClass =
        PhpIndex.getInstance(project).getClassesByFQN(fqn).single { it.containingFile.virtualFile == psi(path).virtualFile }

    private fun php(namespace: String, body: String) = "<?php\n\nnamespace $namespace;\n\n$body\n"

    fun testOwnerByTemplateLiteral() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint", "titlebar"))
        val owner = OwnerResolver.ownerOf(psi("demo/counter-slint/templates/CounterScreen.rk"))!!
        assertEquals("\\Demo\\CounterScreen", owner.phpClass.fqn)
        assertEquals(OwnerKind.SCREEN, owner.kind)
        assertEquals("\\Demo\\History", OwnerResolver.ownerOf(psi("demo/counter-slint/templates/History.rk"))!!.phpClass.fqn)
        assertEquals(OwnerKind.COMPONENT, OwnerResolver.ownerOf(psi("demo/counter-slint/templates/History.rk"))!!.kind)

        val screen = owner.phpClass
        assertEquals(psi("demo/counter-slint/templates/CounterScreen.rk"), OwnerResolver.templateOf(screen))
        assertEquals("'templates/CounterScreen.rk'", OwnerResolver.templatePathLiteral(screen)!!.text)

        // RageKit's introspect.php: own public members, plus what Screen offers templates (focusRef…, focus, scrollTo).
        val props = RkPhp.publicProperties(screen).map { it.name }.toSet()
        assertTrue(props.containsAll(listOf("count", "name", "showHistory", "history", "focusRef", "scrollRow")))
        assertFalse("app" in props)
        val computed = RkPhp.publicMethods(screen, withoutRequiredParams = true).map { it.name }.toSet()
        assertEquals(setOf("greeting", "increment", "decrement", "reset", "about"), computed)
        val handlers = RkPhp.publicMethods(screen, withoutRequiredParams = false).map { it.name }.toSet()
        assertTrue(handlers.containsAll(listOf("greeting", "focus", "scrollTo")))
        for (hidden in listOf("toast", "template", "window", "log", "scrollToEnd", "shown", "takeToasts")) assertFalse(hidden, hidden in handlers)
    }

    fun testOwnerByConvention() {
        RkFixtures.app(myFixture, files = mapOf(
            "src/Screens/LoginScreen.php" to php("App\\Screens", "use RageKit\\Screen;\n\nfinal class LoginScreen extends Screen\n{\n    public string \$user = '';\n}"),
            "templates/Screens/LoginScreen.rk" to "<VStack/>",
            "templates/LoginScreen.rk" to "<VStack/>",
        ))
        val template = psi("app/templates/Screens/LoginScreen.rk")
        val owner = OwnerResolver.ownerOf(template)!!
        assertEquals("\\App\\Screens\\LoginScreen", owner.phpClass.fqn)
        assertEquals(OwnerKind.SCREEN, owner.kind)
        assertEquals(template, OwnerResolver.templateOf(owner.phpClass))
        assertNull(OwnerResolver.templatePathLiteral(owner.phpClass))
        assertNull("not the conventional path", OwnerResolver.ownerOf(psi("app/templates/LoginScreen.rk")))
    }

    fun testNoOwnerWhenNoneOrAmbiguousOrComputed() {
        RkFixtures.app(myFixture, files = mapOf(
            "src/A.php" to php("App", "final class A extends \\RageKit\\Component\n{\n    public static function template(): string\n    {\n        return 'templates/Shared.rk';\n    }\n}"),
            "src/B.php" to php("App", "final class B extends \\RageKit\\Component\n{\n    public static function template(): string\n    {\n        return 'templates/Shared.rk';\n    }\n}"),
            "src/C.php" to php("App", "final class C extends \\RageKit\\Component\n{\n    public static function template(): string\n    {\n        return 'templates/' . 'C.rk';\n    }\n}"),
            "src/Base.php" to php("App", "abstract class Base extends \\RageKit\\Component\n{\n}"),
            "templates/Shared.rk" to "<VStack/>",
            "templates/C.rk" to "<VStack/>",
            "templates/Base.rk" to "<VStack/>",
            "templates/Orphan.rk" to "<VStack/>",
        ))
        assertNull("two classes point at it", OwnerResolver.ownerOf(psi("app/templates/Shared.rk")))
        assertNull("computed template()", OwnerResolver.ownerOf(psi("app/templates/C.rk")))
        assertNull(OwnerResolver.templateOf(cls("app/src/C.php", "\\App\\C")))
        assertNull("abstract classes own nothing", OwnerResolver.ownerOf(psi("app/templates/Base.rk")))
        assertNull(OwnerResolver.ownerOf(psi("app/templates/Orphan.rk")))
    }

    fun testInheritedTemplateLiteral() {
        RkFixtures.app(myFixture, files = mapOf(
            "src/Base.php" to php("App", "abstract class Base extends \\RageKit\\Screen\n{\n    public static function template(): string\n    {\n        return 'templates/Page.rk';\n    }\n}"),
            "src/Page.php" to php("App", "final class Page extends Base\n{\n}"),
            "templates/Page.rk" to "<VStack/>",
        ))
        val owner = OwnerResolver.ownerOf(psi("app/templates/Page.rk"))!!
        assertEquals("\\App\\Page", owner.phpClass.fqn)
        assertEquals(OwnerKind.SCREEN, owner.kind)
    }

    fun testWindowOwner() {
        RkFixtures.repoLayout(myFixture, demos = listOf("titlebar", "navigator"))
        val owner = OwnerResolver.ownerOf(psi("demo/titlebar/templates/AppWindow.rk"))!!
        assertEquals(OwnerKind.WINDOW, owner.kind)
        assertEquals(psi("demo/titlebar/src/AppWindow.php").virtualFile, owner.phpClass.containingFile.virtualFile)
        val context = RkPhp.contextInterface(owner.phpClass)!!
        assertEquals("\\Demo\\TitleBarContext", context.fqn)
        assertTrue(context.isInterface)
        // Window offers templates its maximised flag and buttons.
        assertTrue("maximized" in RkPhp.publicProperties(owner.phpClass).map { it.name })
        val methods = RkPhp.publicMethods(owner.phpClass, withoutRequiredParams = true).map { it.name }.toSet()
        assertTrue(methods.containsAll(listOf("submit", "back", "canGoBack", "close", "minimize", "toggleMaximize")))
        assertFalse("raise" in methods)

        val navigatorWindow = OwnerResolver.ownerOf(psi("demo/navigator/templates/AppWindow.rk"))!!
        assertEquals(psi("demo/navigator/src/AppWindow.php").virtualFile, navigatorWindow.phpClass.containingFile.virtualFile)
        assertEquals("\\Demo\\GalleryContext", RkPhp.contextInterface(navigatorWindow.phpClass)!!.fqn)

        val home = cls("demo/titlebar/src/HomeScreen.php", "\\Demo\\HomeScreen")
        assertEquals(owner.phpClass, RkPhp.windowOf(home))
        assertEquals(owner.phpClass, RkPhp.windowOf(OwnerResolver.ownerOf(psi("demo/titlebar/templates/SettingsScreen.rk"))!!.phpClass))
    }

    fun testWindowOfPlainWindowIsNull() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        assertNull("no window(): the OS title bar", RkPhp.windowOf(cls("demo/counter-slint/src/CounterScreen.php", "\\Demo\\CounterScreen")))
    }

    fun testDuplicateShortNamesStayInTheirApp() {
        val home = { ns: String -> php(ns, "final class HomeScreen extends \\RageKit\\Screen\n{\n    public string \$where = '$ns';\n}") }
        RkFixtures.app(myFixture, dir = "a", files = mapOf(
            "src/HomeScreen.php" to home("App"),
            "src/Badge.php" to php("App", "final class Badge extends \\RageKit\\Component\n{\n    public string \$label = '';\n    public static function template(): string { return 'templates/Badge.rk'; }\n}"),
            "templates/HomeScreen.rk" to "<VStack/>",
            "templates/Badge.rk" to "<Label/>",
        ))
        RkFixtures.app(myFixture, dir = "b", files = mapOf(
            "src/HomeScreen.php" to home("App"),
            "src/Gadget.php" to php("App", "final class Gadget extends \\RageKit\\Component\n{\n    public string \$title = '';\n}"),
            "templates/HomeScreen.rk" to "<VStack/>",
            "templates/Gadget.rk" to "<VStack/>",
        ))
        for (app in listOf("a", "b")) {
            val owner = OwnerResolver.ownerOf(psi("$app/templates/HomeScreen.rk"))!!
            assertEquals(psi("$app/src/HomeScreen.php").virtualFile, owner.phpClass.containingFile.virtualFile)
        }
        assertEquals(setOf("Badge"), RkPhp.childComponents(rk("a/project.yml"), project).keys)
        assertEquals(setOf("Gadget"), RkPhp.childComponents(rk("b/project.yml"), project).keys)

        // The element catalog sees the app's own child components (and only those).
        val catalogA = ElementCatalogs.forFile(psi("a/templates/HomeScreen.rk"))
        val badge = catalogA.elements["Badge"]!!
        assertEquals(ElementSource.COMPONENT, badge.source)
        assertEquals(setOf("label"), badge.props.keys)
        assertEquals(setOf("grow", "when", "each"), badge.extraAttributes)
        assertTrue(badge.styled)
        assertFalse(badge.children)
        assertNull(catalogA.elements["Gadget"])
        assertNull("screens aren't child components", catalogA.elements["HomeScreen"])
        assertNotNull(ElementCatalogs.forFile(psi("b/templates/HomeScreen.rk")).elements["Gadget"])
    }

    fun testSourcesOutsideTheAppFolderCount() {
        val yml = "name: app\nsources:\n  - src\n  - ../shared\n"
        RkFixtures.app(myFixture, projectYml = yml, files = mapOf(
            "src/HomeScreen.php" to php("App", "final class HomeScreen extends \\RageKit\\Screen\n{\n}"),
            "templates/HomeScreen.rk" to "<VStack/>",
            "templates/SharedCard.rk" to "<VStack/>",
            "templates/Pill.rk" to "<Label/>",
        ))
        RkFixtures.file(myFixture, "shared/SharedCard.php", php("Shared",
            "final class SharedCard extends \\RageKit\\Component\n{\n    public string \$title = '';\n\n    public static function template(): string\n    {\n        return 'templates/SharedCard.rk';\n    }\n}"))
        RkFixtures.file(myFixture, "shared/Pill.php", php("Shared", "final class Pill extends \\RageKit\\Component\n{\n}"))
        val app = rk("app/project.yml")
        assertTrue(RkPhp.isInProject(psi("shared/SharedCard.php"), app))

        assertEquals(setOf("SharedCard", "Pill"), RkPhp.childComponents(app, project).keys)
        val card = ElementCatalogs.forFile(psi("app/templates/HomeScreen.rk")).elements["SharedCard"]!!
        assertEquals(ElementSource.COMPONENT, card.source)
        assertEquals(setOf("title"), card.props.keys)

        val sharedCard = cls("shared/SharedCard.php", "\\Shared\\SharedCard")
        assertEquals(sharedCard, OwnerResolver.ownerOf(psi("app/templates/SharedCard.rk"))!!.phpClass)
        assertEquals(psi("app/templates/SharedCard.rk"), OwnerResolver.templateOf(sharedCard))
        assertEquals("by convention, under ../shared", "\\Shared\\Pill", OwnerResolver.ownerOf(psi("app/templates/Pill.rk"))!!.phpClass.fqn)

        // The template() path resolves from the app that lists the shared folder.
        myFixture.configureFromTempProjectFile("shared/SharedCard.php")
        val offset = myFixture.file.text.indexOf("SharedCard.rk") + 2
        assertEquals(psi("app/templates/SharedCard.rk"), myFixture.file.findReferenceAt(offset)!!.resolve())

        // A nested app's files stay out of the outer app even though they're under its `src`.
        RkFixtures.file(myFixture, "app/src/inner/project.yml", "name: inner\nsources:\n  - lib\n")
        RkFixtures.file(myFixture, "app/src/inner/lib/Inner.php", php("Inner", "final class Inner extends \\RageKit\\Component\n{\n}"))
        assertFalse(RkPhp.isInProject(psi("app/src/inner/lib/Inner.php"), app))
        assertFalse("Inner" in RkPhp.childComponents(app, project))
    }

    fun testChildComponentsFollowPhpChanges() {
        RkFixtures.app(myFixture, files = mapOf("templates/Home.rk" to "<VStack/>"))
        val rkProject = rk("app/project.yml")
        assertTrue(RkPhp.childComponents(rkProject, project).isEmpty())
        myFixture.addFileToProject("app/src/Tile.php", php("App", "final class Tile extends \\RageKit\\Component\n{\n}"))
        assertEquals(setOf("Tile"), RkPhp.childComponents(rkProject, project).keys)
        assertNotNull(ElementCatalogs.forFile(psi("app/templates/Home.rk")).elements["Tile"])
        val tile = psi("app/src/Tile.php")
        WriteCommandAction.runWriteCommandAction(project) {
            val document = PsiDocumentManager.getInstance(project).getDocument(tile)!!
            document.setText(document.text.replace("class Tile", "class Tile2"))
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
        assertEquals(setOf("Tile2"), RkPhp.childComponents(rkProject, project).keys)
    }

    fun testStylesFollowSpread() {
        RkFixtures.app(myFixture, files = mapOf(
            "src/Theme.php" to php("App", "final class Theme\n{\n    public const STYLES = ['title' => ['fontSize' => 20], 'muted' => ['color' => 'gray']];\n}"),
            "src/Home.php" to php("App", "use RageKit\\Screen;\n\nfinal class Home extends Screen\n{\n    public const STYLES = [...Theme::STYLES, 'card' => ['padding' => 8]];\n}"),
            "src/Loop.php" to php("App", "final class Loop extends \\RageKit\\Component\n{\n    public const STYLES = [...Pool::STYLES, 'a' => []];\n}"),
            "src/Pool.php" to php("App", "final class Pool\n{\n    public const STYLES = [...Loop::STYLES, ...self::STYLES, 'b' => []];\n}"),
        ))
        val styles = RkPhp.styles(cls("app/src/Home.php", "\\App\\Home"))
        assertEquals(setOf("title", "muted", "card"), styles.keys)
        assertTrue(styles["card"] is StringLiteralExpression)
        assertEquals("'card'", styles["card"]!!.text)
        assertEquals(psi("app/src/Theme.php"), styles["title"]!!.containingFile)
        assertEquals(setOf("a", "b"), RkPhp.styles(cls("app/src/Loop.php", "\\App\\Loop")).keys)
        assertEquals(setOf("STYLES"), RkPhp.constants(cls("app/src/Home.php", "\\App\\Home")).map { it.name }.toSet())
    }

    fun testCollectionItemClass() {
        RkFixtures.app(myFixture, files = mapOf(
            "src/Device.php" to php("App\\Model", "final class Device\n{\n    public string \$name = '';\n}"),
            "src/Devices.php" to php("App\\Model", "use RageKit\\Collection;\n\nfinal class Devices extends Collection\n{\n    public const OF = Device::class;\n}"),
            "src/Plain.php" to php("App\\Model", "final class Plain\n{\n    public const OF = Device::class;\n}"),
            "src/DevicesScreen.php" to php("App", "use App\\Model\\Devices;\nuse App\\Model\\Plain;\n\nfinal class DevicesScreen extends \\RageKit\\Screen\n{\n    public Devices \$devices;\n    public Plain \$plain;\n    public int \$count = 0;\n}"),
        ))
        val screen = cls("app/src/DevicesScreen.php", "\\App\\DevicesScreen")
        val fields = RkPhp.publicProperties(screen).associateBy { it.name }
        assertEquals("\\App\\Model\\Device", RkPhp.collectionItemClass(fields["devices"]!!.type, project)!!.fqn)
        assertNull("not a Collection", RkPhp.collectionItemClass(fields["plain"]!!.type, project))
        assertNull(RkPhp.collectionItemClass(fields["count"]!!.type, project))
    }

    fun testAssetGroupsAndNames() {
        RkFixtures.repoLayout(myFixture, demos = listOf("fetch"))
        val groups = RkPhp.assetGroups(rk("demo/fetch/project.yml"), project)
        assertEquals(setOf("images"), groups.keys)
        assertEquals("\\Demo\\Assets\\Images", groups["images"]!!.fqn)
        assertEquals("appLogo", RkPhp.assetName("APP_LOGO"))
        assertEquals("logo", RkPhp.assetName("LOGO"))
        assertEquals("avatar", RkPhp.assetName("AVATAR"))
    }

    fun testRootStore() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator", "counter-slint"))
        assertEquals("\\Demo\\AppStore", RkPhp.rootStore(rk("demo/navigator/project.yml"), project)!!.fqn)
        assertNull(RkPhp.rootStore(rk("demo/counter-slint/project.yml"), project))
    }

    fun testIsInProject() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator", "titlebar"))
        val navigator = rk("demo/navigator/project.yml")
        assertTrue(RkPhp.isInProject(psi("demo/navigator/src/AppWindow.php"), navigator))
        assertTrue(RkPhp.isInProject(psi("demo/navigator/main.php"), navigator))
        assertFalse(RkPhp.isInProject(psi("demo/titlebar/src/AppWindow.php"), navigator))
        assertFalse("templates aren't a source", RkPhp.isInProject(psi("demo/navigator/templates/Login.rk"), navigator))
    }

    fun testTemplatePathLiteralNavigates() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        myFixture.configureFromTempProjectFile("demo/counter-slint/src/CounterScreen.php")
        val offset = myFixture.file.text.indexOf("CounterScreen.rk") + 3
        myFixture.editor.caretModel.moveToOffset(offset)
        val target = myFixture.file.findReferenceAt(offset)!!.resolve()
        assertEquals(psi("demo/counter-slint/templates/CounterScreen.rk"), target)
        assertEquals(psi("demo/counter-slint/templates/CounterScreen.rk"), myFixture.elementAtCaret)
    }
}

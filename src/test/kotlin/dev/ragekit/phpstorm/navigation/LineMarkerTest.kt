package dev.ragekit.phpstorm.navigation

import com.intellij.codeInsight.daemon.GutterMark
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.php.lang.psi.elements.PhpClass
import dev.ragekit.phpstorm.testutil.RkFixtures

class LineMarkerTest : BasePlatformTestCase() {

    private fun targets(gutter: GutterMark): List<PsiElement> {
        val info = (gutter as LineMarkerInfo.LineMarkerGutterIconRenderer<*>).lineMarkerInfo as RelatedItemLineMarkerInfo<*>
        return info.createGotoRelatedItems().mapNotNull { it.element }
    }

    private fun gutter(tooltip: String): GutterMark =
        myFixture.findGuttersAtCaret().singleOrNull { it.tooltipText == tooltip }
            ?: error("no '$tooltip' gutter; found ${myFixture.findGuttersAtCaret().map { it.tooltipText }}")

    fun testClassToTemplateAndBack() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint", "titlebar"))
        val template = PsiManager.getInstance(project).findFile(myFixture.tempDirFixture.getFile("demo/counter-slint/templates/CounterScreen.rk")!!)!!

        myFixture.configureFromTempProjectFile("demo/counter-slint/src/CounterScreen.php")
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("class CounterScreen") + "class ".length + 2)
        assertEquals(listOf(template), targets(gutter("Go to template")))

        myFixture.configureFromTempProjectFile("demo/counter-slint/templates/CounterScreen.rk")
        myFixture.editor.caretModel.moveToOffset(1)
        val classTargets = targets(gutter("Go to PHP class"))
        assertEquals(1, classTargets.size)
        val target = classTargets.single()
        val phpClass = target as? PhpClass ?: target.parent as PhpClass
        assertEquals("\\Demo\\CounterScreen", phpClass.fqn)
        assertEquals("CounterScreen.php", target.containingFile.name)
    }

    fun testNoGutterWithoutTemplateOrOwner() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        RkFixtures.file(myFixture, "demo/counter-slint/templates/Orphan.rk", "<VStack/>")
        myFixture.configureFromTempProjectFile("demo/counter-slint/templates/Orphan.rk")
        myFixture.editor.caretModel.moveToOffset(1)
        assertTrue(myFixture.findGuttersAtCaret().none { it.tooltipText == "Go to PHP class" })

        myFixture.configureFromTempProjectFile("demo/counter-slint/src/CounterApp.php")
        myFixture.editor.caretModel.moveToOffset(myFixture.file.text.indexOf("class CounterApp") + "class ".length + 2)
        assertTrue(myFixture.findGuttersAtCaret().none { it.tooltipText == "Go to template" })
    }
}
